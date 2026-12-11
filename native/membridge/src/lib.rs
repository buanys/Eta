//! JNI bridge: memlocal_core → Eta (Kotlin).
//!
//! 设计约束：
//! - 边界只走 JSON 字符串 + FloatArray，不为每个结构体写编解码。
//! - 每个导出函数都用 catch_unwind 包住，panic 不能跨 FFI 边界。
//! - 句柄是 Box::into_raw 出来的裸指针，close() 负责把它收回。
//! - 错误统一存在 LAST_ERROR 里，Kotlin 侧调 lastError() 取。

use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;
use memlocal_core::api::MemlocalEngine;
use memlocal_core::models::config::CoreConfig;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Mutex, OnceLock};

static LAST_ERROR: OnceLock<Mutex<String>> = OnceLock::new();

fn error_slot() -> &'static Mutex<String> {
    LAST_ERROR.get_or_init(|| Mutex::new(String::new()))
}

fn set_error(message: impl Into<String>) {
    if let Ok(mut slot) = error_slot().lock() {
        *slot = message.into();
    }
}

fn clear_error() {
    set_error(String::new());
}

/// 把 catch_unwind 的结果统一成“成功返回 Option<T>，失败已记录错误”。
fn guarded<T>(f: impl FnOnce() -> Result<T, String>) -> Option<T> {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(value)) => Some(value),
        Ok(Err(message)) => {
            set_error(message);
            None
        }
        Err(panic) => {
            let detail = panic
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| panic.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "unknown panic".to_string());
            set_error(format!("panic: {detail}"));
            None
        }
    }
}

fn jstring_to_rust(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value)
        .map(|s| s.into())
        .map_err(|e| format!("invalid string: {e}"))
}

/// 桥接层版本号，用来确认 so 确实被加载了。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_bridgeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let text = format!("eta-membridge/{}", env!("CARGO_PKG_VERSION"));
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 打开引擎。返回非 0 句柄；失败返回 0，错误在 lastError()。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_open(
    mut env: JNIEnv,
    _class: JClass,
    db_path: JString,
    embedding_dim: jint,
) -> jlong {
    clear_error();
    let path = match jstring_to_rust(&mut env, &db_path) {
        Ok(p) => p,
        Err(e) => {
            set_error(e);
            return 0;
        }
    };
    if embedding_dim <= 0 {
        set_error(format!("embedding_dim must be positive, got {embedding_dim}"));
        return 0;
    }

    let opened = guarded(|| {
        let mut config = CoreConfig::default();
        config.storage.db_path = Some(path.clone());
        config.storage.embedding_dimensions = embedding_dim as u32;
        MemlocalEngine::open(config).map_err(|e| format!("open({path}) failed: {e}"))
    });

    match opened {
        Some(engine) => Box::into_raw(Box::new(engine)) as jlong,
        None => 0,
    }
}

/// 关闭引擎并释放句柄。重复调用是安全的（0 直接忽略）。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_close(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    let _ = catch_unwind(AssertUnwindSafe(|| {
        // 收回所有权，drop 时关闭 CozoDB。
        unsafe { drop(Box::from_raw(handle as *mut MemlocalEngine)) };
    }));
}

/// 当前记忆条数。失败返回 -1。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_memoryCount(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    if handle == 0 {
        set_error("engine not open");
        return -1;
    }
    let engine = unsafe { &*(handle as *const MemlocalEngine) };
    match guarded(|| engine.memory_count(None).map_err(|e| e.to_string())) {
        Some(count) => count as jint,
        None => -1,
    }
}

/// 取上一次错误，取完不清空（Kotlin 侧按需清）。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_lastError(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let message = error_slot()
        .lock()
        .map(|slot| slot.clone())
        .unwrap_or_else(|_| "error slot poisoned".to_string());
    match env.new_string(message) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
