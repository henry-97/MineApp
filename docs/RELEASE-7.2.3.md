# Mine App 7.2.3

Android 7.0+ · versionCode 427 · 2026-12-30

## 更新内容

- 修复无线 ADB 已连接，设置页却仍提示配对的问题。切回本机 ADB 后，仍会显示无线配对状态。
- 已配对的设备可直接重连。重复点击已连接的无线通道会保留当前连接。
- 调整无线配对时的界面读取时机，减少卡顿。返回应用时合并重复的列表刷新。
- 简化归档确认提示，说明还原后数据和登录状态可能发生的变化。

更新公开词典和查询独家规则需要 7.2.3（427）或更高版本。

## What changed

- Fixed a pairing prompt that could remain after wireless ADB connected. Settings now shows the saved pairing when local ADB takes over.
- Reconnect using an existing pairing. Tapping an active wireless connection no longer disconnects it.
- Reduced pauses during pairing and combined duplicate app list refreshes when returning from Settings.
- Simplified the archive confirmation to explain what happens to data and sign-in status after restoration.

Dictionary updates and exclusive rule lookups require 7.2.3 (427) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.3.apk | 345,506 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.3-multi.apk | 357,794 B |

## SHA-256

```text
9d91a25dc187e50d2ce127379b64cfdbcc1ee28345f37c6ad5436fc3fd1ff17d  MineApp-7.2.3.apk
54d90dd7e52dc3f979337f2450a52db25067824099aaab3e15c94bfaf5b509b3  MineApp-7.2.3-multi.apk
```
