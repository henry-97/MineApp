# Mine App 5.6.3 · 建标退台自动归档提示按应用去重

## 中文

### 新增与改进

**1. 建标退台倒计时 Toast 改为单次告知，减少重复打扰**

- 通过桌面归档快捷方式（「建标」）打开的应用退出前台时，提示文案更新为 **「`{N}s后该应用自动归档，后续不重复提示`」**；
- 提示状态按 **「应用包名 + 保活时长」** 持久化记录：
  - **同一应用在保活时间未改变的前提下**，仅首次退台提示一次，后续再次退台（含归档后再次打开或重启进程后）均静默倒计时，不再反复弹窗；
  - **保活时间在设置页发生变更后**，该应用下次退台会按新的时长重新提示一次并更新记录；
  - **不同应用相互独立**，各自按上述规则首次提示一次；
  - **息屏 / 锁屏触发倒计时**时不弹出不可见的 Toast，也不消耗该应用的首次提示机会。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.6.3.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.6.3-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版 + 多通道版同步覆盖安装）**：
  - 应用 A（`org.lineageos.recorder`）在默认 `30s` 保活下首次退台弹出「`30s后该应用自动归档，后续不重复提示`」，同保活下二次退台静默、完整 30s 自动归档后再次唤醒退台仍静默；
  - 应用 B（`org.lineageos.etar`）独立触发首次 30s 提示，二次退台静默；
  - 设置页将建标保活由 `30s` 改为 `10s` 后，应用 A 再次退台重新弹出「`10s后该应用自动归档，后续不重复提示`」，二次退台静默并满 10s 自动完成归档；
  - 全程 `logcat -b crash` 0 崩溃。
- **构建与静态门禁**：经典版与多通道版均通过 JS 接口注解检查（49 个）、`git diff --check`、`aapt2 dump badging`（`versionCode 263 / 5.6.3`）与 `apksigner verify`。

---

## English

### Highlights

**1. Per-App Deduplicated Auto-Archive Countdown Toast**

- Updated the foreground-exit countdown Toast for pinned archived apps to **"`{N}s后该应用自动归档，后续不重复提示`"**;
- Persisted prompt state per **package + keep-alive duration**:
  - For the same app while keep-alive duration is unchanged, the countdown Toast is shown only once (even across re-archive cycles or process restarts);
  - Whenever the keep-alive duration changes in Settings, each app prompts once again with the new duration and then stays silent;
  - Different apps track their prompt state independently;
  - Screen-off / locked-screen countdowns do not show invisible Toasts and do not consume the first-time prompt.

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.6.3.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.6.3-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified on MI 8 Lite (`platina`, Android 17, Classic & Multi-Channel installed): App A first exit at `30s` showed updated Toast → 2nd exit silent → post-30s re-archive relaunch exit still silent; App B independently showed 1st exit Toast → 2nd exit silent; changing keep-alive `30s → 10s` in Settings re-triggered App A Toast with `10s` → 2nd exit silent → 10s re-archive succeeded; 0 crashes in `logcat -b crash`;
- Both APKs passed `check_js_iface.py` (49 methods), `git diff --check`, `aapt2 dump badging` (`263 / 5.6.3`), and `apksigner verify`.
