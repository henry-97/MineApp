# Mine App 7.2.2

Android 7.0+ · versionCode 424 · 2026-12-30

## 更新内容

- 修复部分应用在首页显示已限制，但备份和分享名单仍为零的问题。恢复时可选择是否对缺少完整记录的应用执行标准限制。请重新备份，旧文件中缺失的条目无法自动补回。
- 点「限制」后会尝试可用的后台运行、后台执行、前台服务和唤醒锁权限。共享身份的组件按选中的包处理，不对整个 UID 写入。已确认至少一项生效时，首页统一显示「已限制」，具体范围可在权限详情查看。
- 对识别为启动关键或受保护的组件禁用归档。手动限制系统组件仍可能影响通知、来电、同步和系统功能，请谨慎选择。系统可能保留部分豁免。
- 改进桌面遍历，逐页核对翻页结果，兼容更多图标控件。规则更新区域默认展开，并记住手动收起或展开的选择。
- 为 EBG-AN00 增加分段放电采样。在系统缺少满充容量时，用三次读数估算电池健康度。数据不一致时不显示百分比。

公开词典更新和独家规则查询需要 7.2.2（424）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- Fixed backups and shared lists missing restricted apps shown on Home. On restore, choose whether to apply standard limits to apps without a complete record. Make a new backup to capture entries missing from old files.
- Restrict now tries the available controls for background activity, background execution, foreground services and wake locks. Shared-UID components are handled by package. Home shows Restricted when at least one change is verified. See Permissions for the details.
- Archiving is blocked for recognized critical and protected components. Manually restricting system components can disrupt calls, notifications, sync or other system functions. Android may retain exemptions.
- Home screen indexing verifies page changes and recognizes more icon layouts. The rule update panel opens by default and remembers your choice.
- On EBG-AN00 devices without full-charge data, three discharge samples can estimate battery health. Inconsistent readings are excluded.

Dictionary updates and exclusive rule lookups require 7.2.2 (424) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.2.apk | 341,410 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.2-multi.apk | 353,698 B |

## SHA-256

```text
673508c5be57e91d3f53e5e7fe25e7695d08717b4390376dba46462cc3e56de5  MineApp-7.2.2.apk
45771940d54c92c37847eaffaa2512219000fcc88fb31e2c6f65282d14534f14  MineApp-7.2.2-multi.apk
```
