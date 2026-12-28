# Mine App 7.1.1

Android 7.0+ · versionCode 392 · 2026-12-28

## 更新内容

- 针对 iQOO Z8（V2314A）和 iQOO Neo9S Pro+（V2403A），分别判断学习容量和电池电压是否需要换算，改善部分固件读数偏低的问题。
- 点开首页电池信息，展开「双电芯校准」，可以分别调整学习容量与功率计算。其他机型默认保留原读数。只有确认系统按单节上报时才建议手动换算。
- 健康度改为标注估算值，换算口径变化后重新建立计算基准。导出的诊断日志增加原始读数和换算倍率，便于核对。

电池端净功率与充电器输出功率可能不同。健康度请以系统页面为准。已用日志样本回放验证，两款反馈机型仍待实机复核。请覆盖安装相同版本类型。公开词典更新与独家规则查询要求 7.1.1（392）或更高版本。

## What changed

- Mine App now checks learned capacity and battery voltage separately on iQOO Z8 (V2314A) and iQOO Neo9S Pro+ (V2403A) to address low readings on some firmware versions.
- Tap the battery on the home screen and expand Dual-cell calibration. Adjust learned capacity and power independently. Other models keep their original readings by default. Enable conversion manually only for confirmed per-cell values.
- Battery health is labeled as an estimate. Its baseline resets when the measurement basis changes. Diagnostic exports include original readings and conversion factors.

Net battery power may differ from charger output. Refer to system settings for manufacturer health figures. Sample logs were replayed. On-device confirmation on both reported models is pending. Update the edition you already use. Dictionary updates and exclusive rule lookups require 7.1.1 (392) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | `MineApp-7.1.1.apk` | 292,258 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | `MineApp-7.1.1-multi.apk` | 304,546 B |

## SHA-256

```text
abe7fa82dd42f3276cad526f9a31449c133e2b3a2e61f6f20c3510adbeace83d  MineApp-7.1.1.apk
c3a5b39d7f6d462384b84ce09dbaf67a8129a603f3185190c56c0b5c5a3c456a  MineApp-7.1.1-multi.apk
```
