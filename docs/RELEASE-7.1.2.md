# Mine App 7.1.2

Android 7.0+ · versionCode 393 · 2026-12-28

## 更新内容

- 新增 iQOO Neo5（V2055A）适配，按 4400 mAh 整机等效容量识别双电芯。保留手动设置的设计容量。
- 未匹配机型在自动模式下，若有效的历史最高学习容量不超过设计容量的 49%，自动换算双电芯容量。系统无法读取且未手动填写的默认估算值不参与判断。功率按电压和电量计另行判断。
- 不弹窗、不自动展开校准。老化的单电芯电池也可能符合此条件。若读数偏高，请在电池详情中展开「双电芯校准」，将相应项目改为「原始值」后点「应用校准」。

健康度仅供参考。已通过样本回放，Neo5 仍待用户实测。公开词典更新与独家规则查询要求 7.1.2（393）或以上。

## What changed

- Added iQOO Neo5 (V2055A) support using its 4400 mAh equivalent design capacity. A manual design value still takes priority.
- In Auto mode on unlisted models, Mine App converts the capacity when the valid maximum learned capacity is at most 49% of the design value. A generic fallback estimate cannot trigger conversion. Power is evaluated separately using voltage and charge-counter readings.
- Calibration stays collapsed without pop-ups. A worn single-cell battery can also meet this threshold. If estimates look high, open Dual-cell calibration in battery details, choose Raw for the affected reading and tap Apply.

Health is an estimate. Sample replay passed. On-device confirmation on Neo5 is pending. Dictionary updates and exclusive rule lookups require 7.1.2 (393) or later.

## APK

| 版本 / Edition | 包名 / Package | 文件 / File | 大小 / Size |
|---|---|---|---|
| 经典版 / Classic | `com.henry.appmanager` | `MineApp-7.1.2.apk` | 292,258 B |
| 多通道版 / Multi-Channel | `com.henry.appmanager.multi` | `MineApp-7.1.2-multi.apk` | 304,546 B |

## SHA-256

```text
8497247d88a33b6eb67ae583601b9a2166387e355b2d46c209b6e32b3e776c19  MineApp-7.1.2.apk
1936a50d895f232e1fa41c44ff08bc2575943eddad3dcf525d0c6d7a13358ae8  MineApp-7.1.2-multi.apk
```
