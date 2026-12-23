# MineApp 6.7.5

版本：`6.7.5` / `versionCode 375`

## 变更

- **选中应用时定位按钮自动变为「分享 APK」按钮**：
  - 在应用列表勾选任意应用（包括系统应用与已归档应用）后，该行原本的桌面定位按钮自动切换为品牌绿色「分享」按钮（支持单击勾选与左侧复选框滑动多选实时切换），取消勾选恢复原定位按钮；
  - 点击即可直接提取目标应用安装包并拉起系统原生分享面板（无需 ADB 连接、无需额外存储权限）：单 APK 应用走 `LogShareProvider` 零拷贝直出 `<应用名>_v<版本>.apk`，多包拆分应用（Split APK）自动以无压缩 `STORED` 模式打包为完整 `.apks` 分享，避免丢失原生库；
- **操作记录页新增「归档与限制列表备份与一键恢复」**：
  - 在设置页右上角「操作历史」页顶部新增 **「归档与限制列表备份」** 卡片，实时显示当前已归档与已限制应用数量；
  - 默认免存储权限保存至 `Download/MineApp/MineApp-backup-<时间戳>.json`（Android 10+ 走 `MediaStore.Downloads`），支持通过 SAF 目录选择器手动修改保存位置并随时一键恢复默认目录；
  - 支持直接通过系统分享面板分享列表备份 JSON，并支持通过系统文件选择器读取任意位置（下载目录、微信/QQ、网盘等）的备份 JSON；
  - 读取恢复前弹出明细确认框（展示待归档/已归档/未安装跳过、待限制/已限制/未安装跳过及红线组件提醒），自动排除 MineApp 自身包名防误伤，确认后按「先限制、后归档」顺序一键批量恢复并同步写入操作历史；
- **应用安装记录 5 秒倒计时自动清除**：
  - 在「应用安装与授权」页通过 ADB 安装本地 `.apk` / `.apk.1` 成功后，结果卡片显示 `安装成功（5s 后自动清除）` 逐秒倒计时，5 秒后自动清空隐藏，避免旧安装记录常驻页面。

## APK

```text
MineApp-6.7.5.apk
size: 246719
sha256: 8f713f7233897ab7fa1ebfa6427a763fdc2e284f1a036e7c83063dbda7fd0775

MineApp-6.7.5-multi.apk
size: 263103
sha256: a0e81eae069a8dfd9898e961ad1b863ea36b707ca22d7c05ab8384e3eaebfdb6
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 375 / 6.7.5`）、`apksigner verify`、`check_js_iface.py`（78 个 JS 接口）、`node --check` 与 DEX 审计（经典版 0 个 Shizuku 类，双包 0 个原生 `.so`）；
- AOSP Android 17 真机（`4f8b02f3`）全链路端到端实测：
  - 选中第三方应用（`Mi Store`）与已归档系统应用（`DeviceLockController`）后定位按钮即时切换为分享按钮，点击零拷贝提取并拉起系统分享面板（`Mi Store_v4.39.2.apk`、`DeviceLockController_v17.apk`）；
  - 操作记录页免权限备份落盘至 `/sdcard/Download/MineApp/MineApp-backup-*.json`、拉起系统分享、拉起 SAF 目录选择器、读取任意位置备份弹出明细确认并实测将测试包一键恢复为已归档 + 限制 `bucket 45`；
  - 本地 `.apk.1` 安装后结果卡片显示 `安装成功（5s 后自动清除）` 并在 5 秒后自动清空，全程 `logcat -b crash` 为 0；
- HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17）安装 6.7.5 双版本实测启动正常，crash 为 0；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.5 / 375`。

## English summary

MineApp 6.7.5 adds three workflow upgrades: (1) for any selected app row (including system and archived apps), the locate button automatically turns into a Share APK button that extracts and shares single-APK apps with zero disk copy (or packs Split APKs into a complete `.apks` archive) via Android's native share sheet; (2) the Operation History sheet adds Archive & Restrict List Backup/Restore, saving to `Download/MineApp` by default with zero storage permissions, allowing custom SAF save folders, sharing backup JSONs, and importing from any location for one-tap restore with a confirmation summary; and (3) local ADB APK install success cards now show a 5-second countdown and clear automatically.
