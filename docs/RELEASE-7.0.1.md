# MineApp 7.0.1

版本：`7.0.1` / `versionCode 381`

## 变更

- **性能调优页新增「建标亮屏保活」（位于「均衡模式」下方，默认关闭）**：
  - 开启后，通过桌面归档快捷方式（「建标」）临时唤醒的应用在**亮屏期间不开始倒计时、始终保活**，同时停掉亮屏期 1 秒前台轮询与无障碍窗口事件订阅（保持 `MODE_IDLE` 零事件投递，更省电）；
  - 仅在手机**息屏后**才按设置页「建标保活」时长（默认 30s，支持 1–21600s）开始倒计时，倒计时期间若提前亮屏立刻撤销并继续保活；息屏倒计时满期后通过非精确单次闹钟（`AlarmManager.setAndAllowWhileIdle`，无需精确闹钟权限）准时按原归档方式自动重新归档（遇通道瞬断最多重试 3 次，避免反复唤醒）。
- **性能调优页新增「息屏后清理内存」（位于「建标亮屏保活」下方，默认关闭）**：
  - 支持独立开关与自定义等待时间（快捷预设 `1分 / 5分 / 10分 / 30分` + 手动输入 `1–180` 分钟，默认 5 分钟）；
  - 仅在开启且息屏后登记一次不精确单次闹钟，等待期内提前亮屏立即撤销（0 唤醒 0 执行）；整次息屏周期最多触发 1 次，执行系统安全的 `am kill-all` 回收可安全清理的后台/缓存进程（不标记 `stopped`、不强停音乐/导航/VPN/闹钟/推送及 MineApp 自身），且仅复用当前已静默就绪的调试通道，绝不在息屏期拉起无线调试弹窗或打断 AOT 编译；
  - 诊断日志导出新增 `Clean` 状态摘要（含息屏清理开关、等待时长、上次释放 MB 及 `pinScreenOnKeep` / `pinKeepSec`）。

## APK

```text
MineApp-7.0.1.apk
size: 259293
sha256: 0d419b7c155488f58a80bd5841a3c5c94af8f53a2b575cb2a8997b8fda9bf89b

MineApp-7.0.1-multi.apk
size: 267485
sha256: 70c18ae9563bcba8db42157eebd8d6d93c17cc79e12b6c6838e2be3a5a48ae71
```

## 验证

- 经典版（`com.henry.appmanager`，`259,293 B`）与多通道版（`com.henry.appmanager.multi`，`267,485 B`）均通过 `aapt2 dump badging`（`versionCode 381 / 7.0.1`、`minSdkVersion='24'`）、`apksigner verify`、76 项 JS 接口检查、`node --check` 与 API-24 字节码审计（0 个原生 `.so`，经典版 0 个 Shizuku 类，0 条新增未保护高版本 API）；
- Android 17 真机端到端实测通过：
  - 性能调优页 UI 视觉核对无溢出，默认均为关闭态且排序准确（均衡模式 → 建标亮屏保活 → 息屏后清理内存）；
  - 「息屏后清理内存」实测息屏登记、提前亮屏立即撤销，以及真实息屏 1 分钟闹钟触发执行 `am kill-all`（耗时 446ms、释放 86 MB，MineApp 进程 PID 保持不变）；
  - 「建标亮屏保活」实测 8s 建标保活下亮屏切后台 12s 零倒计时常保活、息屏 3s 提前亮屏立即撤销倒计时继续保活、息屏满 8s 后 8.16s 精准自动重新归档；双包启动零崩溃。

## English summary

MineApp 7.0.1 adds two opt-in screen-off automation controls under Balanced Mode in Performance Tuning (both OFF by default):
1. **Pin screen-on keep-alive**: keeps apps temporarily launched via pinned archive shortcuts awake for as long as the screen stays on (eliminating foreground polling and accessibility events while screen is on), starting the configured auto-archive countdown only after screen off, cancelling immediately if the screen wakes early, and reliably archiving via an inexact one-shot `AlarmManager.setAndAllowWhileIdle` alarm once the screen-off countdown completes.
2. **Clean memory after screen off**: lets users enable a one-shot safe background cache cleanup (`am kill-all`, keeping foreground services, music/navigation/push, and MineApp itself intact) with customizable delay (`1–180` min, presets `1m / 5m / 10m / 30m`, default `5m`). Cancels immediately on early wake, fires at most once per screen-off session, and never triggers wireless-ADB prompts or interrupts AOT compilation.
