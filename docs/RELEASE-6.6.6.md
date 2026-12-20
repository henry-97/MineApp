# MineApp 6.6.6

版本：`6.6.6` / `versionCode 366`

## 变更

- 修复 HyperOS 4 / Android 17 上 legacy ADB shell 多行输出被截断为最后一行的根因：6.6.5 的完整性校验会把残缺快照判为失败，界面随之持续提示“恢复本地 ADB / 调试未连接”；现在改为可靠取回完整输出。
- Android 11+ 的一次性 ADB 命令改用 `shell,v2,raw:`，由 adbd 分帧返回 stdout / stderr / 退出码；包名列表、电池、内存、限制统计等所有 shell 取数共用该通道。无线模式的小命令继续使用常驻 PTY。
- 包名快照继续由设备端统计真实 `package:` 行数和字节数，并按 `v2 → legacy raw → legacy PTY` 三路交叉验证；只有三路都失败时才用本机 `PackageManager` 兜底（模拟器实测行数与系统命令完全一致）。
- 旧 Android 或 shell v2 无法打开时安全回退 legacy；写命令不会在已经执行后盲目重试。
- 保留 6.6.5 的异常词典缓存保护、6.6.3 的性能调优文案、6.6.2 的刷新稳定性，以及 GitHub Releases 优先、失败或超时自动切官网直链的更新策略。

## APK

```text
MineApp-6.6.6.apk
size: 218047
sha256: 56bcdd3cfc39385de5ff7ad8ecceabe303fdaa5d9dd0c3998946558c5d43f047

MineApp-6.6.6-multi.apk
size: 234431
sha256: ff2b1e6a4804b43418d798459c8399197728f016fc0eb9a6513cd31c0486a6e8
```

## 验证

- 双版本 `aapt2 dump badging`：`versionCode 366 / 6.6.6`；
- 双版本 `apksigner verify`：v2 / v3 签名通过，0 个原生 `.so`，16 个 APK 条目；
- JS 接口检查（69 项）和生成后前端语法检查通过；
- shell v2 帧解析单元测试 6 项、`PkgSnapshotParse` 回归测试 5 项通过；
- Android 14 模拟器，经典版与多通道版均通过：`mode=v2 rows=230/230`、`-u 231/231`、`-s 223/223`、`-d 1/1`，全部 `v2rc=0 err=0`；经典版界面显示 `Total 230`、RAM `1.2/2.9G`、电池统计、`2 archived · 3 restricted`，无“调试未连接”横幅；
- 本机 `PackageManager` 兜底单独验证通过，四组行数与系统命令一致（230 / 231 / 223 / 1）；
- 公开词典 v2 meta 最低版本同步为 `6.6.6 / 366`，公开词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.6 fixes the root cause behind the 6.6.5 "restore local ADB / debugging not connected" loop on HyperOS 4 / Android 17: legacy ADB shell output could be truncated to the final line. On Android 11+, one-shot commands now use structured `shell,v2,raw:` frames for stdout, stderr, and exit codes across package snapshots, battery, memory, and restriction statistics; wireless small commands keep using the persistent PTY. Package snapshots retain device-side row/byte checks with v2, legacy raw, legacy PTY, and native `PackageManager` fallbacks. The 6.6.5 corrupt-cache protection, 6.6.3 tuning copy, 6.6.2 refresh stability, and GitHub-first update policy with official-site fallback are retained.
