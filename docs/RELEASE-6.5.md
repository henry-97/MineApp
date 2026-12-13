# Mine App 6.5 · 独家反馈改为在线按需查询，客户端不再保存密钥

## 中文

### 核心变更

- **独家反馈分发方式重构**：
  - 6.3 的离线密文库需要把解密能力放在客户端；为进一步降低离线分发带来的提取风险，6.5 起客户端**不再包含任何密钥，也不再下载密文库**。
  - 改为点开包详情时，按包名向 `feedback.mineapp.download/v1/ex/lookup` 在线查询该包已审核的独家说明；公开词典仍然完全离线，断网时公开信息照常展示。
  - 服务端账本只存在于 Worker 的私有 R2 对象，官网静态目录与安装包中都不再出现独家反馈的明文、密文或密钥。
- **限速与枚举防护**：
  - 每 IP 40 次/分、800 次/天；同一包名 6 次/分；同一安装标识 10 次/分；
  - 同一 IP 在 10 分钟内查询超过 30 个不同包名会被判定为枚举式抓取并返回 `429`；
  - 查询只发送包名与一个随机安装标识（首次启动生成），不包含机型、系统或任何账号信息，日志中的 IP 只保存加盐哈希。
- **界面与缓存**：
  - 详情弹窗先立即展示公开信息，独家卡片异步加载，不阻塞弹窗；
  - 命中后本地缓存 24 小时（最多 200 条），重复查看不再请求；
  - 规则页的独家条数改为在线获取，离线时显示「独家反馈需联网查看」，不影响公开词典状态。
- **审核流程简化**：
  - `manage_feedback.py approve` 现在直接把账本发布到 Worker 私有对象，不再构建 `.bin`、不再依赖本地主密钥；
  - 访客提交、管理员审核、客户端查询形成完整闭环。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.5.apk` | `com.henry.appmanager` | 204.9 KB (`209,855 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.5-multi.apk` | `com.henry.appmanager.multi` | 220.9 KB (`226,239 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
54C0E0097F854392E4E7CDEAE27E262F6D1F58BD823FCA53D52F9BEF69DD0955  MineApp-6.5.apk
6170370BA667E2F8BEC6C209E6484C9EBD204244E945027CEFDEC26C421F5029  MineApp-6.5-multi.apk
```

### 验证

- **真机全链路实测（MI 8 Lite `platina` · crDroid 17.0 / Android 17 / SDK 37）**：
  - 在线命中：主列表点开 `com.android.bluetooth` 规则按钮，公开说明立即显示，独家卡片随后异步出现；
  - 离线降级：飞行模式下公开说明正常展示、独家卡片静默缺席，规则页显示「独家反馈需联网查看」；
  - 规则浏览页点击同包条目只展示公开信源，独家卡片不会出现；
  - 服务端限速实测：同一包名连续第 7 次查询返回 `429 rate_limited`；
  - 批量防变砖检查不再联网，也不读取独家数据。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（69 个）、内嵌 JS `node --check`、ZIP `testzip()`、`aapt2 dump badging`（`versionCode 350 / 6.5`）与 `apksigner verify`（v2/v3）；在 `classes.dex` 中检索 `mineapp-ex-idx-v1`、`mineapp-ex-enc-v1`、`pkg-safety-ex-v1.bin` 均为 0 命中，确认客户端不再携带密钥与密文库解析代码。
- **兼容性**：6.3 及更早版本不会收到任何新的独家数据；旧的 `pkg-safety-ex-v1.bin` 保持空库，6.3 客户端继续显示 0 条。

---

## English

### Highlights

- **Exclusive feedback now served online per package**:
  - The 6.3 offline cipher store required decryption capability on the client. To further reduce extraction risk from offline distribution, 6.5 ships **no key and no cipher store**.
  - Opening a package's detail queries `feedback.mineapp.download/v1/ex/lookup` for that package's reviewed note. The public dictionary remains fully offline, so public information still works without a network.
  - The server-side ledger lives only in a private R2 object; neither the static site nor the APK contains exclusive plaintext, ciphertext, or keys.
- **Rate limits and enumeration guard**:
  - 40 lookups/min and 800/day per IP; 6/min for the same package; 10/min per install ID.
  - More than 30 distinct packages from one IP within 10 minutes is treated as enumeration and returns `429`.
  - Requests send only the package name and a random install ID (generated on first launch), with no device model, OS, or account data; IPs are stored only as salted hashes in logs.
- **UI and caching**:
  - The detail sheet renders public information immediately and loads the exclusive card asynchronously;
  - Hits are cached locally for 24 hours (up to 200 entries);
  - The rules page fetches the exclusive count online and shows "Exclusive feedback needs network" when offline.
- **Simpler review workflow**:
  - `manage_feedback.py approve` now publishes the ledger directly to the Worker; no `.bin` build and no local master key.

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.5.apk` | `com.henry.appmanager` | 204.9 KB (`209,855 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.5-multi.apk` | `com.henry.appmanager.multi` | 220.9 KB (`226,239 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
54C0E0097F854392E4E7CDEAE27E262F6D1F58BD823FCA53D52F9BEF69DD0955  MineApp-6.5.apk
6170370BA667E2F8BEC6C209E6484C9EBD204244E945027CEFDEC26C421F5029  MineApp-6.5-multi.apk
```

### Verification

- **Real-device E2E (MI 8 Lite `platina`, crDroid 17.0 / Android 17 / SDK 37)**:
  - Online hit: opening the rules button for `com.android.bluetooth` rendered the public description immediately and the exclusive card asynchronously;
  - Offline degradation: in airplane mode the public description still rendered, the exclusive card was silently absent, and the rules page showed "Exclusive feedback needs network";
  - The rules browser row for the same package showed public sources only;
  - Server rate limit: the 7th lookup of the same package returned `429 rate_limited`;
  - Batch anti-brick checks no longer use the network or read exclusive data.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (69 methods), embedded JS `node --check`, ZIP `testzip()`, `aapt2 dump badging` (`350 / 6.5`), and `apksigner verify` (v2/v3). Searching `classes.dex` for `mineapp-ex-idx-v1`, `mineapp-ex-enc-v1`, and `pkg-safety-ex-v1.bin` returned zero hits, confirming the client no longer carries keys or cipher-store parsing code.
- **Compatibility**: 6.3 and older receive no new exclusive data; the legacy `pkg-safety-ex-v1.bin` remains an empty store and 6.3 continues to show 0 entries.
