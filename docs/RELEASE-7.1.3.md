# Mine App 7.1.3

Android 7.0+ · versionCode 394 · 2026-12-28

## 更新内容

- 修复部分已受限应用无法点击「解限」的问题。有原值记录时按记录还原。没有记录时，确认一次后只将明确受限的后台运行项恢复为设备报告的默认值。
- 应用列表按当前检测到的后台限制计数，不再把旧记录单独算作受限。列表不再显示「系统已有」和「历史待核实」。
- 限制后由应用自动检查结果。系统读数延迟时只重读一次，不重复下发操作。取消复核弹窗，改用短提示说明执行结果。

共享 UID、权限冲突或无法确认默认值时，解限会引导至系统应用详情。批量操作只打开首个无法处理的应用。公开词典更新与独家规则查询要求 7.1.3（394）或更高版本。

## What changed

- Unrestrict is now available for apps with detected background limits even without a saved baseline. After confirmation, Mine App restores saved values where available and otherwise resets only confirmed background blocks to device-reported defaults.
- The list counts detected background restrictions. Old records alone no longer increase the count. Source and history labels have been removed from the list.
- Mine App checks results automatically and reads delayed settings once more without repeating writes. A brief status message replaces the review dialog.

If a shared UID, conflicting settings or an unknown default prevents a safe reset, Mine App opens app info for the first affected app in the batch. Dictionary updates and exclusive rule lookups require 7.1.3 (394) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | `MineApp-7.1.3.apk` | 292,258 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | `MineApp-7.1.3-multi.apk` | 304,546 B |

## SHA-256

```text
776f73e5d801ce26bcb5b3a60b7ece0f7be16abc44aac46f8e8029f8f6760713  MineApp-7.1.3.apk
a359df795ed8fd14d56d891526f650968017003fce2f9d4c45f3bb305db9c7f2  MineApp-7.1.3-multi.apk
```
