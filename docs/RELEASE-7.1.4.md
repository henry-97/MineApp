# Mine App 7.1.4

Android 7.0+ · versionCode 404 · 2026-12-29

## 更新内容

- 在「规则与权限 → 系统优化」中一键体检。156 条本地规则按包名识别推广、统计、诊断和运营商组件，并结合系统身份、共享 UID 和使用状态筛选建议。体检本身不会更改应用。
- 只有「可管」和「进阶」档位可以进入体检归档名单。「谨慎」与「红线」最多建议手动限制后台，每周任务跳过这两档。档位未确认或涉及关键系统功能时保留。执行前会重新核对。
- 可逐项勾选或确认后全部优化。体检与列表共用归档、限制和还原流程，按相同顺序选择归档层级，停用失败时可尝试移除符合条件的预装应用的当前用户实例，最后可尝试暂停。报告会显示实际生效的层级。
- 移除用户实例前记录原有省电白名单，还原时核对身份并尝试恢复。移除用户实例会请求保留数据，但还原后部分权限或设置仍可能变化。限制后台可能延迟通知。
- 每周自动体检与优化默认关闭。启用后仅按本机已保存的规则执行停用或限制，跳过排除项，不自动移除用户实例、强停或暂停。体检过程不上传应用列表，不下载规则。
- 改善部分系统对应用列表可见性限制的处理。管理通道未就绪时单列暂未判断的项目。AndVM 增加原生只读体检页。

公开词典更新和独家规则查询需要 7.1.4（404）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- Open Rules & Perms → Optimize to check your device. The check uses 156 local rules and considers system roles, shared UIDs and activity. Scanning alone changes nothing.
- Only Safe and Advanced apps qualify for archiving in a check. Higher-risk apps can receive at most a manual background limit. Weekly checks skip both higher tiers. Unrated and essential components are preserved. Eligibility is verified again before applying changes.
- Select individual items or confirm all eligible suggestions. The check and the app list share the same four archive tiers, background controls and restore actions. If disabling fails, it can remove eligible preloads for the current user or suspend them. The report shows the tier used.
- MineApp records battery exemptions before per-user removal and attempts to restore them after verifying app identity. Removal requests data retention, but some permissions or settings may change. Background limits may delay notifications.
- Weekly checks and optimization are off by default. When enabled, they only disable or restrict eligible apps and respect exclusions. They never remove, force-stop or suspend apps. Checks use saved rules without uploading the app list or downloading rules.
- Improved detection when the system returns an incomplete app list. Items that need a working management channel are shown separately. AndVM has a native read-only check screen.

Dictionary updates and exclusive rule lookups require 7.1.4 (404) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.1.4.apk | 316,834 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.1.4-multi.apk | 329,122 B |

## SHA-256

```text
cde5ed21c86d9e8340bbf8b59581ea03de1a43051c62ce1aa30f9da54e57a03f  MineApp-7.1.4.apk
90eec8e34419cbd1e27cd47f17fd3f9c1ab5f38a63b99cb8e0f9cf53e9f6d4dc  MineApp-7.1.4-multi.apk
```
