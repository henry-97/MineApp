# Mine App 7.2.9

Android 7.0+ · versionCode 457 · 2026-12-31

## 更新内容

- 开启「重启自恢复 ADB」后，每次开机都会重新尝试恢复。移除「仅静默恢复」，升级会清除旧版的降级记录，保留总开关和配对。
- 优先复用已有通道。两版均更新后，同一用户下共用每次开机的一次自动无线调试请求。系统仍要求确认时，请自行核对可信网络。
- 去掉「验证无线配对」选择弹窗，优先检查已有配对并尝试重连。增加对无线端口延迟就绪的处理，恢复后实际查询系统应用验证连接。
- 权限页隐藏应用未申请且无访问记录的定位、相机和麦克风项目。系统未授予的权限仍受 Android 管理。

更新公开词典和查询独家规则需要 7.2.9（457）或更高版本。

## What changed

- When ADB recovery is enabled, Mine App tries again after each reboot. The silent-only setting and old backoff state are removed. Your main switch and pairing are preserved.
- Existing connections are tried first. With both editions updated, they share one automatic wireless debugging request per Android user per boot. Review the network yourself if Android asks for confirmation.
- Removed the pairing verification dialog. Mine App checks existing pairing first, handles delayed wireless ports and verifies recovery with a system package query.
- Permissions now omit unrequested location, camera and microphone entries without access history. Android still controls permission grants.

Dictionary updates and exclusive rule lookups require 7.2.9 (457) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | MineApp-7.2.9.apk | 365,986 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | MineApp-7.2.9-multi.apk | 378,274 B |

## SHA-256

```text
bb3a5dc852f100dfc4a56153aa4e9dd4ffa4402cc4f7855bca83d0e5e0183885  MineApp-7.2.9.apk
930a552b345233094ecf6866d39ae3990fbfc658af4cb7dfbe9eb3a4edc2ba45  MineApp-7.2.9-multi.apk
```
