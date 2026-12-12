# Mine App 6.2.1 · 修复澎湃 OS / Android 10–17「主题：自动」跟随系统深色模式

## 中文

### 问题修复

- **修复「主题：自动」在澎湃 OS / MIUI / Android 10–17 下无法随系统切换深色模式的问题**：
  - **根因**：此前 `AndroidManifest.xml` 固定声明了 `Theme.Material.Light.NoActionBar`（`isLightTheme=true`），导致 Chromium WebView 的 `(prefers-color-scheme: dark)` 恒为 `false`，且部分定制 ROM 会改写 WebView 媒体查询，致使「自动」档始终停留在浅色。
  - **双保险修复**：
    1. **原生 `Configuration.uiMode` 直读与实时推送**：`MainActivity` 直接读取系统真实深浅状态（`UI_MODE_NIGHT_YES`），新增同步桥接 `Bridge.sysnight()` 在首帧绘制前生效（冷启动零闪白）；清单增加 `uiMode` 到 `configChanges`，通过 `onConfigurationChanged` 与 `onResume` 实时推送 `window.__onSysNight()`，在澎湃 OS 控制中心切换深色模式时页面、状态栏与底部导航栏**原地秒切、不重载不丢位置**；
    2. **零依赖原生 DayNight 主题**：补齐 `res/values-night/styles.xml` 与 `colors.xml`（`@style/AppTheme`），使系统冷启动底色与 WebView 媒体查询同步适配深色模式。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.2.1.apk` | `com.henry.appmanager` | 200.9 KB (`205,759 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.2.1-multi.apk` | `com.henry.appmanager.multi` | 216.9 KB (`222,143 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
4F9A6824210A8B6A71056171C21287ABF4E0CA00DAD7876E6497D1B711D4E696  MineApp-6.2.1.apk
950034E47851DD2C791CE51789E9BB14DE874973F48054F2A73A01E0CD33FD5F  MineApp-6.2.1-multi.apk
```

### 验证

- **双机真机实测通过**：
  - **主力机（Redmi Note 12 Turbo `23049RAD8C` · HyperOS 3.0 / `OS3.0` · Android 15 / SDK 35 · 多通道版）**：实测「主题：自动」随澎湃 OS 切换深色/浅色原地秒切、状态栏与手势条同步变色、返回手势正常回退主界面，0 崩溃；
  - **备用机（MI 8 Lite `platina` · crDroid 17.0 / Android 17 / SDK 37 · 经典版 + 多通道版）**：实测运行中实时深浅切换、深色模式冷启动零闪白、切回浅色瞬间恢复，0 崩溃。
- **构建与静态门禁**：双版本 APK 体积与 6.2 完全一致（经典版 `200.9 KB` / 多通道版 `216.9 KB`），均通过 JS 接口注解检查（67 个）、内嵌 JS `node --check`、ZIP `testzip()`、`aapt2 dump badging`（`versionCode 321 / 6.2.1`）与 `apksigner verify`（v2/v3）。

---

## English

### Bug Fixes

- **Fixed "Theme: Auto" Not Following System Dark Mode on HyperOS / MIUI / Android 10–17**:
  - **Root cause**: `AndroidManifest.xml` previously hardcoded `Theme.Material.Light.NoActionBar` (`isLightTheme=true`), causing Chromium WebView's `(prefers-color-scheme: dark)` media query to always evaluate to `false` (and some ROMs override WebView dark-mode queries altogether).
  - **Two-layer fix**:
    1. **Native `Configuration.uiMode` readout & live push**: `MainActivity` now reads Android's true `UI_MODE_NIGHT_YES` state directly, exposes synchronous `Bridge.sysnight()` before first paint (zero white flash on cold dark launch), adds `uiMode` to `configChanges`, and pushes live `window.__onSysNight()` updates from `onConfigurationChanged` / `onResume` so toggling Dark Mode switches the UI, status bar, and navigation bar instantly in place without reloading.
    2. **Zero-dependency DayNight theme resources**: Added `res/values-night/{styles,colors}.xml` (`@style/AppTheme`) so the native launch window background and WebView media queries both match system dark mode natively.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.2.1.apk` | `com.henry.appmanager` | 200.9 KB (`205,759 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.2.1-multi.apk` | `com.henry.appmanager.multi` | 216.9 KB (`222,143 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
4F9A6824210A8B6A71056171C21287ABF4E0CA00DAD7876E6497D1B711D4E696  MineApp-6.2.1.apk
950034E47851DD2C791CE51789E9BB14DE874973F48054F2A73A01E0CD33FD5F  MineApp-6.2.1-multi.apk
```

### Verification

- **Dual-device E2E verification**: Verified live Auto Dark/Light switching, cold dark launch with zero white flash, status/nav bar appearance sync, and system back gesture on both **Redmi Note 12 Turbo (`23049RAD8C`, HyperOS 3.0 / Android 15)** and **MI 8 Lite (`platina`, crDroid 17.0 / Android 17)** with zero crashes.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (67 methods), embedded JS `node --check`, ZIP `testzip()`, `aapt2 dump badging` (`321 / 6.2.1`), and `apksigner verify` (v2/v3).
