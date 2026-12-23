# MineApp 6.7.7

版本：`6.7.7` / `versionCode 377` · 最低兼容：**Android 7.0（API 24）**

## 变更

- **更新安装新版本时自动清理缓存，定期回收临时安装包空间**：
  - 每次更新安装新版本后首次启动（在创建 WebView 之前）检测版本号变化，自动清理应用私有缓存目录（含多包拆分应用分享生成的 `share_apk/shared_splits.apks`、日志/备份分享临时缓存）、外部缓存目录，以及残留临时安装包 `update.apk` / `local_install.apk`；
  - 应用内一键更新下载新版前亦同步清理旧缓存，提前腾出安装空间；
  - 清理范围严格隔离，绝不触碰 ADB 密钥（`files/`）、用户偏好（`shared_prefs/`）、前端 `localStorage`（`app_webview/`）、离线安全词典及 `Download/MineApp` 中的用户备份文件。

## APK

```text
MineApp-6.7.7.apk
size: 271694
sha256: e82b5ebd0af5e2e56c1dd61fd19d4671d75c983678eeb31b922680e3a699d6c2

MineApp-6.7.7-multi.apk
size: 283982
sha256: f28a431924922dcbbf7e14bf49a291fe36337e09d519d8e00aa2f76605b4b0ca
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 377 / 6.7.7`、`minSdkVersion='24'`）、`apksigner verify`、`check_js_iface.py`（78 个 JS 接口）、`node --check` 与 `dexdump` + `api-versions.xml` API-24 字节码审计（经典版 0 个 Shizuku 类，双包 0 个 `.so`、0 个 `java.util.Base64`、0 处 `inset:` 与 `#RRGGBBAA`）；
- AOSP Android 17 真机（`4f8b02f3`）预埋内部 `cache/share_apk/shared_splits.apks`、外部缓存文件与残留 `update.apk` / `local_install.apk`，覆盖升级 `6.7.6 → 6.7.7` 首次启动实测全部 4 类缓存/残留文件自动清除，`files/adbkey.pk8` 等持久数据完好保留；HyperOS 4（`OS4.0.9.0.XPACNXM`）双包安装启动正常，双端 crash 为 0；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.7 / 377`。

## English summary

MineApp 6.7.7 automatically clears temporary app caches on every version upgrade (before WebView initialization on first launch of a new `versionCode`, as well as before downloading in-app updates), reclaiming space from extracted Split APK bundles (`share_apk/shared_splits.apks`), shared log/backup cache files, and any stray `update.apk` / `local_install.apk` staging files while leaving ADB keys, preferences, `localStorage`, and user backups in `Download/MineApp` untouched.
