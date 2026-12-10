use super::fail;
use converter::{ConversionOptions, ConversionRequest, StaticLora, execute, plan};
use jni::{
    JNIEnv,
    objects::{JClass, JObject, JString, JValue},
    sys::jint,
};
use std::{ops::ControlFlow, path::PathBuf};

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_pocketmusepp_download_NativeConverter_convert(
    mut env: JNIEnv,
    _: JClass,
    source: JString,
    template: JString,
    output: JString,
    lcm: JString,
    iterations: jint,
    observer: JObject,
) {
    let result = (|| -> Result<(), Box<dyn std::error::Error>> {
        let mut path = |s: &JString| -> jni::errors::Result<PathBuf> {
            Ok(PathBuf::from(String::from(env.get_string(s)?)))
        };
        let request = ConversionRequest {
            checkpoint: path(&source)?,
            template_dir: path(&template)?,
            output_dir: path(&output)?,
            loras: if lcm.is_null() {
                Vec::new()
            } else {
                vec![StaticLora {
                    path: path(&lcm)?,
                    strength: 1.0,
                }]
            },
            options: ConversionOptions {
                hqq_iterations: iterations.try_into()?,
                ..Default::default()
            },
        };
        // Both callbacks are synchronous on this JNI thread, including while joining HQQ workers.
        let mut callback_error = None;
        let mut notify = |written: u64, total: u64| {
            let args = [JValue::Long(written as i64), JValue::Long(total as i64)];
            match env
                .call_method(&observer, "onProgress", "(JJ)Z", &args)
                .and_then(|v| v.z())
            {
                Ok(true) => ControlFlow::Continue(()),
                Ok(false) => ControlFlow::Break(()),
                Err(error) => {
                    callback_error = Some(error);
                    ControlFlow::Break(())
                }
            }
        };
        let result = (|| -> Result<(), Box<dyn std::error::Error>> {
            let plan = plan(&request, |_| notify(0, 0))?;
            execute(&plan, 16 * 1024 * 1024, |p| notify(p.written, p.total))?;
            Ok(())
        })();
        if let Some(error) = callback_error {
            return Err(error.into());
        }
        result
    })();
    if let Err(error) = result {
        fail(&mut env, error);
    }
}
