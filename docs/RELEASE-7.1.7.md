# Mine App 7.1.7

Android 7.0+ · versionCode 410 · 2026-12-29

## 更新内容

- 电池健康度优先采用系统报告的百分比，并兼容更多满充容量读数。补充荣耀 30 Pro（EBG-AN00）和 vivo X200 Pro（V2405A）的设计容量，保留手动设置。
- 缺少满充容量时，符合条件的设备会在本机对比不同电量下的电荷计数。看到「采样中」后，正常使用至电量变化至少 20 个百分点，再刷新应用列表。读数不可靠时显示原因，并提供系统电池设置入口。
- 开启重启自恢复后，每个版本每次开机最多主动开启一次无线调试。需要系统确认时，请核对当前 WLAN。即使应用重新启动也不会反复请求，仍可手动重试。
- 性能模式按系统能力显示。支持直接切换的 MIUI 和 HyperOS 设备会回读设置，无法确认时提示检查。其他设备提供系统设置入口，部分 vivo 设备可直达电池页，BOOST 由用户在系统中切换。

公开词典更新和独家规则查询需要 7.1.7（410）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- Battery health now uses the system percentage when available and recognizes more full-charge readings. Added design capacities for Honor 30 Pro (EBG-AN00) and vivo X200 Pro (V2405A). Your manual setting still takes priority.
- If full-charge data is unavailable, eligible devices compare charge readings locally. While collecting samples, use the phone normally and refresh the app list after a change of at least 20 percentage points. Unreliable readings get an explanation and a shortcut to system battery settings.
- With recovery enabled, each edition automatically turns on wireless debugging at most once per boot. Check the network before approving a system prompt. App restarts do not repeat the request. You can still retry manually.
- Supported MIUI and HyperOS devices now check performance settings after a change and flag unconfirmed results. Other devices offer a shortcut to system settings. On supported vivo phones, open the battery page and switch BOOST there.

Dictionary updates and exclusive rule lookups require 7.1.7 (410) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.1.7.apk | 325,026 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.1.7-multi.apk | 337,314 B |

## SHA-256

```text
4c1b3bf52206ad4311f1b1fd0feecccbe084188dfe37b4ff8d4684c21ecd18bc  MineApp-7.1.7.apk
41af59775bd84597f6dc4783381e0e85d717b058a1b4fde5c25301cc3fbd7e83  MineApp-7.1.7-multi.apk
```
