//! The host owns a private request directory and immutable converted SD 1.5 LCM model files.
use runtime::{
    Cancellation, Event, ExecutionMode, GenerationRequest, Img2Img, ModelSet, Preview, RgbImage,
    Runtime, Sampling, Seed,
};
use serde::Deserialize;
use std::{
    error::Error,
    fs::{self, File},
    io::{BufReader, Write},
    num::NonZeroUsize,
    path::PathBuf,
};

#[derive(Deserialize)]
struct Request {
    model: PathBuf,
    taesd: PathBuf,
    prompt: String,
    steps: usize,
    seed: u32,
    strength: Option<f64>,
}

fn write_png(path: &str, image: &RgbImage) -> Result<(), Box<dyn Error>> {
    let mut encoder = png::Encoder::new(File::create(path)?, 512, 512);
    encoder.set_color(png::ColorType::Rgb);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header()?;
    writer.write_image_data(image.as_bytes())?;
    writer.finish()?;
    Ok(())
}

fn source() -> Result<RgbImage, Box<dyn Error>> {
    let mut reader = png::Decoder::new(BufReader::new(File::open("source.png")?)).read_info()?;
    let info = reader.info();
    if (info.width, info.height, info.color_type, info.bit_depth)
        != (512, 512, png::ColorType::Rgb, png::BitDepth::Eight)
        || info.animation_control.is_some()
        || info.trns.is_some()
    {
        return Err("Expected one opaque 512x512 RGB8 source image".into());
    }
    let mut rgb = vec![0; 512 * 512 * 3];
    reader.next_frame(&mut rgb)?;
    reader.finish()?;
    Ok(RgbImage::from_hwc(&[512, 512, 3], rgb)?)
}

pub(super) fn run() -> Result<(), Box<dyn Error>> {
    let job: Request = serde_json::from_slice(&fs::read("image.json")?)?;
    let img2img = match job.strength {
        None => None,
        Some(strength) => Some(Img2Img {
            image: source()?,
            encoder: job.taesd.join("taesd_encoder.mnn"),
            strength,
        }),
    };
    // SAFETY: the host selects a trusted converter output directory whose mapped files
    // remain immutable until this single synchronous request releases them.
    let models = unsafe { ModelSet::new(&job.model) }?;
    let request = GenerationRequest {
        img2img,
        prompt: job.prompt,
        steps: job.steps,
        seed: Seed::Fixed(job.seed),
        sampling: Sampling::Lcm,
    };
    let preview = Preview {
        decoder: job.taesd.join("taesd_decoder.mnn"),
        every: NonZeroUsize::MIN,
    };
    let cancel = Cancellation::default();
    let mut events = File::create("progress")?;
    let mut failure = None;
    let result = Runtime::new(ExecutionMode::Cpu).generate(
        &models,
        &request,
        Some(&preview),
        &cancel,
        |event| {
            let publish = || -> Result<(), Box<dyn Error>> {
                match event {
                    Event::Encoding { completed, total } => {
                        writeln!(events, "encoding {completed} {total}")?
                    }
                    Event::Denoising { completed, total } => {
                        writeln!(events, "denoising {completed} {total}")?
                    }
                    Event::Decoding => writeln!(events, "decoding 0 1")?,
                    Event::Preview { step, image } => {
                        write_png(&format!("preview-{step}.png"), &image)?;
                        writeln!(events, "preview {step}")?;
                    }
                }
                Ok(())
            };
            if let Err(err) = publish() {
                failure = Some(err);
                cancel.cancel();
            }
        },
    );
    if let Some(err) = failure {
        return Err(err);
    }
    write_png("image.png", &result?.image)
}

#[cfg(test)]
mod tests {
    use super::Request;

    #[test]
    fn model_prompt_survives_the_request_file_as_a_single_string() {
        let prompt = r#"A sign reading "blue sky" against a red wall, path C:\"#;
        let json = serde_json::json!({
            "model": "trusted", "taesd": "trusted", "prompt": prompt,
            "steps": 4, "seed": u32::MAX, "strength": null
        });
        let request: Request = serde_json::from_slice(&serde_json::to_vec(&json).unwrap()).unwrap();
        assert_eq!(request.prompt, prompt);
        assert_eq!(request.seed, u32::MAX);
    }
}
