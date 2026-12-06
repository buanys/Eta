#!/bin/sh
# 校验 mermaid_preview.html 内联 JS 的语法。
#
# 为什么需要它：这个文件是纯文本资源，Kotlin 编译器看不见它。改坏了不会编译失败，
# 只会让 WebView 里整段脚本解析失败，表现为「图空白」，而且没有任何报错。
#
# 一次性准备：
#   python3 -m venv .venv-jscheck
#   .venv-jscheck/bin/pip install esprima
#
# 用法：scripts/check-mermaid-js.sh [html 路径]
# 不带参数时校验源码里的那份；可传 APK 解包出来的副本做二次确认。
set -e
cd "$(dirname "$0")/.."

HTML="${1:-app/src/main/assets/mermaid/mermaid_preview.html}"

if [ ! -x .venv-jscheck/bin/python3 ]; then
    echo "缺少 .venv-jscheck，先跑：python3 -m venv .venv-jscheck && .venv-jscheck/bin/pip install esprima" >&2
    exit 2
fi

.venv-jscheck/bin/python3 - "$HTML" <<'PY'
import re
import sys
from collections import Counter

import esprima

path = sys.argv[1]
src = open(path, encoding="utf-8").read()

match = re.search(r"<script>(.*?)</script>", src, re.S)
if not match:
    print(f"{path}: 找不到内联 <script>")
    sys.exit(1)

js = match.group(1)

try:
    tree = esprima.parseScript(js, {"loc": True})
except Exception as error:  # noqa: BLE001 - 需要把解析错误原样打出来
    print(f"{path}: JS 语法错误 -> {error}")
    sys.exit(1)

# esprima 不查重复声明，这里按作用域补一遍：行范围替换把一段代码复制成两份，
# 正是这个文件出过的事故。
problems = []


def check_scope(statements):
    names = []
    for node in statements:
        kind = getattr(node, "type", "")
        line = getattr(getattr(node, "loc", None), "start", None)
        line = line.line if line else "?"
        if kind == "VariableDeclaration" and node.kind in ("let", "const"):
            for declaration in node.declarations:
                target = getattr(declaration, "id", None)
                if target is not None and getattr(target, "type", "") == "Identifier":
                    names.append((target.name, line))
        elif kind in ("FunctionDeclaration", "ClassDeclaration"):
            identifier = getattr(node, "id", None)
            if identifier is not None:
                names.append((identifier.name, line))
    for name, total in Counter(n for n, _ in names).items():
        if total > 1:
            lines = ", ".join(str(l) for n, l in names if n == name)
            problems.append(f"重复声明 {name}（行 {lines}）")


def walk(node):
    if isinstance(node, list):
        for item in node:
            walk(item)
        return
    if not hasattr(node, "type"):
        return
    body = getattr(node, "body", None)
    if getattr(node, "type", "") in ("Program", "BlockStatement") and isinstance(body, list):
        check_scope(body)
    for value in vars(node).values():
        walk(value)


walk(tree)

if problems:
    for problem in problems:
        print(f"{path}: {problem}")
    sys.exit(1)

print(f"{path}: JS OK")
PY
