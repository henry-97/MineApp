# MineApp 7.0.3

版本：`7.0.3` / `versionCode 383`

## 变更

- **彻底修复 `AdbPty` `shell,v2` 多帧截断超时与回显污染**：
  - 旧版 `AdbPty` 对每个 `A_WRTE` 包仅解析偏移 `0` 处的首个 `shell,v2` 子帧并丢弃同包后续子帧；在无线 ADB 高速回包下，命令输出与 `__M<id>__0` 结束标记合并到同一个 `A_WRTE` 时结束标记被静默丢弃，引发 30 秒「等待标记超时」（影响后台限制、部分设置写入等命令）；
  - 重写为跨包持久流式状态机 `feedShellV2()`，完整支持同包多子帧、跨 `A_WRTE` 拆帧与 `sid=3` 退出帧立即感知；
  - 连接 PTY 时自动关闭回显与 `mksh` 80 列行编辑（`stty -echo; set +o emacs; set +o vi`），并改用拆分起止标记提取净输出，杜绝长命令折行回显把字面 `ignore` 混入输出而造成「限制成功」假阳性。
- **修复部分新系统 / 厂商 ROM（如 vivo OriginOS Android 17）后台限制后仍显示「正常」、已限制计数始终为 0 的问题**：
  - 将 `restrict` / `unrestrict` / `reassertRestrictions` 写操作统一改为干净的非 PTY `shell,v2,raw` 通道（`shWrite`），同时将 `cmd appops query-op` 加入 `PTY_BLOCK`；
  - 逐项严格回读 `BUCKET` 与四条 AppOp（`RUN_IN_BACKGROUND`、`RUN_ANY_IN_BACKGROUND`、`START_FOREGROUND`、`WAKE_LOCK`），通过 `tr '\n' '~'` 保留 Android 10–17 下 `Uid mode:` 与包级多行回读，剔除 `No operations.` 与 `Default mode:`，不再依赖模糊 `out.contains("ignore")`；
  - 当默认包级写入后 `RUN_IN_BACKGROUND` 与 `RUN_ANY_IN_BACKGROUND` 均未生效时，自动升级补写一次 `--user 0` 与 `--uid`（Android 10+）并复验（不写死任何品牌）；解限同步清理包级与 `--uid` 规则并严格核验无残留 `ignore` / `bucket=45`；
  - 升级 `getRestricted()`：常规 ROM 优先走 `query-op RUN_IN_BACKGROUND ignore` 零额外开销；当其返回空集时自动回退核验 `RUN_ANY_IN_BACKGROUND ignore ∩ WAKE_LOCK ignore`（避免误报系统自带省电应用），并对本机持久化追踪名单（`restrictedTrackedPkgs`）逐包回读真实系统态，已失效或手动解限的自动剔除，绝不造假状态；
  - 每次限制/解限输出一行结构化诊断日志（`限制结果` / `解限结果`），APK 体积与 7.0.2 完全持平。

## APK

```text
MineApp-7.0.3.apk
size: 259293
sha256: 3a1c47a26826b3f31dc9276db644ae7a3479aa4e40d631aa518c9869f1c62731

MineApp-7.0.3-multi.apk
size: 271581
sha256: 6951449ac62f9d8251b3ef857ec42d0a283c03648334e5623f525ef54a23ff78
```

## 验证

- 经典版（`com.henry.appmanager`，`259,293 B`）与多通道版（`com.henry.appmanager.multi`，`271,581 B`）均通过 `aapt2 dump badging`（`versionCode 383 / 7.0.3`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify` 与 76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类）；
- 29 项 `AdbPty` / `AdbService` 边界与回归 Java 单元测试全部通过（覆盖 `shell,v2` 同包多帧合并、3 字节任意拆帧、`sid=3` 退出帧、`mksh` 80 列折行回显剔除、Android 17 `Uid mode` 多行回读、`query-op` 空集/未知命令处理、vivo `RUN_ANY_IN_BACKGROUND ∩ WAKE_LOCK` 识别与陈旧限制自动剔除）；
- AOSP Android 17 真机（`4f8b02f3`）实测经典版与多通道版安装启动，并在经典版无线/TCP ADB 通道端到端完成 `com.lemon.lvoverseas` 限制 → 强停重进刷新保持 `已限制` → 解限还原 `正常` 全流程，`限制结果` / `解限结果` 日志清晰准确，`logcat -b crash` 为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.3 / 383`。

## English summary

MineApp 7.0.3 fixes two interlocking root causes behind background restrictions silently failing or reverting to Normal with a zero restricted count on newer Android ROMs (such as vivo OriginOS Android 17 over Wireless ADB): (1) rewrites `AdbPty` into a persistent streaming `shell,v2` parser handling multiple sub-frames per `A_WRTE` and cross-packet splits, disables PTY echo and `mksh` 80-col line editing on connect, and extracts output strictly between quote-split markers so echoed `ignore` text can never cause false positives or 30-second marker timeouts; (2) routes restriction/unrestriction/re-assertion writes through clean non-PTY `shell,v2,raw` (`shWrite`), strictly verifies `BUCKET` and all four AppOps across multi-line `Uid mode:` + package-mode output, auto-escalates once with `--user 0` / `--uid` on Android 10+ when needed, upgrades `getRestricted()` with an `RUN_ANY_IN_BACKGROUND ∩ WAKE_LOCK` fallback plus real-state verification of locally tracked packages, and logs concise per-action verification results with zero APK size increase.
