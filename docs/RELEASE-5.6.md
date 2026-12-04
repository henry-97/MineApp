# Mine App 5.6 · 归档「建标」、保持 AOT 重写、保持无障碍与唤醒修复

## 中文

### 新增与改进

**1. 归档应用桌面快捷方式（「建标」）与退台 10s 自动归档**

- 选中列表里的应用**全部处于已归档状态**时，底部「归档」按钮自动切换为「建标」，可批量为选中的应用创建桌面临时快捷方式（无桌面图标的应用自动禁用/跳过）；
- 支持普通应用以及**带桌面图标的系统组件**（包括 `pm uninstall --user 0` 归档的系统应用，自动按原归档方式临时恢复并启动）；
- 快捷方式图标直接复用应用原图标，并在右上角安全区叠加精简镂空锁头标识；
- 点击快捷方式临时唤醒进入应用，**不会清除** Mine App 内的「已归档」标志；
- 退出前台（回桌面 / 切换应用 / 锁屏）时立即弹出提示「`10s后该应用自动归档`」，10 秒内切回自动取消倒计时，满 10 秒按原方式重新归档并弹出提示「`已执行10s自动归档`」，桌面快捷方式继续保留；
- 「建标」操作同步写入「操作记录」（蓝色「建标」标签）。

**2. 「保持 AOT」规则重写与「系统没接受这个设置」Bug 修复**

- **修复旧版路由覆盖 Bug**：修复 `gen_assets.py` 中 `/api/aot` 前缀匹配吞掉 `/api/aotkeep`、`/api/aotstate` 导致点开「保持 AOT」弹出「系统没接受这个设置」的问题，全量 47 个桥接接口统一升级为精确路径匹配；
- **重写后台补编规则（`AotKeeper`）**：
  - 仅在 **夜间 02:00–05:00**、**充电且满电**、**息屏** 时触发；
  - 仅对因**软件更新**（`versionCode` 变化）导致预编译失效的应用依次补编，并与手动 AOT 共享编译互斥锁；
  - 若应用是**手动退回**预编译（App 内关闭或同版本外部退回），自动移出保持名单且绝不再补；
  - 关闭开关立即清空历史名单，再次开启时从**打开那一刻**重新建立基线（关闭期间更新过的应用不补编）；
- 设置页补充单行简略说明：`保持AOT：2-5点息屏满电充电，自动补编更新失效应用。`。

**3. 「保持无障碍」开关与设置页布局对齐**

- 在「初始化应用查找」右侧新增「保持无障碍」开关（默认开启）：开启且具备调试通道时自动维持无障碍绑定；关闭后绝不自动写入系统无障碍配置，需要时每次明确提示由用户手动授权，避免无障碍权限不可控的担忧；
- 统一设置页三列对齐，使「开始」与上方「界面提示」左对齐、「保持无障碍」与「保持 AOT」右对齐。

**4. 「唤醒」排序修复与 `N/W` 唤醒次数显示**

- 修复 `AdbService.getWakeups()` 仅匹配纯数字 UID（`1000` / `1073`）而漏掉全部 `u0aXXX` / 双开 `u999aXXX` 应用，导致普通应用唤醒次数全为 0、已归档应用借稳定排序顶到前排的 Bug；
- 「唤醒」排序下已归档应用统一沉底（不再抢占前排）；
- 在应用副行时间后直接展示开机累计 Alarm 唤醒次数，格式为 `7/W`（例如 `209M · 3.7% · 1h · 22/W · 1进程 ›`、`>24h · 152/W`）。

**5. Shizuku 通道授权后自动升级持久 `tcpip:5555` 保活（多通道版）**

- 多通道版在 Shizuku 获取授权或后台空闲时，自动预热/升级本地 `127.0.0.1:5555` 持久 ADB 通道（含 Root/Shell 路径适配与 Shizuku 断联兜底回退），即使 Shizuku 退出也能继续保活在线。

### 验证

- **真机实测（MI 8 Lite / `platina`，crDroid 13.1 / Android 17，经典版零 Root 路径）**：
  - 归档「建标」全闭环：无图标系统包禁点「建标」；批量给 `disable-user` 应用与 `uninstall --user 0` 系统组件（「录音机」）建标、确认精简镂空锁头图标与操作记录写入、点击临时唤醒仍保留「已归档」标志、3 秒内切回取消倒计时、退台弹出「10s后该应用自动归档」→ 满 10 秒按原方式回档并弹出「已执行10s自动归档」；
  - 「保持无障碍」关闭 → 清空系统无障碍配置 → 冷启动不自动写回且点「开始」弹出手动授权引导 → 重新开启后自动恢复绑定；
  - 「保持 AOT」打开建立基线快照（`AotKeeper` 日志与 `app.xml` 实测写入 `aot_done_ver`），关闭后完整清空名单与状态；
  - 「唤醒」排序前排准确呈现 `u0a*` 与数字 UID 应用并显示 `N/W`（`530/W`、`152/W`、`22/W`、`11/W`、`3/W`），已归档应用不再出现在前排；
- **构建与静态门禁**：经典版（`MineApp-5.6.apk`，`com.henry.appmanager`）与多通道版（`MineApp-5.6-multi.apk`，`com.henry.appmanager.multi`）均通过 JS 接口注解检查（48 个）、`node --check`（4 段内联脚本）、`git diff --check`、`aapt2 dump badging`（`versionCode 260 / 5.6`）、`apksigner verify` 与零崩溃启动验证。

---

## English

### Highlights

**1. Archived App Shortcuts ("Pin") with 10s Auto Re-Archive**

- When all selected apps are archived, the bottom Archive button switches to **Pin** (`建标`) to batch-create desktop shortcuts (apps without a launcher icon are skipped/disabled);
- Works for both regular apps (`disable-user`) and launchable system apps archived via `pm uninstall --user 0`, automatically restoring and re-archiving each app with its original method;
- Composes each app's original icon with a compact hollow padlock overlay at the top-right safe area;
- Launching via the shortcut temporarily wakes the app without clearing its **Archived** badge in Mine App;
- Leaving foreground (Home / app switch / screen off) immediately shows a toast (`10s后该应用自动归档`), cancels if you return within 10s, and after 10s re-archives using the original method with toast (`已执行10s自动归档`) while keeping the shortcut intact;
- All Pin actions are logged in Operation History.

**2. Keep AOT Rewrite & Route-Shadowing Fix**

- Fixed a long-standing prefix-shadowing bug in `gen_assets.py` where `/api/aot` swallowed `/api/aotkeep` and `/api/aotstate`, causing the Keep AOT toggle to fail with `"The system refused this setting"`; all 47 bridge routes now use exact path matching;
- Rewrote `AotKeeper`: runs only between **02:00–05:00**, while **charging at full battery** with the **screen off**; recompiles only apps whose AOT dropped after an **app update** (`versionCode` changed); manually reverted apps are removed and never recompiled; toggling OFF clears the baseline and toggling ON starts fresh from that moment;
- Added a concise single-line description in Settings.

**3. "Keep Accessibility" Privacy Toggle & Settings Alignment**

- Added a **Keep A11y** toggle (ON by default) beside App Lookup Index: when OFF, Mine App never auto-writes `enabled_accessibility_services` and prompts the user whenever Accessibility is needed;
- Aligned Settings controls on a consistent 3-column grid.

**4. Wakeups Sort Fix & `N/W` Display**

- Fixed `AdbService.getWakeups()` dropping all `u0aXXX` / multi-user UIDs in `dumpsys alarm` (`Alarm Stats:`), which caused third-party and `u0a*` system apps to appear with 0 wakeups and archived apps to float to the top via stable sort;
- Archived apps are now sunk to the bottom in Wakeups sort, and non-zero cumulative wakeup counts are displayed right after the idle time as `7/W`.

**5. Shizuku → Persistent `tcpip:5555` Promotion (Multi-Channel Edition)**

- After Shizuku authorization (or while idle), Mine App automatically promotes/warms local `127.0.0.1:5555` so the channel stays alive even if Shizuku exits.

### Verification

- Verified end-to-end on real hardware (MI 8 Lite / `platina`, Android 17, Classic zero-root build) across shortcut pinning & 10s re-archive for both `disable-user` and `uninstall --user 0` apps, Keep A11y manual/auto flows, Keep AOT ON/OFF baseline snapshot & wipe, and Wakeups sort + `N/W` rendering;
- Both Classic (`MineApp-5.6.apk`, `com.henry.appmanager`) and Multi-channel (`MineApp-5.6-multi.apk`, `com.henry.appmanager.multi`) APKs passed `check_js_iface.py` (48 methods), `node --check`, `git diff --check`, `aapt2 dump badging` (`260 / 5.6`), and `apksigner verify`.
