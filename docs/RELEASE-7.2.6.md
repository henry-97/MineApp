# Mine App 7.2.6

Android 7.0+ · versionCode 441 · 2026-12-30

## 更新内容

- 修复其他工具解冻应用后，列表仍显示「已归档」的问题。手动刷新会重新读取系统状态，尚未核实的缓存标为「上次记录」。
- 区分已停用、按需启用、已暂停和临时唤醒，避免将普通停用项计入归档和归档备份。
- 经典版和多通道版可相互还原常规归档，也可尝试解除其他工具设置的标准停用和暂停。操作后核验结果，系统或管理员拒绝时提示仍未还原的应用。
- 合并短时间内的状态变化，通常只更新受影响的应用，不增加定时轮询。

更新公开词典和查询独家规则需要 7.2.6（441）或更高版本。

## What changed

- Fixed stale archive labels after another tool re-enabled an app. Refresh checks the current system state. Unverified entries are marked as cached.
- Separate labels distinguish disabled, on-demand, suspended and temporarily awake apps. Ordinary disabled entries no longer count toward archives or archive backups.
- Classic and Multi-Channel can restore standard archives made by either edition and try to undo standard disabling or suspension by other tools. Mine App checks the result and identifies apps still blocked by Android or an administrator.
- Nearby changes are grouped. Typically only the affected apps are checked, with no additional polling.

Dictionary updates and exclusive rule lookups require 7.2.6 (441) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.6.apk | 353,698 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.6-multi.apk | 365,986 B |

## SHA-256

```text
79c35cd2160a7bf2bfca853f115522c023091efa3eb17224870367f94ebc1848  MineApp-7.2.6.apk
32fa455e074771f7a953f9ad9035b2a7a55ea65122fb57d85ef603ffe5a4184e  MineApp-7.2.6-multi.apk
```
