# Mine App 7.3.5

Android 7.0+ · versionCode 465 · 2026-12-31

## 更新内容

- 优化应用列表刷新，按需读取归档和限制状态，减少部分手机刷新时的整机卡顿。
- 常驻通知复用首页统计，后台不再重复扫描应用列表。修复重复启动常驻服务时可能出现的闪退。
- 延后 AOT 状态同步，减少短时间内重复查询。
- 性能调优中的电源模式只保留「性能模式」。省电和均衡模式可在系统中切换。

更新公开词典和查询独家规则需要 7.3.5（465）或更高版本。

## What changed

- Refresh the app list with targeted checks for archived and restricted apps to reduce system-wide freezes on affected phones.
- The ongoing notification reuses totals from the home screen. Fixed a crash when the status service started more than once.
- Deferred AOT status checks and reduced repeated queries.
- Performance mode is now the only power mode in the tuning panel. Use system controls for battery saver and balanced modes.

Dictionary updates and exclusive rule lookups require 7.3.5 (465) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.5.apk | 370,082 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.5-multi.apk | 382,370 B |

## SHA-256

```text
014a2647dd8283618c930628c0d811eb4dc7a7523b67a5f5762e69bce6610841  MineApp-7.3.5.apk
47b96b8ef14d53803b2aa4a191b2a4cca94e6cd7af9dda6d0e117cb446aab652  MineApp-7.3.5-multi.apk
```
