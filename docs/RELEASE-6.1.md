# Mine App 6.1 · 系统包防变砖红线、实时电池功率、AppOps 权限时间轴与 197 KB 轻量化打包

## 中文

### 核心新特性

- **系统包防变砖红线 + 可选 5,411 条中英双语安全识别库（零遥测）**：
  - **三层分级保护**：① 本机运行时动态识别当前默认桌面（红线）与默认输入法（谨慎）；② 内置设备感知红线表（覆盖 AOSP/高通/MIUI/HyperOS/ColorOS/OriginOS/EMUI/HarmonyOS/One UI，离线即生效且优先级永远高于外部词典）；③ 可选从官网（`www.mineapp.download/rules/`）按需下载 460 KB 离线中文词典（5,411 条开源 UAD-ng + TelemetryCleaner + 社区精选中文译注，SHA-256 校验，绝不静默偷跑）。
  - **批量操作防变砖门禁**：混选红线/谨慎组件点击「归档」或「限制」时触发风险提示，一键支持 **「跳过风险项，仅处理其余 N 个（推荐）」**；详情弹窗标题右侧醒目标注 **`(仅供参考)`**，底部附带风险声明，长链接自动折行不超标。
  - **独立「规则与权限」双页签页**：设置页顶部新增纯图标入口（排在「授权」左侧），内置「规则」搜索/分级浏览，点击标题旁 `ⓘ` 展开更新/清除与 **「每周自动检查规则更新」** 滑块（默认开启，仅在手动下载过 1 次后每 7 天检查 1 次，断网不复查）；升级后未下载词典时复用主界面引导横幅提示手动去下载（支持「不再提示」）。
- **实时电池功率常显 + 按需应用耗电排行（零后台采样）**：
  - **实时充/放电功率**：通过 Android 原生 `BatteryManager` 本地直读（0 shell、熄屏零新增开销、亮屏随 3 秒心跳按变动去重推送），主界面温度后常显 **`充电 x.xW` / `已充满` / `x.xW`**，常驻通知栏标题由「电池健康」改为紧凑的 **`功率 x.xW` / `充电 x.xW` / `已充满`**；严格按 µA 单位换算并取消正负号歧义，杜绝满电涓流误算假值。
  - **应用耗电大户排行**：电池详情弹窗内新增实时功率卡片与 **「查看应用耗电排行」**，按需单次读取 `dumpsys batterystats --charged`（兼容 Android 8–17 含大写 `UID` 与多行分量格式，约 0.6 秒秒出，零后台采样），点任意项直接跳回主列表或直达权限页顺手管控。
- **AppOps 后台权限开关 + 全机权限调用/拦截时间轴（零后台监听）**：
  - **行内「权限」入口**：主列表非归档应用副行新增 **`权限`** 二字入口（排在「N 进程 ›」左侧），点开即查该应用 5 项后台/唤醒/前台服务/精确闹钟开关（切换后回读确认，放行时自动补解 UID 级省电拦截）与 6 项敏感权限（定位/剪贴板/相机/麦克风/悬浮窗）近期调用与拦截时间。
  - **全机「权限调用/拦截使用记录」时间轴**：在「规则与权限 → 权限」页签按需单次读取系统原生 `dumpsys appops`（耗时约 0.6 秒，零后台监听、零功耗增加），按时间倒序展示全机近期调用与被拦截记录，支持 **`全部 / 后台调用 / 已拦截 / 唤醒/后台 / 定位 / 剪贴板 / 相机/麦克风 / 悬浮窗`** 筛选与检索，点任意记录直达该应用权限开关页。
- **交互、更新链路与诊断增强**：
  - **复选框列滑动多选**：主界面已选中至少 1 个应用时，沿左侧复选框列上下滑动可顺滑连选/连取消（支持区间补齐与边缘自动滚动），其余区域保持正常滚动与侧滑，绝不误触。
  - **极简底栏自动收起**：设置页关闭「界面提示」后，未选中应用时自动隐藏底部「归档 / 还原 / 限制 / 解限」按钮区以露出更多列表空间，选中应用后再从底部平滑滑出。
  - **统一官网检查更新**：标准版（经典版）与多通道版应用内更新统一从官网 `https://www.mineapp.download/latest.json` 检查并校验 SHA-256，不再依赖 GitHub API。
  - **版本号三连击导出分享日志**：设置页连续点击版本号 3 次，离线无需 ADB 自动采集本应用自身 UID 运行日志与环境摘要，通过自研零依赖 `LogShareProvider` 拉起系统原生文件分享面板。
- **零功耗深度瘦身，经典版重回 200 KB 以内**：
  - 构建链路引入 `esbuild` 前端压缩混淆（缺失自动回退纯 Python）、Zopfli 最优标准 Deflate（缺失自动回退 `zlib -9`）、`aapt2 optimize` 资源表优化、收紧 R8 组件保留规则与紧凑常量表，在集成以上全部新能力后经典版仍压至 **196.9 KB**。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.1.apk` | `com.henry.appmanager` | 196.9 KB (`201,663 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.1-multi.apk` | `com.henry.appmanager.multi` | 212.9 KB (`218,047 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
15524890F41B8EF69F0647839A900531501CC385D35D61652D5D98DFE31606BD  MineApp-6.1.apk
89E7342053472D4893B11C2DB6C5165FD72F9F06379F4FEF1FAFB9A51FFC67A1  MineApp-6.1-multi.apk
```

### 验证

- **真机全链路验收（MI 8 Lite / `platina`，crDroid 17.0 / Android 17 / SDK 37）**：
  - 实测内置防变砖红线与本机桌面/输入法动态保护、一键从官网下载 5,411 条识别库并校验 SHA-256、混选红线拦截弹窗、规则详情长链接折行与 `(仅供参考)` 标注、未下载词典横幅一键跳转脉冲高亮；
  - 实测主界面温度后实时功率常显与通知栏「功率/充电/已充满」显示、电池弹窗实时功率卡片、0.6 秒按需读取应用耗电排行；
  - 实测行内「权限」开关面板与「规则与权限 → 权限」全机时间轴（后台调用 / 已拦截 / 分类筛选）、复选框列滑动多选、关闭「界面提示」底栏自动收起滑出、以及版本号三连击拉起系统原生文件分享面板；
  - 经典版（`196.9 KB`）与多通道版（`212.9 KB`）双版并存安装、中英双语切换与启动验证全程 `logcat -b crash` 及 WebView 控制台零报错。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（66 个）、内嵌 JS `node --check`、ZIP `testzip()` 校验、`aapt2 dump badging`（`versionCode 310 / 6.1`）与 `apksigner verify`（v2/v3）。

---

## English

### Highlights

- **Built-in Anti-Brick Redlines & Optional 5,411-Entry Bilingual Safety DB (Zero Telemetry)**:
  - **3-layer protection**: (1) live runtime guard for your active Home launcher (Critical) and active IME (Caution); (2) device-aware built-in redlines (AOSP / Qualcomm / MIUI / HyperOS / ColorOS / OriginOS / EMUI / HarmonyOS / One UI) working offline with top priority; (3) optional on-demand 460 KB bilingual DB hosted on `www.mineapp.download/rules/` (5,411 entries from UAD-ng + TelemetryCleaner + curated Chinese notes, SHA-256 verified, never silently downloaded).
  - **Pre-action anti-brick guard & Rules Browser**: Batch Archive/Restrict warns when risky packages are selected with a one-tap **Skip risky items** option. Moved rules management into a clean top-bar icon inside Settings opening the **Rules & Perms** sheet (collapsible `ⓘ` update/clear/weekly auto-check drawer, search & level filters, plus a non-intrusive opt-in download hint banner with "Don't show again").
- **Always-Visible Live Battery Power & On-Demand App Drain Ranking (Zero Background Sampling)**:
  - Reads live charge/discharge watts via Android's native `BatteryManager` API (0 shell commands, skipped completely while screen is off, change-deduplicated while foregrounded). Shows **`Chg x.xW` / `Full` / `x.xW`** next to temperature on the main header and compact **`Power / Chg / Full`** in the ongoing notification, with strict µA scaling and zero ambiguous negative values.
  - Added a live power card and on-demand **App Power Drain Ranking** inside the Battery modal (parses `dumpsys batterystats --charged` across Android 8–17 in ~0.6 s, zero background polling).
- **Per-App AppOps Controls & Device-Wide Permission Activity Timeline (Zero Background Monitoring)**:
  - Added an inline **Perms** link beside process count for non-archived apps to toggle 5 background/wake/foreground-service/exact-alarm ops (with readback verification and automatic `--uid` unblock) and audit recent access/reject times for location, clipboard, camera, mic, and overlay.
  - Added the **Perms** tab inside **Rules & Perms** reading Android's native `dumpsys appops` on demand (~0.6 s, zero background cost) to show a newest-first device-wide permission access/rejection timeline with filters (`All / Background / Blocked / Wake / Location / Clipboard / Cam-Mic / Overlay`).
- **UX, Update Channel & Diagnostics Polish**:
  - **Checkbox-column drag multi-select**: Once at least 1 app is selected, drag vertically along the left checkbox column to batch select/deselect smoothly (range-fill + edge auto-scroll) while keeping normal scrolling everywhere else.
  - **Auto-hiding bottom action bar**: When "Hints" is turned off in Settings, the bottom Archive/Restore/Restrict/Unrestrict bar hides automatically when nothing is selected and slides up smoothly once an app is checked.
  - **Official-site update checks**: Both Classic and Multi-Channel editions now check `https://www.mineapp.download/latest.json` with SHA-256 verification instead of GitHub API.
  - **Triple-tap version to share logs**: Tap the version label 3 times in Settings to export own-UID diagnostics and logcat (works offline without ADB) via Android's native Share Sheet (`LogShareProvider`, zero third-party deps).
- **Zero-Power Size Optimization (Back Under 200 KB)**:
  - Added optional `esbuild` frontend minification (pure-Python fallback), Zopfli optimal Deflate (zlib-9 fallback), `aapt2 optimize`, tighter R8 rules, and packed constant tables — keeping the full-featured Classic Edition APK at **196.9 KB**.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.1.apk` | `com.henry.appmanager` | 196.9 KB (`201,663 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.1-multi.apk` | `com.henry.appmanager.multi` | 212.9 KB (`218,047 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
15524890F41B8EF69F0647839A900531501CC385D35D61652D5D98DFE31606BD  MineApp-6.1.apk
89E7342053472D4893B11C2DB6C5165FD72F9F06379F4FEF1FAFB9A51FFC67A1  MineApp-6.1-multi.apk
```

### Verification

- **Real-device E2E (MI 8 Lite / `platina`, crDroid 17.0 / Android 17 / SDK 37)**: Verified built-in + runtime anti-brick guards, live 5,411-entry rules download & SHA-256 verification, opt-in download hint banner, always-visible live battery power & notification title, on-demand power drain ranking (~0.6 s), per-app AppOps toggles + device-wide permission timeline, checkbox-column drag multi-select, auto-hiding bottom bar, and triple-tap log sharing across both Classic (`196.9 KB`) and Multi-Channel (`212.9 KB`) APKs with zero crashes or WebView console errors.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (66 methods), embedded JS `node --check`, ZIP `testzip()`, `aapt2 dump badging` (`310 / 6.1`), and `apksigner verify` (v2/v3).
