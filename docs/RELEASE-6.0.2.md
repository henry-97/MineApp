# Mine App 6.0.2 · 无障碍受限设置自解封与一键直达引导

## 中文

### 改进与修复

- **ADB 无障碍自愈升级（适配 Android 13–17 侧载受限设置）**：
  - `fixA11y()` 与启动补绑 `healA11yBinding()` 在写入 `enabled_accessibility_services` 之前，新增静默放行 `cmd appops set <pkg> ACCESS_RESTRICTED_SETTINGS allow`（Android 15+ 严控机型拒写时静默容错，不影响后续写入）；
  - 将「应用查找」与「初始化应用查找」的无障碍绑定等待上限由 `1500 ms` 放宽至 `2500 ms`，减少平板/慢绑定机型误报失败；
- **新增显式「用 ADB 授权无障碍」按钮**：
  - 当用户关闭「保持无障碍」但主动点击「应用查找」或「初始化应用查找」时，若当前 ADB 通道在线，弹窗内直接提供 **「用 ADB 授权无障碍」** 按钮（仅在用户显式点击时执行单次提权绑定，不擅自修改「保持无障碍」偏好），授权成功后自动续跑查找/建索引，避免逼着用户去系统设置撞受限灰框；
- **手动兜底直达「应用信息（允许受限设置）」**：
  - 新增免 ADB 直达本机 `ACTION_APPLICATION_DETAILS_SETTINGS` 的 **`打开应用信息（允许受限设置）`** 快捷按钮（同时覆盖首次无线配对横幅与无障碍引导弹窗），并补充清晰两步提示（Android 13/14 右上角 `⋮`、Android 15+ 页面最底部 → 开启「允许受限设置」），方便联想 ZUI、Pixel、一加、三星等机型快速解封。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.0.2.apk` | `com.henry.appmanager` | 185.2 KB (`189,674 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.0.2-multi.apk` | `com.henry.appmanager.multi` | 201.2 KB (`206,058 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。自 6.0 起也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
E0C7D6D24AF4927D802C9E211025C55FFC23C63425893A7F8DE310BBE26B424E  MineApp-6.0.2.apk
9753CE7219B037B865FAF13DADDC4753B93594C0440D56591B64635310DC51A2  MineApp-6.0.2-multi.apk
```

### 验证

- **真机端到端验收（MI 8 Lite / `platina`，crDroid 17.0 / Android 17 / SDK 37）**：
  - 模拟联想 ZUI 侧载受限场景（`keepA11y=false` + `ACCESS_RESTRICTED_SETTINGS: deny` + 清空 `enabled_accessibility_services`），实机截屏验证新无障碍弹窗排版、**「打开应用信息（允许受限设置）」**直达系统 `应用信息 — Mine App` 页面；
  - 实点 **「用 ADB 授权无障碍」**，实测 88 ms 内将 `ACCESS_RESTRICTED_SETTINGS` 由 `deny` 放行至 `allow` 并完成 `MineAppAccessibilityService` 绑定，且未篡改用户 `keepA11y=false` 偏好；
  - 覆盖安装并启动 `MineApp-6.0.2.apk` 与 `MineApp-6.0.2-multi.apk`，全程 `logcat -b crash` 零异常。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（55 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 302 / 6.0.2`）与 `apksigner verify`（v2/v3）。

---

## English

### Improvements & Fixes

- **Upgraded ADB Accessibility Self-Heal (Android 13–17 Sideload Restricted Settings)**:
  - `fixA11y()` and `healA11yBinding()` now attempt `cmd appops set <pkg> ACCESS_RESTRICTED_SETTINGS allow` (silently ignoring rejections on strict Android 15+ ECM ROMs) before writing `enabled_accessibility_services`;
  - Raised accessibility bind wait timeout in App Finder and index building from `1500 ms` to `2500 ms`;
- **Explicit "Grant via ADB" Action**:
  - When "Keep A11y" is off and the user invokes App Finder or index building while an ADB channel is active, the dialog now offers a one-tap **Grant via ADB** button (`a11ygrant`, single explicit grant without silently toggling "Keep A11y") that automatically resumes the operation once bound;
- **One-Tap "Open App Info" Shortcut for Restricted Settings**:
  - Added a local `ACTION_APPLICATION_DETAILS_SETTINGS` shortcut button (`appinfo`, works even before ADB is paired) in both the first-time pairing banner and the accessibility guidance modal, paired with clear Android 13/14 (`⋮` menu) and Android 15+ (bottom of App Info) unlock tips for Lenovo ZUI, Pixel, OnePlus, and Samsung devices.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.0.2.apk` | `com.henry.appmanager` | 185.2 KB (`189,674 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.0.2-multi.apk` | `com.henry.appmanager.multi` | 201.2 KB (`206,058 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
E0C7D6D24AF4927D802C9E211025C55FFC23C63425893A7F8DE310BBE26B424E  MineApp-6.0.2.apk
9753CE7219B037B865FAF13DADDC4753B93594C0440D56591B64635310DC51A2  MineApp-6.0.2-multi.apk
```

### Verification

- **Real-device E2E (MI 8 Lite / `platina`, crDroid 17.0 / Android 17 / SDK 37)**: Verified the new modal UI, direct App Info launch, and explicit **Grant via ADB** flipping `ACCESS_RESTRICTED_SETTINGS` from `deny` to `allow` and binding `MineAppAccessibilityService` in 88 ms without altering `keepA11y=false`; verified both Classic and Multi-Channel 6.0.2 APKs with zero crashes.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (55 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`302 / 6.0.2`), and `apksigner verify` (v2/v3).
