# Mine App 7.1

Android 7.0+ · versionCode 391 · 2026-12-27

## 更新内容

- 进入「性能调优」，点开「重启自恢复 ADB」。开发者选项、无线调试、无线配对、设置写入权限、WLAN 和本机 ADB 旁边会按需显示「设置」。返回应用后自动更新状态。
- 如果已经配对、ADB 也已连接，但「设置写入权限」仍显示缺少，点旁边的「设置」，核对版本和用途后再确认申请。应用会重新读取系统权限。若系统拒绝或连接中断，可按页面指引处理。
- 减少短时间内的重复申请。自动申请失败后等待 60 秒，用户仍可手动重试。若问题持续，请点「复制摘要」并反馈脱敏结果，无需发送配对码。

请覆盖安装与当前应用相同的版本。重启自恢复适用于 Android 11 及以上，授权结果以设备系统为准。公开词典更新与独家规则查询要求 7.1（391）或更高版本。

## What changed

- In Performance Tuning, expand Auto-recover ADB on reboot. A Set up button appears beside each item that needs attention, covering Developer options, wireless debugging, pairing, secure settings access, Wi-Fi and local ADB. Status refreshes when you return.
- If pairing succeeded and ADB is connected but secure settings access is missing, tap Set up beside the permission. Review the edition and purpose before confirming. Mine App rechecks the permission and offers guidance if Android denies the request or the connection drops.
- After a failed automatic request, Mine App waits 60 seconds before trying automatically again. You can retry manually. If the problem persists, tap Copy to share a redacted summary. Keep your pairing code private.

Update the edition you already use. Boot recovery requires Android 11 or later and depends on system approval. Dictionary updates and exclusive rule lookups require 7.1 (391) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | `MineApp-7.1.apk` | 288,162 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | `MineApp-7.1-multi.apk` | 300,450 B |

## SHA-256

```text
0883c1c886c5e6f988cc6edab1d302058e77080e54161be472cb4a6b232497c8  MineApp-7.1.apk
aa6f5b2586f29581081b07db2130b81a3ba609304ce8c8610aed134017f0c72a  MineApp-7.1-multi.apk
```
