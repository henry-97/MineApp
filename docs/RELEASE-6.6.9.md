# MineApp 6.6.9

版本：`6.6.9` / `versionCode 369`

## 变更

- 修复手动设置电池设计容量被系统节点自动改回的问题：`AdbService.designMah()` 优先级调整为 **用户手动设置（`user`）→ 系统节点 `charge_full_design`（`auto`）→ 机型表（`device`）→ 兜底 5000（`default`）**，双电芯串联等内核仅报单芯容量的机型现在可以持久覆盖；
- 修复清空电池设计容量无法恢复自动探测的问题：`setDesignMah(0)` 显式删除 `SharedPreferences` 中的 `design_mah` 并重置缓存，合法值写入改为同步 `commit()` 落盘；
- 修复保存后快速退出/重开被 60 秒列表缓存盖回旧容量的问题：前端保存/清空电池设计容量成功后立即将 `localStorage.listCache` 标记为过期并同步更新 `battery` 缓存，若刷新正在进行则自动排队复拉；
- 修复设置页输入框未手动收起键盘直接关闭漏保存的问题：`closeSettings()` 在关闭前自动对设置页内活动输入框执行 `blur()`，点 ×、左滑退出或按返回键均能可靠触发保存；
- 同步更新设置页中/英文电池容量说明文案，提示双电芯读取偏小时可手动填写覆盖、留空恢复自动；
- 保留 6.6.8 的归档 / 还原写命令诊断与操作后状态复核。

## APK

```text
MineApp-6.6.9.apk
size: 222143
sha256: 319054705fae316ed7b49c3af6c60af6cfb36fce7d239cd442a615ffebcf93ed

MineApp-6.6.9-multi.apk
size: 238527
sha256: 66a731bae76cfb770ab9c39453cf7d3d403942635092aec8053bf7dcaa16d3ed
```

## 验证

- 双版本 `aapt2 dump badging` 均为 `versionCode 369 / 6.6.9`，`apksigner verify` v2 / v3 通过；0 个原生 `.so`，各 16 个 APK 条目；
- `check_js_iface.py` 通过（70 个 JS 接口），前端精简产物 `node --check` 通过；
- 真机（MI 8 Lite，系统节点可读 `charge_full_design = 3350000` / `3350 mAh`）实测闭环：
  - 手动输入 `5000` 不收键盘直接点 × 关闭 → `app.xml` 立即写入 `design_mah=5000` → 强杀冷重启后稳定显示 `手动设置 5000 mAh`（健康度 `67%`），输入框保留 `5000`；
  - 改为 `4800` 后 1.2 秒内强杀冷重启 → 稳定显示 `手动设置 4800 mAh`（健康度 `69%`）；
  - 清空输入框并关闭 → `app.xml` 移除 `design_mah` → 强杀冷重启后干净恢复 `系统读取 3350 mAh`（健康度 `99%`）；
- 公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步为 `6.6.9 / 369`，公开词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.9 fixes a bug where manually entered battery design capacity reverted to the kernel-reported value (such as half-capacity single-cell readings on dual-cell phones) on reload or restart. `AdbService.designMah()` now checks user-configured values first (`user` → `auto` → `device` → `default`), `setDesignMah()` persists synchronously via `commit()` and properly removes `design_mah` when cleared (`mah <= 0`), `closeSettings()` blurs active inputs before closing so swiping or tapping close always commits edits, and saving/clearing immediately marks `localStorage.listCache` stale while syncing cached battery metadata so reopening within 60 seconds never restores an old capacity.
