# Mine App 7.3.8

Android 7.0+ · versionCode 468 · 2027-01-02

## 更新内容

- 修复部分 HyperOS 设备耗电排行百分比超过 100% 的问题，正确解析科学计数法容量数据。
- 取消首次扫描观察到的系统限制自动补做，只自动维护用户在本版明确设置且仍有效的记录；更新后不再补回未设置的默认限制。
- 修复权限设置冲突：新增“清除旧策略记录并重新核验”，只清理 MineApp 本地旧记录，不修改系统设置。
- 共享 UID 应用在无法确认隔离时直接显示为只读并说明原因；补齐具体失败提示、回滚校验和诊断日志。

更新公开词典和查询独家规则需要 7.3.8（468）或更高版本。

## What changed

- Fixed battery-usage percentages exceeding 100% on some HyperOS devices by parsing scientific-notation capacity data correctly.
- Removed automatic recovery of first-scan observed restrictions. Only valid restrictions explicitly set by the user in this edition are maintained automatically, so updates no longer restore unreviewed default limits.
- Fixed permission-setting conflicts with Clear old policy record and recheck, which removes only MineApp's local record without changing system settings.
- Shared-UID apps now show read-only controls with a clear reason when isolation cannot be verified; failure messages, rollback checks and diagnostics were improved.

Dictionary updates and exclusive rule lookups require 7.3.8 (468) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.8.apk | 365,789 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.8-multi.apk | 378,077 B |

## SHA-256

```text
05b4cc82665e7b0f6731134b90a4125a4a4f42406ec4ecc9297316f03139611c  MineApp-7.3.8.apk
7ff7439f1ba10058ecc43d126010073c7e4022281d3a1a4c64ab2bfc8916bc2f  MineApp-7.3.8-multi.apk
```
