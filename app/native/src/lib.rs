mod conversion;

use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jlong};
use llm::{Event, FinishReason, LoadOptions, Message, Part, Role, Session, Thinking};
use serde::Deserialize;
use std::{fs, ops::ControlFlow};

#[derive(Deserialize)]
struct Turn {
    role: String,
    text: String,
    images: Vec<String>,
}

fn fail(env: &mut JNIEnv, error: impl ToString) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new("java/lang/IllegalStateException", error.to_string());
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeChat_open(
    mut env: JNIEnv,
    _: JClass,
    config: JString,
) -> jlong {
    let result = (|| -> Result<_, Box<dyn std::error::Error>> {
        let path: String = env.get_string(&config)?.into();
        let session = Session::load(
            path,
            LoadOptions {
                thinking: Thinking::Disabled,
                ..Default::default()
            },
        )?;
        Ok(Box::into_raw(Box::new(session)) as jlong)
    })();
    result.unwrap_or_else(|error| {
        fail(&mut env, error);
        0
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeChat_generate(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    payload: JString,
    observer: JObject,
) -> jboolean {
    let result = (|| -> Result<bool, Box<dyn std::error::Error>> {
        let json: String = env.get_string(&payload)?.into();
        let turns: Vec<Turn> = serde_json::from_str(&json)?;
        let images = turns
            .iter()
            .map(|turn| turn.images.iter().map(fs::read).collect())
            .collect::<Result<Vec<Vec<Vec<u8>>>, _>>()?;
        let messages = turns
            .iter()
            .zip(&images)
            .map(|(turn, images)| {
                let role = match turn.role.as_str() {
                    "user" => Role::User,
                    "assistant" => Role::Assistant,
                    _ => return Err("Unexpected conversation role"),
                };
                let mut parts = vec![Part::Text(turn.text.as_str())];
                parts.extend(images.iter().map(|bytes| Part::Image(bytes)));
                Ok(Message { role, parts })
            })
            .collect::<Result<Vec<_>, _>>()?;
        // The private Kotlin worker opens, uses and closes this handle on one thread.
        let session = unsafe { (handle as *mut Session).as_mut() }.ok_or("Closed session")?;
        let mut callback_error = None;
        let response = session.generate(&messages, None, |event| {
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
        Ok(response.reason == FinishReason::Cancelled)
    })();
    result.unwrap_or_else(|error| {
        fail(&mut env, error);
        false
    }) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_NativeChat_close(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
) {
    if handle != 0 {
        // Called once by the owning worker after its last generate call returns.
        unsafe {
            drop(Box::from_raw(handle as *mut Session));
        }
    }
}
