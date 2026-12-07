# Mine App 5.6.1 · 副行自动换行与右侧空间回收

## 中文

### 这次改进

**1. 回收状态胶囊左侧空白，让出更多展示空间**

旧版列表行采用左/中/右三列布局，右侧整列被顶部 `(×) AOT [开关]` 撑宽到约 108px，导致下方仅约 56px 宽的「已限制 / 正常 / 已归档」胶囊左侧留出一大块空地，长包名与副行（含 `N进程 ›`）提前截断。

5.6.1 将列表主体调整为「上行（应用名 + `(×) AOT [开关]`）/ 下行（包名 + 副行 + 状态胶囊）」两段结构，完整回收 `(×) AOT` 下方的 50–60px 空白：

- `N进程 ›` 与副行信息自然向右舒展至状态胶囊左侧，不再无故留白；
- 长包名（如 `com.android.providers.calendar`）也获得更充裕的完整显示宽度。

**2. 唤醒次数 `N/W` 与副行信息自动换行，不再被截断成省略号**

- 将副行中的运存、占比、闲置时长、`N/W` 唤醒次数与 `N进程 ›` 拆成独立不折断项；
- 窄屏或长数字场景下自动整齐折到第二行，绝不再把 `N/W` 截成 `…`；
- 自动隐藏每行首项左侧的分隔圆点（首行无尾点、次行无首点），并将活跃绿点固定锚在第一行中线（`top: 0.72em`）。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.6.1.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.6.1-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版）**：
  - 常规视口：`175M · 3.1% · 20h · 553/W · 1进程 ›` 单行完整显示，`com.android.providers.calendar` 不再截断；
  - 超窄视口压测（`wm density 580`）：自动折为两行，首行 `● 176M · 3.1% · 20h · 553/W`（无省略、无尾点、绿点居中），次行 `1进程 ›` 左对齐无首点；
- **构建与静态门禁**：经典版与多通道版均通过 JS 接口注解检查（48 个）、`node --check`（4 段内联脚本）、`git diff --check`、`aapt2 dump badging`（`versionCode 261 / 5.6.1`）、`apksigner verify` 与零崩溃启动检查。

---

## English

### Improvements

**1. Reclaim wasted space beside the status pill**

Previously, each app row used a 3-column layout where the top-right `(×) AOT [switch]` (~108px) forced the entire right column wide, leaving ~50–60px of unused blank space to the left of the compact status pill (`Normal` / `Restricted` / `Archived`).

5.6.1 splits the row body into a top line (app name + `(×) AOT [switch]`) and a bottom block (package name + subline + status pill), giving the package name, wakeup count, and `N procs ›` button ~50–60px more horizontal room.

**2. Clean auto-wrapping for subline metrics (no `…` truncation on `N/W`)**

- Memory, percentage, idle time, `N/W` wakeups, and `N procs ›` now render as atomic flex-wrap items instead of truncating to `…`;
- Wrapping suppresses leading/trailing separator dots cleanly and keeps the active green pulse dot anchored vertically to the center of line 1 (`top: 0.72em`).

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.6.1.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.6.1-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified on MI 8 Lite (`platina`, Android 17, Classic edition) at both normal density (single-line full display with reclaimed width) and forced narrow density (`wm density 580`, clean 2-line wrap with zero ellipsis and zero orphan dots);
- Both APKs passed `check_js_iface.py` (48 methods), `node --check`, `git diff --check`, `aapt2 dump badging` (`261 / 5.6.1`), and `apksigner verify`.
