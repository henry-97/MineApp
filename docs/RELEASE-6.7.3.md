# MineApp 6.7.3

版本：`6.7.3` / `versionCode 373`

## 变更

- **设置页「应用授权」升级为「应用安装与授权」，新增本机 APK / `.apk.1` ADB 直接安装功能**：
  - 设置页盾牌入口打开的子页标题更名为 **「应用安装与授权」**（英文：`App install & authorization`），页面顶部新增 **「ADB 安装本地安装包」** 卡片与 **「选择文件（.apk / .apk.1）」** 按钮，下方保留原有第三方应用授权开关列表；
  - 通过系统 SAF 文件选择器（`ACTION_OPEN_DOCUMENT`，`*/*` 类型，无需额外存储权限）可直接选中本机 `.apk` 与微信/QQ 保存的 `.apk.1` 安装包；
  - 内置流式校验（后缀检查 + ZIP 头 `PK\x03\x04` 校验 + `AndroidManifest.xml` 完整性检查 + `PackageManager.getPackageArchiveInfo` 解析应用名/包名/版本），提前拦截损坏包或非安装包；
  - 将合法安装包暂存至 `/data/local/tmp/mineapp_local_install.apk`（统一以 `.apk` 后缀落盘，兼容 `.apk.1` 并避开 Android 11+ FUSE 限制），经当前活动通道（ADB / 无线 ADB / 多通道版 Shizuku 与 Root）执行 `pm install -r`（不带 `-g`，兼容 HyperOS 4 shell UID 2000 权限模型；Android 14+ 遇到老旧 `targetSdk` 拦截时自动补带 `--bypass-low-target-sdk-block` 重试一次），可绕过部分 ROM 对非官方来源安装包的拦截；
  - 安装结束无论成功或失败均在 `finally` 自动清理外部缓存与 `/data/local/tmp/mineapp_local_install.apk` 临时文件；覆盖安装本应用自身时支持 `setsid` 脱离会话自动拉回前台；
  - 在 `AdbService.PTY_BLOCK` 中排除 `pm install` / `cmd package install` / `mineapp_local_install`，避免无线 TLS 模式下长时安装占用常驻 PTY 通道，并提供常见 `Failure [...]` 错误（如 `INSTALL_FAILED_USER_RESTRICTED`、降级、签名冲突、ABI/SDK 不兼容等）的中英文可读提示。

## APK

```text
MineApp-6.7.3.apk
size: 238527
sha256: df99ccb8f9c3a8f91c7265a9ec4b72a5ebe54736392f244910b72de9a9d02ab7

MineApp-6.7.3-multi.apk
size: 250815
sha256: 2a44bc998c2170164637d021e8b184cdbff53c8624ffbd2121aa0954c4463677
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 373 / 6.7.3`）、`apksigner verify`、`check_js_iface.py`（71 个 JS 接口）、`node --check` 与 DEX 审计（经典版 0 个 Shizuku 类，双包 0 个原生 `.so`）；
- AOSP Android 17 真机（`4f8b02f3`）全链路端到端实测：系统文件选择器直接选中 `.apk.1` 首次安装成功、标准 `.apk` 覆盖安装成功、损坏 `.apk.1` 实时拦截并提示、深浅色 UI 正常、双临时文件自动清理、`logcat -b crash` 为 0；
- HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17）安装 6.7.3 双版本并实测外部目录暂存 → `/data/local/tmp/mineapp_local_install.apk` → `pm install -r` 成功，crash 为 0；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.3 / 373`。

## English summary

MineApp 6.7.3 upgrades the Settings "App authorization" sheet to **"App install & authorization"** and adds direct local **`.apk` / `.apk.1`** installation over ADB/shell: users can pick local `.apk` or WeChat/QQ-renamed `.apk.1` packages via Android's system document picker (no storage permission required), validate ZIP + `AndroidManifest.xml` integrity, stage to `/data/local/tmp/mineapp_local_install.apk`, and install directly via `pm install -r` (without `-g` for HyperOS 4 shell compatibility, with automatic `--bypass-low-target-sdk-block` fallback on Android 14+) to bypass ROM sideload blocks, with automatic cleanup of all temporary files and clear bilingual error hints.
