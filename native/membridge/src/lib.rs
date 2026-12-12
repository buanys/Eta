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

// ───────────────────────── 工具执行 ─────────────────────────

/// Kotlin 侧实现的宿主回调类。路径改了这里也要改。
const HOST_CLASS: &str = "io/github/mangi/eta/agent/memory/MemlocalHost";

/// 把 embedding 请求转回 Kotlin。memlocal 每写一条记忆、每次检索都会调它。
struct JniEmbedding {
    vm: jni::JavaVM,
}

impl JniEmbedding {
    /// 取 Kotlin 回的浮点数组。null 或异常都当失败。
    fn read_floats(
        env: &mut JNIEnv,
        value: jni::objects::JValueOwned,
    ) -> memlocal_core::error::Result<Vec<f32>> {
        fn err(msg: impl std::fmt::Display) -> memlocal_core::error::MemlocalError {
            memlocal_core::error::MemlocalError::Internal(format!("jni embed: {msg}"))
        }

        let obj = value.l().map_err(err)?;
        if obj.is_null() {
            return Err(err("Kotlin embed 返回 null"));
        }
        let array = jni::objects::JPrimitiveArray::<jni::sys::jfloat>::from(obj);
        let len = env.get_array_length(&array).map_err(err)? as usize;
        if len == 0 {
            return Err(err("Kotlin embed 返回空数组"));
        }
        let mut buffer = vec![0f32; len];
        env.get_float_array_region(&array, 0, &mut buffer).map_err(err)?;
        Ok(buffer)
    }
}

impl memlocal_core::tools::EmbeddingProvider for JniEmbedding {
    fn embed_one(&self, text: &str) -> memlocal_core::error::Result<Vec<f32>> {
        use memlocal_core::error::MemlocalError;

        fn err(msg: impl std::fmt::Display) -> MemlocalError {
            MemlocalError::Internal(format!("jni embed: {msg}"))
        }

        let mut env = self.vm.attach_current_thread().map_err(err)?;
        let jtext = env.new_string(text).map_err(err)?;
        let value = env
            .call_static_method(
                HOST_CLASS,
                "embed",
                "(Ljava/lang/String;)[F",
                &[jni::objects::JValue::Object(&jtext)],
            )
            .map_err(err)?;
        // Kotlin 侧抛异常时必须先清掉，否则后续 JNI 调用全会被它带崩
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
            return Err(err("Kotlin embed 抛了异常"));
        }
        Self::read_floats(&mut env, value)
    }
}

/// 执行一个工具调用。入参是 `ToolCall` 的 JSON，返回 `ToolResult` 的 JSON。
///
/// 目前只接 embedding provider，不带 LLM——够 `add_memory` / `search_memory` /
/// `get_memories` / `delete_memory` 这批用。`add_memories` 需要 LLM，留给下一轮。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_executeTool(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    call_json: JString,
) -> jstring {
    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return std::ptr::null_mut();
    }
    let json = match jstring_to_rust(&mut env, &call_json) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return std::ptr::null_mut();
        }
    };
    let vm = match env.get_java_vm() {
        Ok(v) => v,
        Err(e) => {
            set_error(format!("取 JavaVM 失败: {e}"));
            return std::ptr::null_mut();
        }
    };

    let outcome = guarded(move || {
        let call: memlocal_core::tools::ToolCall =
            serde_json::from_str(&json).map_err(|e| format!("解析 ToolCall 失败: {e}"))?;
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        let provider = JniEmbedding { vm };
        let result = engine.execute_tool(&call, &provider);
        serde_json::to_string(&result).map_err(|e| format!("序列化 ToolResult 失败: {e}"))
    });

    match outcome {
        Some(text) => match env.new_string(text) {
            Ok(s) => s.into_raw(),
            Err(e) => {
                set_error(format!("回传结果失败: {e}"));
                std::ptr::null_mut()
            }
        },
        None => std::ptr::null_mut(),
    }
}

/// 把 LLM 补全请求转回 Kotlin。只有 `add_memories` 这类要抽取的工具会用到。
///
/// 和 `JniEmbedding` 共用一个结构：`JavaVM` 不能 clone，与其想办法复制，
/// 不如让同一个实例实现两个 trait。
impl memlocal_core::tools::LlmProvider for JniEmbedding {
    fn complete(&self, system: &str, user: &str) -> memlocal_core::error::Result<String> {
        use memlocal_core::error::MemlocalError;

        fn err(msg: impl std::fmt::Display) -> MemlocalError {
            MemlocalError::Internal(format!("jni llm: {msg}"))
        }

        let mut env = self.vm.attach_current_thread().map_err(err)?;
        let jsystem = env.new_string(system).map_err(err)?;
        let juser = env.new_string(user).map_err(err)?;
        let value = env
            .call_static_method(
                HOST_CLASS,
                "complete",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
                &[
                    jni::objects::JValue::Object(&jsystem),
                    jni::objects::JValue::Object(&juser),
                ],
            )
            .map_err(err)?;
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
            return Err(err("Kotlin complete 抛了异常"));
        }
        let obj = value.l().map_err(err)?;
        if obj.is_null() {
            return Err(err("Kotlin complete 返回 null"));
        }
        let jtext = jni::objects::JString::from(obj);
        env.get_string(&jtext)
            .map(|s| s.into())
            .map_err(err)
    }
}

/// 带 LLM 的工具执行。`add_memories` 必须走这条，否则抽取那一步直接失败。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_executeToolWithLlm(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    call_json: JString,
    tz_offset_minutes: jint,
    tz_name: JString,
) -> jstring {
    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return std::ptr::null_mut();
    }
    let json = match jstring_to_rust(&mut env, &call_json) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return std::ptr::null_mut();
        }
    };
    // 本地时区：不给的话引擎会拿印度时区（+5:30）解析「明天下午」这类相对时间
    let timezone = match jstring_to_rust(&mut env, &tz_name) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return std::ptr::null_mut();
        }
    };
    let vm = match env.get_java_vm() {
        Ok(v) => v,
        Err(e) => {
            set_error(format!("取 JavaVM 失败: {e}"));
            return std::ptr::null_mut();
        }
    };

    let outcome = guarded(move || {
        let call: memlocal_core::tools::ToolCall =
            serde_json::from_str(&json).map_err(|e| format!("解析 ToolCall 失败: {e}"))?;
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        let provider = JniEmbedding { vm };
        let result = engine.execute_tool_with_llm(
            &call,
            &provider,
            &provider,
            tz_offset_minutes,
            &timezone,
        );
        serde_json::to_string(&result).map_err(|e| format!("序列化 ToolResult 失败: {e}"))
    });

    match outcome {
        Some(text) => match env.new_string(text) {
            Ok(s) => s.into_raw(),
            Err(e) => {
                set_error(format!("回传结果失败: {e}"));
                std::ptr::null_mut()
            }
        },
        None => std::ptr::null_mut(),
    }
}

/// 一轮完整召回：查询分解 + 多臂检索 + 分层组装，直接返回可进提示词的上下文块。
///
/// 比 `executeTool("get_context")` 更全：那一版只给「相关记忆 + 画像」，
/// 这一版走的是 `prepare_context`，包含触发提醒、关键词命中、原始对话片段、
/// 会话摘要和补充记忆这些层。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_prepareContext(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    query: JString,
    user_id: JString,
    max_results: jint,
) -> jstring {
    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return std::ptr::null_mut();
    }
    let question = match jstring_to_rust(&mut env, &query) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return std::ptr::null_mut();
        }
    };
    let uid = jstring_to_rust(&mut env, &user_id).unwrap_or_default();
    let vm = match env.get_java_vm() {
        Ok(v) => v,
        Err(e) => {
            set_error(format!("取 JavaVM 失败: {e}"));
            return std::ptr::null_mut();
        }
    };

    let outcome = guarded(move || {
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        let provider = JniEmbedding { vm };
        let scope = if uid.is_empty() { None } else { Some(uid.as_str()) };
        let limit = if max_results <= 0 { None } else { Some(max_results as usize) };
        engine
            .prepare_context(&question, &provider, scope, limit)
            .map_err(|e| format!("prepare_context 失败: {e}"))
    });

    match outcome {
        Some(text) => match env.new_string(text) {
            Ok(s) => s.into_raw(),
            Err(e) => {
                set_error(format!("回传结果失败: {e}"));
                std::ptr::null_mut()
            }
        },
        None => std::ptr::null_mut(),
    }
}

/// 写用户画像。`profile_json` 形如
/// `{"static_facts":{"称呼":"老大"},"dynamic_context":{"最近":"在改记忆系统"}}`
///
/// 返回 true 表示写成功。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_setProfile(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    user_id: JString,
    profile_json: JString,
) -> jni::sys::jboolean {
    use jni::sys::{JNI_FALSE, JNI_TRUE};

    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return JNI_FALSE;
    }
    let uid = match jstring_to_rust(&mut env, &user_id) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return JNI_FALSE;
        }
    };
    let raw = match jstring_to_rust(&mut env, &profile_json) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return JNI_FALSE;
        }
    };

    let done = guarded(move || {
        let parsed: serde_json::Value =
            serde_json::from_str(&raw).map_err(|e| format!("profile json 解析失败: {e}"))?;
        let mut read_map = |key: &str| -> std::collections::BTreeMap<String, String> {
            parsed
                .get(key)
                .and_then(|v| v.as_object())
                .map(|obj| {
                    obj.iter()
                        .filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_string())))
                        .collect()
                })
                .unwrap_or_default()
        };
        let static_facts = read_map("static_facts");
        let dynamic_context = read_map("dynamic_context");
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        engine
            .set_profile(&uid, static_facts, dynamic_context)
            .map_err(|e| format!("set_profile 失败: {e}"))?;
        Ok::<(), String>(())
    });

    match done {
        Some(()) => JNI_TRUE,
        None => JNI_FALSE,
    }
}

/// 找出可以合并的记忆簇。返回 JSON 数组：
/// `[{"ids":["a","b","c"],"contents":["...","...","..."]}, ...]`
///
/// 合并动作（生成摘要、写新条目、删旧条目）留给 Kotlin——那要用 LLM。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_consolidationClusters(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    user_id: JString,
    limit: jint,
) -> jstring {
    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return std::ptr::null_mut();
    }
    let uid = jstring_to_rust(&mut env, &user_id).unwrap_or_default();
    let vm = match env.get_java_vm() {
        Ok(v) => v,
        Err(e) => {
            set_error(format!("取 JavaVM 失败: {e}"));
            return std::ptr::null_mut();
        }
    };

    let outcome = guarded(move || {
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        let provider = JniEmbedding { vm };
        let scope = if uid.is_empty() { None } else { Some(uid.as_str()) };
        let cap = if limit <= 0 { 200 } else { limit as usize };
        let clusters = engine
            .consolidation_clusters(scope, &provider, cap)
            .map_err(|e| format!("consolidation_clusters 失败: {e}"))?;
        let payload: Vec<serde_json::Value> = clusters
            .iter()
            .map(|cluster| {
                serde_json::json!({
                    "ids": cluster.iter().map(|m| m.id.clone()).collect::<Vec<_>>(),
                    "contents": cluster.iter().map(|m| m.content.clone()).collect::<Vec<_>>(),
                })
            })
            .collect();
        serde_json::to_string(&payload).map_err(|e| format!("序列化失败: {e}"))
    });

    match outcome {
        Some(text) => match env.new_string(text) {
            Ok(s) => s.into_raw(),
            Err(e) => {
                set_error(format!("回传结果失败: {e}"));
                std::ptr::null_mut()
            }
        },
        None => std::ptr::null_mut(),
    }
}

/// 诊断：输入一段文本 → 算向量 → 直接看检索命中了什么、分数多少。
/// 宿主用它判断「去重 / 召回没生效」是索引没建，还是模型给的分数本来就低。
#[no_mangle]
pub extern "system" fn Java_io_github_mangi_eta_agent_memory_MemlocalNative_debugSemantic(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    query: JString,
) -> jstring {
    clear_error();
    if handle == 0 {
        set_error("engine not open");
        return std::ptr::null_mut();
    }
    let q = match jstring_to_rust(&mut env, &query) {
        Ok(v) => v,
        Err(e) => {
            set_error(e);
            return std::ptr::null_mut();
        }
    };
    let vm = match env.get_java_vm() {
        Ok(v) => v,
        Err(e) => {
            set_error(format!("取 JavaVM 失败: {e}"));
            return std::ptr::null_mut();
        }
    };
    let outcome = guarded(move || {
        use memlocal_core::tools::EmbeddingProvider;
        let engine = unsafe { &*(handle as *const MemlocalEngine) };
        let provider = JniEmbedding { vm };
        let embedding = provider
            .embed_one(&q)
            .map_err(|e| format!("embed 失败: {e}"))?;
        let value = engine
            .debug_semantic(&embedding, 5)
            .map_err(|e| format!("检索失败: {e}"))?;
        serde_json::to_string(&value).map_err(|e| format!("序列化失败: {e}"))
    });
    match outcome {
        Some(s) => match env.new_string(s) {
            Ok(js) => js.into_raw(),
            Err(e) => {
                set_error(format!("返回字符串失败: {e}"));
                std::ptr::null_mut()
            }
        },
        None => std::ptr::null_mut(),
    }
}
