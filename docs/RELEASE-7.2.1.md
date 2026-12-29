# Mine App 7.2.1

Android 7.0+ · versionCode 417 · 2026-12-30

## 更新内容

- 经典版和多通道版在重启后会先尝试复用已授权的本机 ADB 通道。连接可用时，直接验证管理能力，减少等待。
- 需要无线恢复时，Android 12 及以上优先申请加急任务。系统不支持或拒绝加急时，自动改用普通后台任务。
- 等待 WLAN 稳定后再恢复。两版同时安装时协调使用无线调试，减少重复开启。临时无线调试关闭后再次查包，确认管理通道仍然可用。
- 系统反复关闭无线调试时，可在「性能调优 → 重启自恢复 ADB」选择「仅静默恢复」。此模式只复用已有通道。若系统要求重新确认，请先核对当前网络是否可信。

公开词典更新和独家规则查询需要 7.2.1（417）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- After a reboot, Classic and Multi-Channel first try an authorized local ADB connection. If available, Mine App checks that it can query packages immediately.
- When wireless recovery is needed, Mine App requests expedited scheduling on Android 12 and later. A regular background job handles recovery if expedited scheduling is unavailable or declined.
- Recovery waits for Wi-Fi to stabilize. When both editions are installed, they coordinate access to wireless debugging. Mine App checks package access again after turning off temporary wireless debugging.
- If Android keeps turning wireless debugging off, select Silent recovery only under Performance tuning → Auto-recover ADB. This mode reuses existing channels. If Android asks for confirmation, check that you trust the network first.

Dictionary updates and exclusive rule lookups require 7.2.1 (417) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.1.apk | 333,218 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.1-multi.apk | 345,506 B |

## SHA-256

```text
cabf00c413a75d8d56af6d36e0e25079489d03add5be552c1f516440f6940e3c  MineApp-7.2.1.apk
d739c8e1faed3993ec4a4dfa8073b820ac0028ec6a1abd0dd661984f56f5dea8  MineApp-7.2.1-multi.apk
```
