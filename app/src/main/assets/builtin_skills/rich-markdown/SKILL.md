---
name: rich-markdown
description: 聊天内富渲染块的输出规范与可运行示例；需要在回答里画图、展示多图、列步骤、问参数或给可编辑长文时先读这份。
---

# 富渲染块

聊天窗口支持把特定的代码围栏渲染成原生卡片。**要用之前先读这份**，照抄示例改数据，不要凭记忆拼 JSON。

一共七种。围栏语言就是块名（`chart` 是 `eta-chart` 的别名）。

## 什么时候用，什么时候别用

用：数据有三个以上可比项要展示、要对比结构、要收集参数、要给出可直接改的长文、要画流程图。

别用：只有一两个数字（直接说）、普通列表（用 Markdown 列表）、表格能说清的（用 Markdown 表）、用户没要求也不需要看图的时候。**富块是手段不是装饰，滥用比不用更糟。**

任何块解析失败都会退回显示原始代码块，所以宁可少用一个，也不要编字段。

---

## 1. 折线 / 柱状 / 环形图 —— `eta-chart`

```eta-chart
{"type":"line","title":"近七日访问量","subtitle":"单位：次","labels":["周一","周二","周三","周四","周五","周六","周日"],"series":[{"name":"访问量","values":[120,190,150,240,300,260,410]}]}
```

柱状把 `type` 换成 `bar`，各系列 `values` 长度要和 `labels` 一致：

```eta-chart
{"type":"bar","title":"各仓库提交数","labels":["Eta","eta-flat","Acid-Browser"],"series":[{"name":"提交","values":[596,1203,88]}]}
```

环形用 `slices`，`type` 写 `donut`：

```eta-chart
{"type":"donut","title":"一周时间分配","unit":"小时","slices":[{"label":"编码","value":26},{"label":"阅读","value":9},{"label":"会议","value":4},{"label":"其他","value":7}]}
```

字段：`type`（line/bar/donut，缺省按有无 `slices` 猜）、`title`、`subtitle`、`unit`、`labels`、`series[].name`、`series[].values`、`slices[].label`、`slices[].value`。值必须是非负有限数，否则该点被丢弃。

---

## 2. 多图网格 —— `eta-gallery`

```eta-gallery
{"title":"三种布局对比","items":[{"url":"https://example.com/a.png","caption":"方案 A · 单列","aspectRatio":1.5},{"url":"https://example.com/b.png","caption":"方案 B · 双列"},{"url":"/storage/emulated/0/DCIM/Camera/IMG_001.jpg","caption":"实拍参考"}]}
```

`url` 可以是公开 http(s) 地址，也可以是手机本地文件路径。**不要编造不存在的 URL**——图会加载失败，用户只会看到破图。`aspectRatio` 可省。

单张图片不需要这个块，直接写 `![说明](url)`，同样会渲染成图卡。

---

## 3. 步骤 / 进度卡 —— `eta-task`

```eta-task
{"title":"重构记忆注入","summary":"把注入拆成系统提示与本轮消息两处","status":"running","progress":0.4,"steps":[{"title":"拆分注入构建","detail":"build 与 assemble 分离","state":"completed"},{"title":"接入执行器","state":"running"},{"title":"真机验证","state":"pending"}]}
```

`state` 取值：`pending`、`running`、`completed`、`failed`。`progress` 写 0–1 或 0–100 都行。

注意这个块是**展示**用的；要让用户看到实时进度，应该用 `update_task_list` 工具（它会出现在输入框上方）。

---

## 4. 参数收集表单 —— `eta-ui`

```eta-ui
{"id":"deploy","title":"部署参数","description":"选完提交，内容会填进输入框","submitLabel":"生成命令","controls":[{"id":"env","kind":"radio","label":"环境","required":true,"options":[{"label":"测试","value":"staging"},{"label":"生产","value":"prod"}]},{"id":"modules","kind":"checkbox","label":"要带的模块","options":[{"label":"缓存","value":"cache"},{"label":"日志","value":"log"}]},{"id":"replicas","kind":"slider","label":"副本数","min":1,"max":10,"step":1,"defaultValue":"3"},{"id":"note","kind":"input","label":"备注","placeholder":"可留空","multiline":true}]}
```

`kind` 取值：`radio`、`checkbox`、`segmented`、`slider`、`input`。前三者必须有 `options`，否则该控件被丢弃。

用户提交后，选择结果会作为一段文本回到输入框，**不会自动发送**——他们可以再改。

---

## 5. 可编辑文档 —— `eta-doc`

```eta-doc
---
title: 周报草稿
kind: article
summary: 三行摘要，展开前显示
editable: true
---
本周完成了记忆注入的两处拆分……

- 系统提示只留规矩
- 画像与召回跟用户消息走
```

`kind` 可选 `article` / `note` / `report` 等。`editable: true` 时用户能直接改，改完可以复制或发回来润色。

---

## 6. 流程图 —— `mermaid`

围栏语言写 `mermaid`，不要把 `mermaid` 这个词放进正文第一行（放进去会被当成语句，整张图渲染失败）：

````
```mermaid
flowchart LR
  A[模型] --> B[工具层]
  B --> C[执行器]
```
````

支持 `flowchart`/`graph`、`sequenceDiagram`、`classDiagram`、`stateDiagram`、`erDiagram`、`gantt`、`pie`、`mindmap`。渲染用本地离线引擎，可以全屏看。

**默认横向布局**，并且任何一层并排不要超过五个块——超了会横向溢出。

---

## 7. 代码块高亮

普通三重反引号加语言名就有词法高亮，不需要任何额外标记。

---

## 输出顺序建议

先说结论（普通文本），再给块。不要开头就是一张图——用户得先知道你在说什么。
