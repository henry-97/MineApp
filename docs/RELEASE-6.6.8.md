# MineApp 6.6.8

版本：`6.6.8` / `versionCode 368`

## 变更

- 补齐归档 / 还原写命令诊断：`freeze` 与 `unfreeze` 现在逐包记录执行命令、实际通道、`v2rc`、独立 `stdout` / `stderr` 长度与安全截断摘要，以及最终判定路径；
- `freeze` 记录 `pm disable-user --user 0` 的结果；失败后记录回退的 `pm uninstall --user 0` 的结果，不再只留下“归档失败”而看不到原始返回；
- `unfreeze` 记录 `pm enable` 或 `cmd package install-existing` 的原始返回与判定；
- 每个归档 / 还原批次结束后，再读取一次 disabled / active 状态，逐包输出 `verdict / disabled / active / archived / restored / match` 复核日志；
- 保留原有成功判定逻辑，不改变归档策略；本次只补可定位性，便于确认 HyperOS 4 是拒绝执行还是返回文案与预期不一致；
- 保留 6.6.7 的索引 / 定位诊断覆盖与 6.6.6 的 ADB shell v2 传输。

## APK

```text
MineApp-6.6.8.apk
size: 222143
sha256: 23bc4b4098bdcf9ce4f35146f4741e8ff5cbab303eda6e801b3d4f522a78f4e1

MineApp-6.6.8-multi.apk
size: 238527
sha256: 73bc8517964809d97c53c3e440e61578d27de9dcb0571037e6480cc34364c99a
```

## 验证

- 双版本 `aapt2 dump badging` 均为 `versionCode 368 / 6.6.8`，`apksigner verify` v2 / v3 通过；0 个原生 `.so`，各 16 个 APK 条目；
- `check_js_iface.py` 通过（70 个 JS 接口）；
- Android 14 模拟器实测归档与还原日志均输出完整字段：
  - 归档：`归档操作 action=freeze pkg=com.henry.appmanager.multi step=disable-user ok=true v2=true rc=0 outLen=60 errLen=0 ... out="Package com.henry.appmanager.multi new state: disabled-user" err=""`
  - 归档复核：`归档复核 action=freeze pkg=com.henry.appmanager.multi verdict=true disabled=true active=true archived=true restored=false match=true`
  - 还原：`归档操作 action=unfreeze pkg=com.henry.appmanager.multi step=enable ok=true v2=true rc=0 outLen=54 errLen=0 ... out="Package com.henry.appmanager.multi new state: enabled" err=""`
  - 还原复核：`归档复核 action=unfreeze pkg=com.henry.appmanager.multi verdict=true disabled=false active=true archived=false restored=true match=true`
- 日志导出仍采集本应用 UID 最近 1500 行 logcat，上述 `AdbService` 诊断行会自动进入导出文件；
- 公开词典 v2 meta 最低版本同步为 `6.6.8 / 368`，公开词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.8 adds per-package diagnostics for archive and restore commands. For both `freeze` and `unfreeze`, `AdbService` now logs the command, channel, v2 exit code, separate stdout/stderr lengths and safely truncated snippets, the fallback path, and the final verdict. After each archive/restore batch it re-reads disabled and active package state and emits a per-package `verdict / disabled / active / archived / restored / match` verification line. Existing archive decision logic is unchanged; this release adds visibility so HyperOS 4 rejections and unexpected PM response wording can be distinguished. The 6.6.7 index/location diagnostics and 6.6.6 ADB shell v2 transport remain in place.
