# MineApp 7.0.4

版本：`7.0.4` / `versionCode 384`

## 变更

- **新增单应用当前实时功率估算（单位 `W`）并将「名称」排序升级为「功率」排序**：
  - 列表刷新时在 `buildList` 首尾自动完成约 1–1.5 秒「夹心双采样」（零后台轮询、零额外常驻耗电）：优先读取 `/proc/uid_time_in_state`（按 CPU 集群与频点分桶）并结合本机 `dumpsys batterystats --power-profile` 实测各频点电流表加权计算瞬时功耗；
  - 内置三项工程纠偏：双电芯串联电压（`> 5200 mV`）自动折半对齐单芯标定、共享 UID（含与 `system_server` 共用的 `uid 1000`）按同窗口 `/proc/<pid>/stat` CPU 增量二次拆摊、未插电放电态按 `BatteryManager` 真实整机功耗扣除屏幕/待机基底做有界闭环校准（充电态不受快充电流干扰）；
  - 兼容部分移除 `/proc/uid_time_in_state` 的 GKI 6.1+ 内核与旧系统，自动降级为 `/proc/<pid>/stat` 差分 × 典型单核活跃功耗；
  - 副行在非「唤醒」排序下直观展示运行中应用的估算实时功率（`<0.01W` 或如实显示两位小数如 `0.28W` / `1.25W`，高功耗 `>= 0.5W` 自动高亮），排序栏原「名称」按钮改为「功率」并按当前功率降序排列。
- **精简唤醒次数展示与单位格式**：
  - 仅在「唤醒」排序下展示唤醒次数，单位由 `/W` 改为小写 `/w`（例如 `22/w`），避免与功率单位 `W` 混淆。
- **默认排序支持「已归档」与「已限制」独立折叠分组并持久记忆状态**：
  - 默认排序下，所有已归档应用折叠于「已归档」分组栏、已限制应用单独折叠于「已限制」分组栏，默认收起让正常应用直达首屏；
  - 手动展开或收起后自动持久化记录，刷新列表、执行操作或重启应用均保持用户当前的展开/折叠状态；搜索关键词时自动展开匹配项不干扰检索。

## APK

```text
MineApp-7.0.4.apk
size: 263389
sha256: 20ab80e21956a32ee19c1bc9b0aadcf2233b5781f50bfe61d58363a7eadad6ac

MineApp-7.0.4-multi.apk
size: 275677
sha256: 1ca20f9bf9f4e5f9696bef18050fac80d33fdcf9d98830ab9c032f2117e4fd72
```

## 验证

- 经典版（`com.henry.appmanager`，`263,389 B` / `257.2 KB`）与多通道版（`com.henry.appmanager.multi`，`275,677 B` / `269.2 KB`）均通过 `aapt2 dump badging`（`versionCode 384 / 7.0.4`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify`、`node --check` 与 76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类）；
- 44 项 Java 单元测试全部通过（含新增 15 项 `AppOpsPower` 单应用实时功率估算测试：小核 vs 大核 11.4× 频点加权、双电芯 8000 mV 折半、共享 `uid 1000` 拆摊防 `system_server` 污染、新出现 UID 跳防暴涨、放电闭环限幅、GKI 降级与无 `power_profile` 插值兜底，及 29 项 `AdbPty` / 限制回归测试）；
- AOSP Android 17 真机（`4f8b02f3`）实测安装启动并截图核验：默认排序「已归档 / 已限制」独立折叠、手动展开后点击刷新保持展开/折叠记忆、非唤醒排序展示 `<0.01W` / `x.xxW`、「功率」排序与「唤醒」排序小写 `/w` 均正常，`logcat -b crash` 为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.4 / 384`。

## English summary

MineApp 7.0.4 introduces per-app live power estimation (`W`), replaces Name sort with Power sort, scopes wakeup counts (now formatted with lowercase `/w`, e.g. `22/w`) exclusively to Wakeups sort, and adds independent collapsible groups for Archived and Restricted apps in Default sort with persistent expand/collapse state across list refreshes. Live power estimation uses zero-background-polling sandwich snapshots across each list refresh via `/proc/uid_time_in_state` weighted by the device's `dumpsys batterystats --power-profile` per-cluster frequency currents, with dual-cell voltage halving, shared-UID proportional splitting (preventing `system_server` bleed on `uid 1000`), bounded discharge-state fuel-gauge calibration, and seamless `/proc/<pid>/stat` fallback for GKI 6.1+ kernels without `/proc/uid_time_in_state`.
