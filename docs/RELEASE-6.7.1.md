# MineApp 6.7.1

版本：`6.7.1` / `versionCode 371`

## 变更

- **修复 L2/L3 系统应用归档后刷新丢失「系统」标签**：`buildList()` 与 `batch("freeze")` 拉取系统包清单改用 `pm list packages -s -u --user 0`，L2/L3 对当前用户卸载的系统应用在刷新列表后仍准确保留蓝色「系统」标签；
- **加固批量还原快照兜底**：`batch("unfreeze")` 将 `active`、`disabled`、`suspended` 三份状态快照改为独立容错读取，且 `doOne("unfreeze")` 在任一快照缺失或状态滞后时自动退回单包权威探针（`isPkgInstalledForUser0` / `isPkgDisabledForUser0` / `isPkgSuspendedForUser0`），并在 `install-existing` 后自动清理残留禁用或暂停态，避免快照偶发异常导致误报还原成功；
- **完善 L3/L4 建标唤醒与自动重归档闭环**：
  - `wakeTempArchived()` 合并为单次 shell 探测 `disabled` / `active` / `User 0: suspended=true`，支持「禁用 + 暂停」等复合归档态一键逐层解封；
  - 持久化记录非默认归档层级（`archive_tier_map`）：L3 Binder 卸载的应用在快捷方式退台重归档时直接走 `binder` 模式直达 L3，省去一次必败的 L2 探测；
  - 修复 `ArchiveShortcut.WatchEntry.mode` 不可变问题，监控项重复唤醒时同步刷新最新归档模式；
- **加固 L4「已暂停」列表检出自愈兜底**：`getSuspended()` 保持正常设备 0 shell 开销，若本应用记录的 L4 暂停包在本地 `PackageManager` 未检出，单包 shell 复核发现实为 `suspended=true`（ROM 隐藏 `FLAG_SUSPENDED`）时自动切换至 `dumpsys` 权威读取，外部已还原的陈旧记录则自动清理；
- 保留 6.7 的跨系统四级自动升级归档（`L1 → L2 → L3 → L4`）与 6.6.9 电池设计容量持久化修复。

## APK

```text
MineApp-6.7.1.apk
size: 226239
sha256: d4a72fb3f09e8fdae4db5b4cec1a85d3588aeba2a738fd7d414cf088ebe587fb

MineApp-6.7.1-multi.apk
size: 242623
sha256: ea8b8eb98ff3544b8e2ab22acd9306e0776671457a74a355440c8bdb57136484
```

## 验证

- 双版本 `aapt2 dump badging` 均为 `versionCode 371 / 6.7.1`，`apksigner verify` v2 / v3 通过；0 个原生 `.so`，各 16 个 APK 条目；`check_js_iface.py`（70 个 JS 接口）、`node --check` 与 `dexdump` 审计全部通过；
- AOSP Android 17 真机（`4f8b02f3`）全链路闭环实测：
  - `AdbService` 日志确认使用 `pm list packages -s -u --user 0`；
  - L4 暂停应用（`com.mi.global.shop`）列表准确显示「已暂停」→ 点「建标」呼出系统「添加到主屏幕」镂空锁头图标 → `LaunchProxyActivity` 唤醒解封并拉起前台（`mode=suspend`）→ 回桌面 30 秒倒计时结束后严格走 `step=suspend-user0 ok=true` 自动重暂停（零误触 L1/L2）；
  - 人工构造「L1 禁用 + L4 暂停」复合态 → 快捷方式一次唤醒同时清掉双层状态并拉起前台（`mode=disable`），30 秒退台自动按 L1 重归档；
- HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17 / Shell `UID=2000`）安装 `6.7.1` 双包实测：L3 `BinderUninstaller` 卸载 `com.android.browser` 后，`pm list packages -s -u --user 0` 准确命中该系统包，`install-existing` 完整还原；双端 `logcat -b crash` 均为 0 条；
- 公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步为 `6.7.1 / 371`，公开词典内容与 gzip 哈希未变。

## English summary

MineApp 6.7.1 hardens refresh visibility, restore reliability, and archive-shortcut round-trips across all four archive tiers (`L1–L4`): `buildList()` and `batch("freeze")` now query `pm list packages -s -u --user 0` so L2/L3 uninstalled system apps keep their "System" badge after refresh; `batch("unfreeze")` isolates snapshot fetches with per-package authoritative fallbacks and post-`install-existing` cleanup; `wakeTempArchived()` probes disabled/active/suspended in one shell call to cleanly lift compound archive states, updates `WatchEntry.mode` on re-wake, and remembers L3 (`binder`) tiers so shortcut re-archiving jumps straight to Binder delete without a wasted L2 attempt; and `getSuspended()` adds zero-overhead self-healing fallback to `dumpsys` if an OEM strips `FLAG_SUSPENDED` from local `PackageManager`.
