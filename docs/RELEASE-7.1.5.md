# Mine App 7.1.5

Android 7.0+ · versionCode 405 · 2026-12-29

## 更新内容

- 系统体检优先复用首页最近核实的已安装应用清单，减少重复查询。清单过期后，体检会通过当前管理通道重新读取。
- 系统返回的列表有遗漏时，体检会按本机规则自动补查。补齐后不再提示。确实无法核实的项目会跳过，并在报告底部显示数量。
- 无法读取应用列表时，可直接打开「应用信息」检查权限。升级后请重新体检一次，生成新版报告。
- 经典版和多通道版同步更新。仅「可管」和「进阶」可进入体检归档建议。「谨慎」和「红线」最多建议手动限制后台，关键系统组件继续保留。

公开词典更新和独家规则查询需要 7.1.5（405）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- System checks reuse the recent list of installed apps from the home screen. When it expires, Mine App reads a fresh list through the selected management channel.
- If Android returns an incomplete list, the check uses local rules to look up missing apps. Successful lookups stay silent. The report shows how many checks had to be skipped.
- If the list is unavailable, open App info to review permissions. Run a new check after upgrading to refresh the report.
- Both editions keep the existing protections. Only Safe and Advanced apps qualify for archive suggestions. Higher-risk apps may receive a manual background limit at most. Essential system components stay protected.

Dictionary updates and exclusive rule lookups require 7.1.5 (405) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.1.5.apk | 316,834 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.1.5-multi.apk | 329,122 B |

## SHA-256

```text
dc319909219fc18816cec20fecd9639a70bb2ba45fc6d1abcdf25be6c595f9d1  MineApp-7.1.5.apk
1926befcc03e1149e88819f8c4500a92fe0e339e74a3643becdd992c8903cf08  MineApp-7.1.5-multi.apk
```
