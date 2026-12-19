# MineApp 6.6.5

版本：`6.6.5` / `versionCode 365`

## 变更

- 修复 Android 17 / HyperOS 4 上 `pm list packages` 的 PTY 输出可能丢失正文、却仍保留结束标记，导致应用列表只剩少量条目甚至 1 个的问题。
- 包名快照改由设备端统计真实 `package:` 行数和字节数，并把退出码、行数、字节数一起写入结束标记；客户端仅在退出码为 0、行数一致、字节数一致且通过最小行数保护时接受结果。
- PTY 返回结果不完整时，第二轮自动改用 `shell,raw:` 管道重试；仍不完整时直接报错并保留已有列表，绝不把残缺快照当全量，也不再用异常快照覆盖离线安全词典。
- 忽略少于 8 条的异常离线安全词典缓存，避免旧的 1 条缓存继续显示；批量包名快照同样受最小行数保护。
- 保留 6.6.3 的性能调优文案、6.6.2 的列表刷新稳定性，以及 GitHub Releases 优先、失败或超时自动切官网直链的更新策略。

## APK

```text
MineApp-6.6.5.apk
size: 218047
sha256: 62c78384db98ffe633feb71f75e0b522a75bd4ca0626ebd1c1348da3e62cf302

MineApp-6.6.5-multi.apk
size: 234431
sha256: 78e212ce7b0a3e8b2dab81974bd46b2a9591e09e04a8c4be6bf0927b05ccac4d
```

## 验证

- 双版本 `aapt2 dump badging`：`versionCode 365 / 6.6.5`；
- 双版本 `apksigner verify`：v2 / v3 签名通过；
- JS 接口检查（69 项）和生成后前端语法检查通过；
- `PkgSnapshotParse` 5 项回归测试通过：完整快照、缺少结束标记、非零退出码、损坏标记、正文截断；
- Android 14 模拟器：最终经典版与多通道版均安装并启动成功；经典版界面底部显示 `Total 230`，日志确认 `--user 0` 快照 `231/231` 行、`10076/10076` 字节，禁用列表 `1/1` 行、`24/24` 字节；多通道版四项快照同样通过；
- 公开词典 v2 meta 最低版本同步为 `6.6.5 / 365`，词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.5 fixes Android 17 / HyperOS 4 package-list truncation where a PTY response could lose its body while retaining the end marker. Device-computed package-row and byte counts are now verified, with an automatic `shell,raw:` retry and fail-safe handling that preserves the existing list. It also ignores implausibly small offline safety-dictionary caches and retains the 6.6.3 tuning copy, 6.6.2 refresh stability, and GitHub-first update policy with official-site fallback.
