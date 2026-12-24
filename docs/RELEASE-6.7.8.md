# MineApp 6.7.8

版本：`6.7.8` / `versionCode 378` · 最低兼容：**Android 7.0（API 24）**

## 变更

- **优化列表刷新提示文案，消除「确认授权中」歧义**：
  - 将应用列表拉取与手动刷新期间顶部状态栏的提示文案统一调整为 **「读取列表中」**（英文：`Loading list…`）；
  - 移除原先 10 秒后强制将刷新提示切换为「确认授权中」的计时器，避免应用数量较多、采样耗时稍长时被误解为 ADB 失联或卡在重新授权；若真实未连接或未授权，拉取返回后仍会准确显示「调试未连接」与完整引导横幅。

## APK

```text
MineApp-6.7.8.apk
size: 271694
sha256: 5a9aad72ad60a3be3e7c2b14217cc853b5adf567a447ab7f1a4d98f0498e281d

MineApp-6.7.8-multi.apk
size: 283982
sha256: 91b0062e3c9bc8e46957ddd6f27f90c6a896b5391eb937fc2a74353c98f87706
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 378 / 6.7.8`、`minSdkVersion='24'`）、`apksigner verify`、`check_js_iface.py`（78 个 JS 接口）、`node --check` 与 `dexdump` + `api-versions.xml` API-24 字节码审计；编译产物中已彻底消除 `确认授权中` / `Authorizing…`，并确认包含 `读取列表中` / `Loading list…`；
- AOSP Android 17 真机（`4f8b02f3`）与 HyperOS 4（`OS4.0.9.0.XPACNXM`）双包覆盖升级与冷启动通过（`last_ver_code=378` 自动触发版本升级缓存清理，双端 crash 为 0），真机实拍确认点击刷新后顶部状态栏直接显示 **「读取列表中」** 且排版对齐正常；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.8 / 378`。

## English summary

MineApp 6.7.8 replaces the ambiguous "Authorizing…" (`确认授权中`) status text during app list loading and manual refreshes with a clear "Loading list…" (`读取列表中`) indicator and removes the 10-second timer that previously switched slow list refreshes into an authorization prompt; genuine disconnected or unauthorized states continue to surface through the full guidance banner once the list probe returns.
