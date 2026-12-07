# Mine App 5.7 · 无障碍动态零事件订阅、降频省电与建标权限引导

## 中文

### 新增与改进

**1. 无障碍服务动态零事件订阅（大幅降低后台权限调用）**

- 移除静态清单中的 `typeWindowContentChanged` 全局监听，改由 `A11yService.refreshEventFilter()` 按当前实际任务三态动态调整事件订阅：
  - **空闲态（默认 99.9% 时间）**：`eventTypes = 0`、`flags = 0`、`notificationTimeout = 1000`，系统不再向 Mine App 投递后台窗口内容变化事件，同时完整保留按需读屏（桌面索引/应用定位）与手势能力；
  - **建标临时唤醒态**：仅在存在已唤醒待回档的归档应用时，临时订阅 `TYPE_WINDOW_STATE_CHANGED`（切应用触发），自动归档完成后立刻退回空闲零事件态；
  - **无线自动配对态（≤120s）**：限定仅监听系统设置与权限相关包，配对完成或退出后立刻回落。
- 显著消除国产 ROM 隐私记录中因持续投递内容变化事件而产生的数万次后台「读取屏幕」记录。

**2. 收紧启动无障碍静默自愈条件**

- 启动时 `a11y-heal` 静默自愈仅在用户**实际使用过无障碍相关功能**（曾启用过无障碍或建过桌面索引）或当前有建标临时唤醒任务时触发；
- 从未开启过无障碍的新装/未用用户，启动后绝不擅自拉起无障碍服务。

**3. 合并重复桌面图标查询 & 延长应用列表缓存**

- 将列表刷新时 `AdbService.labelMap()` 中重复的两次 `pm.queryIntentActivities()` 合并为单次全量查询，`launcher` 与 `has_icon` 标志按实时冻结状态即时计算；
- 应用名/版本缓存有效期 `LABEL_TTL` 从 5 分钟延长至 **30 分钟**，减少重复读取已安装应用列表；
- 缓存第三方应用版本快照 `userVerCache` 供 AOT 保持模块直接复用。

**4. AOT 基线优先复用缓存 + 失败冷却退避**

- `AotKeeper.captureBaselineSnapshot()` 优先复用 `AdbService.cachedUserAppVersions()`，避免后台重复调用 `pm.getInstalledPackages(0)`；
- 基线采集失败后加入 **5 分钟冷却退避**，防止后台周期 tick 连续重试。

**5. 建标权限静默拦截检测与一键直达权限页**

- 解决国产 ROM（HyperOS / MIUI / ColorOS / OriginOS 等）未授予「桌面快捷方式」权限时建标静默失败且无提示的问题：
  - 小米 HyperOS / MIUI 通过 `ro.miui.ui.version.name` 严格识别（不误伤小米硬件刷 AOSP），精准检测私有权限 `AppOps 10017`；
  - 通用 ROM 结合宿主失焦检测（`hostLostFocusDuringPin`），准确区分「已弹出系统添加确认框」与「系统静默拦截无权限」；
  - 确认被拦截后，界面弹出中英双语确认框，点击确定通过 `/api/opensetting` 一键跳转本应用权限设置页。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.7.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.7-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版 + 多通道版同步覆盖安装）**：
  - **动态无障碍订阅闭环**：`dumpsys accessibility` 与 logcat 实证空闲态为 `eventTypes=, notificationTimeout=1000`（`mode=0 eventTypes=0`）→ 建标临时唤醒 `org.lineageos.recorder` 切换为 `eventTypes=TYPE_WINDOW_STATE_CHANGED, notificationTimeout=300`（`mode=1 eventTypes=32`）→ 切回桌面满 30s 自动归档后立即回落为 `eventTypes=, notificationTimeout=1000`（`mode=0 eventTypes=0`）；
  - **启动防误开无障碍**：未启用过无障碍的多通道版冷启动后，未向系统 `enabled_accessibility_services` 写入自身组件；
  - **合并查询 + 建标防误报**：冷启动正确识别已归档 `bilibili` 的应用名与桌面图标状态，点击「建标」正常拉起 AOSP 系统确认框（带锁头图标预览），取消返回后无误报缺权提示；
  - 设置页显示 `v 5.7`，全程 `logcat -b crash` 0 崩溃。
- **构建与静态门禁**：经典版与多通道版均通过 JS 接口注解检查（49 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 270 / 5.7`）与 `apksigner verify`。

---

## English

### Highlights

**1. Dynamic Zero-Event Accessibility Subscription**

- Removed static `typeWindowContentChanged` listening from `a11y_service.xml`; `A11yService.refreshEventFilter()` now dynamically switches between 3 modes:
  - **IDLE (99.9% of the time)**: `eventTypes = 0, flags = 0, notificationTimeout = 1000` — zero background screen-read events dispatched while keeping on-demand `dumpXml()` and gesture capabilities intact;
  - **ARCHIVE**: subscribes only to `TYPE_WINDOW_STATE_CHANGED` while a pinned archived app is temporarily awake, and drops back to `IDLE` immediately after auto re-archive;
  - **AUTOPAIR (≤120s)**: scoped strictly to Settings / permission controller packages during wireless ADB auto-pairing.
- Eliminates tens of thousands of background "read screen" entries reported by OEM privacy monitors.

**2. Stricter Startup Accessibility Auto-Heal**

- Startup `a11y-heal` runs only when the user has previously used Accessibility features (`A11yService.hasBeenUsed()`) or has active temporary-awake pinned apps; users who never enabled Accessibility will never have it auto-enabled on launch.

**3. Merged Launcher Query & 30-Minute Label Cache**

- Merged the two duplicate `pm.queryIntentActivities()` scans in `AdbService.labelMap()` into a single full query, computing live `launcher` and `has_icon` flags from current archive state;
- Extended `LABEL_TTL` from 5 minutes to **30 minutes** and cached `userVerCache` for reuse by `AotKeeper`.

**4. AOT Baseline Cache Reuse & Failure Backoff**

- `AotKeeper.captureBaselineSnapshot()` reuses `AdbService.cachedUserAppVersions()` when fresh instead of re-calling `pm.getInstalledPackages(0)`;
- Added a **5-minute backoff** after failed baseline capture to prevent rapid background retries.

**5. Pinned Shortcut Permission Detection & One-Tap Settings Jump**

- Detects OEM silent shortcut blocking (MIUI/HyperOS `AppOps 10017` check gated strictly on `ro.miui.ui.version.name`, plus universal `hostLostFocusDuringPin` detection to distinguish real system confirmation dialogs from silent OEM denials);
- Prompts a bilingual confirmation dialog with one-tap navigation to Mine App's permission settings page.

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.7.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.7-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified live on MI 8 Lite (`platina`, Android 17, Classic & Multi-Channel): `dumpsys accessibility` confirmed `IDLE (eventTypes=)` → `ARCHIVE (TYPE_WINDOW_STATE_CHANGED)` → post-30s re-archive back to `IDLE (eventTypes=)`; unused Multi-Channel startup did not auto-enable Accessibility; archived `bilibili` showed name + enabled Pin button and opened native `QuickstepAddItemActivity` without false permission prompts on cancel; Settings shows `v 5.7`; 0 crashes in `logcat -b crash`.
- Both APKs passed `check_js_iface.py` (49 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`270 / 5.7`), and `apksigner verify`.
