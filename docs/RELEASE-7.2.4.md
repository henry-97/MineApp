# Mine App 7.2.4

Android 7.0+ · versionCode 432 · 2026-12-30

## 更新内容

- 加快冷启动。先显示应用列表，再在后台补齐名称和归档信息。首次加载或系统更新后，个别应用可能短暂显示包名。
- 复用已核验的应用名称和桌面入口，减少重复查询。错开无障碍恢复与首屏加载，执行管理操作时仍会核对应用身份。
- 覆盖升级时沿用兼容的电池健康校准基准，重复读取同一个满充容量不再反复加权。暂时缺少读数时，详情页会标注上次有效结果，最多保留 7 天。

更新公开词典和查询独家规则需要 7.2.4（432）或更高版本。

## What changed

- The app list opens sooner. Names and archive details load in the background. Some package names may appear briefly on first use or after a system update.
- Mine App reuses verified names and launcher details and staggers accessibility recovery during startup. Management actions still check app identity.
- In-place updates keep compatible battery health calibration data. Repeated readings of the same full capacity no longer skew the estimate. If a reading is unavailable, the details page identifies the last saved result for up to seven days.

Dictionary updates and exclusive rule lookups require 7.2.4 (432) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.4.apk | 349,602 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.4-multi.apk | 361,890 B |

## SHA-256

```text
aaf4dd791191cc873899f08c0a39554716d11bfd0f3a81b562b1884ad357b5bf  MineApp-7.2.4.apk
283a4c316a5d39bf114746c839f60572f74eddd0e855f58f949f8371ebd7ef0a  MineApp-7.2.4-multi.apk
```
