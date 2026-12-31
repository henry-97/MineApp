# Mine App 7.3.2

Android 7.0+ · versionCode 461 · 2026-12-31

## 更新内容

- 修复小米换机等应用标记为「可管」却无法归档的问题。手动归档「可管」「进阶」应用时，不再因系统身份或常驻标记直接拦截。
- 改进共享身份应用的后台限制。逐项尝试所选应用可单独设置的后台权限，解限时核对实际结果，减少同组应用造成的误判。
- 部分系统应用承担必要功能，归档或限制后可能影响相关服务。体检继续保护关键组件。

更新公开词典和查询独家规则需要 7.3.2（461）或更高版本。

## What changed

- Fixed archiving for Mi Mover and similar apps. Manual archiving of Manageable and Advanced apps no longer excludes a package just because it uses a system UID or is persistent.
- Improved package-specific background controls for shared UIDs. Mine App checks the selected package when removing limits so another app’s status does not mask the result.
- Archiving or restricting a system app can affect services that depend on it. System checkups still protect essential components.

Dictionary updates and exclusive rule lookups require 7.3.2 (461) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.2.apk | 365,986 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.2-multi.apk | 378,274 B |

## SHA-256

```text
8fe9f589301e3de90157137cd9cf9de87fbb5cde9fab0f1f6cf6b9492f134eee  MineApp-7.3.2.apk
c33dc9663ea20aad706cb3cc3f38c7a5ed159288b026c53acad37bceaa5531ef  MineApp-7.3.2-multi.apk
```
