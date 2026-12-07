# Mine App 5.6.2 · 建标保活时间可配置（默认 30s，最高 6h）

## 中文

### 新增与改进

**1. 建标退台默认保活时间调整为 30s，并支持自定义至 6 小时**

- 通过桌面归档快捷方式（「建标」）临时打开的应用，退出前台后的默认保活时长由 `10s` 提升至 **`30s`**；
- 设置页在「电池设计容量」同行的右侧新增 **「建标保活」** 数值设置（同步缩短电池容量输入框，保持页面紧凑），支持自由填写 **`1–21600s`（最长 6 小时）**，留空自动恢复默认 `30s`，超范围自动拦截；
- 退台与回档 Toast 提示自动随所设秒数联动（如 `30s后该应用自动归档` / `已执行30s自动归档`）。

**2. 长时长倒计时深睡抗漂移**

- 针对 `300s / 3000s / 21600s` 等较长保活场景，在原有 `Handler.postDelayed` 之外新增基于 `elapsedRealtime / wallClock` 的到期时刻校验（`ArchiveShortcut.checkDueDeadlines`，挂载到 `KeepAliveService` 周期任务），防止息屏进入深睡后因 `uptimeMillis` 暂停导致长计时拖延或漏归档。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.6.2.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.6.2-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版）**：
  - 设置页「电池设计容量 + 建标保活」同行展示紧凑对齐，5 位数上限（`21600`）完整显示；
  - 边界与持久化校验：`300` → `300`，越界 `30000` → 拦截维持 `300`，上限 `21600` → `21600`，清空 → 恢复默认 `30`；
  - 真实 30s 退台归档闭环（`com.android.calculator2`）：回桌面弹出「`30s后该应用自动归档`」，16.5s 仍保持可用，满 30.22s 自动按原方式重新归档并弹出「`已执行30s自动归档`」，0 崩溃；
- **构建与静态门禁**：经典版与多通道版均通过 JS 接口注解检查（49 个）、`node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 262 / 5.6.2`）与 `apksigner verify`。

---

## English

### Highlights

**1. Configurable Pin Keep-Alive Duration (Default 30s, Up to 6h)**

- Increased the default foreground-exit keep-alive for pinned archived apps from `10s` to **`30s`**;
- Added a **Pin keep** numeric input right beside **Design capacity** on the same Settings row (shortening the capacity field for a cleaner layout), accepting **`1–21600s` (up to 6 hours)**; clearing resets to `30s` and out-of-range values are rejected;
- Countdown start and completion Toasts dynamically reflect the configured seconds.

**2. Deep-Sleep-Safe Long Timers**

- Added `elapsedRealtime` / wall-clock deadline checks (`ArchiveShortcut.checkDueDeadlines`, hooked into `KeepAliveService`) alongside `Handler.postDelayed`, ensuring long timers (`300s`, `3000s`, `21600s`) stay accurate across screen-off deep sleep instead of stalling with `uptimeMillis`.

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.6.2.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.6.2-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified on MI 8 Lite (`platina`, Android 17, Classic edition): inline Settings layout (`30` and `21600` fit cleanly), boundary validation (`300`, invalid `30000` rejected, max `21600`, clear → `30`), and full real 30s countdown re-archive (`16.5s` still active → `30.22s` re-archived cleanly, 0 crashes);
- Both APKs passed `check_js_iface.py` (49 methods), `node --check`, `git diff --check`, `aapt2 dump badging` (`262 / 5.6.2`), and `apksigner verify`.
