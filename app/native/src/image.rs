use crate::fail;
use jni::{
    JNIEnv,
    objects::{JByteArray, JClass, JObject, JString, JValue},
    sys::{jbyteArray, jlong},
};
use runtime::{
    Cancellation, Event, ExecutionMode, GenerationRequest, Img2Img, ModelSet, Preview, RgbImage,
    Runtime, Sampling, Seed,
};
use serde::Deserialize;
use std::{error::Error, io::Cursor, num::NonZeroUsize, path::PathBuf, ptr};

#[derive(Deserialize)]
struct Request {
    model: PathBuf,
    taesd: PathBuf,
    opencl: Option<PathBuf>,
    prompt: String,
    steps: usize,
    seed: u32,
    strength: Option<f64>,
}

fn png(image: &RgbImage) -> Result<Vec<u8>, png::EncodingError> {
    let mut bytes = Vec::new();
    let mut encoder = png::Encoder::new(&mut bytes, 512, 512);
    encoder.set_color(png::ColorType::Rgb);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header()?;
    writer.write_image_data(image.as_bytes())?;
    writer.finish()?;
    Ok(bytes)
}

fn source(bytes: Vec<u8>) -> Result<RgbImage, Box<dyn Error>> {
    let mut reader = png::Decoder::new(Cursor::new(bytes)).read_info()?;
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

fn publish(env: &mut JNIEnv, observer: &JObject, event: Event) -> Result<(), Box<dyn Error>> {
    let (phase, done, total) = match event {
        Event::Encoding { completed, total } => ("encoding", completed, total),
        Event::Denoising { completed, total } => ("denoising", completed, total),
        Event::Decoding => ("decoding", 0, 1),
        Event::Preview { image, .. } => {
            let bytes = env.byte_array_from_slice(&png(&image)?)?;
            env.call_method(observer, "onPreview", "([B)V", &[JValue::Object(&bytes)])?;
            return Ok(());
        }
    };
    let name = env.new_string(phase)?;
    env.call_method(
        observer,
        "onProgress",
        "(Ljava/lang/String;II)V",
        &[
            JValue::Object(&name),
            JValue::Int(done as i32),
            JValue::Int(total as i32),
        ],
    )?;
    Ok(())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeImage_create(
    _: JNIEnv,
    _: JClass,
) -> jlong {
    Box::into_raw(Box::<Cancellation>::default()) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeImage_cancel(
    _: JNIEnv,
    _: JClass,
    token: jlong,
) {
    // SAFETY: the request unregisters and joins this synchronized listener before destroy.
    unsafe { &*(token as *const Cancellation) }.cancel();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeImage_destroy(
    _: JNIEnv,
    _: JClass,
    token: jlong,
) {
    // SAFETY: the sole owner calls once after generate returns and its listener is detached.
    unsafe { drop(Box::from_raw(token as *mut Cancellation)) };
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeImage_generate(
    mut env: JNIEnv,
    _: JClass,
    token: jlong,
    json: JString,
    input: JByteArray,
    observer: JObject,
) -> jbyteArray {
    let result = (|| -> Result<_, Box<dyn Error>> {
        let payload: String = env.get_string(&json)?.into();
        let job: Request = serde_json::from_str(&payload)?;
        let img2img = match (job.strength, input.is_null()) {
            (None, true) => None,
            (Some(strength), false) => Some(Img2Img {
                image: source(env.convert_byte_array(input)?)?,
                encoder: job.taesd.join("taesd_encoder.mnn"),
                strength,
            }),
            _ => return Err("Image and strength must be supplied together".into()),
        };
        let request = GenerationRequest {
            img2img,
            prompt: job.prompt,
            steps: job.steps,
            seed: Seed::Fixed(job.seed),
            sampling: Sampling::Lcm,
        };
        let mode = job
            .opencl
            .map_or(ExecutionMode::Cpu, |cache_root| ExecutionMode::OpenCl {
                cache_root,
            });
        let preview = Preview {
            decoder: job.taesd.join("taesd_decoder.mnn"),
            every: NonZeroUsize::MIN,
        };
        // SAFETY: the host holds the compute gate against replacement of this private converter output.
        let models = unsafe { ModelSet::new(job.model) }?;
        // SAFETY: the synchronous owner keeps this token alive through the last callback.
        let cancel = unsafe { &*(token as *const Cancellation) };
        let mut failure = None;
        let result =
            Runtime::new(mode).generate(&models, &request, Some(&preview), cancel, |event| {
                if failure.is_none()
                    && let Err(e) = env.with_local_frame(4, |env| publish(env, &observer, event))
                {
                    failure = Some(e);
                    cancel.cancel();
                }
            });
        if let Some(e) = failure {
            return Err(e);
        }
        match result {
            Ok(output) if output.seed == job.seed => {
                Ok(env.byte_array_from_slice(&png(&output.image)?)?.into_raw())
            }
            Ok(_) => Err("Unexpected runtime seed".into()),
            Err(runtime::Error::Cancelled) => Ok(ptr::null_mut()),
            Err(e) => Err(e.into()),
        }
    })();
    result.unwrap_or_else(|e| {
        fail(&mut env, e);
        ptr::null_mut()
    })
}
