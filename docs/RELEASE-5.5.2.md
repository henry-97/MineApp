# Mine App 5.5.2 · 跨 ROM 自动配对修复、Wi-Fi 预检与回切提速

## 中文

### 这次修复与优化

**1. 修复 HyperOS 15 进开发者选项后停住不动（双次 `CLEAR_TASK` 竞态）**

`AutoPair.start()` 原先在 `+500ms` 启动轮询时 `lastOpenDevAt` 尚未初始化，会抢在 `+600ms` 首次拉起之前多发一次 `FLAG_ACTIVITY_CLEAR_TASK`，在 HyperOS 15 上造成过渡动画中止与无障碍窗口注册超时。现统一初始化并记录拉起时间，保证只拉起一次；同时新增基于 `getWindows()` 的交互窗口兜底（`resolveRoot()`），防止悬浮窗/灵动岛等遮挡导致 `getRootInActiveWindow()` 为空，并把超时判定前移到空窗口分支之前。

**2. 适配 Android 17 / 类原生 Material 3 设置页**

- 补充「输入配对码配对设备」「启用无线调试」「开启开发者选项」等系统文案，不再误把新弹出的配对码对话框当旧弹窗点掉；
- 滚动容器改为后序优先选中最内层 `RecyclerView/ListView`，并按界面签名自动探测语义滚动失效后切换手势滑动；
- 过滤 Material 3 折叠大标题，避免在无线调试子页循环点标题；
- 配对提示 Toast 调整为 10 秒间隔、每阶段最多 3 次，避开 Android 14–17 / HyperOS 的 Toast 配额拦截；
- 超时回切时若在主线程，改由后台线程调用 `bringSelfToFront()`，避免触发 `NetworkOnMainThreadException`。

**3. 无线调试前新增无 Root Wi-Fi 预检与一键跳转**

- 申请 `ACCESS_NETWORK_STATE` 并在配对前检查 `TRANSPORT_WIFI`；未关联任何 WLAN / 外部热点时，首屏与点击配对时直接给出明确提示，并提供一键「打开 WLAN 设置」按钮（无需外网，任意外部热点即可）；
- 同步在文档中明确：Android 系统级无线调试要求有效 STA 关联，未 Root 环境下单机自开热点无法满足系统闸门。

**4. 修复 `/proc/*/stat` 20 秒卡顿，配对回切与首屏进入秒级**

将 `AdbService` 统计应用累计 CPU 时间所用的 `for f in /proc/[0-9]*/stat; do cat $f; done`（对全机数百进程逐个 fork `cat`，耗时 18~25 秒且绕过 `PTY_BLOCK("cat /proc")` 堵死 `ptyLock`，拖慢回切前台的 `am start`）改为按目标应用 `pkgByPid` 每 150 个 PID 合并一次 `cat /proc/<pid>/stat ... 2>/dev/null; true`，直接走普通流且只读目标应用 PID，实机配对回切前台耗时从 41.5 秒降至 6.3 秒。

### 双机实测验证（全程零 Root 依赖 · 零人工干预）

- **主力机（Redmi Note 12 Turbo / `23049RAD8C`，HyperOS OS3.0 / Android 15，未 Root 零售机）**：全功能版从 `adb_wifi_enabled = 0` 一键配对，6.0 秒配对成功、7.0 秒建立无线 PTY、9.7 秒自动补做原有 64 条限制并拉回前台，完整加载 603 个应用（原有归档/限制配置完整保留），0 崩溃、0 Toast 配额拦截；
- **备用机（MI 8 Lite / `platina`，crDroid 13.1 / Android 17）**：经典版（编译期剥离全部 Root/Shizuku 代码）从 `adb_wifi_enabled = 0` 一键配对，6.0 秒配对成功、6.3 秒建立无线 PTY 并以 90ms 延迟立即拉回前台（总计 6.34 秒），14 秒内渲染全部 410 应用且 CPU 排行校验一致，0 慢命令、0 排队超时、0 崩溃；
- **未连 Wi-Fi 预检**：关闭 Wi-Fi 时首屏正确展示「请先连接任意 WLAN 或外部热点（无需外网）」与「打开 WLAN 设置」入口；
- **构建与静态检查**：`py_compile`、JS 接口注解检查（46 个）、前端脚本语法检查、`git diff --check`、双版本构建、`aapt2 dump badging`（`versionCode 252 / 5.5.2`）与 `apksigner verify` 全部通过。

---

## English

### Fixed & Improved

**1. Fix HyperOS 15 stall on Developer options (double `CLEAR_TASK` race)**

`AutoPair.start()` previously left `lastOpenDevAt = 0` when the 500ms poll started, allowing the first poll to fire a duplicate `FLAG_ACTIVITY_CLEAR_TASK` 100ms before the 600ms initial launch. On HyperOS 15 this aborted the window transition and caused `AccessibilityManagerService: wait for adding window timeout`. `lastOpenDevAt` is now initialized at start and updated on launch so Developer options opens cleanly once. A new `resolveRoot()` helper falls back to `getWindows()` whenever `getRootInActiveWindow()` is null or occluded by system/floating overlays, and the 30s/120s timeout checks now run even if root is null.

**2. Android 17 / AOSP Material 3 compatibility**

- Added Android 17 zh/en labels (`输入配对码配对设备`, `启用无线调试`, `开启开发者选项`) and transitioned directly into `PAIRING` when a fresh pairing dialog is already visible instead of cancelling it as stale;
- `findBestScrollable()` picks the innermost `RecyclerView/ListView` in post-order and falls back to a swipe gesture automatically if `screenSignature()` does not change;
- `findClickableRow()` skips non-clickable Material 3 collapsing headings;
- Pairing Toasts are now rate-limited to every 10s (up to 3 per phase) to avoid Android 14–17 / HyperOS toast quota drops;
- `backToApp()` dispatches `bringSelfToFront()` onto a background thread when triggered from the main thread to avoid `NetworkOnMainThreadException`.

**3. Non-root Wi-Fi pre-check with one-tap WLAN settings jump**

- Added `ACCESS_NETWORK_STATE` and a `TRANSPORT_WIFI` pre-check before starting wireless pairing. When no WLAN or external hotspot is associated, the app prompts upfront and offers an **Open WLAN settings** button (no internet required);
- Documented AOSP's triple Wi-Fi gate explaining why an external offline hotspot works without root whereas a single-radio self-hosted hotspot cannot satisfy stock Android's wireless debugging requirement.

**4. Eliminate 20s `/proc/*/stat` stall for instant foreground return**

Replaced `for f in /proc/[0-9]*/stat; do cat $f; done` in `AdbService` (which forked `cat` hundreds of times for 18–25s and bypassed `PTY_BLOCK("cat /proc")`, stalling `ptyLock` and delaying `am start` after pairing) with batched single-process `cat /proc/<pid>/stat ... 2>/dev/null; true` limited to known app PIDs in `pkgByPid`. On MI 8 Lite / Android 17, total tap-to-foreground return dropped from 41.5s to 6.3s with zero PTY slow-command or queue warnings.

### Verification (Zero Root Required · Hands-Off)

- **Main device (Redmi Note 12 Turbo / `23049RAD8C`, HyperOS OS3.0 / Android 15, unrooted retail)**: Multi edition paired hands-off from `adb_wifi_enabled = 0` in 6.0s, established wireless PTY in 7.0s, reapplied 64 saved restrictions and returned to foreground in 9.7s, loaded all 603 apps with all user data preserved, 0 crashes, 0 toast quota drops;
- **Secondary device (MI 8 Lite / `platina`, crDroid 13.1 / Android 17)**: Classic edition (all Root/Shizuku code stripped at build time) paired hands-off from `adb_wifi_enabled = 0` in 6.0s, established PTY and returned to foreground in 6.34s total (90ms `am start` latency), loaded all 410 apps with identical CPU ranking within 14s, 0 slow commands, 0 timeouts, 0 crashes;
- **Wi-Fi OFF pre-check**: Confirmed upfront prompt + one-tap WLAN settings entry when Wi-Fi is off;
- **Build & static gates**: Passed `py_compile`, JS interface annotation check (46 methods), frontend JS syntax check, `git diff --check`, dual APK build, `aapt2 dump badging` (`versionCode 252 / 5.5.2`), and `apksigner verify`.
