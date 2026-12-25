# MineApp 7.0.6

版本：`7.0.6` / `versionCode 386`

## 变更

- **设置页「打赏」默认跳转官网独立打赏页（不再直连 GitHub）**：
  - 官网同步上线独立打赏页 [`https://www.mineapp.download/sponsor.html`](https://www.mineapp.download/sponsor.html)（同时在官网首页底部保留 `#sponsor` 打赏模块），聚合微信支付收款码、支付宝收款码（深色模式下纯白底框防扫码失效）及 GitHub Sponsors 公开赞赏入口，移动端首屏零滚动直达二维码并支持截图/长按相册识别；
  - 设置页「打赏」（`#lnkFund`，英文 `Sponsor`）默认跳转目标由 GitHub `docs/SPONSOR.md` 改为 `https://www.mineapp.download/sponsor.html`，避免部分网络环境打不开 GitHub 导致无法查看赞赏信息；APK 体积与 7.0.5 完全持平（0 字节增长）。

## APK

```text
MineApp-7.0.6.apk
size: 263389
sha256: eb407bdca38314804b1449727cc81c8add8c8f3a2ac142b1d803a5550fe0facb

MineApp-7.0.6-multi.apk
size: 275677
sha256: 640144592f6b9d1d619f287b63df1eb268f35855821044d55f82972e87e18169
```

## 验证

- 经典版（`com.henry.appmanager`，`263,389 B` / `257.2 KB`）与多通道版（`com.henry.appmanager.multi`，`275,677 B` / `269.2 KB`）均通过 `aapt2 dump badging`（`versionCode 386 / 7.0.6`、`minSdkVersion='24'`、`targetSdkVersion='35'`）、`apksigner verify`、`node --check` 与 76 项 JS 接口检查（0 原生 `.so`，经典版 0 个 Shizuku 类，双版本内嵌 `assets/index.html` 均已指向 `https://www.mineapp.download/sponsor.html`）；
- AOSP Android 17 真机（`4f8b02f3`）实测升级安装并在设置页点击「打赏」，系统浏览器直接打开 `https://www.mineapp.download/sponsor.html`；公网浏览器实测 `sponsor.html`（桌面端浅/深色/英文与移动端 `390×844`）及首页 `#sponsor` 均零报错渲染通过；
- 官网直链、公开词典 v2 meta 最低版本与反馈 Worker 版本门禁同步升级至 `7.0.6 / 386`。

## English summary

MineApp 7.0.6 updates the **Sponsor** link in Settings (`#lnkFund`) to open the new standalone official sponsor page (`https://www.mineapp.download/sponsor.html`) instead of redirecting straight to GitHub, ensuring reliable access on networks where GitHub is unreachable. The standalone page (alongside the homepage `#sponsor` section) brings together WeChat Pay and Alipay QR codes in crisp white frames and the GitHub Sponsors card above the fold with zero APK size increase.
