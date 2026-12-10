mod conversion;
mod image;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint};
use llm::{Event, FinishReason, LoadOptions, Message, Part, Role, Sampling, Session, Thinking};
use serde::Deserialize;
use std::{fs, num::NonZeroU32, ops::ControlFlow};

#[derive(Deserialize)]
struct Turn {
    role: String,
    text: String,
    #[serde(default)]
    images: Vec<String>,
}

fn fail(env: &mut JNIEnv, error: impl ToString) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new("java/lang/IllegalStateException", error.to_string());
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeChat_generate(
    mut env: JNIEnv,
    _: JClass,
    config: JString,
    payload: JString,
    image: JByteArray,
    limit: jint,
    greedy: jboolean,
    package_thinking: jboolean,
    observer: JObject,
) -> jint {
    let result = (|| -> Result<_, Box<dyn std::error::Error>> {
        let path: String = env.get_string(&config)?.into();
        let limit = NonZeroU32::new(limit.try_into()?);
        let json: String = env.get_string(&payload)?.into();
        let turns: Vec<Turn> = serde_json::from_str(&json)?;
        let mut images = turns
            .iter()
            .map(|turn| turn.images.iter().map(fs::read).collect())
            .collect::<Result<Vec<Vec<Vec<u8>>>, _>>()?;
        if !image.is_null() {
            images
                .last_mut()
                .ok_or("Missing user turn")?
                .push(env.convert_byte_array(image)?);
        }
        let messages = turns
            .iter()
            .zip(&images)
            .map(|(turn, images)| {
                let role = match turn.role.as_str() {
                    "system" => Role::System,
                    "user" => Role::User,
                    "assistant" => Role::Assistant,
                    _ => return Err("Unexpected conversation role"),
                };
                let mut parts = vec![Part::Text(turn.text.as_str())];
                parts.extend(images.iter().map(|bytes| Part::Image(bytes)));
                Ok(Message { role, parts })
            })
            .collect::<Result<Vec<_>, _>>()?;
        // The stack owns the thread-affine session through callbacks and all error paths.
        let mut session = Session::load(
            path,
            LoadOptions {
                thinking: if package_thinking != 0 {
                    Thinking::Package
                } else {
                    Thinking::Disabled
                },
                sampling: if greedy != 0 {
                    Sampling::Greedy
                } else {
                    Sampling::Package
                },
            },
        )?;
        let mut callback_error = None;
        let response = session.generate(&messages, limit, |event| {
            let mut notify = || -> jni::errors::Result<bool> {
                if let Event::Text(text) = event {
                    env.with_local_frame(2, |env| -> jni::errors::Result<()> {
                        let fragment = env.new_string(text)?;
                        env.call_method(
                            &observer,
                            "onText",
                            "(Ljava/lang/String;)V",
                            &[JValue::Object(&fragment)],
                        )?;
                        Ok(())
                    })?;
                }
                env.call_method(&observer, "isStopped", "()Z", &[])?.z()
            };
            match (notify)() {
                Ok(false) => ControlFlow::Continue(()),
                Ok(true) => ControlFlow::Break(()),
                Err(e) => {
                    callback_error = Some(e);
                    ControlFlow::Break(())
                }
            }
        })?;
        if let Some(error) = callback_error {
            return Err(error.into());
        }
        Ok(match response.reason {
            FinishReason::Stop => 0,
            FinishReason::TokenLimit => 1,
            FinishReason::Cancelled => 2,
        })
    })();
    result.unwrap_or_else(|error| {
        fail(&mut env, error);
        -1
    })
}
