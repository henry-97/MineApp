# MineApp 7.0

版本：`7.0` / `versionCode 380`

## 变更

- **无线调试重启自恢复加固与同 BSSID 反复弹窗兜底**：
  - 修复 `AutoPair.findButton()` 原先采用子串匹配且未排除 `CheckBox` / `Switch` 的问题：在「始终允许通过此网络进行调试 / Always allow on this network」复选框位于「允许 / Allow」按钮上方的系统弹窗上，不再把复选框本身误识别为「允许」按钮而二次反点取消；改为排除可勾选控件并严格精确匹配按钮文案；
  - `AdbAutoRecover` 后台授权监听延长至 90 秒（前 15 秒 350ms、后续 1000ms 低功耗轮询），覆盖重启后延迟解锁再点允许的场景；无线通道升级为持久 `tcpip:5555` 后统一回收由本应用触发残留的 `adb_wifi_enabled=1`，避免 `persist.adb.tls_server.enable=1` 残留到下次重启；并适配 Android 17 未信任网络不弹回 `adb_wifi_enabled=0` 的新行为；
  - 新增**可信无线调试 BSSID 本地白名单与短窗口无障碍自动放行**（兜底 Android 11/12 系统原生 Bug 236299256 及部分 OEM 系统重启清空或未持久化 `<wifiAP>` 信任记录的问题）：仅在真实通过无线调试授权成功（或系统 `dumpsys adb` `<wifiAP>` 已记录）后才通过 ADB shell 读取并记录该路由器 BSSID（纯 USB 调试不会收录）；下次重启后仅在**本应用主动触发恢复的 10 秒短窗口内**、亮屏解锁、系统包弹窗（`FLAG_SYSTEM`）、硬拒任何 USB/RSA 密钥指纹弹窗，且弹窗展示的 BSSID 精确命中已信任白名单时，才安全放行并立刻恢复无障碍零事件待机模式；
  - 诊断日志导出（设置页连点版本号 3 次）新增 `AutoRec` 脱敏摘要（含 `adb_enabled`、`adb_wifi_enabled`、`adb_auth_timeout_ms`、`persist_tls_enable`、`os_wifiap_count`、`in_os_keystore`、`in_app_trusted`）与持久化最近 24 条 `AdbAutoRecover History`（抗 logcat 轮转），无需 Root 即可快速定位系统是否真正持久化了 `<wifiAP>` 信任记录；
- **全盘体积瘦身与零回归死代码清理（较 6.7.8 净减 20.6 KB）**：
  - 桌面图标与设置页预览无损 WebP 精细重构（`<application>` 直接复用 `@mipmap/ic_launcher_sq_g` 消除重复图标，adaptive foreground 与 Android 7.x 兼容图标采用解析式透明通道与无损 WebP 编码，消除边缘白边并大幅缩减资源体积）；
  - 清理前端 29 组无调用 I18N 词条、4 组重复键与废弃 `doKill()`；`gen_assets.py` 桥接分发改为表驱动并移除废弃 `bootrecover` 死接口；
  - 清理 `Bridge` / `AdbKey` / `Spake2` / `AdbClient` / `Ed25519` / `PkgSafety` 等零调用死方法及旧版迁移残余线程，收紧多通道版 Shizuku R8 保留规则，并启用 `javac -g:none`（完整保留 `android.util.Log` 日志导出能力）。

## APK

```text
MineApp-7.0.apk
size: 251101
sha256: 473861038c87316a0651e5ef8782c1c27d82436763d70b71776d0f52ba139497

MineApp-7.0-multi.apk
size: 263389
sha256: ede797a09b8cb5d5339e634c431257c285e4e1d11dc2d584a915c17b6685c2f7
```

## 验证

- 经典版（`com.henry.appmanager`，`251,101 B`）与多通道版（`com.henry.appmanager.multi`，`263,389 B`）均通过 `aapt2 dump badging`（`versionCode 380 / 7.0`、`minSdkVersion='24'`）、`apksigner verify`、76 项 JS 接口检查、`node --check` 与 API-24 字节码审计（0 个原生 `.so`，经典版 0 个 Shizuku 类，0 条未保护高版本 API）；
- 无线 BSSID 与 `dumpsys adb`（明文 XML + 二进制 ABX 多条目字符串池复用）解析及 USB 弹窗防误触单元测试全部通过；
- AOSP Android 17 真机（`4f8b02f3`）、HyperOS 4（`OS4.0.9.0.XPACNXM`）与 Android 7.0（API 24）模拟器三端实测安装与双版本冷启动均无崩溃（`logcat -b crash` 为 0 条），且 Android 17 真机实测自动同步系统 `<wifiAP>` 可信 BSSID 并验证诊断日志输出。

## English summary

MineApp 7.0 combines comprehensive APK size reduction (-20.6 KB vs 6.7.8 across both Classic and Multi-Channel APKs) with wireless-ADB reboot-recovery hardening: fixes `AutoPair.findButton()` so "Always allow" CheckBox widgets can never be misidentified as the "Allow" button and accidentally unchecked; extends background approval watching to 90s, recycles dangling `adb_wifi_enabled=1` after `tcpip:5555` promotion, and adapts to Android 17 non-resetting `adb_wifi_enabled` semantics; adds a locally stored trusted-BSSID allowlist (populated strictly from verified wireless-ADB sessions or OS `<wifiAP>` entries) with a strict 5-gate Accessibility auto-confirm fallback inside MineApp's own 10s recovery window for Android 11/12 and OEM ROMs that lose `<wifiAP>` trust across reboots (hard-rejecting USB/RSA dialogs and unknown Wi-Fi networks); and enriches exported diagnostic logs with sanitized OS `dumpsys adb` trust checks plus a persisted 24-entry `AdbAutoRecover` history.
