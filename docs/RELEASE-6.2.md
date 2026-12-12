# Mine App 6.2 · 全层级系统返回手势、官网应用规则反馈与未收录统一谨慎提醒

## 中文

### 核心新特性与优化

- **全面接入系统返回手势与返回键（逐层收起，不再误退 App）**：
  - 同时兼容 **Android 13–17 系统预测性边缘返回手势（`OnBackInvokedCallback`，原生适配 `targetSdk=35`）** 与 **Android 8–12 返回键（`onBackPressed`）**；
  - 按界面视觉层级由顶到底逐层返回：`详情/反馈/确认弹窗` → `权限/耗电详情页` → `规则与权限 / 应用授权 / 操作历史` → `Millet 白名单` → `性能调优 / 设置页` → `清空主列表搜索框` → 仅在干净主界面才退出 App（首次启动风险确认框保留不绕过），彻底告别“在设置页边缘滑动返回直接闪退回桌面”。
- **规则详情新增「反馈」入口（直连官网云端存储，免登录秒提交）**：
  - 全部规则详情弹窗在「知道了」左侧新增 **`反馈`** 按钮（宽度为「知道了」的一半，1:2 比例）；
  - 点击即可直接填写该应用卸载/归档后的功能影响（支持可选建议分级），一键提交至官网独立反馈服务 **`https://feedback.mineapp.download`**（Cloudflare Worker + R2 独立存储，自带防刷限流），仅提交包名、机型/ROM 类别与用户填写的说明，不含个人隐私，助力持续完善开源中文识别库。
- **未收录应用统一「谨慎」标签与反馈引导**：
  - 暂未收录在红线或词典中的应用统一显示琥珀色 **`谨慎`** 标签（同时保留普通用户应用归档不误弹防变砖强警告的顺滑体验）；
  - 点击后显示 **「该应用暂未收录，如有相关信息，欢迎反馈」**，可直接点左下角 **`反馈`** 补充实测信息。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.2.apk` | `com.henry.appmanager` | 200.9 KB (`205,759 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.2-multi.apk` | `com.henry.appmanager.multi` | 216.9 KB (`222,143 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
8B37D791C61F7B2CE6F1079DF99AD938CEE2A722386FFD1A4D3F8687CD2B0855  MineApp-6.2.apk
F912223A81A10F8DE847ACE655CC2F9237E51FDEC410A56F6DB46651EE235C8B  MineApp-6.2-multi.apk
```

### 验证

- **真机全链路验收（MI 8 Lite / `platina`，crDroid 17.0 / Android 17 / SDK 37）**：
  - 实测 4 层嵌套返回（`规则详情弹窗` → `规则与权限` → `设置页` → 右边缘真实手势滑动退回 `主界面`），`MainActivity` 稳居前台未退出；
  - 实测未收录应用显示「谨慎」标签、点击弹出 `该应用暂未收录，如有相关信息，欢迎反馈` 及 1:2 `反馈 / 知道了` 按钮、在手机端真实提交反馈直达官网 R2 `mineapp-rule-feedback` 并完成读回校验；
  - 经典版（`200.9 KB`）与多通道版（`216.9 KB`）覆盖安装启动零崩溃、零后台功耗增量。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（67 个）、内嵌 JS `node --check`、ZIP `testzip()`、`aapt2 dump badging`（`versionCode 320 / 6.2`）与 `apksigner verify`（v2/v3）。

---

## English

### Highlights

- **Full System Back Gesture & Key Support (Layer-by-Layer Navigation)**:
  - Integrates Android 13–17 `OnBackInvokedCallback` (native `targetSdk=35` predictive edge-swipe support) alongside `onBackPressed()` for Android 8–12;
  - Closes overlays strictly from top to bottom (`Modals` → `Perms / Power Detail Sheet` → `Rules & Perms / Relay / History` → `Millet Allowlist` → `Performance Tuning / Settings` → `Clear search query`) and exits only on the clean main screen, so swiping back from Settings no longer exits the app.
- **In-App Package Rule Feedback (`feedback.mineapp.download`)**:
  - Added a compact **Feedback** button (1:2 width ratio) to the left of **OK** in every package safety dialog;
  - Users can directly report what breaks or works fine after disabling/archiving a package (optional level tag + note), submitting directly to MineApp's official Cloudflare Worker + R2 feedback service without needing a GitHub account (rate-limited, no personal data collected).
- **Default "Caution" Badge for Unlisted Packages**:
  - Any package not yet present in the built-in redlines or optional DB now shows a **Caution** badge; tapping it explains that the package is not yet listed and invites one-tap feedback.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.2.apk` | `com.henry.appmanager` | 200.9 KB (`205,759 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.2-multi.apk` | `com.henry.appmanager.multi` | 216.9 KB (`222,143 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
8B37D791C61F7B2CE6F1079DF99AD938CEE2A722386FFD1A4D3F8687CD2B0855  MineApp-6.2.apk
F912223A81A10F8DE847ACE655CC2F9237E51FDEC410A56F6DB46651EE235C8B  MineApp-6.2-multi.apk
```

### Verification

- **Real-device E2E (MI 8 Lite / `platina`, crDroid 17.0 / Android 17 / SDK 37)**: Verified 3-level nested back navigation including a real right-edge back gesture closing Settings back to the main screen without exiting; verified unlisted Caution badges, 1:2 Feedback/OK layout, and live feedback delivery to Cloudflare R2 (`feedback.mineapp.download`) with zero crashes across both Classic (`200.9 KB`) and Multi-Channel (`216.9 KB`) APKs.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (67 methods), embedded JS `node --check`, ZIP `testzip()`, `aapt2 dump badging` (`320 / 6.2`), and `apksigner verify` (v2/v3).
