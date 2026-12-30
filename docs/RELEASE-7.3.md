# Mine App 7.3

Android 7.0+ · versionCode 458 · 2026-12-31

## 更新内容

- 修复部分应用同时归档和受限时，备份限制数高于首页的问题。首页分组、计数、备份和分享共用一份应用清单。
- 同时归档和受限的应用只计入归档。备份仍保留其限制信息，读取旧备份也会去重，无需重做备份。
- 结束应用进程只更新运行信息，不再把该应用从当前清单中移除。

更新公开词典和查询独家规则需要 7.3（458）或更高版本。

## What changed

- Fixed inflated restriction counts in backups. Home groups, totals, saved backups and shared lists now use the same app list.
- An archived app with background restrictions counts once under Archived. The backup keeps both states. Older backups are deduplicated on import.
- Stopping an app now updates its running status without removing it from the current list.

Dictionary updates and exclusive rule lookups require 7.3 (458) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.apk | 365,986 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3-multi.apk | 378,274 B |

## SHA-256

```text
233b2a68df80b7d91e33348ad54adcb497e0db636fd26f3c9d81d22f537e9153  MineApp-7.3.apk
b580c5c9a49383d49eda110329b303aee349dc4cda58e2c6e82ff533508aa213  MineApp-7.3-multi.apk
```
