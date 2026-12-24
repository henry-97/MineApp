# MineApp 7.0.2

版本：`7.0.2` / `versionCode 382`

## 变更

- **修复部分 OPPO / 一加 / 真我（ColorOS/Oplus）及三星等机型实时电池功率始终显示 `0.0W` 的问题**：
  - 针对部分厂商内核在 Android 12–15 上仍以毫安（`mA`）上报 `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW`（同时 `charge_counter` 为 `µAh`），导致旧版按 `SDK_INT >= 28 || chargeCounter > 100000` 一刀切除以 `1000` 而把亮屏 `500–1499 mA` 误算为 `1 mA / 0.0W` 的问题，重写 `AppOpsPower.resolveCurrentUnit()` 为跨系统物理自校准状态机；
  - 不写死品牌与系统版本：单路读数 `>= 25,000`（`25 A`）铁证锁定 `µA`（兼容 67W–240W 超级快充，同时消除旧版 `10,000` 阈值导致的 10A+ 快充掉零悬崖）；亮屏放电 `[30, 15000)` 物理确证锁定 `mA`；非涓流活跃充电（`< 92%`）临时按 `mA` 展示；充满/高电量涓流（`>= 92%`）与熄屏深睡在无 `mA` 缓存时保守按 `µA` 处理，杜绝标准 `µA` 机型 `6800 µA` 充满涓流爆出假 `30W`；
  - 校准结果按 `Build.FINGERPRINT` 隔离持久化缓存（OTA 升级或换机自动重置），并在诊断日志 `Power` 行追加 `raw_now`、`raw_avg` 与 `unit` 字段便于排障。

## APK

```text
MineApp-7.0.2.apk
size: 259293
sha256: 999d8e164cedd1042e509310e2d8535b1f651bc21cb97ca737f3ac49bc6734c6

MineApp-7.0.2-multi.apk
size: 271581
sha256: 7ba2da6cc4e2290692726c4cf713486df9525f5b242da4564d7193e7155284f8
```

## 验证

- 经典版（`com.henry.appmanager`，`259,293 B`）与多通道版（`com.henry.appmanager.multi`，`271,581 B`）均通过 `aapt2 dump badging`（`versionCode 382 / 7.0.2`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify` 与 76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类）；
- 16 项 `AppOpsPower` 边界与生产场景 Java 单元测试全部通过（覆盖 ColorOS `mA` 亮屏放电、67W `11,500 mA` 快充、98%/100% 涓流、缓存自愈，以及标准 `µA` 机型放电、100%/97% 涓流冷启防假 30W、弱充过零、熄屏深睡与 `Integer.MIN_VALUE` 溢出防护）；
- AOSP Android 17 真机（`4f8b02f3`）满电 100% 涓流态实测安装并冷启动：顶栏准确显示 `充电 0.1W`（无假 30W 回归），`logcat -b crash` 为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.2 / 382`。

## English summary

MineApp 7.0.2 fixes live battery wattage staying stuck at `0.0W` on OPPO / OnePlus / Realme (ColorOS/Oplus) and other devices whose HAL reports `BATTERY_PROPERTY_CURRENT_NOW` in `mA` instead of `µA` even on Android 12–15 (and even when `charge_counter` is in `µAh`). Replaces the old `SDK_INT >= 28` / `10,000` cutoff with an OS-agnostic, physics-based self-calibrating unit detector (`AppOpsPower.resolveCurrentUnit`, persisted per `Build.FINGERPRINT`), raises the indisputable `µA` threshold to `25,000` so 67W–240W `mA` fast charging never drops to zero, preserves full-trickle protection against fake 30W spikes on standard `µA` devices, and adds `raw_now`, `raw_avg`, and `unit` fields to exported diagnostic logs.
