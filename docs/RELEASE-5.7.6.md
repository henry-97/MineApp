# Mine App 5.7.6 · 性能调优「暂停执行已缓存的应用（墓碑机制）」文案微调

## 中文

### 改进

- 将「性能调优」抽屉内新增开关的标题更新为 **「暂停执行已缓存的应用（墓碑机制）」**，更直观说明该开关对应的 Android 11+ 原生后台缓存冻结能力（默认关闭，开启写入 `global cached_apps_freezer = enabled`，关闭恢复系统默认，重启生效）。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.7.6.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.7.6-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版 + 多通道版同步覆盖安装）**：性能调优抽屉完整显示「暂停执行已缓存的应用（墓碑机制）」与当前开关状态，设置页显示 `v 5.7.6`，全程 `logcat -b crash` 0 崩溃；
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（49 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 276 / 5.7.6`）与 `apksigner verify`。

---

## English

### Improvements

- Updated the new Performance tuning toggle title to **"Suspend cached apps (Freezer)"** (`暂停执行已缓存的应用（墓碑机制）`) to make the Android 11+ native cached-process freezer capability clearer at a glance (off by default; reboot required).

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.7.6.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.7.6-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified live on MI 8 Lite (`platina`, Android 17, Classic & Multi-Channel installed): Performance tuning drawer shows the updated title cleanly, Settings shows `v 5.7.6`, 0 crashes in `logcat -b crash`;
- Both APKs passed `check_js_iface.py` (49 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`276 / 5.7.6`), and `apksigner verify`.
