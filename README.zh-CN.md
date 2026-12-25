<p align="center">
  <b>简体中文</b> · <a href="README.md">English</a>
</p>

<p align="center">
  <img src="docs/app-icon.png" width="96" alt="Mine App">
</p>

<h1 align="center">Mine App · 应用管理器</h1>

<p align="center">
  <a href="https://github.com/henry-97/MineApp/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/henry-97/MineApp/total?style=flat-square&amp;color=brightgreen"></a>
  <a href="https://github.com/henry-97/MineApp/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/henry-97/MineApp?style=flat-square&amp;color=gold"></a>
  <a href="https://github.com/henry-97/MineApp/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/henry-97/MineApp?style=flat-square"></a>
  <a href="https://github.com/henry-97/MineApp/blob/main/LICENSE"><img alt="License" src="https://img.shields.io/github/license/henry-97/MineApp?style=flat-square"></a>
</p>

<p align="center">
  <a href="https://github.com/henry-97/MineApp/releases/tag/v7.0.6"><img alt="v7.0.6 APKs under 300 KiB" src="https://img.shields.io/badge/v7.0.6%20APKs-%3C300%20KiB-0F6E56?style=flat-square"></a>
  <img alt="Android 7.0 and later" src="https://img.shields.io/badge/Android-7.0%2B-0F6E56?style=flat-square">
  <img alt="targetSdk 35" src="https://img.shields.io/badge/targetSdk-35-0F6E56?style=flat-square">
</p>

<p align="center">
  <a href="https://www.mineapp.download/"><b>官网与使用说明</b></a> · <a href="https://github.com/henry-97/MineApp/releases/latest"><b>下载 APK</b></a> · <a href="https://www.bilibili.com/video/BV1HdUFz1E96">视频教程</a>
</p>

> **Mine App（应用管理器）可以限制后台活动、归档闲置应用，支持 Android 7.0 及以上系统。** 经典版无需 Root 或 Shizuku。
>
> - **安装包小。** [v7.0.6](https://github.com/henry-97/MineApp/releases/tag/v7.0.6) 经典版为 **257.2 KiB**，多通道版为 **269.2 KiB**。两个版本均使用系统 API，不含原生 `.so` 库。
> - **免电脑无线配对 · 重启自恢复加固**：Android 11+ 可在手机本机约 6–7 秒自动完成无线调试配对并接管本地 `5555` 通道；开启「重启自恢复 ADB」（7.0 新增可信 BSSID 白名单兜底）后，手机重启连上常用 Wi-Fi 即可自动拉回通道，户外无网时静默等待零耗电。
> - **重启不丢限制**：**一次限制，永久生效**。归档与限制都写在系统状态里，**手机重启后依然生效**，不需要重新设置；哪怕未启用重启自恢复，已经限制、归档的应用也不会放开。
> - **增效提速·低打扰**：跨系统 **四级自动升级归档（L1–L4）** + **桌面建标**（支持 **建标亮屏保活** 与 **息屏后清理内存**）、三层深度后台限制与原生墓碑开关；**动态零事件无障碍**平时 `99.9%` 时间零屏幕事件订阅、不刷隐私记录；读内存与实时功率均走系统 API 不跑 shell，熄屏自动降频，后台 45 秒内零次 shell 调用。
> - **性能模式不费电**：它只解除 CPU 峰值主频上限，不会让 CPU 一直满血跑——前台任务干完就回落低频。真正吃掉待机的是后台偷偷唤醒，所以推荐「**性能模式 + 限制后台**」，比压主频的「均衡」更快也更省。
> - **底层级加速与日常刚需**：原生支持 AOT Speed 单应用/批量静态预编译 + **夜间 AOT 保持**（仅凌晨 02:00–05:00 满电息屏补编）、10 万+ 应用风险库（仅保留本机已安装应用，不占存储）与独家反馈、零拷贝即时分享 APK、本地 `.apk/.apk.1` ADB 直装，以及免权限归档/限制列表备份与恢复。

---

## 这是什么

Android 上想让不常用的应用「彻底别动」，常见办法是冻结。但主流方案要么要 root，要么要装
Shizuku / 冰箱 / 黑洞一整套，**让本就有限的存储空间更加拥挤**。

Mine App 换了个思路 —— **在保持极致轻量的前提下，做到单 APP 部署**：

**手机自己连自己的 adbd，6.0 起连电脑都不必碰。**

- **Android 11+（首选）**：App 内置纯 Java RFC 8446 TLS 1.3 配对客户端（`PairTls.java`，实机握手 64–101 ms、0 个原生 `.so`），在手机本机约 6–7 秒即可自动完成无线调试配对并拉起本地 `127.0.0.1:5555` 持久通道；在「性能调优」里打开 **「重启自恢复 ADB」** 后，重启手机连上 Wi-Fi 即可自动恢复通道。
- **Android 7–10 或不便开无障碍**：在首次安装时用电脑执行一次 `adb tcpip 5555`（数据线或无线调试均可，见下文 **首次配置**）即可。

App 内置精简 ADB 客户端（支持 shell v2 传输），用私有目录里的 RSA 密钥完成认证，之后直接下发 `pm` / `am` / `cmd` 命令。
密钥存在私有目录，覆盖安装时原样保留 —— **软件更新后授权自动继承，无需再次配置**。

**从此电脑彻底退场** —— L1–L4 四级归档、桌面建标、息屏清理、深度限制、墓碑开关、AOT 预编译、本地直装 APK 与性能档位，全部在手机屏幕上点几下完成。
即便重启后暂未连入 Wi-Fi 或未启用重启自恢复，所有已设限制与归档依然永久有效，只是暂不能刷新应用列表。

经典版可以独立完成这些操作。常驻通知栏会显示电池和内存使用情况。

<p align="center">
  <img src="docs/main.jpg" width="320" alt="主界面">
</p>

### 数据刷新：压低自身负载，也不让信息变旧

常驻类工具最怕自己变成新的耗电源头。Mine App 的取数原则是「**能用系统 API 就不跑 shell，能少跑就少跑**」：

| 频率 | 取什么 | 怎么取 |
|---|---|---|
| **屏幕亮 3 秒 / 熄屏 60 秒** | 内存占用 | `ActivityManager.MemoryInfo` 系统 API，**不跑任何 shell 命令** |
| **屏幕亮 3 分钟 / 熄屏 30 分钟** | 电池健康、归档数、限制数、**限制补做** | `dumpsys battery` + `dumpsys batterystats` + 4 条 `pm` / `appops` + 1 条 `ps` + 批量 `am set-standby-bucket` |

四点说明：

- **读内存改用系统 API**：早期版本是每 3 秒跑一次 `cat /proc/meminfo`，走 Shizuku / ADB 时等于每 3 秒 fork 一个进程 —— 这才是待机耗电的大头。现在读的是系统侧同一份数据，零进程开销。
- **频率跟着屏幕走，不看 App 在不在前台**：屏幕亮着时你随时可能下拉通知栏看数字，所以不管 App 在前台还是后台，内存都 3 秒刷一次；熄屏后没人看得到，降到 60 秒。
- **重活才低频**：电池健康、归档 / 限制统计要跑 `dumpsys` 和 `pm`，比读内存重得多，所以亮屏时 3 分钟才做一回，熄屏后 30 分钟一回。
- **限制补做跟全量刷新同一节拍**：应用的**待机分组**会被「用户主动打开应用」重置——打开过一次就回到活跃档，限制随之失效。所以每次全量刷新时，对**已限制且当前有进程**的应用重新写一次系统最严档的分组。实测通常 38 个左右，拼成一条 shell 批量执行约 1.7 秒；没进程的包直接跳过（它没在跑，等它下次起来，下一轮自然会把它压回去）。这里**没有独立定时器**，`FULL_GAP` 改成多少它就跟着多少，不会出现两处周期不一致。

点亮屏幕会立即补刷一次，不会看到熄屏前的旧数字。

**手动刷新按钮**除了重新拉列表，还会让通知栏的电池 / 归档 / 限制数字立刻也跟着刷新一次，不用等定时周期。

实测：后台 45 秒内的 shell 调用从 **15 次降到 0 次**。限制补做让每天 CPU 时间从约 7 分钟增加到约 14 分钟，折算成整机电量约 **0.8%**。

主界面还留了**手动刷新按钮** —— 想立刻确认状态时点一下，不用等下一轮。

一句话：**高频只看最轻的指标，重活交给低频，熄屏几乎不干活。**

### 和常见方案比

| | **Mine App** | 系统「强行停止」 | 冰箱 Ice Box | 黑洞 Hail |
|---|---|---|---|---|
| 需要 root | **否** | 否 | 否 | 否 |
| 依赖 Shizuku | **否 ✓** | 否 | 是 | 是 |
| 自带 ADB 客户端 | **是（含纯 Java 无线配对） ✓** | — | 否（走 Shizuku） | 否（走 Shizuku） |
| 需要常驻后台服务 | **仅通知栏 ✓** | 否 | 是（Shizuku 常驻） | 是（Shizuku 常驻） |
| APK 体积 | **257.2 KiB（经典版） ✓** | 系统自带 | 数 MB | 数 MB |
| 批量冻结 / 解冻 | **支持** | — | 支持 | 支持 |
| 桌面建标 + 自动回档 | **支持 ✓** | — | 部分支持 | 部分支持 |
| 冻结后重启仍有效 | **是（支持重启自恢复通道） ✓** | 否 | 是 | 是 |
| 性能档位 / 墓碑开关 | **支持 ✓** | — | — | — |
| 单应用 AOT & 夜间保持 | **支持 ✓** | — | — | — |
| PSS 内存排序 | **支持 ✓** | — | — | — |
| 进程明细（CPU / 内存 / oom / 周唤醒） | **支持 ✓** | — | — | — |

> **✓** 标出的是 Mine App 相对占优的项。
> 「自带 ADB 客户端」指应用自己实现了 ADB 协议（CNXN / AUTH / OPEN / WRTE），直接连手机本机的 adbd ——
> 所以不需要装 Shizuku 之类的外部工具，一次性授权后就能独立运行。
> 冰箱 / 黑洞两列依据其公开说明与常见用法整理，细节以各自文档为准。

## 项目采用与维护

截至 2026 年 12 月 25 日，Mine App 收到 **400 个 Star**，[GitHub 上的 139 个版本](https://github.com/henry-97/MineApp/releases)累计有 **13,139 次 APK 下载**。下载次数包含更新和重复下载，不含官网直链下载。

[Henry](https://github.com/henry-97) 负责维护经典版和多通道版。截至 [v7.0.6](https://github.com/henry-97/MineApp/commits/1343935d1e20cf44b574cdb079270131d5cb1f8d/)，主分支已有 276 次提交，11 个公开 Issue 均已收到维护者回复。

| 社区反馈 | 版本改进 |
|---|---|
| [让旧手机也能使用 Mine App（#12）](https://github.com/henry-97/MineApp/issues/12) | [v6.7.6](https://github.com/henry-97/MineApp/releases/tag/v6.7.6) 将最低 Android API 级别从 26 降到 24，并修复了旧版 WebView 的显示问题。 |
| [自定义 ADB 端口（#1）](https://github.com/henry-97/MineApp/issues/1#issuecomment-6537416510) | [v3.8.2](https://github.com/henry-97/MineApp/releases/tag/v3.8.2) 增加端口设置，并在本机保存用户的选择。 |

## 参与贡献

欢迎用中文或英文[反馈问题或提出建议](https://github.com/henry-97/MineApp/issues)。遇到兼容性问题，请注明设备型号、Android 和 ROM 版本、Mine App 版本号、所用版本（经典版或多通道版）及复现步骤。发布日志和截图前请隐去个人信息。

欢迎通过 [Pull Request](https://github.com/henry-97/MineApp/pulls) 贡献代码、翻译和文档。每次尽量围绕一个问题改动，附上相关 Issue 链接（如有），并说明验证方法和结果。涉及两个版本时，请注明实际测试了哪些版本。

## 功能

| 功能 | 说明 |
|---|---|
| **本机无线自动配对 & 重启自恢复加固**（6.0–7.0） | Android 11+ 内置纯 Java RFC 8446 TLS 1.3 配对（64–101 ms，0 原生 `.so`），手机内约 6–7 秒自动配对并切到持久 `127.0.0.1:5555`；开启「重启自恢复 ADB」后重启连 Wi-Fi 自动拉回通道，7.0 新增可信无线调试 BSSID 本地白名单与 10 秒短窗口五重安全门禁兜底（解决 Android 11/12 及部分 OEM 重启丢信任反复弹窗，硬拒 USB/RSA 弹窗） |
| **防变砖红线、10 万+ 查询库 & 独家反馈**（6.1–6.5.1） | 内置本机桌面/输入法运行时保护 + 跨 ROM 防变砖红线（离线生效），并可按需下载公开识别库（105,096 款应用，SHA-256 校验，零遥测）；**下载后本地只保留本机已安装的应用，其余规则一概不保存，绝不白白占用存储**；内置「独家反馈机制」（`ExclusiveClient`，Keystore P-256 签名按包查询，人工核验持续更新），并原生适配 Android 7–17 系统返回手势 |
| **实时电池功率 & 耗电排行**（6.1–7.0.2） | 原生 `BatteryManager` 直读实时功率（0 shell，熄屏跳过零开销，7.0.2 新增跨厂商 `µA/mA` 物理自校准兼容 ColorOS/三星等内核），温度后常显 `充电 x.xW` / `x.xW`，通知栏精简为 `功率` / `充电`；电池详情弹窗支持 0.6 秒按需查看应用耗电排行及持久化手动电池设计容量校准 |
| **功率估算与列表显示**（7.0.4–7.0.5） | 可按应用的估算功率（W）排序。默认排序下，「已归档」和「已限制」两组可分别展开。长应用名显示不全时，可在「设置 → 规则与权限」中关闭「展示标签」，安全检查仍然生效。 |
| **AppOps 权限开关 & 调用时间轴**（6.1） | 列表行内点击「权限」可按需微调 5 项后台/唤醒开关并审计 6 项敏感权限近期记录；「规则与权限 → 权限」页签按需读取 `dumpsys appops` 生成全机调用/拦截时间轴（零后台监听） |
| **跨系统四级自动升级归档（`L1 → L2 → L3 → L4`）**（6.7+） | 不写死任何系统/厂商版本号，按真实结果自动逐级升级：**L1** 全应用 `pm disable-user --user 0`（保留数据与 APK）；fail-closed 仅系统应用 **L2** `pm uninstall --user 0`；fail-closed 仅系统应用 **L3** 通过内嵌 `BinderUninstaller` + `app_process` 直调 Binder `IPackageManager.deletePackageVersioned`（绕过 HyperOS 4 等厂商 CLI 拦截，支持 `cmd package install-existing` 还原）；以及全应用无损兜底 **L4** `am force-stop` + `cmd package suspend --user 0`（「已暂停」徽章，一键 `unsuspend` 还原） |
| **桌面建标 & 建标亮屏保活**（6.0–7.0.1） | 给归档应用在桌面建带小锁头的快捷方式，点开即解冻并启动；退回桌面或锁屏后默认 30 秒自动重新归档（支持 1 秒–6 小时）。7.0.1 在性能调优新增 **「建标亮屏保活」**（默认关闭）：开启后亮屏期间不倒计时、始终保活（零前台轮询、无障碍零事件），直到息屏后才通过非精确单次闹钟开始倒计时归档，提前亮屏即刻撤销 |
| **息屏后清理内存**（7.0.1） | 性能调优页新增独立开关（默认关闭，支持 `1–180` 分钟自定义等待，`1/5/10/30` 分钟快捷预设，默认 5 分钟）。仅在息屏后登记一次不精确闹钟，提前亮屏立即撤销；执行安全 `am kill-all` 清理后台缓存，绝不强停音乐、导航、VPN、闹钟、推送及 MineApp 自身，也不拉起无线调试弹窗或打断 AOT 编译 |
| **限制** | 三步一起做：把它**移出系统的电池优化白名单** → 写系统的**最严后台档**（`set-standby-bucket restricted`，`< API 28` 自动跳过）→ 再补四条后台权限（后台运行 / 任意后台运行 / 启动前台服务 / 唤醒锁），Android 7–9 内置纯 Java `dumpsys appops` 解析降级（不依赖 `awk`）。点开时**同一个进程原地复活**，状态不丢 |
| **即时分享安装包（APK / APKS）**（6.7.5–6.7.6） | 勾选任意应用（含系统/已归档应用）后，该行原定位按钮自动切换为同款线框风 **「分享」** 按钮：单包经 `LogShareProvider` 零拷贝直出、完全不占额外存储，多包拆分应用自动无压缩打包为 `.apks` 分享；每次版本升级时自动清理临时分享/安装缓存（6.7.7） |
| **本地 `.apk` / `.apk.1` ADB 直装**（6.7.3–6.7.5） | 设置页「应用安装与授权」新增本机安装包选择（走 SAF 无需存储权限），支持标准 `.apk` 与微信/QQ `.apk.1`，内置 ZIP 与 `AndroidManifest.xml` 完整性校验，经 `pm install -r` 直装（Android 14+ 自动补带 `--bypass-low-target-sdk-block`）避开部分 ROM 拦截，安装结果 5 秒后自动清除 |
| **归档与限制列表备份与恢复**（6.7.5） | 设置页「操作历史」顶部支持免存储权限一键备份至 `Download/MineApp/`（支持自定义 SAF 目录与系统分享），可从任意位置导入备份 JSON，展示逐项明细并自动排除本应用自身后一键批量恢复 |
| **原生墓碑机制开关**（6.0+） | 性能调优内免 Root 切换系统「暂停执行已缓存的应用（Cached Apps Freezer）」，跨 Android 11–17 精准识别状态，关闭时显式写入 `disabled` 防反弹，并坦诚提示「部分ROM会强制覆盖此项」（如 HyperOS / MIUI Millet） |
| **动态零事件无障碍**（6.0） | `99.9%` 空闲时间零屏幕事件订阅（`eventTypes = 0`），仅在自动配对或建标回档的那几十秒临时开启、用完立刻归零，不在系统隐私记录里刷出几万条读取屏幕 |
| **进程明细 & 周唤醒**（5.0+） | 时间后面标 `N进程 ›`，点开看每个子进程名、累计 CPU 时间、RSS 内存、系统 oom 档位、每周唤醒次数，以及哪个还在活动。应用双开 / 手机分身进程标 `·多开`。**只在点开时查询，后台不刷新** |
| **应用查找**（3.8 起） | 点每行的定位按钮，就直接跳到该应用所在的桌面页并打开文件夹 —— 应用再多也能一眼找到。索引只需构建一次；没有索引或索引没建完时，列表上方会给出提示，点一下直达设置页补齐 |
| **白名单（免限制）** | 把应用加进系统的 doze / standby 白名单（`MILLET_NO_RESTRICT_APP`），系统不再按「长时间未使用」压制它的后台活动。**注意：这不等同于 MIUI 界面上的「省电策略 → 无限制」** —— 那个开关由 `com.miui.powerkeeper` 自己维护，写 settings 改不动，需要到应用信息页单独设置。名单内的应用会显示「白名单」胶囊并置顶；页底实时汇总已选应用的 PSS 合计。**对白名单里的应用点「限制」，会先把它移出白名单**（不移出限制写不进去），点「解除限制」时再加回去 |
| **AOT 编译 & 夜间保持** | `cmd package compile -m speed`，把 dex 提前编译成本地码，冷启动更快；**可单应用或批量编译**并自动从 `dumpsys package dexopt` 回读状态。开启**夜间保持 AOT**后仅在凌晨 02:00–05:00 满电息屏时给更新过的应用补编，手动关掉的绝不强行补回 |
| **性能档位调优 & 安全重启** | 一键切换系统性能档位，并在被系统回退后自动重新施加；应用内触发重启前先执行 `sleep 1; sync;` 落盘缓冲，避免刚改完的设置丢失 |
| **内存排序** | 按 PSS 排序，一眼看出谁在吃内存；底部实时显示整机内存占用 |
| **活跃监测** | 还在跑的应用，内存行左侧点一个**呼吸绿点**（依据系统 oom 档位判断，只有纯缓存进程不算）。谁在偷偷活动一眼就能看出来 |
| **单应用清理** | 每行一个 **×**，走 `am force-stop` 把这个应用的**所有进程**停掉，连同最近任务卡片一起清（`am stack remove`）。点完标注立刻消失、整行 0.8 秒后移除，后台异步执行 |
| **应用名解析** | 批量读「启动项 label + 应用 label」两轮解析，全部应用都显示真实名称（含中文名），不是包名 |
| **批量操作 & 复选框列滑动多选** | 已选 ≥1 个应用时支持沿左侧复选框列上下滑动连选/连取消，一键归档 / 还原 / 限制 / 解限；关闭「界面提示」时未选中应用自动收起底部按钮栏 |
| **常驻通知** | 状态栏常显实时功率（充电/功率/已充满）、温度、内存占用、归档/限制数量；内存与实时功率均走系统 API 不跑 shell，熄屏降频且跳过功率读取，待机几乎不耗电 |
| **外观、官网自更新 & 日志分享** | 6 套图标（方块 / 四叶草 × 墨绿 / 金 / 黑）、两种应用名、深浅主题、中英文；统一从官网检查更新并校验 SHA-256；设置页连击版本号三下可离线分享本应用诊断日志 |
| **列表缓存** | 拉到的列表存本地，1 分钟内重进不重复拉取 |

> **三个容易混的概念，一张表看清：**
>
> | 你在哪操作 | 实际改的是什么 | 管到哪一层 |
> |---|---|---|
> | 本应用 → **限制** | 最严待机档（`restricted`）+ 四条后台权限 | 后台进程被冻结、后台服务与闹钟起不来；前台照常，点开即解冻 |
> | 本应用 → **白名单** | 系统 doze / standby 白名单（`EXEMPTED`） | 系统要不要按「长时间未使用」压制它 |
> | MIUI 设置 → **省电策略** | `com.miui.powerkeeper` 的私有状态 | MIUI 自己的省电逻辑 |
>
> 前两个方向相反：**白名单放宽、限制收紧**。而且它们互斥 ——
> 对白名单里的应用点「限制」，会先把它移出白名单（不移出，限制写不进去），
> 解除限制时再加回去。所以同一时刻只会有一个在生效。
>
> 第三个我们写不进去 —— 想让 MIUI 界面也显示「无限制」，得去应用信息页手动选一次。

> **为什么进程内存比应用总内存还大？**
>
> 列表里的数字是 **PSS**，进程行的数字是 **RSS**，两者对共享库的算法不同：
>
> | 指标 | 共享库怎么算 | 回答的问题 |
> |---|---|---|
> | **PSS**（应用行） | 按使用它的进程数**平摊** | 这个应用实际该分摊多少物理内存 |
> | **RSS**（进程行） | 每个进程都算**全量** | 这个进程映射了多少物理页 |
>
> 举例：一个 200M 的共享库被 10 个进程使用，每个进程的 RSS 都记 200M，
> 而 PSS 只记 20M。所以**单个进程的 RSS 会比应用总 PSS 大，只有一个进程的应用也一样**。
> 两个数字都对，只是回答的问题不同 —— 想横向比较应用之间谁占得多，看 PSS（列表那个数）；
> 想知道某个进程碰了多少内存，看 RSS。

> **关于「性能模式」：它其实不费电**
>
> 「性能模式」听起来像个费电开关，其实相反——它只是**解除 CPU 的峰值主频上限**，
> 并不会让 CPU 一直满血跑。CPU 是按需调度的：前台任务几秒干完就回落到低频，
> 比被压着主频慢慢磨更省。
>
> 真正吃掉待机电量的，是**后台应用偷偷唤醒、联网、刷新**，不是峰值主频。
> 传统「省电 / 均衡」压主频，前台同样的事要跑更久，后台该醒还是醒——结果往往是
> **又卡又费电**。
>
> 所以推荐的是一个组合：
>
> | 动作 | 作用 |
> |---|---|
> | 打开**性能模式** | 放开主频上限，前台跑完就退，不拖时间 |
> | **限制**用不着的应用 | 让后台真正睡下去，砍掉唤醒 |
>
> 前台快、后台静，两头都省。

<p align="center">
  <img src="docs/tune.jpg" width="320" alt="性能调优">
</p>

<p align="center">
  <img src="docs/settings.jpg" width="320" alt="设置页">
</p>

<p align="center">
  <img src="docs/icon-set.png" width="760" alt="六套图标">
</p>

<p align="center">
  <sub>支持多种自定义图标：内置 6 套（方块 / 四叶草 × 墨绿 / 金 / 黑），名称与图标都能在设置里随时切换；默认只显示前 3 套，点「展开」看全部。<br>
  如果想贡献新图标，请在 PR 中注明图标来源与授权许可。</sub>
</p>

## 官网与直链下载

**<https://www.mineapp.download>** —— **自 6.0 起官网直接托管安装包，点击即可下载，无需跳转 GitHub**；同时提供版本更新日志、界面预览、SHA-256 校验与首次配置图解。
[GitHub Releases](https://github.com/henry-97/MineApp/releases) 继续作为开源镜像与历史版本归档同步保留。

## 环境要求

- Android 7.0（API 24）及以上，targetSdk 35（实测兼容 Android 7.0、AOSP Android 17 与 HyperOS 4）
- Android 11+：开启开发者选项即可在手机本机直接无线自动配对（无需电脑）
- Android 7–10：开启开发者选项 → **USB 调试**（首次需电脑执行一次 `adb tcpip 5555`）
- 不需要 root

## 安装与版本选择

1. 前往 **[官网直链下载](https://www.mineapp.download/#download)**（或 [GitHub Releases](https://github.com/henry-97/MineApp/releases) 镜像）下载对应 APK：

> **版本选择建议：绝大多数用户请直接选择「经典版」。**

| 版本 | 包名 / 文件 | 定位与特点 | 适合人群 |
|---|---|---|---|
| **经典版（推荐）** | `com.henry.appmanager`<br>`MineApp-7.0.6.apk` | 支持无线或本地 ADB，**257.2 KiB** | 适合大多数用户，无需 Root 或 Shizuku |
| **多通道版** | `com.henry.appmanager.multi`<br>`MineApp-7.0.6-multi.apk` | 包含经典版功能，可额外选择 Shizuku 或 Root，**269.2 KiB** | 适合已经使用 Shizuku 或 Root 的用户 |

   - 两者功能一致、共用版本号，包名互不冲突，详见下文「扩展版本：多通道版」。
2. 或者从源码自行构建（见下文「从源码构建」）。

### 首次配置（只做一次）

App 连的是**本机 5555 端口的 adbd**（同时也支持自定义其他端口），所以要先让 adbd 监听 TCP。这件事**只在首次安装时做一次**，之后全在 App 里点按，不用再碰电脑。

> **一次配置，永久生效**：之后在 App 里做的每一次归档和限制，都写进系统状态，**重启手机也不会失效**。重启只是暂时读不到列表、不能新设应用限制，已经限制/归档的应用其限制/归档依然有效。

#### 全新能力：无障碍自动配对授权（Android 11+ 免电脑，首选推荐）

新安装后，Android 11+ 设备首屏会直接引导你走本机自动无线配对，**全程无需数据线、无需电脑**：

1. **连接任意 WLAN**：确保已开启开发者选项并连上任意 WLAN 或外部热点（**不需要外网**，协议只走本机回环和局域网 mDNS；若 Wi-Fi 总开关打开但未连上任何 AP、或仅开本机个人热点，Android 不会启用无线调试，首屏会自动提示并提供一键跳转「打开 WLAN 设置」）。
2. **开启无障碍并自动配对**：按首屏提示前往系统设置开启 **「MineApp无障碍」**，返回 App 后即可在手机本机自动完成无线调试配对，并立即切到本地 `tcpip:5555` 持久通道（约 6–7 秒；授权成功后即使系统关闭无线调试、断开 Wi-Fi 甚至回收无障碍，仍保持在线直到手机重启）。
3. **特殊厂商设置页兜底**：若某些厂商的设置页无法自动定位，App 会停止代点并提示手动进入「无线调试 → 使用配对码配对设备」；打开配对码页面后，App 仍会自动读取配对码并完成后续配对（配对期间会低频显示 Toast，提醒不要退出当前页面）。

> **遇到无障碍变灰 /「系统已拒绝向此应用授予访问权限」？**（常见于联想 ZUI、Pixel、一加、三星等 Android 13–15+ 侧载安装）
> 这是 Android 13+ 原生「受限设置」保护，并非软件故障，30 秒即可解封：先在无障碍页点一下灰掉的「MineApp无障碍」触发一次拒绝弹窗 → 打开 **系统设置 → 应用管理 → 应用管理器（MineApp）** → 点右上角 `⋮`（**Android 15+ 移至页面最底部**）→ 打开 **「允许受限设置」** → 返回无障碍页即可正常启用。

> **架构说明：纯 Java TLS 1.3 本机无线配对与极致体积控制** —— 早期版本曾因原生 TLS 库体积过大（wolfSSL `libpairtls.so` 达 554 KB）而搁置本机直连方案。6.0 起改用纯 Java + Android 原生 Conscrypt 实现了 RFC 8446 TLS 1.3 握手与 RFC 5705 密钥导出（`PairTls.java`，实机仅 **64–101 ms**、**0 原生 `.so`**），当时将 6.0 经典版压缩至 181 KB。安装包的最新大小见[历史版本](https://github.com/henry-97/MineApp/releases)。

#### 经典兼容授权路径（电脑授权 · Android 7–10 或不便开无障碍）

如果设备为 Android 7–10，或不方便开启无障碍，可继续沿用以下三条经典电脑授权路径（核心只需执行一次 `adb tcpip 5555`）：

##### 路径 A：让 AI Agent 帮你配（零门槛，推荐新手）

不需要懂 adb，也不用敲任何命令 —— 把手机上的准备动作做完，剩下的交给任意 AI Agent
（ChatGPT / Claude / 通义 / 豆包 / Cursor 都行）。

**第 1 步：在手机上打开开发者选项和 USB 调试**

1. 设置 → 我的设备 → 全部参数与信息 → 连续点 **「OS 版本」7 次**，直到提示「已进入开发者模式」
2. 返回设置 → 更多设置 → **开发者选项** → 打开 **「USB 调试」**
3. 用数据线连电脑，手机弹出「允许 USB 调试吗？」→ 勾 **「一律允许使用这台计算机进行调试」** → 确定

**第 2 步：把下面这段话原样发给 AI Agent**

> 帮我在这台电脑上安装并配置 Mine App（安卓应用管理器）。
> 项目地址：<https://github.com/henry-97/MineApp>
>
> 请先读 README 的「首次配置」一节，然后依次完成：
> ① 确认 `adb devices` 能看到我的手机（没有 adb 就先装 platform-tools；装完命令还找不到就用全路径，或者按 README 里「先确认 adb 能用」加进 PATH）；
> ② 执行 `adb tcpip 5555`；
> ③ 从官网（<https://www.mineapp.download/#download>）或 GitHub Releases 下载最新的经典版 APK，`adb install -r` 装上；
> ④ 在手机上打开 App，如果弹出 ADB 授权框，提醒我点「允许」；
> ⑤ 确认 App 能正常列出应用列表。
>
> 每一步执行前先说明你要做什么；遇到报错先诊断原因，不要让我手动敲命令。

Agent 会自己下载 platform-tools、跑 adb、装 APK。你只需要在手机上点两次「允许」。

**路径 B / C：手动安装其实也很方便 —— 配好 adb 之后，核心只有一条命令 `adb tcpip 5555`。**

##### 先确认 adb 能用（路径 B / C 都要这一步）

**情况一：`adb devices` 能列出设备** → 直接跑这一条就完事：

```bash
adb tcpip 5555
```

拔线 → 打开 App → 手机上勾「一律允许」→ 允许。

> 想自己一步步操作、或者没有数据线？看下面的 **路径 B**（有数据线）和 **路径 C**（无线调试），
> 那里有完整流程。也可以把整件事交给 AI Agent（**路径 A**）。

**情况二：报「不是内部或外部命令」/ `command not found`** → 没装，或者装了但没加进 PATH。
按下面的说明弄好，再回来跑上面那条命令。

**没装的话**：下载 Google 官方的 [platform-tools](https://developer.android.com/tools/releases/platform-tools)，
解压到一个固定目录 —— Windows 建议 `C:\platform-tools`，macOS / Linux 建议 `~/platform-tools`。

**装了但命令还是找不到**，把它加进 PATH：

```powershell
# Windows PowerShell —— 只对当前窗口有效，关掉就没了
$env:Path += ";C:\platform-tools"
adb devices
```

```bash
# macOS / Linux
export PATH="$HOME/platform-tools:$PATH"
adb devices
```

想永久生效（Windows，只改当前用户，不动系统级 PATH）：

```powershell
[Environment]::SetEnvironmentVariable("Path",
  [Environment]::GetEnvironmentVariable("Path","User") + ";C:\platform-tools", "User")
```

> 执行完必须**关掉终端重新打开**，已经开着的窗口不会生效。
> macOS / Linux 把那行 `export` 写进 `~/.zshrc` 或 `~/.bashrc` 即可。

**懒得改环境变量**也行，直接用全路径调用（Windows 下前面的 `&` 不能省）：

```powershell
& "C:\platform-tools\adb.exe" tcpip 5555
```

```bash
~/platform-tools/adb tcpip 5555
```

##### 路径 B：有数据线（自己敲一条命令）

```bash
# 1. 手机用数据线连电脑
adb tcpip 5555

# 2. 拔线。打开 App，手机上会弹 ADB 授权框 → 勾「一律允许」→ 允许
```

完事。

##### 路径 C：没有数据线（借电脑的「无线调试」跑那一条命令）

手机和电脑连**同一个 Wi-Fi**，然后：

```bash
# 1. 手机：设置 → 开发者选项 → 无线调试 → 「使用配对码配对设备」
#    屏幕上会显示 IP、配对端口、6 位配对码

# 2. 电脑：先配对（端口是「配对端口」，不是调试端口）
adb pair 192.168.1.23:37123
#    按提示输入 6 位配对码

# 3. 电脑：连上去（这次用「调试端口」，和配对端口不同）
adb connect 192.168.1.23:40555

# 4. 电脑：跑那一条关键命令
adb tcpip 5555

# 5. 手机上的无线调试现在可以关掉了 —— 关不关都不影响 App
```

之后打开 App，同样在手机上勾「一律允许」。

#### 手机重启后

- **Android 11+ 已开启「重启自恢复 ADB」（推荐）**：手机重启后只要连上任意常用 Wi-Fi，App 会通过系统网络回调自动恢复本地 `5555` 通道（约 2 秒完成；7.0 新增可信 BSSID 白名单兜底应对部分 ROM 重启清空 `<wifiAP>` 信任），全程无需连电脑或手动重配；户外未连 Wi-Fi 时仅静默待机，零后台轮询耗电。
- **Android 7–10 或未开启重启自恢复**：重启后 `5555` 端口会关闭（非 root 无法写入 `persist.adb.tcp.port`），在 App 内点击自动配对或补做一次 `adb tcpip 5555` 即可。

**无论是否立即恢复通道，已经设置的限制和归档都是永久生效的**：它们写在系统状态里，重启一次、十次都一样有效，断掉的只是「读取/修改列表」这条通道。

## 从源码构建

不依赖 Gradle，也不依赖 Android Studio，只用 JDK + Android SDK build-tools + python3：

```bash
git clone https://github.com/henry-97/MineApp.git
cd MineApp/appmanager

cp local.env.example local.env     # 填上你的 SDK / JDK 路径
bash build.sh                      # 产物在 out/app-manager.apk
```

需要：

- JDK 17
- Android SDK：`build-tools;35.0.0`、`platforms;android-35`
- Python 3 + Pillow（生成图标用）

`build.sh` 首次运行会自动生成一个自签名密钥，不用自己准备。
所有路径都可以用环境变量覆盖，见 `build.sh` 顶部注释。

> 自己编译出来的 APK 签名和官方 Release 不同，**不能覆盖安装**官方版，需要先卸载。
> 反过来说，官方版也不可能被第三方用别的密钥覆盖——这正是发布密钥的意义。

### 包名策略（自 2026-12-02 起）

只有两个包名，**不再新增、不再改名**：

| 版次 | 包名 | 产物 |
|---|---|---|
| 经典版 | `com.henry.appmanager` | `out/app-manager.apk` |
| 多通道版 | `com.henry.appmanager.multi` | `out/app-manager-multi.apk` |

换包名会被系统视为全新应用：覆盖安装失败，偏好设置、无障碍/ADB 授权、AOT 预编译产物全部丢失。
版本推进只靠 `versionCode` / `versionName`；`build.sh` 已对旧的 `next` / `mig1` / `mig2` 直接报错退出。

## 项目结构

```
MineApp/
├── appmanager/                         Android 工程（无 Gradle）
│   ├── build.sh                        aapt2 → javac → R8/d8 → zipalign → apksigner（支持 main / multi）
│   ├── src/java/com/henry/appmanager/
│   │   ├── AdbClient.java              ADB 协议实现（CNXN/AUTH/OPEN/WRTE/OKAY/CLSE + shell v2）
│   │   ├── AdbKey.java / AdbPty.java   私有 RSA 密钥管理（线程安全）与常驻 PTY 通道
│   │   ├── PairTls.java                纯 Java RFC 8446 TLS 1.3 + RFC 5705 密钥导出（0 原生 .so）
│   │   ├── PairClient.java / Spake2.java / Ed25519.java / Mdns.java
│   │   │                               无线调试 SPAKE2 配对与局域网 mDNS 发现
│   │   ├── AutoPair.java               Android 11+ 本机自动无线配对编排
│   │   ├── AdbAutoRecover.java / AdbRecoverJobService.java / BootReceiver.java
│   │   │                               重启后连 Wi-Fi 自动恢复本地 5555 通道与可信 BSSID 兜底
│   │   ├── AdbService.java             业务层：列表、L1–L4 归档、三层限制、墓碑、AOT、电池、内存、进程明细
│   │   ├── BinderUninstaller.java      L3 系统应用 Binder 直连归档助手（经 app_process 挂载）
│   │   ├── ArchiveShortcut.java / LaunchProxyActivity.java
│   │   │                               桌面建标快捷方式、亮屏保活与息屏自动回档
│   │   ├── ScreenOffCleaner.java       息屏后自动清理内存（单次不精确闹钟 + 安全 am kill-all）
│   │   ├── AppOpsPower.java            实时 BatteryManager 功率、耗电排行与 AppOps 时间轴
│   │   ├── PkgSafety.java / ExclusiveClient.java
│   │   │                               10 万+ 公开风险库（仅留本机已装）与 P-256 签名独家反馈
│   │   ├── BackupStore.java / LogShareProvider.java
│   │   │                               免权限列表备份/恢复与零拷贝 APK/日志分享
│   │   ├── AotKeeper.java              夜间（02:00–05:00 满电息屏）AOT 自动保持
│   │   ├── MineAppAccessibilityService.java / A11yService.java
│   │   │                               动态零事件无障碍（自动配对 / 建标回档 / 桌面查找）
│   │   ├── RootShell.java / ShizukuShell.java / BuildCfg.java
│   │   │                               多通道版可选执行通道（经典版编译期替换为轻量 stub）
│   │   ├── Bridge.java / MainActivity.java / OpHistory.java / MiniSqlite.java / AppNames.java
│   │   └── KeepAliveService.java       常驻通知、限制补做与亮/息屏事件分发
│   ├── res/                            静态资源（values / xml；无损 WebP 图标由 tools/gen_icon.py 生成）
│   ├── assets/                         打包进 APK 的精简前端（生成物，不要手改）
│   └── tools/
│       ├── gen_assets.py               抽取并词法压缩前端 + 注入版本号
│       ├── gen_icon.py                 生成 6 套自适应无损 WebP 图标
│       ├── gen_manifest.py             按 main / multi 生成清单与 12 个 activity-alias
│       └── check_js_iface.py           编译期 JS 接口注解完整性检查
├── termux/webui/
│   └── frontend.py                     前端唯一真源（内嵌整个 HTML/CSS/JS）
├── ext-lsposed/                        LSPosed 模块源码（社区贡献，MIT，不参与本工程构建）
├── docs/                               各版本发布说明、图标与截图
└── dist/                               发布构建产物（APK）
```


> 本项目不需要提前装 Termux。`termux/` 这个目录名是历史遗留：早期提供过「Termux + Python 脚本免 root」的分发形态，
> 现在只作为前端源码的存放位置，不再随项目分发。

## 扩展版本：多通道版（独立兼容版）

> **版本选择建议**：日常使用**首选推荐「经典版」（`com.henry.appmanager`）**——纯无线 ADB 通道、零外部依赖，授权保持与重启自恢复经过反复压力测试，运行最稳定、安装包体积最小。

**多通道版**（`com.henry.appmanager.multi`，体积稍大；其中引用了 GitHub 开发者 [MiaoluoYuanlina](https://github.com/MiaoluoYuanlina) 的
[仓库](https://github.com/MiaoluoYuanlina/MineApp-LSPosed) 中的部分内容）是专为多授权生态提供的**独立兼容版本**。它在完整保留无线 ADB 通道的同时，于「设置 → 执行通道」额外兼容 **Shizuku 授权** 与 **Root 授权**：

| 执行通道 | 说明 |
|---|---|
| 无线 ADB / 本地 ADB | 与经典版一致的本机独立通道，同样支持重启自恢复 |
| Shizuku | 本应用以自身身份申请 Shizuku 授权，适合习惯统一用 Shizuku 管理权限的用户 |
| Root | 本应用直接申请 `su`（Magisk / KernelSU 授权框显示本应用），适合已 Root 设备用户 |

简而言之，**多通道版适合已 Root 或习惯 Shizuku 授权方式的用户按各自使用习惯自由选择**；无需额外通道时，直接安装**经典版**即可。两个版本共用版本号并同步发布于官网直链与同一个 GitHub Release 下，因包名不同，可同时安装、互不覆盖。

引用说明：

- **关于第三方组件**：本仓库整体采用 GPL-3.0（见根目录 `LICENSE`）；而第三方组件是其作者的独立作品，
  使用第三方组件的内容请遵守其原始授权条款。第三方组件清单见 `THIRD-PARTY-NOTICES.md`。

## 已知限制

- **关于重启后 5555 端口恢复**：非 root 下系统重启会关闭 `5555` 端口（SELinux 拦截 shell 写 `persist.adb.tcp.port`）。
  Android 11+ 在「性能调优」中开启 **「重启自恢复 ADB」** 后，重启连上 Wi-Fi 会自动拉回通道（7.0 同步增加可信 BSSID 本地白名单兜底应对部分系统重启清信任）；Android 7–10 或未启用时可按需重配。
  **且这不影响已生效的限制与归档**：哪怕重启后暂未重连通道，已设置的限制和归档**依然全部生效**。
- **关于原生墓碑机制开关**：部分厂商 ROM（如 HyperOS / MIUI 开机启动内置 Millet 墓碑引擎）会在开机时强制重置 AOSP `cached_apps_freezer` 以免冲突，属系统级行为边界，App 界面已明确标注「部分ROM会强制覆盖此项」。
- **AOT 全量编译很吃内存**：dex2oat 峰值可占到 2GB 以上，可用内存不足 2.5GB 时 App 会直接拦下并说明原因；
  极少数超大应用（插件 dex 极多，如抖音极速版）即使内存充足也可能被 dex2oat 放弃，状态会停在 `speed-profile`。
- 归档应用后，**桌面图标会直接消失**（实测 MIUI / HyperOS 不显示「变灰」的禁用态）。
  这是系统行为，不是被卸载 —— 在 App 里点「还原」就会回到桌面原来的位置。

- **按钮「限制」在 5.0.8 换了新实现**，因为旧做法在真机上有两个坑：
  旧版本用的 `am set-inactive` 本质是把应用的**待机分组**写成「罕见」档 ——
  但只要应用在系统的**电池优化白名单**里（设置里给过「无限制」），分组恒为
  `EXEMPTED`，此后所有写操作都会**静默失败**：命令不报错、状态一动不动，
  界面却照旧显示「已限制」。

  现在改成三步：先把它移出电池优化白名单 → 直接写系统最严的 `restricted` 档 →
  再补四条后台权限（后台运行 / 任意后台运行 / 启动前台服务 / 唤醒锁）。
  系统给最严档配的执法点本来就是「任意后台运行」这条权限，所以它同时也是兜底。

  需要说明的是：**刚用过的应用（几分钟内）系统会拒绝降档** ——
  实测 60 个受限应用里长期有十几个推不进最严档。这种时候分组写不进去，
  但后台权限写得进去、也不会被回滚，后台起服务和拉闹钟照样会被拦住。

  **升级后旧限制名单里的应用会自动迁移到新实现**，不需要重新限制一遍；迁移只做一次，
  之后无论升级到哪个版本都不会重复。

  如果某个应用被限制后无法正常使用（收不到消息、后台任务异常等），
  在 App 里点「解除限制」即可恢复 —— 限制只作用于后台，不影响它正常打开和使用。

- **公共网络下别乱点「允许 USB 调试」**：`adb tcpip 5555` 会让 adbd 监听所有网卡，
  同网段的人能触发你的授权弹窗；误点「允许」等于把手机控制权交出去，可能导致资料泄露。
  来源不明的弹窗一律点「拒绝」。

<a id="sponsor"></a>

## 赞助

如果这个项目帮到了你，可以请我喝杯咖啡。**完全自愿，不影响任何功能。**

[官网赞助页](https://www.mineapp.download/sponsor.html)汇总了所有支持方式。自 v7.0.6 起，点击设置页的「打赏」即可打开该页面。

**推荐渠道：[GitHub Sponsors](https://github.com/sponsors/henry-97)** —— 按月或一次性都行，
支持记录公开、也方便我致谢。

也可以直接扫码：

<div align="center">
  <table>
    <tr>
      <td align="center"><b>微信支付</b></td>
      <td align="center"><b>支付宝</b></td>
    </tr>
    <tr>
      <td><img src="docs/sponsor-wechat.png" width="260" alt="微信支付"></td>
      <td><img src="docs/sponsor-alipay.png" width="260" alt="支付宝"></td>
    </tr>
  </table>
</div>

反馈兼容性问题、改进翻译，也能帮助项目持续维护。

## 开源协议

[GPL-3.0](LICENSE)。你可以自由使用、修改、分发，但**分发时必须同样开源，严禁拿去加广告闭源再发布**。
如果你需要把它用进闭源产品，可以开 Issue 谈授权。

## 使用须知

本软件通过 ADB 直接调用系统 `pm` / `am` / `cmd` 命令，**能力很强**。

请**不要随意冻结或限制系统必要组件**（时钟、桌面启动器、输入法、电话 / 短信等），
否则可能导致闹钟不响、桌面异常、收不到来电等问题。

**对系统应用施加「限制」、「归档」的风险未知**，请谨慎评估后再操作。

如果不慎误操作、且本软件已经无法打开，可以用数据线连电脑恢复：

```bash
# 限制后解限（包名只写一次）
adb shell 'P=<包名>; am set-standby-bucket $P active; cmd appops set $P RUN_ANY_IN_BACKGROUND allow; cmd appops set $P START_FOREGROUND default; cmd appops set $P WAKE_LOCK default; cmd appops set $P RUN_IN_BACKGROUND allow'

# 归档后还原（同时覆盖 L1 禁用、L2/L3 系统应用卸载与 L4 暂停归档）
adb shell 'P=<包名>; pm enable $P; cmd package install-existing $P; cmd package unsuspend --user 0 $P'
```

> **解限为什么要清三层**：`set-standby-bucket active` 把待机分组放回活跃档（解除冻结），
> 四条 `appops` 恢复后台权限，最后 `RUN_IN_BACKGROUND=allow` 清索引——
> 本 App 靠 `appops query-op` 一条命令查出所有被限制的应用。
> 只解冻不清标记的话，应用会一直留在「一键解除」的名单里。
>
> **还原为什么两条都跑**：`pm disable-user` 直接禁用，用 `pm enable` 还原；
> 系统应用不允许禁用时会退回 `pm uninstall --user 0` 只移除当前用户（APK 仍在系统分区），
> 这种只能用 `cmd package install-existing`。两条一起跑覆盖两种情况。

**一键还原所有归档**：

```bash
adb shell 'pm list packages -d | sed "s/package://" | while read p; do pm enable $p; done; pm list packages -u --user 0 | sed "s/package://" | sort > /data/local/tmp/aa.txt; pm list packages --user 0 | sed "s/package://" | sort > /data/local/tmp/bb.txt; comm -23 /data/local/tmp/aa.txt /data/local/tmp/bb.txt | while read p; do cmd package install-existing $p; done; rm -f /data/local/tmp/aa.txt /data/local/tmp/bb.txt'
```

**一键解除所有限制**：

```bash
adb shell 'cmd appops query-op RUN_IN_BACKGROUND ignore | while read p; do am set-standby-bucket $p active; cmd appops set $p RUN_ANY_IN_BACKGROUND allow; cmd appops set $p START_FOREGROUND default; cmd appops set $p WAKE_LOCK default; cmd appops set $p RUN_IN_BACKGROUND allow; done'
```

> 命令里的 `$P` 是**手机端 shell** 的变量，靠外层引号保护，不会被本地终端展开。
> PowerShell / macOS / Linux / Git Bash 用单引号直接跑；Windows CMD 把外层单引号换成双引号即可。

**因使用不当造成的数据丢失或设备异常，作者不承担责任。**
