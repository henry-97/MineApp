# Mine App 7.3.6

Android 7.0+ · versionCode 466 · 2026-12-31

## 更新内容

- 修复部分应用点击解限后仍留在「已限制」列表的问题。
- 重新安装 Mine App 或切换版本后，即使没有原值记录，也可解除系统能确认的后台限制。有原值记录时优先按原值还原。
- 只对选中的应用补查权限，不增加后台扫描。共享系统身份的应用只处理可单独设置的项目。

更新公开词典和查询独家规则需要 7.3.6（466）或更高版本。

## What changed

- Fixed an issue that left some apps in the restricted list after tapping Unrestrict.
- After reinstalling Mine App or switching editions, you can lift confirmed background restrictions even without a saved record. Saved settings take priority when available.
- Extra permission checks run only for selected apps. No new background scans. For apps sharing a system identity, changes stay within the selected package.

Dictionary updates and exclusive rule lookups require 7.3.6 (466) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.6.apk | 370,082 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.6-multi.apk | 382,370 B |

## SHA-256

```text
7e592e83e3e9881e591549adf8e8cf2db200452543f649579f4e21fb29301540  MineApp-7.3.6.apk
965f63bbe7173e201ce56c5e5785bdb63dcde2b628836bbb5a433a542086b845  MineApp-7.3.6-multi.apk
```
