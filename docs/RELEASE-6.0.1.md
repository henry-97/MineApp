# Mine App 6.0.1 · 墓碑开关说明优化、跨版本状态读取与重启落盘加固

## 中文

### 改进与修复

- **墓碑机制说明更直观**：将「性能调优」内「暂停执行已缓存的应用（墓碑机制）」副标题调整为 **「部分ROM会强制覆盖此项」**（例如 HyperOS / MIUI 开机启动内置 Millet 墓碑引擎后会主动将 AOSP `cached_apps_freezer` 重置为 `disabled` 以避免冲突），帮助用户明确系统级行为边界；
- **跨 Android 11–17 墓碑状态识别补全**：
  - `tuningJson()` 优先通过 `Settings.Global` 本地免权直读显式值，重启刚进应用、ADB 尚未重连时也能准确反映显式配置；
  - 当系统为 `default` / `null` 时，依次兼容回查 `dumpsys activity cao`（Android 16/17+）、`dumpsys activity settings`（Android 11–15）与 `device_config`；
- **应用内重启前落盘缓冲**：`rebootDevice()` 在触发重启前增加 `sleep 1; sync;` 落盘缓冲，避免刚修改系统设置后立刻点击重启导致 `SettingsProvider` 尚未落盘而丢失写入。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.0.1.apk` | `com.henry.appmanager` | 181.2 KB (`185,578 B`) | 经典版（ADB / 无线 ADB，无 Shizuku 依赖） |
| `MineApp-6.0.1-multi.apk` | `com.henry.appmanager.multi` | 197.2 KB (`201,962 B`) | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### SHA-256 校验

```text
50EAB8AA0140F19DA0C7AA8710FDB3945D5A7DD31B200C3004B09DFE0D8AB05D  MineApp-6.0.1.apk
2C5F2D06A2B86C84D47926D9A2D5B0F717084E746742F0BAEC2F642F1BFF326E  MineApp-6.0.1-multi.apk
```

### 验证

- **主力机真机验收（Redmi Note 12 Turbo / `marble`，HyperOS `OS3.0.5.0.VMRCNXM` / Android 15）**：覆盖安装 `MineApp-6.0.1-multi.apk`（`versionCode=301 / 6.0.1`），实机截屏核验性能调优抽屉中「部分ROM会强制覆盖此项」单行排版与开关展示正常，全程 `logcat -b crash` 零异常。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（53 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 301 / 6.0.1`）与 `apksigner verify`（v2/v3）。

---

## English

### Improvements & Fixes

- **Clearer Freezer subtitle**: Updated the Performance tuning subtitle for **Suspend cached apps (Freezer)** to **"Some ROMs forcibly override this setting"** (for example, HyperOS / MIUI resets AOSP `cached_apps_freezer` to `disabled` on boot once its built-in Millet freezer initializes, preventing dual-freezer conflicts);
- **Android 11–17 freezer state detection**:
  - Reads explicit `Settings.Global.cached_apps_freezer` locally via `ContentResolver` (no ADB required), keeping the switch accurate even right after reboot before ADB reconnects;
  - When set to `default` / `null`, probes `dumpsys activity cao` (Android 16/17+), `dumpsys activity settings` (Android 11–15), and `device_config` in order;
- **Pre-reboot flush buffer**: Added `sleep 1; sync;` in `rebootDevice()` before rebooting so recent `settings put` changes are flushed to disk by `SettingsProvider`.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.0.1.apk` | `com.henry.appmanager` | 181.2 KB (`185,578 B`) | Classic Edition (ADB / Wireless ADB, zero Shizuku deps) |
| `MineApp-6.0.1-multi.apk` | `com.henry.appmanager.multi` | 197.2 KB (`201,962 B`) | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### SHA-256 Checksums

```text
50EAB8AA0140F19DA0C7AA8710FDB3945D5A7DD31B200C3004B09DFE0D8AB05D  MineApp-6.0.1.apk
2C5F2D06A2B86C84D47926D9A2D5B0F717084E746742F0BAEC2F642F1BFF326E  MineApp-6.0.1-multi.apk
```

### Verification

- **Redmi Note 12 Turbo (`marble`, HyperOS `OS3.0.5.0.VMRCNXM` / Android 15)**: Verified covering install of `MineApp-6.0.1-multi.apk` (`versionCode=301 / 6.0.1`), Performance tuning layout screenshot, and zero crash logs.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (53 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`301 / 6.0.1`), and `apksigner verify` (v2/v3).
