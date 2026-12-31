# Mine App 7.3.3

Android 7.0+ · versionCode 462 · 2026-12-31

## 更新内容

- 首页和权限页共用后台限制、回读与还原逻辑。改进部分机型限制后仍未生效、刷新时漏记受限应用的问题。
- 普通应用和系统应用按相同规则尝试可独立设置的后台项。包级操作未生效时，仅对确认独占的应用 UID 尝试补充限制。
- 修正精确闹钟默认状态显示。未声明相关权限的应用不再显示开关，已知固定允许的权限只读。设置未生效时不再提示已完成。

更新公开词典和查询独家规则需要 7.3.3（462）或更高版本。

## What changed

- Home and permission details now share background controls, verification and restore logic. Improved detection of restrictions after a refresh.
- The same rules cover user and system apps. If a package operation has no effect, additional controls are attempted only for a verified single-app UID.
- Improved exact alarm defaults. Apps without the permission declaration no longer show a switch. Known exemptions are read-only. Failed permission changes no longer show Done.

Dictionary updates and exclusive rule lookups require 7.3.3 (462) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.3.apk | 370,082 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.3-multi.apk | 382,370 B |

## SHA-256

```text
6d550406902e4a47c6aff20eed0b882a55d7ea3d262bf6bc40398a7f3f5ded70  MineApp-7.3.3.apk
81b010656bb635468a16468de6bbcd2a8b36b5a50c4cebadefe28feb6b0c031a  MineApp-7.3.3-multi.apk
```
