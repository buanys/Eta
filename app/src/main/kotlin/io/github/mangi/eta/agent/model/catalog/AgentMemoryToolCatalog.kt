package io.github.mangi.eta.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * 记忆工具：条目化的增删改查。
 *
 * 旧的两个（`memory_get` 分页读文件、`memory_write` 改章节）已下线。
 * 两套语义并存会让模型混淆「写文件」和「加条目」，产生的数据一半是脏的，
 * 而且不报错——不报错的脏数据比崩溃更难查。
 */
internal object AgentMemoryToolCatalog {

    val names: Set<String> = setOf(
        "memory_search",
        "memory_add",
        "memory_update",
        "memory_forget",
        "memory_confirm",
    )

    /** memlocal 的十二类里，模型能主动写的是这八种长期类型。 */
    private val KIND_ENUM = JSONArray().apply {
        listOf(
            "factual", "episodic", "semantic", "procedural",
            "social", "spatial", "prospective", "affective",
        ).forEach { put(it) }
    }

    private val SUBJECT_DESCRIPTION =
        "受控词表：user / device / app:<名> / place:<地点> / topic:<主题> / person:<联系人>。" +
            "跨主体的事实挂主主体，其余写进 content。"

    fun appendTo(tools: JSONArray, writable: Boolean = true) {
        tools.put(searchTool())
        if (!writable) return
        tools.put(addTool())
        tools.put(updateTool())
        tools.put(forgetTool())
        tools.put(confirmTool())
        tools.put(remindTool())
    }

    /**
     * 前瞻记忆。memlocal 的 add_reminder 一直有，只是没挂给模型，
     * 所以「下周三提醒我」这类话从来没变成过提醒。
     */
    private fun remindTool() = AgentToolSchema.function(
        name = "memory_remind",
        description = "给未来的自己留一条提醒（prospective memory）。用户说「下周三提醒我」「下次聊到 X 时提醒我」时用。\n" +
            "**系统没有定时器**：提醒不会到点主动弹出，只会在你下次对话时按条件检查一次。\n" +
            "**time_based 必须写 RFC3339 绝对时间**，例如 2026-12-13T09:00:00+08:00。" +
            "写「明天」「下周三」这类相对说法会被拒绝——算之前先调 get_current_context 拿到今天的日期，" +
            "自己推算出具体时间点再填。\n" +
            "trigger_type 四选一：time_based（到点后用户下次说话时提醒）、" +
            "topic_mention（用户提到某个词时）、user_presence（用户再次出现时）、" +
            "semantic_match（语义相关时，当前退化为关键词匹配）。\n" +
            "trigger_condition：time_based 填 RFC3339 时间串，其余填关键词或一句话条件。",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("content", JSONObject().put("type", "string").put("description", "要提醒什么"))
                    .put(
                        "trigger_type",
                        JSONObject()
                            .put("type", "string")
                            .put(
                                "enum",
                                JSONArray(
                                    listOf("time_based", "topic_mention", "user_presence", "semantic_match"),
                                ),
                            )
                            .put("description", "触发方式"),
                    )
                    .put(
                        "trigger_condition",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "触发条件：时间点、关键词或一句话语义描述"),
                    ),
            )
            .put("required", JSONArray().put("content").put("trigger_type").put("trigger_condition")),
    )

    private fun searchTool() = AgentToolSchema.function(
        name = "memory_search",
        description = "Search long-term memory by keyword. Returns entries with kind, confidence, source and validity. " +
            "IMPORTANT: a <recalled_memory> block is already injected before every turn with the entries deemed most " +
            "relevant — read that first and use it directly if it answers the question. " +
            "Only call this tool when the injected block clearly misses what you need, or when you need a stable " +
            "entry id for update, forget or supersedes. " +
            "Do not repeat the same query twice; one search per distinct keyword is enough. " +
            "query is required and takes a concrete word from the user's own phrasing — an empty query is rejected and costs a round.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "query",
                        JSONObject().put("type", "string").put("minLength", 1).put("maxLength", 200)
                            .put("description", "关键词，必填。「生日」比「关于他的信息」更容易命中，不要传空字符串。"),
                    )
                    .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 50))
                    .put(
                        "kind",
                        JSONObject().put("type", "string").put("enum", KIND_ENUM)
                            .put("description", "只看某一类记忆，例如查清有哪些禁忌。"),
                    )
                    .put("subject", JSONObject().put("type", "string").put("maxLength", 80).put("description", SUBJECT_DESCRIPTION)),
            )
            .put("required", JSONArray().put("query")),
    )

    private fun addTool() = AgentToolSchema.function(
        name = "memory_add",
        description = "Store one durable fact about the user or their environment. " +
            "Use fact only when the user stated it or a tool returned it; anything you inferred must use inference and stays provisional. " +
            "Never store secrets, credentials, verification codes, or one-off requests. " +
            "If the new fact makes an existing entry no longer true, pass its id in supersedes; otherwise entries simply coexist.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("kind", JSONObject().put("type", "string").put("enum", KIND_ENUM).put("description", kindDoc()))
                    .put("subject", JSONObject().put("type", "string").put("maxLength", 80).put("description", SUBJECT_DESCRIPTION))
                    .put("content", JSONObject().put("type", "string").put("maxLength", 200).put("description", "一句话，陈述事实本身。"))
                    .put(
                        "confidence",
                        JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)
                            .put("description", "可信度。inference 不得超过 0.5；fact/preference/constraint 不得超过 0.9，除非用户明说。"),
                    )
                    .put(
                        "supersedes",
                        JSONObject().put("type", "array")
                            .put("items", JSONObject().put("type", "string"))
                            .put("maxItems", 5)
                            .put(
                                "description",
                                "要顶掉的旧条目 id。只有新内容让旧条目不再成立时才传——" +
                                    "「住成都」和「用小米手机」可以并存。不传就是并存。",
                            ),
                    )
                    .put(
                        "importance",
                        JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)
                            .put("description", "这条要不要紧，与可信度分开。不传按类型取默认：授权/禁忌 1.0、约束 0.8、事实/偏好 0.7、推断 0.4。"),
                    )
                    .put(
                        "expires_at",
                        JSONObject().put("type", "integer")
                            .put("description", "毫秒时间戳。有时间性的事实（会议、临时安排）到期后不再注入。推断不传时自动 30 天后过期。"),
                    )
                    .put(
                        "pinned",
                        JSONObject().put("type", "boolean")
                            .put("description", "仅当用户明确要求长期保留时传 true。锁定后不会被衰减、归档，也不能再被你改——只有用户能在记忆页改。"),
                    )
                    .put(
                        "from_tool",
                        JSONObject().put("type", "boolean")
                            .put("description", "这条事实是工具返回的（不是用户说的）时传 true，来源会记为 tool 而不是 user。"),
                    ),
            )
            .put("required", JSONArray().put("kind").put("subject").put("content")),
    )

    private fun updateTool() = AgentToolSchema.function(
        name = "memory_update",
        description = "Correct an existing entry. Requires the revision you last saw; " +
            "on conflict the tool returns the current entry and who changed it — you must not retry over a change the user made. " +
            "An entry the user pinned cannot be changed from here at all: the call returns MEMORY_LOCKED and only the user can " +
            "edit it in the memory screen, so never tell the user you can change a pinned entry for them.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("id", JSONObject().put("type", "string"))
                    .put("expected_revision", JSONObject().put("type", "integer").put("minimum", 0))
                    .put("content", JSONObject().put("type", "string").put("maxLength", 200))
                    .put("confidence", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1))
                    .put("importance", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)),
            )
            .put("required", JSONArray().put("id").put("expected_revision")),
    )

    private fun forgetTool() = AgentToolSchema.function(
        name = "memory_forget",
        description = "Delete a memory the user asked to remove. The content is cleared; " +
            "the audit trail keeps only the event metadata, never the text. " +
            "A pinned entry is refused with MEMORY_LOCKED — tell the user to delete it in the memory screen instead.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("id", JSONObject().put("type", "string"))
                    .put("reason", JSONObject().put("type", "string").put("maxLength", 120)),
            )
            .put("required", JSONArray().put("id").put("reason")),
    )

    private fun confirmTool() = AgentToolSchema.function(
        name = "memory_confirm",
        description = "Promote an inference to fact after the user confirmed it. " +
            "Returns the entry unchanged if it is not an inference. Never call this on your own judgement.",
        parameters = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("id", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("id")),
    )

    private fun kindDoc(): String =
        "fact=用户说过或工具返回的客观事实；preference=偏好；constraint=约束；" +
            "authorization=授权范围；taboo=永远不要做或提；inference=你的推断或假设"
}
