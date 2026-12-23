# MineApp 6.7.6

版本：`6.7.6` / `versionCode 376` · 最低兼容：**Android 7.0（API 24）**

## 变更

- **正式向下兼容至 Android 7.0（API 24+，覆盖 Issue #12 诉求的 API 25+）**：
  - `minSdkVersion` 与 R8 `--min-api` 由 `26` 下调至 `24`（Android 7.0+，保留 v2 签名且零新增外部依赖）；
  - 将 `AdbClient` 与 `AdbService` 中仅限 API 26+ 的 `java.util.Base64` 替换为 `android.util.Base64`，消除 Android 7.x 运行期 `NoClassDefFoundError`；
  - `gen_icon.py` 在保留 Android 8+ 自适应图标（`mipmap-anydpi-v26/`）不变的基础上，自动补生成 6 套 `mipmap-xxhdpi/` 144px 传统圆角无损 WebP 兜底图标，避免 Android 7.x 启动缺图标异常；
  - `gen_assets.py` 的 `esbuild` 压缩目标锁定为 `--target=chrome51`（Android 7.0 出厂 WebView 基线），同时将前端 CSS 全部 `inset:0` 展开为 `top:0;right:0;bottom:0;left:0`，彻底避免旧 WebView 不识别 `inset:0` 与 `#RRGGBBAA` 导致弹窗遮罩、设置侧滑页与开关滑块失效（同时惠及未升级 WebView 的 Android 8/9 机型）；
  - `AdbService.getRestricted()` 针对缺少 `cmd appops query-op` 的 Android 7–9（API 24–28）新增 `dumpsys appops` 纯 Java 解析降级（不依赖 Android 7 缺失的 `awk`，同时兼容 Android 7 的数字 `mode=1` 与 Android 8/9 的文字 `ignore`）；同步在 Android 7/8（`< API 28`）跳过无效的 `standby-bucket` 补做循环，并为 Android 7.x 系统应用还原补加 `pm install-existing` 回退；
- **选中态「分享 APK」按钮 UI 风格统一**：
  - 将已选中应用行的「分享 APK」按钮样式调整为与原桌面「定位」按钮完全一致（`26×26` 卡片底圆角线框风格，不再突出为实心绿底），视觉更协调克制。

## APK

```text
MineApp-6.7.6.apk
size: 271694
sha256: 9fe8a3cba9f2dd2eead8854bf8e452d96213524436346ba0fa33930dff1c901f

MineApp-6.7.6-multi.apk
size: 283982
sha256: 8267290474ce912c2dc0f63bd75521ef64278be925cdc9da6e362e66b0873671
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 376 / 6.7.6`、`minSdkVersion='24'`）、`apksigner verify`、`check_js_iface.py`（78 个 JS 接口）、`node --check`、以及 `dexdump` + `api-versions.xml` 全量字节码 API-24 审计（经典版 0 个 Shizuku 类，双包 0 个 `.so`、0 个 `java.util.Base64`、0 处 `inset:` 与 `#RRGGBBAA`、全部 API > 24 调用均受 `SDK_INT` 隔离）；
- **Android 7.0（API 24，系统 WebView 52.0.2743.100）实测**：双版本 APK 安装成功、冷启动 411 ms、风险弹窗/首页/设置页与开关滑块在 Chrome 52 下正常渲染，并实测验证 Android 7.0 无 `awk` 且 `dumpsys appops` 输出数字 `mode=1`，全程 crash 为 0；
- AOSP Android 17 真机（`4f8b02f3`）与 HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17）双端安装 6.7.6 双包实测：分享按钮线框风格与定位按钮一致，启动运行正常、crash 为 0；
- 官网直链（兼容说明同步更新为 Android 7.0+）、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.6 / 376`。

## English summary

MineApp 6.7.6 lowers the minimum supported OS version to **Android 7.0 (API 24+)** (addressing #12): replaces `java.util.Base64` with `android.util.Base64`, adds lossless WebP legacy launcher icon fallbacks (`mipmap-xxhdpi`) alongside Android 8+ adaptive icons, locks `esbuild` minification to `--target=chrome51` with explicit `top/right/bottom/left` positioning so older Android 7–9 WebViews render sheets, dialogs, and switches cleanly, adds a pure-Java `dumpsys appops` fallback (supporting both numeric `mode=1` on Android 7 and `ignore` on Android 8–9 without requiring `awk`) plus `pm install-existing` fallback and `< API 28` standby-bucket guards, and aligns the selected-app Share APK button style to match the original Locate button.
