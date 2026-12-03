# Mine App 5.5.3 · 无线配对自动持久化（`tcpip:5555`）与 AOT 状态同步修复

## 中文

### 这次修复

**1. 无线配对成功后自动开启 `tcpip:5555`，告别退出一段时间后掉线（零 Root · 零弹窗）**

系统（尤其是 HyperOS / MIUI）会在换网、熄屏或空闲一段时间后自动关闭无线调试；同时旧版在无线配对成功后漏写 `execChannel="wifi"`，重进 App 进程重建时会被 `syncChannel()` 误切回未开启的 `5555` 端口，导致「明明刚配对好，过一会儿就未连接」。

5.5.3 现在会在无线调试配对成功后，趁当前已持有认证连接，直接通过 ADB 协议发送 `tcpip:5555`（与电脑端 `adb tcpip 5555` 等价，由 `adbd` 自身执行，**完全无需 Root 和电脑**），并用同一把已随 SPAKE2 写入设备 `adb_keys` 的配对密钥静默完成 `127.0.0.1:5555` 认证（**零授权弹窗**），自动切入持久本地 ADB 通道：

- 之后即使系统自动关闭无线调试、断开 Wi-Fi（纯 4G/5G 移动网络）甚至无障碍被系统回收，MineApp 依然保持在线直到手机重启；
- 若极少数 ROM 限制了 `tcpip:5555`，会自动无损回退并正确持久化无线 TLS 通道，不再丢失；
- 从旧版升级上来且仍停在无线 TLS 会话的用户，后台空闲时也会自动静默升级为 `tcpip:5555`；
- 手机重启后只要再开一次无线调试，连入 WLAN 后也会自动发现并重新升回 `5555`。

**2. 修复卸掉多通道版换经典版 / 无线配对后所有 AOT 开关全显示关闭**

- 修复 `AdbService.shLong()` 在无线 TLS 模式下漏掉 `if (tlsMode)` 分支（导致 `/api/aotsync` 批量同步 AOT、单应用 AOT 编译 `setAot()` 与后台 AOT 保持全部用明文连 TLS 端口失败）以及 `drop()` 未关闭 `longConn` 的问题；
- `/api/aotsync` 改走独立重查询连接 `shellSlow`（不与 AOT 编译抢锁），拉取所有包的 `[status=...]` 并在失败时显式返回错误标记；
- 修复前端 `load()` 在 `adb_ok === false`（配对前）提前把 `aotSynced` 锁死为 `true` 的缺陷：现在未连接不锁死，配对连通或从断开恢复后自动同步设备上所有真实 AOT 状态，重装/换版后已编译应用的绿色 AOT 开关立即可见。

**3. 顺手修复无障碍自愈旧类名残留**

修复 `MainActivity.healA11yBinding()` 仍写入旧服务名 `A11yService` 的遗留问题，统一为 `MineAppAccessibilityService`，在持久 `5555` 通道下可自动补回被系统回收的无障碍绑定。

### 验证（经典版零 Root 路径 · `ro.adb.secure=1`）

- **备用机（MI 8 Lite / `platina`，crDroid 13.1 / Android 17，经典版）**：
  - **阶段 A（冷装闭环）**：`adb usb` 关闭 `5555`（确认 `5555` 未监听）+ `pm clear` 清空本地数据 + 关闭无线调试 → 一键点击「无线 ADB 自动配对」→ 6.0 秒完成无线配对 → 自动发送 `tcpip:5555`（响应 `restarting in TCP mode port: 5555`）→ 第 1 次探测即零弹窗静默认证 `127.0.0.1:5555` 成功 → 9.5 秒自动拉回前台并加载全部 410 应用；
  - **阶段 B（断连压力测试）**：强杀 App 进程 + 关闭无线调试（`adb_wifi_enabled = 0`）+ 关闭 Wi-Fi（纯 LTE）+ 清空无障碍服务列表 → 重新打开 App，秒连 `127.0.0.1:5555`（零弹窗、零掉线），自动自愈无障碍服务，并视觉核对已编译系统包（如 `com.android.axion.sandbox`）绿色 AOT 开关准确恢复开启；
- **构建与静态检查**：经典版（`MineApp-5.5.3.apk`）与多通道版（`MineApp-5.5.3-multi.apk`）均通过 `py_compile`、JS 接口注解检查（46 个）、前端 JS 语法检查、`git diff --check`、`aapt2 dump badging`（`versionCode 253 / 5.5.3`）与 `apksigner verify`。

---

## English

### Fixed

**1. Auto-promote wireless pairing to persistent `tcpip:5555` (no root, no extra popup)**

Android / HyperOS often turns off Wireless debugging after network switches, screen-off periods, or idle timeouts. In addition, `AdbService.enableWireless()` did not persist `execChannel="wifi"`, so restarting the app caused `Bridge.syncChannel()` to fall back to unopened port `5555`.

Starting with 5.5.3, immediately after wireless SPAKE2 pairing succeeds, Mine App sends the ADB protocol service request `tcpip:5555` over the authenticated TLS link (equivalent to `adb tcpip 5555`, executed by `adbd` itself without root or a PC), silently authenticates `127.0.0.1:5555` using the exact paired key already stored in `/data/misc/adb/adb_keys` (zero authorization dialog), and switches to the persistent local TCP channel:

- Even after Wireless debugging turns off, Wi-Fi disconnects (cellular-only), or accessibility is unbound, Mine App stays connected until the phone reboots;
- On any ROM that rejects `tcpip:5555`, Mine App falls back cleanly to wireless TLS with `execChannel="wifi"` properly persisted;
- Existing wireless TLS sessions upgraded from 5.5.2 are promoted automatically while idle.

**2. Fix missing AOT switches after fresh install / switching from Multi to Classic edition**

- Fixed `AdbService.shLong()` missing the `if (tlsMode)` branch (which broke `/api/aotsync`, `setAot()`, and background AOT keep in wireless TLS mode) and closed `longConn` properly in `drop()`;
- Moved `/api/aotsync` onto the dedicated `shellSlow` connection, fetched all `[status=...]` entries, and returned an explicit error sentinel on failure;
- Prevented `frontend.py` from locking `aotSynced = true` while `adb_ok === false`, ensuring full AOT state sync runs automatically once connected.

**3. Fix legacy accessibility component name in `MainActivity.healA11yBinding()`**

Updated the stale `A11yService` class reference to `MineAppAccessibilityService`.

### Verification

- **MI 8 Lite (`platina`, crDroid 13.1 / Android 17, `ro.adb.secure=1`, Classic edition — zero root/Shizuku code)**:
  - Cold start (`adb usb` with port 5555 closed, `pm clear`, Wireless debugging OFF): one tap paired wirelessly in 6.0s, sent `tcpip:5555` over TLS, passed silent RSA auth on `127.0.0.1:5555` on the 1st probe with zero popup, and returned to foreground in 9.5s with all 410 apps loaded;
  - Offline survival stress test: force-stopped the app, disabled Wireless debugging, disabled Wi-Fi (LTE only), and cleared accessibility services → relaunching connected immediately over `127.0.0.1:5555`, self-healed accessibility, and accurately restored green AOT switches (verified visually on `com.android.axion.sandbox`);
- **Static & package gates**: Both Classic (`MineApp-5.5.3.apk`) and Multi-channel (`MineApp-5.5.3-multi.apk`) builds passed `py_compile`, JS interface check (46 methods), `node --check`, `git diff --check`, `aapt2 dump badging` (`253 / 5.5.3`), and `apksigner verify`.
