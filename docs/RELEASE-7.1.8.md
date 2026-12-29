# Mine App 7.1.8

Android 7.0+ · versionCode 411 · 2026-12-29

## 更新内容

- 初始化应用查找时，先检查当前管理通道和模拟操作权限。通道未连接时，可前往系统设置开启 MineApp 无障碍服务，或先连接管理通道再使用经典查找。
- 修复连接失败时误报桌面不兼容的问题。读不到图标时提示重试，不再自动隐藏初始化引导。
- 只有成功保存非空索引后，才更新「上次完成」时间。重建中断或失败时保留原有完整索引，重复回调不会重复刷新。
- 减少触摸监听在通道断开后的无效重试，避免任务结束后延迟启动监听。经典版和多通道版同步更新。

公开词典更新和独家规则查询需要 7.1.8（411）或更高版本。不同设备的系统依赖可能不同，请按需选择。

## What changed

- App lookup now checks the management connection and input access before offering classic mode. If disconnected, enable MineApp Accessibility in system settings or connect a management channel first.
- A failed connection no longer triggers an unsupported launcher message. If icons cannot be read, MineApp suggests retrying and keeps the setup hint available.
- The last completed time updates only after a nonempty index is saved. An interrupted or failed rebuild keeps the previous complete index. Duplicate callbacks no longer trigger extra refreshes.
- Both editions stop unnecessary touch monitoring retries after a lost connection and discard delayed listeners after a scan ends.

Dictionary updates and exclusive rule lookups require 7.1.8 (411) or later. System dependencies vary by device.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.1.8.apk | 325,026 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.1.8-multi.apk | 337,314 B |

## SHA-256

```text
cadb61c2e0e465423865cfb40b914c4d6935bccda1508811650bd4ba32675f1c  MineApp-7.1.8.apk
52f873dfcec287f814910a392394becea1db22936c432b895cd8d031e17ebbad  MineApp-7.1.8-multi.apk
```
