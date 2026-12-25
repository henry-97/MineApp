# MineApp 7.0.5

版本：`7.0.5` / `versionCode 385`

## 变更

- **设置页「规则与权限」新增「展示标签」滑块开关（默认开启）**：
  - 在设置页 →「规则与权限」卡片（点击标题旁 `ⓘ` 展开）中，「每周自动检查规则更新」滑块右侧同行新增 **「展示标签」** 开关（`#safeTagChk`，英文 `Show tags`），常规屏宽单行对齐、大字号自动换行不挤版；
  - 默认开启；当用户主动关闭后，主界面立即隐藏所有应用规则安全分级标签（`红线` / `谨慎` / `进阶` / `可管`），同时保留「系统」与「正常 / 已限制 / 已归档」状态标签，让主列表更清爽且完整展示长应用名；
  - 开关状态通过本地持久化记住，刷新列表或冷重启均保持一致；「规则与权限」浏览页分级查看及批量归档/限制红线防变砖拦截提示不受影响；APK 体积与 7.0.4 完全持平。

## APK

```text
MineApp-7.0.5.apk
size: 263389
sha256: 184f2fe1e4dcbd5ee84dee544210c155c9a2c56b174c20817d36042509a1b945

MineApp-7.0.5-multi.apk
size: 275677
sha256: cdbb9e3b15edaae9825a575e01cb74b44092214ac17cf54f301245b0e3a4cea1
```

## 验证

- 经典版（`com.henry.appmanager`，`263,389 B` / `257.2 KB`）与多通道版（`com.henry.appmanager.multi`，`275,677 B` / `269.2 KB`）均通过 `aapt2 dump badging`（`versionCode 385 / 7.0.5`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify`、`node --check` 与 76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类）；
- AOSP Android 17 真机（`4f8b02f3`）实测升级安装并逐项截图核验：「规则与权限」卡片内「每周自动检查规则更新」与右侧「展示标签」单行对齐且默认开启；关闭后弹出提示并立即隐藏主界面所有 `红线 / 谨慎 / 进阶 / 可管` 徽标；强停冷重启后持久保持隐藏状态，`logcat -b crash` 为 0 条；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.5 / 385`。

## English summary

MineApp 7.0.5 adds a **Show tags** toggle right beside the weekly rule auto-check switch inside Settings → Rules & Perms (`ⓘ` card). Enabled by default, turning it off immediately hides all rule safety badges (`Critical` / `Caution` / `Advanced` / `Manageable`) on the main app list while keeping System and archive/restriction state badges intact, persisting across refreshes and app restarts without affecting the Rules & Perms browser or anti-brick warnings, with zero APK size increase.
