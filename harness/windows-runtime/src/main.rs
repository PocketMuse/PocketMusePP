//! One request per process. MNN also logs to stdout, so only the reply file carries model output.
mod image;

use llm::{FinishReason, LoadOptions, Message, Part, Role, Sampling, Session, Thinking};
use serde::Deserialize;
use std::{env, error::Error, fs, num::NonZeroU32, ops::ControlFlow, path::PathBuf};

#[derive(Deserialize)]
struct Turn {
    role: String,
    text: String,
}

#[derive(Deserialize)]
struct Input {
    system: String,
    turns: Vec<Turn>,
    image: Option<PathBuf>,
    limit: NonZeroU32,
    greedy: bool,
}

fn main() -> Result<(), Box<dyn Error>> {
    let mut args = env::args_os().skip(1);
    let mode = args.next().ok_or("missing worker mode")?;
    if mode == "image" {
        return image::run();
    }
    if mode != "chat" {
        return Err("unknown worker mode".into());
    }
    let config = args.next().ok_or("missing model config")?;
    let input: Input = serde_json::from_slice(&fs::read(args.next().ok_or("missing input")?)?)?;
    let output = args.next().ok_or("missing output")?;
    let image = input.image.map(fs::read).transpose()?;
    let mut messages = vec![Message {
        role: Role::System,
        parts: vec![Part::Text(&input.system)],
    }];
    for turn in &input.turns {
        let role = match turn.role.as_str() {
            "User" => Role::User,
            "Assistant" => Role::Assistant,
            _ => return Err("unknown message role".into()),
        };
        messages.push(Message {
            role,
            parts: vec![Part::Text(&turn.text)],
        });
    }
    if let Some(bytes) = image.as_deref() {
        messages
            .last_mut()
            .ok_or("missing user message")?
            .parts
            .push(Part::Image(bytes));
    }
    let started = std::time::Instant::now();
    let mut session = Session::load(
        config,
        LoadOptions {
            thinking: Thinking::Disabled,
            sampling: if input.greedy {
                Sampling::Greedy
            } else {
                Sampling::Package
            },
        },
    )?;
    let load_us = started.elapsed().as_micros() as u64;
    let started = std::time::Instant::now();
    let reply = session.generate(&messages, Some(input.limit), |_| ControlFlow::Continue(()))?;
    let inference_us = started.elapsed().as_micros() as u64;
    drop(session);
    let finish = match reply.reason {
        FinishReason::Stop => "Stop",
        FinishReason::TokenLimit => "Limit",
        FinishReason::Cancelled => "Cancelled",
    };
    fs::write(
        output,
        serde_json::to_vec(&serde_json::json!({
            "finish": finish, "text": reply.text, "vision_us": reply.metrics.vision.as_micros() as u64,
            "input_tokens": reply.metrics.prompt_tokens, "tokens": reply.output_tokens, "load_us": load_us, "inference_us": inference_us,
        }))?,
    )?;
    Ok(())
}
