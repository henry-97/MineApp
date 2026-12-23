# MineApp 6.7

版本：`6.7` / `versionCode 370`

## 变更

- **新增跨系统四级自动升级归档引擎（`L1 → L2 → L3 → L4`）**：不写死任何系统、品牌或 Android 版本号，完全按每级真实执行结果与状态校验自动逐级升级：
  - **L1（所有应用）**：优先执行 `pm disable-user --user 0 <pkg>`，完整保留 APK 与用户数据；
  - **L2（仅系统应用）**：增加 fail-closed `isSystemPackage` 门禁（**第三方用户应用严禁进入 L2/L3 卸载路径**），对无法禁用的系统应用尝试 `pm uninstall --user 0 <pkg>`（支持 `FLAG_UPDATED_SYSTEM_APP` 两轮重试与精确行校验）；
  - **L3（仅系统应用）**：当厂商 CLI 拦截 L2 卸载时（如 HyperOS 4 提示 `only root can delete system app for a particular user`），通过 `app_process` 挂载 MineApp 自身 `base.apk` 中的 `BinderUninstaller`，直接调用 Binder `IPackageManager.deletePackageVersioned`（`userId=0`，`DELETE_SYSTEM_APP=4`），无需额外依赖，同时兼容 ADB 与 Shizuku 通道，还原继续沿用 `cmd package install-existing <pkg>`；
  - **L4（兜底，任意应用）**：若 L1–L3 全部受阻，自动降级为 `am force-stop` + `cmd package suspend --user 0 <pkg>`（图标变灰不可启动、数据完整保留），一键还原执行 `cmd package unsuspend --user 0 <pkg>`；
- **暂停归档状态识别与 UI 支持**：应用列表通过零 Shell 开销的 `ApplicationInfo.FLAG_SUSPENDED`（含 `dumpsys` 兜底）识别 L4 暂停应用并展示「已暂停 / Suspended」徽章；归档计数、操作后状态复核与桌面归档快捷方式（`ArchiveShortcut` / `LaunchProxyActivity`）全面兼容 `suspend` 模式唤醒与退台自动重归档；
- **归档确认文案同步**：更新归档确认弹窗中/英文说明，清晰说明普通应用优先禁用、系统应用按结果自动升级卸载以及受限时降级为「暂停归档」的行为边界；
- 保留 6.6.9 的手动电池设计容量持久化修复、6.6.8 的归档/还原命令诊断复核、6.6.7 的索引诊断与 6.6.6 的 ADB shell v2 传输层。

## APK

```text
MineApp-6.7.apk
size: 226239
sha256: 1dcb5970173600720ba131eeb5515d8b3bf8d5642246e584e0aa9a9351d385bc

MineApp-6.7-multi.apk
size: 242623
sha256: 34875dd8d9ceaff5f77aace6618b8ac848d00912c652f9a63eb57bd401522cdd
```

## 验证

- 双版本 `aapt2 dump badging` 均为 `versionCode 370 / 6.7`，`apksigner verify` v2 / v3 通过；0 个原生 `.so`，各 16 个 APK 条目；`check_js_iface.py`（70 个 JS 接口）与前端精简产物 `node --check` 通过；
- `dexdump` 审计确认双包完整保留 `BinderUninstaller.main` 及 `IPackageDeleteObserver2` 回调实现，且编译期 stub `IPackageDeleteObserver2` 未打入 `classes.dex`；
- HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17 / SDK 37，Shell `UID=2000`）真机环境实测：双版本 APK 自身 `base.apk` 跑 L3 `BinderUninstaller` 对 `com.miui.yellowpage`、`com.miui.systemAdSolution`、`com.android.browser`、`com.miui.server.litert` 均绕过 L1/L2 拦截成功归档并由 `cmd package install-existing` 完整还原；第三方应用 L1 禁用及 `FLAG_SUSPENDED` 状态翻转均已实测通过；
- AOSP Android 17 真机 UI 全链路回归：L4「已暂停」徽章检测与一键 `unsuspend` 还原、新版归档确认弹窗、L1 归档「已归档」徽章与一键 `enable` 还原全部通过，`logcat -b crash` 为 0 条；
- 公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步为 `6.7 / 370`，公开词典内容与 gzip 哈希未变。

## English summary

MineApp 6.7 introduces an OS-agnostic, outcome-driven 4-tier automatic escalation archive engine (`L1 → L2 → L3 → L4`) without hardcoding OS, vendor, or SDK checks: L1 `pm disable-user --user 0` for all apps; fail-closed `isSystemPackage`-guarded L2 `pm uninstall --user 0` (with updated-system-app retry) so third-party apps never risk data/APK loss; L3 direct Binder `IPackageManager.deletePackageVersioned` via `app_process` (`BinderUninstaller` bundled inside MineApp's own APK, zero external dependencies, bypassing OEM shell CLI blocks such as HyperOS 4 on both ADB and Shizuku channels, restorable via `cmd package install-existing`); and L4 universal non-destructive fallback via `am force-stop` + `cmd package suspend --user 0` with zero-shell `FLAG_SUSPENDED` detection, a new "Suspended" pill, one-tap unsuspend restore, and shortcut wake/re-archive support.
