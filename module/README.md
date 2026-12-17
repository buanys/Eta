# display_core 模块源

中性身份的 KernelSU / Magisk 兼容模块（07 设计）。只在模块私有目录活动，不包含 `system/`、`vendor/`、`post-fs-data.sh`、内核、SELinux、init 脚本或网络端口。

## 布局

- `module.prop` 模块元信息
- `service.sh` 晚启动：导出 Android 运行时环境、后台拉起 daemon 后立即 `exit 0`
- `uninstall.sh` 卸载：校验 cmdline 后精确杀 daemon，清理 `run/` 与 `var/`
- `profile.properties` 当前机型输入/屏幕参数（只适配本机，D11）
- `src/display/core/*.java` daemon 源码（`app_process` 运行，编译为 `payload/daemon.dex`）

## 构建

```sh
sh scripts/build-operation-enhance-module.sh
```

脚本用 `javac` + Android SDK `d8` 生成 dex，打成 Magisk 格式 zip，并输出：

- `app/src/main/assets/operation_enhance/module.zip`
- `app/src/main/assets/operation_enhance/manifest.json`（身份、版本、sha256）

## 协议

Unix 文件系统 socket：`run/daemon.sock`（0600，root，单客户端，行 JSON）。

命令：`ping` / `version` / `status` / `tree` / `find` / `touch` / `screencap` / `shutdown`。
