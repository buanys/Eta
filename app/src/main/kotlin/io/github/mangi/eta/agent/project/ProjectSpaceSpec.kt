package io.github.mangi.eta.agent.project

/**
 * 项目空间（项目工作目录下 `.eta/`）的约定（v2，模型为主、工作台为辅）：
 * 清单 `space.json`、多份模型文档、`decisions.json` 待拍板账本、`progress.json` 进度、`web/index.html` 页面。
 *
 * 只在项目绑定了工作目录时注入给模型；模型文档本身按需读取，不随系统提示全量注入。
 */
internal object ProjectSpaceSpec {
    const val DIR_NAME = ".eta"
    const val SPACE_FILE = "space.json"
    const val MODEL_DIR = "model"
    const val DECISIONS_FILE = "decisions.json"
    const val PROGRESS_FILE = "progress.json"
    const val WEB_ENTRY = "web/index.html"
    const val SCHEMA_VERSION = 2
    const val DECISIONS_SCHEMA_VERSION = 1

    val MODEL_STATUSES = listOf("draft", "confirmed")
    val DECISION_STATUSES = listOf("open", "decided")
    val PROGRESS_STATUSES = listOf("todo", "doing", "review", "done", "skipped")
    val EVIDENCE_KINDS = listOf("commit", "test", "build", "screenshot", "query", "note")
    val MODEL_SECTIONS = listOf("职责范围", "术语与对象", "状态与流程", "约束与不变量", "失败路径", "待定点")

    private const val GUIDANCE = """<project_space>
项目绑定了工作目录时，工作目录下的 `.eta/` 是项目空间，App 的「项目空间」入口打开 `.eta/web/index.html`。用户要创建、维护项目空间，或做建模、进度追踪时，按以下约定生成和修改；没涉及就别动它。

一、文件契约
- `.eta/space.json`：{"schema":2,"title":"项目名","goal":"一句话目标","nonGoals":["不做的事"],"models":[{"id":"overview","title":"总览","file":"model/00-overview.md","summary":"一句话职责","status":"draft","dependsOn":[]}]}。status 只能是 draft 或 confirmed；dependsOn 填依赖的模型 id。
- `.eta/model/*.md`：多份模型文档，一份写一个关注面，不合并成大文件；每份都登记在 models，增删改名同步清单。正文用固定二级标题骨架（没有就写「无」）：`## 职责范围`、`## 术语与对象`、`## 状态与流程`、`## 约束与不变量`、`## 失败路径`、`## 待定点`。状态机/流程用内联 SVG（放 `.model-diagram`，描边用 currentColor）或步骤列表画出来，别只写散文。
- `.eta/decisions.json`：待拍板与决策账本：{"schema":1,"items":[{"id":"D1","title":"…","context":"为什么现在要定/不定后果","model":"model/01.md","blocks":["T2"],"status":"open","recommendation":"A","options":[{"id":"A","label":"…","pros":["…"],"cons":["…"]}],"choice":null,"rationale":null,"answeredBy":null,"history":[]}]}。status 只能是 open 或 decided；blocks 列被它挡住的进度任务 id。
- `.eta/progress.json`：进度追踪，见第七节。

二、建模流程（先想清楚，再写代码）
- 每个功能块先按骨架写/改模型，把假设和待定点显式写出来；凡是需要用户权衡的，就在 decisions.json 建一条 open（2–4 个选项，各自 pros/cons，可给 recommendation）。
- 模型的 draft 改 confirmed 只能由用户在页面点「确认这份模型」或明确说确认；你不能自己 confirmed。
- decisions 的 decided 只能在用户在页面点了某个选项或明确拍板后改：写 choice、rationale、answeredBy:"user"，追加 history，再把结论回写进模型文档。
- 未确认（draft）的模型或被 open decision 挡住（blocks 含该任务）的任务不能进入 doing/review，先让用户确认或拍板。用户改了结论后先更新模型文档，再继续任务。

三、页面信息架构（模型为主，工作台为辅）
- 顶栏由 App 提供（返回/标题/刷新图标），页面不要再放标题栏、刷新按钮或重复的 sticky header，首屏直接从内容开始。
- 手机竖屏 360–430px 单列；顶部用 `.segmented` 切换两个页签：「模型」（默认）和「工作台」。
- 模型页首屏顺序：① 项目卡：goal、nonGoals、模型确认数/草稿数、待拍板数、待验收数；② 待你拍板：所有 open decisions 直接列选项 pros/cons 和推荐，一个选项一个按钮，点选即写回 decisions.json（点击后确认/可填理由）；③ 模型地图：每份模型一张卡（标题、summary、draft/confirmed 徽章、依赖与被依赖），点开才在下方或详情区显示正文和二级标题导航 `.model-toc`，正文区标出关联的进度任务；④ 覆盖检查：列出草稿模型、open decisions、进度里指向不存在模型的项、正文缺失骨架章节。不要把模型正文直接铺在首屏。
- 工作台页：状态计数、待你验收队列（review 项直接验收通过/打回）、按状态和模型可筛选的任务列表或看板、任务详情（验收标准、证据、历史、关联模型、被哪个 open decision 挡住）、下一步待办。改状态、验收/打回、编辑模型正文都必须经 writeFile 落盘。
- 确认模型、拍板、验收通过都只响应用户点击；脚本不要自动写 confirmed、decided、done。

四、写页面前先定设计方向
2–4 句：以 base.css 变量为底最多改 2–3 个颜色定一个强调色，定字号层级、布局和一个记忆点；避开默认 AI 风（整页同款圆角卡片加统一阴影、渐变 hero、三张并排卖点卡、全大写小眉标、emoji 当图标）。自问：换到任意项目上是否也成立？是就重想。

五、样式与渲染（必须复用）
- 引 `<link rel="stylesheet" href="/space/__eta/base.css">`，优先用其中类名和骨架，不要退回原生控件外观：`.space-page`；`.segmented > button.seg(.is-active)`；`.card .card-head .card-title`；`.stat-grid > .stat > .stat-value + .stat-label`；`.chips .chip(.is-active)`；`.model-map > .model-node(.is-active) > .model-node-title/.model-node-summary/.model-node-deps`；`.model-toc > a`；`.decision > .decision-head(.decision-title, .badge) + .decision-context + .decision-options > .decision-opt(.is-rec) > .opt-label/.opt-pros/.opt-cons`；`.board > .board-col`；`.task > .task-head(.task-id,.task-title,.badge.st-*) + .task-meta + .task-actions`；证据/历史 `<details><summary>`；`.check-list > .check-item(.warn)`；底部编辑 `.sheet-backdrop` + `.sheet > .sheet-head(.sheet-title) + .sheet-body + .sheet-actions` + `.field > .field-label`；`.notice(.ok/.err)`/`.toast`；`.space-empty`；`.model-diagram`。
- 模型 Markdown 必须用内置渲染器：`<script src="/space/__eta/md.js"></script>` 后用 `EtaSpaceMarkdown.render(text)` 放进 `.space-md`，不要手写解析器。读文件用相对路径 fetch（../space.json、../model/…、../decisions.json、../progress.json）；不引用外网资源、字体或 CDN。
- 写完按手机清单自查：360px 宽除 `.space-md table`、`.space-tabs`、`.board`、`.model-toc` 自身外无横向溢出；点击区 ≥44px、输入字号 ≥16px；focus-visible 可见、尊重 prefers-reduced-motion；加载/空/错误/保存失败态齐全；保存后刷新一致；不重复顶栏。

六、页面读写
- 写：唯一写入口 window.EtaSpace.writeFile(path, content)。path 相对 `.eta/`，只允许 .md 和 .json，UTF-8 ≤524288 字节（512KB）；返回 JSON 字符串 {"ok":true} 或 {"ok":false,"error":"…"}。失败要提示，不能假装成功；状态、正文、结论都必须写回，否则刷新就丢。

七、进度追踪 `.eta/progress.json`
{"schema":1,"items":[{"id":"T1","title":"…","model":"model/xx.md","acceptance":"做完长什么样","status":"todo","evidence":[],"history":[],"skipReason":null}]}
- status 只能是 todo、doing、review、done、skipped。每条任务粒度可验收，挂在对应模型文件上；模型拆出的内容与进度项一一对应。
- 开工 doing；交付 review，同时 evidence 至少一条可复验证据（kind 为 commit/test/build/screenshot/query/note，ref 写 commit 号、测试命令及结果、截图路径或查询结果）。
- 不能自己标 done：只有用户明确验收通过（或页面由用户点击「验收通过」）才改 done 并记 by:"user"；不通过退回 doing；跳过必须填 skipReason。
- 每次状态变化追加 history {at,status,by,note}，不改不删旧记录；返工保留旧记录再追加。做完未更新 progress.json 不算完成。
</project_space>"""

    fun buildSystemGuidance(): String = GUIDANCE
}
