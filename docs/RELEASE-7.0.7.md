# MineApp 7.0.7

版本：`7.0.7` / `versionCode 387`

## 变更

- **修复部分机型（如 vivo OriginOS Android 17 / Shizuku 通道）后台限制「提示成功但未加入已限制列表」与刷新滞后问题**：
  - 移除 `AdbService.doOne("restrict")` 将「仅移出电池优化白名单（`Removed:`）」算作限制成功的假阳性分支，确保仅当至少一项真实后台限制（`standby-bucket=45/RESTRICTED` 或四项 AppOps 之一为 `ignore`）回读生效时才返回成功，杜绝前端提示成功、随即列表核验清空的矛盾；
  - 完善跨 ROM / 多用户写入与回读链路：默认包级未落地时自动补写 `--user 0` 与 `--uid`（含应用数字 UID，覆盖 `RUN_ANY_IN_BACKGROUND` / `RUN_IN_BACKGROUND` / `START_FOREGROUND` / `WAKE_LOCK` 及 `am set-standby-bucket --user 0`）并回读 `--user 0` 与 `--uid` 状态；解限同步清理全部包级与 UID 级规则；
  - 强化 `isAppOpMode()` 与 `isRestrictedBucket()` 解析器，修复无分号时间戳冒号（如 `ignore (2026-12-26 01:02:03)`）、逗号分隔与 `45 (RESTRICTED)` / `RESTRICTED` 文本格式误判；
  - `getRestricted()` 核验查询改为每批 30 包分片直走非 PTY 原始通道（取消原 80 包硬上限，并将全部 `cmd appops ` 加入 `PTY_BLOCK`）；
  - 前端对已通过后端真实回读验证的操作即时更新本地状态与计数，同时以强制刷新 `load(true, true)`（跳过 800ms 合并窗口）对齐系统真值，消除大应用列表刷新期间 4–13 秒的状态滞后感。
- **彻底修复多页无页码桌面（如 vivo OriginOS `com.bbk.launcher2` 7 页桌面）遍历索引只扫前 2 页及第 4 页以上无法定位的问题**：
  - 在 `A11yService` 新增仅于建索引/定位期间启用的 `MODE_INDEX`（临时订阅窗口变化与滚动事件，结束后在 `finally` 立即切回 `MODE_IDLE` `eventTypes=0`，零后台耗电），并在 `dumpXml()` 中主动调用 `clearCache()`（Android 13+）与 `root.refresh()`，彻底消除同窗口翻页返回旧缓存树的问题；
  - 重写 `Bridge.pageSignature()` 与全部节点边界解析：支持负坐标正则（`-?\d+`）、强制 `onScreen()` 过滤屏幕外预加载页节点、按屏宽/屏高比例动态计算图标阈值并支持 `text` 回落与纯组件页识别；
  - 新增跨 ROM 嵌入式负一屏/非桌面面板识别（Dock 重合度 + 图标数 + 树体积联合判别），不再将嵌入式负一屏计为第 1 页；`probeSweep()` / `sweepScan()` 页数上限提升至 20 页并记录默认 HOME 页偏移 `locHomePage`；
  - 将固定写死的 `(950, 1200) → (200, 1200)` 翻页手势改为按屏幕比例计算的安全下图标区坐标，并通过 `swipePageAndWait()` 校验翻页指纹生效（单次被动画或组件吞掉时补等并换中屏高度自动重试一次）；
  - 顺带修复无页码桌面下 `locate()` 未判断 `parsePager()[1] <= 0` 导致第 4 页及以上应用定位直接失败的问题。
- **增强导出诊断日志抗刷屏能力**：
  - 在 `AdbService` 新增 100 条内存操作诊断环（`OP_DIAG_RING`）记录限制/解限/归档与核验明细，并在 `LogShareProvider` 导出日志中增加「MineApp 核心 Tag 专属段」且自动过滤 `vendor.gpp.frc.enable` / `updateVmProcessStateForGc` 等厂商高频刷屏行，避免关键排障日志被挤出缓冲区。

## APK

```text
MineApp-7.0.7.apk
size: 271581
sha256: ef5d8b6f5501cb186474b68d0b43943be8488ca5079cb87d18eb0ee089742b35

MineApp-7.0.7-multi.apk
size: 283869
sha256: 11bd9d56e37f71d874fed7c45dfde4a15d0f4ed08c9abbdbb168bafe92dd7232
```

## 验证

- 经典版（`com.henry.appmanager`，`271,581 B`）与多通道版（`com.henry.appmanager.multi`，`283,869 B`）均通过 `aapt2 dump badging`（`versionCode 387 / 7.0.7`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify`、`node --check`、76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类）；
- 73 项宿主机边界与回归 Java 单元测试全部通过（覆盖 `isRestrictedBucket`、`isAppOpMode` 全格式、`CHK|` 批量核验、`query-op`、负坐标 `onScreen`、模拟 OriginOS 7 页单树 ViewPager 指纹去重、带/不带应用建议卡的嵌入式负一屏拦截与纯组件页识别）；
- Android 17（SDK 37，`MI 8 Lite`）真机实测经典版与多通道版安装启动、后台限制 → 强停重进持久核验 → 解限还原、无障碍建索引（`mode=4 → mode=0` 零残留）全流程，`logcat -b crash` 为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.7 / 387`。

## English summary

MineApp 7.0.7 fixes two user-reported issues on newer OEM ROMs (including vivo OriginOS Android 17 over Shizuku): (1) eliminates false-positive background restriction reports when only Doze-whitelist removal succeeded, broadens `--user 0` / `--uid` (including numeric UID) restriction & unrestriction escalation/readback, hardens `isAppOpMode()` / `isRestrictedBucket()` parsing, removes the 80-package chunk cap & PTY routing for `cmd appops`, and updates verified UI state immediately ahead of background list reconciliation; (2) fixes multi-page no-pager desktop indexing stopping at page 2 (plus locates beyond page 3) via temporary `MODE_INDEX` event filtering + API 33+ `clearCache()` / `root.refresh()`, strict negative-coord `onScreen()` filtering in `pageSignature()`, dock-aware embedded minus-1 panel rejection, and screen-proportional verified swipes with automatic retry; (3) adds an in-memory operation diagnostic ring and ROM-spam logcat filtering so diagnostic exports preserve key troubleshooting traces.
