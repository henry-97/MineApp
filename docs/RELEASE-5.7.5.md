# Mine App 5.7.5 · 性能调优新增「暂停执行已缓存的应用」开关

## 中文

### 新增与改进

**1. 性能调优面板新增「暂停执行已缓存的应用」开关（默认关闭）**

- 在「性能调优」抽屉新增 Android 11+ 原生后台冻结开关（`global cached_apps_freezer`），**默认关闭**，支持全品牌 Android 通过纯 ADB / 无线 ADB 直接切换：
  - **开启**：显式写入 `settings put global cached_apps_freezer enabled`，启用内核 cgroup v2 后台缓存进程冻结，降低后台 CPU 抢占与耗电；
  - **关闭**：删除自定义键值（回退系统默认策略，不破坏厂商原有配置）；
  - 切换后弹出简短提示「已保存，重启手机后生效」，Android 10 及以下设备自动隐藏该项。

### 下载哪个

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.7.5.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.7.5-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。

### 验证

- **真机实测（MI 8 Lite / `platina`，Android 17，经典版 + 多通道版同步覆盖安装）**：
  - 打开「性能调优」面板，准确呈现「暂停执行已缓存的应用」及其简短单句说明；
  - 实测关闭（`null`）→ 开启（`settings get global cached_apps_freezer` 变为 `enabled` 并弹出重启生效提示）→ 关闭（恢复 `null`）完整闭环与界面状态回显；
  - 设置页显示 `v 5.7.5`，全程 `logcat -b crash` 0 崩溃。
- **构建与静态门禁**：经典版与多通道版均通过 JS 接口注解检查（49 个）、内嵌 JS `node --check`、`git diff --check`、`aapt2 dump badging`（`versionCode 275 / 5.7.5`）与 `apksigner verify`。

---

## English

### Highlights

**1. Added "Suspend cached apps" Toggle in Performance Tuning (Off by Default)**

- Added an Android 11+ native `cached_apps_freezer` switch to the **Performance tuning** sheet (default **OFF**), usable across all Android brands over plain ADB / Wireless ADB:
  - **ON**: writes `settings put global cached_apps_freezer enabled` to freeze cached background processes via kernel cgroup v2 and cut background jank/drain;
  - **OFF**: clears the override (`settings delete global cached_apps_freezer`, falling back to `default` if retained) to restore factory behavior;
  - Shows a brief toast ("Saved — reboot to take effect") on toggle, and hides automatically on Android 10 and below.

### Which APK to Download

| File | Package Name | Description |
|---|---|---|
| `MineApp-5.7.5.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.7.5-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

Both packages can be installed side by side without conflict. Download the edition matching your currently installed version when upgrading.

### Verification

- Verified live on MI 8 Lite (`platina`, Android 17, Classic & Multi-Channel installed): Performance tuning drawer shows "Suspend cached apps" cleanly; verified OFF (`null`) → ON (`enabled` + reboot toast) → OFF (`null`) round-trip against `settings get global cached_apps_freezer`; Settings displays `v 5.7.5`; 0 crashes in `logcat -b crash`.
- Both APKs passed `check_js_iface.py` (49 methods), embedded JS `node --check`, `git diff --check`, `aapt2 dump badging` (`275 / 5.7.5`), and `apksigner verify`.
