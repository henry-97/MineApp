# Mine App 5.5 · 无线 ADB 与双版本发布

## 中文

### 本版重点

**1. 手机内完成无线 ADB 配对**

首次安装不再只有电脑 `adb tcpip 5555` 一条路。Android 11 及以上可以：

- 在首屏开启 `MineApp无障碍`；
- 返回 App 后自动打开开发者选项和无线调试；
- 自动读取配对码、完成 SPAKE2 配对；
- 切换到动态 `_adb-tls-connect` 端口并建立 TLS/PTY 通道。

配对完成后，App 会通过已经建立的无线 shell 把自己拉回前台，避开 HyperOS 对后台
`startActivity` 的限制。只需连接任意 WLAN 或热点，不需要外网。

**2. 首屏双路径与旧系统降级**

- 未授权无障碍：显示“开启无障碍并自动配对”；
- 已授权且服务就绪：直接执行“无线 ADB 自动配对”；
- Android 10 及以下没有无线调试：隐藏手机内配对按钮，只保留电脑 `adb tcpip` 路径。

**3. 无障碍名称与历史项清理**

显示名统一为 **`MineApp无障碍`**，正式组件为
`com.henry.appmanager.MineAppAccessibilityService`。

有 shell 通道时，启动过程会：

- 将同包的旧 `.A11yService` 替换为新组件；
- 从无障碍列表移除 `com.henry.appmanager.next / mig1 / mig2` 的旧组件；
- 卸载这些历史迁移包，避免设置里继续出现“MineApp应用查找”。

**4. 两个版本严格分离**

| 文件 | 包名 | 说明 |
|---|---|---|
| `MineApp-5.5.apk` | `com.henry.appmanager` | 经典版（ADB / 无线 ADB） |
| `MineApp-5.5-multi.apk` | `com.henry.appmanager.multi` | 多通道版（ADB / 无线 ADB / Root / Shizuku） |

两个 APK 必须下载与当前已安装包名对应的版本。应用内更新会按当前包名选择资产，
不会把多通道版装成经典版，反之亦然。

### 验证

- Redmi / HyperOS 15 真机：首屏双路径、无障碍授权后直接配对、动态端口切换、shell 回切通过；
- 模拟器：旧包与旧无障碍组件清理通过；
- `aapt2 dump badging`：两个 APK 均为 `5.5 / versionCode 250`；
- `apksigner verify`、JS 语法检查和构建检查通过。

---

## English

### Highlights

**1. Pair ADB over Wi-Fi on the phone**

On Android 11 and newer, the first-run screen can enable **MineApp Accessibility**, return to
the app, then automatically open Wireless debugging, read the pairing code, complete SPAKE2
pairing, switch to the dynamic `_adb-tls-connect` port, and establish the TLS/PTY channel.

After pairing, the app returns to the foreground through the newly established wireless shell,
avoiding HyperOS restrictions on background `startActivity`. A connected WLAN or hotspot is
required; internet access is not.

**2. Two first-run paths**

- Accessibility not enabled: show “Enable accessibility and pair”.
- Accessibility ready: run “Pair ADB over Wi-Fi” directly.
- Android 10 and older: hide the on-device pairing action and keep only the PC
  `adb tcpip` path.

**3. Accessibility rename and legacy cleanup**

The user-facing name is **MineApp Accessibility**, backed by
`com.henry.appmanager.MineAppAccessibilityService`. When a shell channel is available, startup
replaces the old `.A11yService`, removes legacy accessibility entries, and uninstalls the old
`next / mig1 / mig2` packages.

**4. Separate editions**

Download the APK matching the installed package name:

| File | Package | Edition |
|---|---|---|
| `MineApp-5.5.apk` | `com.henry.appmanager` | Classic Edition (ADB / Wireless ADB) |
| `MineApp-5.5-multi.apk` | `com.henry.appmanager.multi` | Multi-Channel Edition (ADB / Wireless ADB / Root / Shizuku) |

The in-app updater selects the APK by package name, so the two editions cannot be mixed.

### Verification

- Redmi / HyperOS 15: first-run paths, accessibility pairing, dynamic-port switch, and shell
  return verified;
- Emulator: legacy package/accessibility cleanup verified;
- Both APKs report `5.5 / versionCode 250`;
- `apksigner verify` and JavaScript syntax checks passed.
