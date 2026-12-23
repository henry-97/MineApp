# MineApp 6.7.2

版本：`6.7.2` / `versionCode 372`

## 变更

- **消除重启恢复时的二次叠弹窗竞态并支持点「允许」自动续接**：
  - `AdbAutoRecover` 移除原 600ms 二次写入 `adb_wifi_enabled=1` 的盲目重试（仅在 `boot` 刚开机时先温和等待 1.5s 再单次写入），避免在未信任 WLAN 上连续叠弹两个系统无线调试授权框；
  - 用户点击「立即恢复本地 ADB」触发系统授权框后，在独立线程（不阻塞 `Bridge` 队列）平滑等待用户点「允许」（最长 25s，检测宿主 `MainActivity` 暂停→恢复且 1.5s 内未开启则提前识别取消），允许后当场自动完成 mDNS 端口发现、协议级 `tcpip:5555` 升级并关闭临时无线调试，无需再点第二次恢复；
  - 后台自动探测（`boot` / `job` / `conn`）触发系统授权框后，不阻塞主连接锁，改为启动 25s 后台轻量监听（`dialog-allow`），用户点「允许」后同样自动续接恢复并清理无线调试开关；并增加 60s 未信任网络自动冷却，防止 `onResume` 刷新循环弹框；
- **修复 `AutoPair` 对 OEM 无标题弹窗与默认已勾选「始终允许」的识别**：
  - `handleWifiDebuggingConsent()` 补齐对「始终允许通过此网络进行调试」「始终允许通过此 WLAN 网络进行调试」及无标题仅含 `SSID / BSSID` 字段弹窗（如中兴 / 努比亚 MyOS 等）的识别；
  - `findCheckable()` 除向上查找祖先节点外，同步探测同级/父容器内的 `CheckBox` 子节点，避免在 HyperOS / MyOS 等默认已勾选「始终允许」的系统弹窗上把已勾选项误反点取消；
- **区分 Android 11/12 原生系统 Bug 与双频 / Mesh 提示**：
  - 针对 Android 11 / 12 / 12L（API 30–32）AOSP 原生 `AdbDebuggingManager.getTrustedNetworks()` 解析 Bug（`Bug: 236299256`，Android 13 才修复，重启必清空 `<wifiAP>` 信任记录），在首页横幅与调优面板如实提示需每次重启点一次「允许」后自动完成恢复；
  - Android 13+ 未信任 WLAN 提示同步说明双频合一 / Mesh 路由 2.4G 与 5G BSSID 需各信任一次。

## APK

```text
MineApp-6.7.2.apk
size: 230335
sha256: a2e81585bbc57bada229522381fefa673417c3c7e226b49a2e78c4daa172ed8f

MineApp-6.7.2-multi.apk
size: 242623
sha256: e1eec9354ebd8b35290b22dc6b074421ca56bba54c52a8e986394a44e5e5f21c
```

## 验证

- 经典版（`com.henry.appmanager`）与多通道版（`com.henry.appmanager.multi`）均通过 `aapt2 dump badging`（`versionCode 372 / 6.7.2`）、`apksigner verify`、`check_js_iface.py`（70 个 JS 接口）、`node --check` 与 DEX 审计（经典版 0 个 Shizuku 类，双包 0 个原生 `.so`，新授权逻辑与 `os_trust_bug` 标记完整编入）；
- AOSP Android 17 真机（`4f8b02f3`）与 HyperOS 4（`OS4.0.9.0.XPACNXM`，Android 17）双端安装 `6.7.2` 双版本实测：启动、首页渲染与包快照正常，`logcat -b crash` 均为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `6.7.2 / 372`。

## English summary

MineApp 6.7.2 fixes the wireless-debugging post-reboot authorization UX and OEM dialog compatibility: `AdbAutoRecover` removes the 600ms double-write of `adb_wifi_enabled=1` that stacked two system prompts on untrusted WLANs, waits cleanly on a dedicated thread when the user taps "Restore local ADB now" (and runs a non-blocking 25s approval watcher for background triggers) so tapping Allow completes `tcpip:5555` recovery and turns wireless debugging back off in one shot, and adds a 60s untrusted cooldown to prevent `onResume` prompt loops; `AutoPair.handleWifiDebuggingConsent()` adds recognition for title-less OEM SSID/BSSID prompts (e.g. ZTE/Nubia MyOS) and sibling `CheckBox` detection so default-checked "Always allow" boxes on HyperOS/MyOS are never accidentally unchecked; and the UI clearly explains the Android 11/12 AOSP bug (`Bug 236299256`, fixed in Android 13) as well as dual-band/Mesh BSSID behavior.
