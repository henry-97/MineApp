# Mine App 7.2.7

Android 7.0+ · versionCode 450 · 2026-12-30

## 更新内容

- 应用列表按系统实际状态显示「已归档」和「已限制」。停用、暂停等状态统一归入「已归档」，任一后台限制生效即显示「已限制」。
- 首次安装或重装后，Mine App 会记住首次完整读取时能确认的归档与限制。以后打开或刷新列表时，如果这些状态或本版设置的状态丢失，会尝试自动补回，无需后台轮询。
- 要停止自动补回，请在执行管理的版本中还原或解限。经典版与多通道版分别记录。卸载期间已经消失的状态无法找回。
- 还原和解限可直接执行。操作结束只提示「完成」，实际结果请看列表。手动操作和体检共用归档、限制流程。
- 在「设置 → 应用安装与授权 → 执行自定义命令」中可打开交互式 ADB 终端，连续输入命令、查看输出或按 Ctrl+C 中断。
- 改进开机和应用更新后的常驻状态服务恢复，减少多个恢复任务重复执行。

更新公开词典和查询独家规则需要 7.2.7（450）或更高版本。

## What changed

- The app list reads current Android state. Disabled and suspended apps appear under Archived. One confirmed background restriction is enough for Restricted.
- On first use after installation or reinstallation, Mine App remembers the archives and restrictions it can verify in the first complete scan. Opening or refreshing the list retries missing settings from that scan and actions taken in this edition, without background polling.
- Use Restore or Unrestrict in the managing edition to stop automatic reapplication. Each edition keeps its own records. States lost before the first scan cannot be recovered.
- Restore and Unrestrict run directly. Done marks the end of the operation. Check the list for the actual result. Manual actions and system checks use the same archive and restriction routines.
- Open the interactive ADB terminal under Settings in the app installation and authorization panel. Run commands in sequence, read output and interrupt with Ctrl+C.
- Improved status service recovery after reboot and app updates and reduced duplicate recovery attempts.

Dictionary updates and exclusive rule lookups require 7.2.7 (450) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.7.apk | 361,890 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.7-multi.apk | 378,274 B |

## SHA-256

```text
ca2106f4aa644647652413909f1e7e6f7b71f32fe1a67abd86f95935b2972e0a  MineApp-7.2.7.apk
a0071130a5e9f0283a7ad46e5558cd8be9d158081f2fc478388e62b469859467  MineApp-7.2.7-multi.apk
```
