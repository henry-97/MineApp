# Mine App 7.3.7

Android 7.0+ · versionCode 467 · 2027-01-02

## 更新内容

- 修复大文件夹在初始化应用查找、定位和滑动扫描时可能点到内部应用的问题；改为打开文件夹节点本身，避免误启动内部应用。
- 修复部分 MIUI 14 设备打开文件夹后仍被判定“文件夹没打开”，导致应用查找索引无法完成的问题。
- 改进常驻通知与管理通道状态判断：复用全部可用连接，并在后台显示“等待管理通道”前尝试静默重连本地 ADB 通道。

更新公开词典和查询独家规则需要 7.3.7（467）或更高版本。

## What changed

- Fixed large folders sometimes opening an inner app instead of the folder during app lookup indexing, locating, or swipe scanning. Folder nodes are now opened directly and inner apps are not launched by mistake.
- Fixed app lookup indexing on some MIUI 14 devices that kept reporting an opened folder as unavailable and stopped before completion.
- Improved the ongoing notification and management-channel check: reuse all active transports and try a quiet local ADB reconnect before showing “Waiting for management channel”.

Dictionary updates and exclusive rule lookups require 7.3.7 (467) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.3.7.apk | 365,789 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.3.7-multi.apk | 378,077 B |

## SHA-256

```text
0caf030bdae14e70bb326299b55e63de20f423ffe6901b33ae0cbe715f857f22  MineApp-7.3.7.apk
d7d7303117f5f4d210be07e48b528dea6ef1d95bc6ca2ef88adf118d4701d078  MineApp-7.3.7-multi.apk
```
