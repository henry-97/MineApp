# Mine App 6.0 · 纯 Java TLS 1.3 重构、安装包瘦身 75% 与真机体验修复

## 中文

### 核心变更与架构升级

- **纯 Java RFC 8446 TLS 1.3 客户端（彻底移除原生 `.so`）**：
  - 使用纯 Java + Android 原生 Conscrypt 实现无线调试配对所需的 TLS 1.3 握手与 RFC 5705 `adb-label` 密钥导出（`PairTls.java`），彻底移除 554 KB 的原生 wolfSSL `libpairtls.so`（`arm64-v8a` / `x86_64`）与 C 交叉编译链路；
  - 实机无线配对 TLS 握手耗时仅 **64–101 ms**，双版本 APK 均实现 **0 原生 `.so`**。
- **全链路极致瘦身（安装包缩减约 75%）**：
  - **无损 WebP 图标架构**：将 50+ 冗余多密度 PNG 图标收拢为 2 张 432 px 无损 WebP 前景 + 2 张 128 px 预览 WebP + 7 个自适应 XML，6 套桌面图标与设置页预览视觉完全一致；
  - **经典版彻底剥离 Shizuku / Root 依赖**：经典版（`com.henry.appmanager`）不再打入任何 Shizuku JAR，移除 `ShizukuProvider` 与 `moe.shizuku.manager.permission.API_V23` 权限声明，并通过编译期常量 `BuildCfg.IS_MULTI` 由 R8 自动裁剪多通道专用代码；同步清理 557 行已退役的跨包迁移代码与 `ApkProvider`；
  - **R8 全程序裁剪 + 前端精简 + Deflate Level-9 重打包**：启用 R8 8.6.2 优化、内嵌 HTML/CSS/JS 词法压缩（带 `node --check` 门禁）与 `resources.arsc` / `.webp` 原样直存优化；
  - 相比 5.7.7（`767,771 B` / `749.8 KB`），**经典版降至 `185,578 B`（`181.2 KB`，缩减 75.8%）**，**多通道版降至 `201,962 B`（`197.2 KB`，缩减 73.7%）**，包内仅 16 个条目。
- **HyperOS 3 无线自动配对修复与并发加固**：
  - 移除 `AutoPair.openDevSettings()` 中多余的 `Intent.FLAG_ACTIVITY_CLEAR_TASK`，彻底解决小米 HyperOS 3（Android 15）上触发无障碍窗口等待超时导致「当前无障碍窗口为空」无法自动点选配对的问题；
  - `AdbKey.ensureKey()` 加 `synchronized` 同步并避免覆写已有 DER 证书，消除并发初始化竞态；无线自恢复升级 `tcpip:5555` 后主动通知前端自动刷新状态。
- **「暂停执行已缓存的应用（墓碑机制）」真实状态识别与防反弹**：
  - 当系统 `global cached_apps_freezer` 为 `default` 或未显式设置时，自动回落读取系统真实冻结状态（`dumpsys activity settings` / `device_config`），准确反映已开启的墓碑机制；
  - 关闭该开关时改为显式写入 `settings put global cached_apps_freezer disabled`，避免在系统默认开启墓碑的机型上自动弹回开启态。
- **「重启自恢复 ADB」未就绪态提示与一键无线配对引导**：
  - 性能调优接口优先输出本地自恢复就绪态字段，不再受通道断连影响；
  - 若设备尚未完成无线配对或未具备恢复条件（例如仅使用 Shizuku 或仅 USB 临时授权的用户），开关自动显示为**关闭**并标注琥珀色 **「未就绪」** 徽章；
  - 点击开启该开关时弹出引导弹窗，说明可先切换至 **「无线 ADB」** 完成一次无线配对（配对完成后仍可切回 Shizuku 等通道，重启仍可自动恢复本地 `5555`），点击确认后自动引导至无障碍 / 无线配对流程。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.0.apk` | `com.henry.appmanager` | 181.2 KB (`185,578 B`) | 经典版（ADB / 无线 ADB，无 Shizuku 依赖） |
| `MineApp-6.0-multi.apk` | `com.henry.appmanager.multi` | 197.2 KB (`201,962 B`) | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### SHA-256 校验

```text
3DA22DF6247A99C3552642B407EE95ED0468B86469FA36B98D76F6B9F5628AAE  MineApp-6.0.apk
B6AE6373BB1296C8257245F7A0318433390F86B842AF50F42A8EDB0CBE68C218  MineApp-6.0-multi.apk
```

### 验证

- **主力机全流程验证（Redmi Note 12 Turbo / `marble`，HyperOS `OS3.0.5.0.VMRCNXM` / Android 15）**：
  - 经典版与多通道版均从零完成端到端无线自动配对，分别耗时 **6.55 秒** 与 **6.78 秒**（纯 Java `PairTls` 握手 **64–65 ms**）；
  - `AdbAutoRecover` 实测 `adb_wifi_enabled 0 → 1 → tcpip:5555 → 0` 全自动恢复耗时 **2.04 秒**，全程零崩溃。
- **备用机功能与 6.0 成包验收（MI 8 Lite / `platina`，Android 17）**：
  - 墓碑机制开关真实状态识别、开启写入 `enabled` 与关闭显式写入 `disabled`（无反弹）均实机验证通过；
  - 「重启自恢复 ADB」已配对态（`已就绪` + 开启）与未配对态（`未就绪` + 关闭 + 无线配对引导弹窗 + 跳转无障碍设置页）逐屏截图验收通过，前端单元测试 `test_boot_recover_ui.js`（5/5）全通过；
  - 最终 `6.0`（`versionCode=300`）双版本 APK 共存安装与冷启动冒烟验收通过，`logcat -b crash` 零异常。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（53 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 300 / 6.0`）与 `apksigner verify`。

---

## English

### Highlights & Architecture Upgrade

- **Pure-Java RFC 8446 TLS 1.3 Client (Zero Native `.so`)**:
  - Replaced the 554 KB native wolfSSL `libpairtls.so` (`arm64-v8a` / `x86_64`) and C cross-build pipeline with a pure-Java TLS 1.3 client backed by Android's Conscrypt (`PairTls.java`), implementing RFC 5705 `adb-label` key export natively;
  - Real-device TLS pairing handshakes complete in **64–101 ms**, leaving **0 native `.so` binaries** in both APKs.
- **~75% Smaller APK Footprint**:
  - **Lossless WebP icons + CSS tinting**: Consolidated 50+ legacy multi-density PNGs into 2× 432 px lossless WebP foregrounds, 2× 128 px preview WebPs, and 7 adaptive XMLs with identical visual output across all 6 icon sets;
  - **Classic Edition decoupled from Shizuku / Root**: Classic (`com.henry.appmanager`) ships with zero Shizuku JARs, no `ShizukuProvider`, and no `API_V23` permission; compile-time `BuildCfg.IS_MULTI` lets R8 strip multi-channel paths automatically, alongside removing 557 lines of retired migration code and `ApkProvider`;
  - **R8 full-program shrinking + asset minification + Deflate level-9 repack**: Enabled R8 8.6.2 optimization, lexical HTML/CSS/JS minification (gated by `node --check`), and uncompressed storage for `resources.arsc` and `.webp` assets;
  - Compared to 5.7.7 (`767,771 B` / `749.8 KB`), **Classic drops to `185,578 B` (`181.2 KB`, -75.8%)** and **Multi-Channel drops to `201,962 B` (`197.2 KB`, -73.7%)**, with just 16 entries per APK.
- **HyperOS 3 Auto-Pairing Fix & Concurrency Hardening**:
  - Removed unnecessary `Intent.FLAG_ACTIVITY_CLEAR_TASK` from `AutoPair.openDevSettings()`, fixing the Accessibility window timeout (`root == null`) that blocked Wireless Debugging auto-pairing on HyperOS 3 (Android 15);
  - Synchronized `AdbKey.ensureKey()` and preserved existing DER certificates to prevent initialization races, and added `Bridge.notifyRecovered()` to refresh UI state immediately after `tcpip:5555` recovery.
- **Accurate Cached Apps Freezer Detection & Explicit Disable**:
  - Reads the effective system freezer state via `dumpsys activity settings` / `device_config` whenever `global cached_apps_freezer` is `default` or unset, preventing active system freezers from appearing OFF;
  - Turning OFF now writes `settings put global cached_apps_freezer disabled` explicitly so ROMs with default-on freezer do not bounce back.
- **Boot Auto-Recover "Not ready" State & Guided Wireless Pairing**:
  - Local `boot_recover_*` status fields are always populated even when no shell channel is currently connected;
  - When wireless pairing has not been completed (e.g., Shizuku-only or USB-only users), the toggle displays as **OFF** with an amber **Not ready** badge;
  - Tapping it opens a bilingual guide prompting one-time **Wireless ADB** pairing (users can switch back to Shizuku afterwards and reboot auto-recovery for `5555` still works), with one-tap jump into Accessibility / Wireless Pairing setup.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.0.apk` | `com.henry.appmanager` | 181.2 KB (`185,578 B`) | Classic Edition (ADB / Wireless ADB, zero Shizuku deps) |
| `MineApp-6.0-multi.apk` | `com.henry.appmanager.multi` | 197.2 KB (`201,962 B`) | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### SHA-256 Checksums

```text
3DA22DF6247A99C3552642B407EE95ED0468B86469FA36B98D76F6B9F5628AAE  MineApp-6.0.apk
B6AE6373BB1296C8257245F7A0318433390F86B842AF50F42A8EDB0CBE68C218  MineApp-6.0-multi.apk
```

### Verification

- **Redmi Note 12 Turbo (`marble`, HyperOS `OS3.0.5.0.VMRCNXM` / Android 15)**: End-to-end wireless auto-pairing verified on both Classic (**6.55 s**) and Multi-Channel (**6.78 s**), pure-Java `PairTls` handshake in **64–65 ms**, and `AdbAutoRecover` (`0 → 1 → tcpip:5555 → 0`) in **2.04 s** with zero crashes.
- **MI 8 Lite (`platina`, Android 17)**: Verified live freezer detection and explicit `disabled` toggle without bounce-back; visually verified Boot Auto-Recover ready (`Ready`) and unready (`Not ready` + guided wireless pairing modal + Accessibility navigation), frontend unit tests `test_boot_recover_ui.js` (5/5), and final `6.0` (`versionCode=300`) dual APK side-by-side install & launch with zero crashes.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (53 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`300 / 6.0`), and `apksigner verify`.
