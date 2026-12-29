# Mine App 7.2

Android 7.0+ · versionCode 414 · 2026-12-29

## 更新内容

- 首页和「性能调优」共用一个性能模式开关。点一下就能开启或关闭，取消二次确认，无需跳转到系统设置。
- 经典版和多通道版都会根据设备和当前管理通道选择可用方式，并核对执行结果。系统拒绝或无法确认时会提示。
- 支持短时增强的设备可在应用启动或切回前台时按需提速。系统已经提速时优先让系统调度，息屏、低电量或温控保护时暂停增强。
- 新增超时恢复和双版本互斥保护。建议同时限制不需要常驻的应用，减少后台唤醒、联网和刷新。

公开词典更新和独家规则查询需要 7.2（414）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- The home screen and Performance tuning share one switch. Tap once to turn performance mode on or off without a confirmation dialog or a trip to system settings.
- Classic and Multi-Channel select an available method based on the device and management channel. Mine App checks the result and reports changes it cannot confirm.
- On compatible devices, a short boost can help when an app launches or returns to the foreground. System boosts take priority. Screen off, low battery and thermal protection pause the boost.
- A timeout helps restore the prior frequency limit. Only one edition can boost at a time. Restrict apps that do not need to stay active to reduce background wakeups, network use and refreshes.

Dictionary updates and exclusive rule lookups require 7.2 (414) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.apk | 333,218 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2-multi.apk | 345,506 B |

## SHA-256

```text
3d606e5406ceb3ca5a8195403fb5b6002521d223f5fc3bc1bb9e2b7213f03123  MineApp-7.2.apk
af501a15a1d11f5425e7e0e3b8257169de5aed58c48b23927cccfc019a6b1312  MineApp-7.2-multi.apk
```
