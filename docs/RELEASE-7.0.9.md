# Mine App 7.0.9

Android 7.0+ · versionCode 389 · 2026-12-27

## 更新内容

- 应用列表分阶段刷新。先显示应用名称、归档和限制状态，随后补齐内存、CPU、功耗和唤醒数据。顶部显示列表就绪和统计完成各自的耗时。
- 改进 Android 11 及以上的无线配对和重启自恢复。历史错误不再卡住开关。点击「性能调优」中的「重启自恢复 ADB」标题可展开详情、重新检测或复制脱敏摘要。两版独立配对，系统提示时请自行核对网络并确认。
- 限制应用前记录原设置。解限时只恢复 Mine App 改过且仍可核实的项目。原有权限、外部更改和缺少原值的旧记录不会被统一重置。点列表中的状态标签可查看详情。
- 修复异常回读和旧缓存导致的状态误报。刷新列表不再重新施加后台限制。自动连接只检查已有 ADB 授权，减少重复弹窗。

公开安全词典更新及独家规则在线查询要求 Mine App 7.0.9（389）或更高版本。升级时请选择与已安装应用相同的版本类型。

## What changed

- The app list now returns names, archive status and restrictions first. Memory, CPU, power and wakeup figures follow. The header shows separate timings for the list and the full refresh.
- Wireless pairing and ADB recovery on Android 11+ now distinguish past errors from current readiness. In Performance Tuning, tap Auto-recover ADB on reboot to expand the checks, retry verification or copy a redacted summary. Pair each edition separately and review network trust prompts on your device.
- Mine App records original settings before applying restrictions. Unrestrict restores only verified changes made by this edition. It preserves pre-existing rules and flags conflicts or missing records. Tap a status label for details.
- Fixed misleading results after incomplete checks and stale cache restores. Refreshing the list no longer reapplies restrictions. Automatic reconnects use existing ADB approvals to avoid repeated prompts.

Public dictionary updates and online exclusive rule lookups require Mine App 7.0.9 (389) or later. Install the same edition you already use.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | `MineApp-7.0.9.apk` | 284,066 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | `MineApp-7.0.9-multi.apk` | 296,354 B |

## SHA-256

```text
5024936ca81c29e947b743f64be15e943595e118ecb50d53d6247a87824ffbb0  MineApp-7.0.9.apk
0494832ef9018a4c5ea393ad6603740ac1a401cdb9331b653b0bf982144cb34b  MineApp-7.0.9-multi.apk
```
