//! Ponte JNI para com.limpasom.app.audio.NativeDenoiser

use jni::objects::{JClass, JFloatArray};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::{Core, Engine, Params};

struct Handle {
    core: Core,
    inbuf: Vec<f32>,
    outbuf: Vec<f32>,
}

fn handle<'a>(h: jlong) -> Option<&'a mut Handle> {
    if h == 0 {
        None
    } else {
        Some(unsafe { &mut *(h as *mut Handle) })
    }
}

#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| match Core::new() {
        Ok(core) => Box::into_raw(Box::new(Handle { core, inbuf: Vec::new(), outbuf: Vec::new() })) as jlong,
        Err(_) => 0,
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeDestroy(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) {
    if h != 0 {
        unsafe { drop(Box::from_raw(h as *mut Handle)) };
    }
}

#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeLatency(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jint {
    handle(h).map(|x| x.core.latency() as jint).unwrap_or(0)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeSetParams(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    engine: jint,
    atten_lim_db: jfloat,
    pf_beta: jfloat,
    min_db: jfloat,
    max_erb_db: jfloat,
    max_df_db: jfloat,
    mix: jfloat,
) {
    if let Some(x) = handle(h) {
        let _ = catch_unwind(AssertUnwindSafe(|| {
            x.core.set_params(Params {
                engine: Engine::from_int(engine),
                atten_lim_db,
                pf_beta,
                min_db_thresh: min_db,
                max_db_erb_thresh: max_erb_db,
                max_db_df_thresh: max_df_db,
                mix,
            })
        }));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeReset(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) {
    if let Some(x) = handle(h) {
        x.core.reset();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeLastSnr(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jfloat {
    handle(h).map(|x| x.core.last_lsnr).unwrap_or(0.0)
}

/// Processa `count` amostras mono de `input` e escreve em `output`
/// (que deve ter capacidade >= count + 960). Retorna nº de amostras escritas.
/// Se `endOfStream`, também esvazia o pipeline.
#[no_mangle]
pub extern "system" fn Java_com_limpasom_app_audio_NativeDenoiser_nativeProcess<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    h: jlong,
    input: JFloatArray<'l>,
    count: jint,
    output: JFloatArray<'l>,
    end_of_stream: jni::sys::jboolean,
) -> jint {
    let Some(x) = handle(h) else { return 0 };
    let n = count.max(0) as usize;
    x.inbuf.resize(n, 0.0);
    if n > 0 && env.get_float_array_region(&input, 0, &mut x.inbuf[..n]).is_err() {
        return 0;
    }
    x.outbuf.clear();
    let res = catch_unwind(AssertUnwindSafe(|| {
        x.core.process(&x.inbuf[..n], &mut x.outbuf);
        if end_of_stream != 0 {
            x.core.flush(&mut x.outbuf);
        }
    }));
    if res.is_err() {
        return 0;
    }
    let cap = env.get_array_length(&output).unwrap_or(0).max(0) as usize;
    let m = x.outbuf.len().min(cap);
    if m > 0 && env.set_float_array_region(&output, 0, &x.outbuf[..m]).is_err() {
        return 0;
    }
    m as jint
}
