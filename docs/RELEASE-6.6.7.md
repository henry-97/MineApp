# MineApp 6.6.7

版本：`6.6.7` / `versionCode 367`

## 变更

- 补齐索引与定位诊断覆盖：`Bridge` 新增最近 300 条内存轨迹（`DIAG_RING`），`dbg()` 同时写入 `loc.log` 与内存环；日志导出新增 `Index` 状态头、`Index/Locate Breadcrumbs (Ring, Last 300)` 和最末 32 KB 的 `loc.log Tail`。
- 前端失败信息回传：新增 `jslog` JS bridge 与 `/api/jslog` 接口；索引构建的 `bridge_error`、`need_a11y`、`need_inject`、`unsupported`、`paused`、请求失败与 fetch 异常均写入 `BridgeJS`，导出日志时一并带出。
- 索引构建全过程可定位：记录等待选择 `needA11y`、`needInject`、`unsupportedDesktop`、`dumpHome 失败`、跳过页、文件夹失败以及完成/中断/暂停；异常保留完整堆栈，完成摘要包含 `path / done / count / added / total_pages / last_page / skipped_pages / failed_folders`。
- 暂停不再误报失败：`userLeft()` 改为返回 `{ok:true,done:false,paused:true,reason:"user_left"}`，用户离开页面时前端按“已暂停”处理，不再提示“索引建立失败”。

## APK

```text
MineApp-6.6.7.apk
size: 222143
sha256: 7239b9e26a20ec8466cf4c50161aa774a13179bc17ebd78fcc3389f55ff6467e

MineApp-6.6.7-multi.apk
size: 238527
sha256: dd691cea55edca68ac54ec8f878eb891096e3a6732d1efcd0b09dbe10645a2e9
```

## 验证

- 双版本 `aapt2 dump badging` 均为 `versionCode 367 / 6.6.7`，`apksigner verify` v2 / v3 通过；0 个原生 `.so`，各 16 个 APK 条目；
- `check_js_iface.py` 通过（70 个 JS 接口）；
- Android 14 模拟器安装经典版并执行索引构建，确认 `Bridge` 输出 `dumpHome 失败: 3 次均无有效 XML needPager=true`、`buildindex 文件夹失败: page=2/3`、`buildindex 完成: path=a11y done=true count=13 added=13 total_pages=3 last_page=3 skipped_pages=0 failed_folders=2 reason=partial_coverage`；
- 模拟器三击版本号导出 `mineapp_log.txt`（26276 字节），确认包含 `Index` 状态头、`Index/Locate Breadcrumbs (Ring, Last 300)` 与 `loc.log Tail (Last 32 KB)`，ring 与尾部均带 `dumpHome` / 文件夹失败轨迹；
- 公开词典 v2 meta 最低版本同步为 `6.6.7 / 367`，词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.7 expands diagnostics for index building and app locating. `Bridge` now keeps the latest 300 diagnostic entries in memory while continuing to write `loc.log`; exported logs include an `Index` status header, the memory ring breadcrumbs, and the final 32 KB of `loc.log`. Frontend-side build failures and fetch errors are sent back through `/api/jslog` to Java logging. Build-index diagnostics now record the waiting state, injection checks, desktop dump failures, skipped pages, folder failures, completion/interruption/pause details, full exception stacks, and a structured completion summary. When the user leaves the page, `userLeft()` now returns a paused response instead of an empty failure object, so the UI reports a pause rather than a build failure. Both APKs are versionCode 367 / 6.6.7 with v2/v3 signatures, 70 verified JS interfaces, and emulator-verified exported diagnostics.
