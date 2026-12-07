# Mine App 5.7.7 · 重启后自动恢复本地 ADB 5555（免电脑重授权）

## 中文

### 新功能与改进

- **重启自恢复 ADB（Android 11+，默认开启，强烈建议开启）**：
  - 位于 **「性能调优」→「Millet 白名单」上方**，右侧同步提供 **「重启」** 按钮（带二次确认）与开关；
  - 当应用持有可用调试通道时，自动为自身授予一次 `WRITE_SECURE_SETTINGS` 权限（重启与覆盖更新均持久保留，无需手动配置）；
  - 无论是在应用内点击「重启」，还是通过电源键 / 系统更新从外部直接重启手机，开机解锁后只要设备连上任意曾勾选「始终允许」的 WLAN（**无需外网连通性**，无网路由或其他设备热点均可），MineApp 将在后台自动：`临时打开无线调试 → mDNS 发现本地端口 → TLS 协议级下发 tcpip:5555 → 验证 127.0.0.1:5555 静默认证通过 → 自动关闭无线调试`；
  - 恢复出 `5555` 后即便立刻关闭 Wi-Fi 也能一直使用直到下次重启；户外无 Wi-Fi 开机时由 `JobScheduler` 零耗电挂起，等稍后连上 WLAN 即自动完成恢复；若被 ROM 限制自启动，打开应用首次连接时也会自动快路径拉回。
- **断连横幅优化**：已具备自恢复条件但重启后尚未连网时，横幅直接提示连接任意已信任 WLAN 即可自动恢复，连网后提供一键「立即恢复本地 ADB」。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.7.7.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.7.7-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机端到端验证（MI 8 Lite / `platina`，Android 17，经典版 + 多通道版共存安装）**：
  - 自动授予 `WRITE_SECURE_SETTINGS` 生效，应用内点击「重启」完整重启后，未打开 App、未连接电脑 `tcpip`，收到 `BOOT_COMPLETED` 后 **2.90 秒** 自动恢复 `127.0.0.1:5555` 并关闭 `adb_wifi_enabled=0`，随后关闭 Wi-Fi 实证离线可用；
  - 关 Wi-Fi 外部 `adb reboot` 重启后，`BootReceiver` 登记 `JobScheduler` 零耗电挂起，10 秒后开启 Wi-Fi 即由 `AdbRecoverJobService` 自动唤醒并在 **2.66 秒** 内完成 `5555` 恢复与无线调试关闭。
- **主力机验证（Redmi Note 12 Turbo / `marble`，HyperOS `OS3.0.5.0.VMRCNXM` / Android 15）**：
  - 自动授予 `WRITE_SECURE_SETTINGS` 生效；`adb usb` 停掉 `5555` 模拟重启失联后，MineApp 以普通 App 身份写 `adb_wifi_enabled=1` 获 HyperOS 直接放行，**2.09 秒** 完成 `tcpip:5555` 恢复并关闭无线调试；性能调优页单行说明与排版实机截图验收通过。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（53 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 277 / 5.7.7`）与 `apksigner verify`。

---

## English

### New Features & Improvements

- **Auto-recover ADB on reboot (Android 11+, enabled by default, recommended)**:
  - Placed in **Performance tuning** directly above **Millet allowlist**, alongside an in-app **Reboot** button (with confirmation) and toggle;
  - Automatically self-grants `WRITE_SECURE_SETTINGS` whenever any debug channel is active (persists across reboots and upgrades);
  - Whether rebooted from the in-app button or externally (power button / system update), once unlocked and connected to any trusted WLAN (**no internet required** — offline routers or another device's hotspot work), MineApp automatically enables Wireless debugging briefly, discovers the local mDNS port, sends `tcpip:5555` over TLS using the paired key, verifies silent auth on `127.0.0.1:5555`, and turns Wireless debugging back off;
  - Once `5555` is restored, it keeps working even with Wi-Fi turned off until the next reboot. If booted offline, `JobScheduler` waits with zero polling and triggers immediately upon joining any Wi-Fi network; opening the app also provides an instant recovery fallback if autostart is restricted.
- **Disconnected banner**: Shows tailored post-reboot WLAN waiting hints and a one-tap **Restore local ADB now** action when auto-recovery is ready.

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.7.7.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.7.7-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- **MI 8 Lite (`platina`, Android 17, Classic & Multi-Channel)**: Verified full in-app reboot zero-touch recovery in **2.90 s** after `BOOT_COMPLETED` (plus offline verification with Wi-Fi off) and external offline reboot + delayed Wi-Fi `JobScheduler` recovery in **2.66 s**.
- **Redmi Note 12 Turbo (`marble`, HyperOS `OS3.0.5.0.VMRCNXM` / Android 15)**: Verified automatic `WRITE_SECURE_SETTINGS` grant, unprivileged app `adb_wifi_enabled` recovery of `tcpip:5555` in **2.09 s** (with automatic `adb_wifi_enabled=0` cleanup), and Performance tuning single-line layout.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (53 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`277 / 5.7.7`), and `apksigner verify`.
