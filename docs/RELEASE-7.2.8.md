# Mine App 7.2.8

Android 7.0+ · versionCode 455 · 2026-12-31

## 更新内容

- 修复部分机型退出再打开后性能模式开关复位的问题。更新后请先手动开启一次。兼容模式会记住选择并检查系统省电状态，Root 智能增强仍受会话和温控保护。
- 应用图标优先加载当前屏，再预加载上下各两屏。缩小首页电池、统计和性能模式文字。
- 点应用行内的「权限」即可调整剪贴板、粗略和精确定位、相机、麦克风及悬浮窗的访问限制。支持的项目可选禁止、仅前台、允许，实际范围受系统授权限制。
- 支持的设备可临时限制单个应用的传感器访问，减少摇一摇触发。该操作也会影响其他传感器功能，重启后失效。共享身份和无法验证的项目保留只读。

更新公开词典和查询独家规则需要 7.2.8（455）或更高版本。

## What changed

- Fixed a performance switch that reset after the app process exited on some devices. Turn it on once after updating. Compatibility mode remembers your choice and checks Battery Saver. Root boost retains its session and thermal safeguards.
- App icons load on the current screen first and preload two screens in both directions. Battery, statistics and performance labels use a smaller font.
- Tap Perms to manage clipboard, coarse and precise location, camera, microphone and overlay access. Supported operations offer Block, In use and Allow within existing Android permissions.
- On supported devices, temporarily block sensors for an app to reduce shake triggers. Other sensor features may be affected. The block resets on reboot. Shared identities and unverifiable controls remain read-only.

Dictionary updates and exclusive rule lookups require 7.2.8 (455) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.8.apk | 365,986 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.8-multi.apk | 378,274 B |

## SHA-256

```text
5d9d102119229d1342cdd9b6d8c46796c2233306a7ff924e5f5aa76d478a9229  MineApp-7.2.8.apk
f8c82b8c31a52508149e7dbe86a40b1773ea080866b90080a0f7e39cb2014179  MineApp-7.2.8-multi.apk
```
