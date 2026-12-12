# Mine App 6.3 · MineApp 独家反馈密文库与规则页来源拆分

## 中文

### 核心新特性

- **MineApp 独家反馈密文库（按包名即时解密，公开信源完全隔离）**：
  - **独立密文存储**：审核通过的用户包名反馈不再混入公开词典，而是编译为独立二进制 `pkg-safety-ex-v1.bin`（魔数 `MEX1`）。每条记录以 12 字节盲化索引标签定位，正文用「本地主密钥 + 包名」派生的独立 AES-256-GCM 密钥加密；文件与内存中均不出现明文包名或说明文字，记录按标签字节排序，顺序本身也不泄露包名。
  - **只在点开对应包时解密一条**：仅当在主列表点开同一个包的规则按钮时，才按包名即时解密这一条；规则浏览页、批量防变砖检查等其它入口绝不读取独家数据。密钥用完立即清零，绝不做整库批量解密。
  - **界面标注**：详情弹窗内以翠绿色 **`MineApp 独家`** 标签单独成卡，保留分级徽标与可选机型范围（如 HyperOS / ColorOS）；没有公开信源时标题仍显示 `暂未收录`，但会展示独家卡片供参考。
  - **失败降级**：独家库同步失败（断网、校验不通过、格式异常）绝不影响公开词典——公开库成功即可用，独家库静默保留上次密文并在下次更新时重试。
- **规则页计数改为双行来源拆分**：
  - 原「已下载 N 条」改为 **`N 条公开信源`** + **`M 条 MineApp 独家反馈 · xx KB`** 两行；独家数量为 0 时保持中性色，非 0 时以翠绿高亮。
  - 同步提示改为 `识别库已更新：N 条公开信源 · M 条独家反馈（xx KB）`，信息卡说明文案同步更新。
- **反馈链路加密闭环与 HTTPS 强制**：
  - `feedback.mineapp.download` 对所有非 HTTPS 请求直接返回 `403 HTTPS Required`，全部 JSON 响应附带 `Strict-Transport-Security`；后台审核通过后一条命令写入密文账本并重建 `.bin`，实现「应用内反馈 → 官网审核 → 加密收录 → 客户端按需解密」的完整闭环。
- **开源构建零密钥、零体积负担**：
  - 主密钥只存在于本机 `.exclusive.key`（ACL 锁定、永不入库），构建时以随机 XOR 掩码注入 gitignored 的 `build/gen/…/ExKey.java`；未配置 `EX_KEY_FILE` 的开源构建自动落入空桩，`ExKey.enabled()` 为常量 `false`，R8 把整条解密链路完全剔除。
  - 实测空桩经典版体积与 6.2.1 完全一致（`205,759 B`）；带密钥版两版各 +4 KB（经典版 `204.9 KB` / 多通道版 `220.9 KB`）。

### 下载哪个

| 文件 | 包名 | 大小 | 说明 |
|---|---|---|---|
| `MineApp-6.3.apk` | `com.henry.appmanager` | 204.9 KB (`209,855 B`) | 经典版（**首选推荐** · 纯无线 ADB / 本地 ADB，体积最小） |
| `MineApp-6.3-multi.apk` | `com.henry.appmanager.multi` | 220.9 KB (`226,239 B`) | 多通道版（独立兼容版 · 保留无线 ADB 并兼容 Shizuku / Root） |

两个包可以同时安装，互不影响。升级时请下载与当前已装版本对应的那一个，包名不同无法互相覆盖。也可直接前往官网 **<https://www.mineapp.download/>** 点击直下。

### SHA-256 校验

```text
EDBA7F98AA1892D5B32CBF858F22F06BACE3D71922AEF40C8967B2F5767AA853  MineApp-6.3.apk
341CDBD1E63714879A26477B95DC46789A2EFAD67B50CF59241FD146E93B1545  MineApp-6.3-multi.apk
```

### 验证

- **真机全链路实测（MI 8 Lite `platina` · crDroid 17.0 / Android 17 / SDK 37）**：
  - 实测从官网真实下载 `pkg-safety-meta.json`、公开词典与独家密文库，双文件 SHA-256 与元数据一致，落盘后内存索引与 `SharedPreferences` 记录同步正确；
  - 实测主列表点开同一个包（`com.lemon.lvoverseas`）的规则按钮，即时解密出 `MineApp 独家` 卡片与「谨慎」分级；公开词典已收录的包（`com.android.bluetooth`）则同时展示公开说明与独家卡片两层信息；
  - 实测规则浏览页搜索同一包名返回 0 条结果，独家数据不会出现在公开浏览页；
  - 实测规则信息卡显示 `5,411 条公开信源` / `2 条 MineApp 独家反馈 · 460 KB` 双行状态与更新提示，切换深浅色主题、冷启动均 0 崩溃（验证用的 2 条测试反馈已在上线前清空，正式密文库从 0 条起步）；
  - 实测 `feedback.mineapp.download` 的 `http://` 请求返回 `403 HTTPS Required`，`https://` 正常返回并带 HSTS。
- **构建与静态门禁**：双版本 APK 均通过 JS 接口注解检查（67 个）、内嵌 JS `node --check`、ZIP `testzip()`、`aapt2 dump badging`（`versionCode 330 / 6.3`）与 `apksigner verify`（v2/v3）；空桩构建（`EX_KEY_FILE` 未配置）编译通过，体积 `205,759 B` 与 6.2.1 经典版完全一致。

---

## English

### Highlights

- **MineApp Exclusive Feedback Cipher Store (per-package on-demand decryption, fully isolated from public sources)**:
  - **Dedicated encrypted storage**: Approved user feedback is no longer merged into the public dictionary. It is compiled into `pkg-safety-ex-v1.bin` (magic `MEX1`). Each record is located by a 12-byte blinded index tag, and its body is encrypted with a per-package AES-256-GCM key derived from the local master key and the package name. Neither the file nor RAM ever contains plaintext package names or descriptions, and records are sorted by tag bytes so ordering leaks nothing either.
  - **Decrypt only the tapped package**: Exclusive data is decrypted on demand only when the rules button for that same package is opened from the main list; the rules browser and batch anti-brick checks never read it. Key material is zeroed immediately after use, and the store is never bulk-decrypted.
  - **Clear labeling**: The detail sheet shows a separate emerald **`MineApp Exclusive`** card with its own level badge and optional ROM scope (e.g. HyperOS / ColorOS). If no public source matches, the title stays `Unlisted` while the exclusive card is still shown for reference.
  - **Graceful degradation**: A failed exclusive sync (offline, hash mismatch, malformed file) never affects the public dictionary; the previous ciphertext is kept silently and retried on the next update.
- **Rules status split by source**:
  - The old "Downloaded N entries" line becomes **`N public rules`** plus **`M MineApp Exclusive · xx KB`**. The exclusive count stays neutral at zero and highlights in emerald when non-zero.
  - Sync toasts now read `Safety DB updated: N public · M Exclusive (xx KB)`, and the info-card copy was updated to match.
- **Encrypted feedback loop & HTTPS enforcement**:
  - `feedback.mineapp.download` now answers every non-HTTPS request with `403 HTTPS Required` and attaches `Strict-Transport-Security` to all JSON responses. A single review command writes the encrypted ledger and rebuilds the `.bin`, completing the loop from in-app feedback to official review, encrypted ingest, and on-demand decryption in the client.
- **Zero-key open-source builds, zero size overhead**:
  - The master key lives only in the local `.exclusive.key` (ACL-locked, never committed) and is injected at build time as a randomly XOR-masked `ExKey.java` under gitignored `build/gen`. Builds without `EX_KEY_FILE` fall back to a no-op stub, and R8 removes the entire decryption path.
  - The stub Classic build measures exactly `205,759 B`, identical to 6.2.1; key-enabled builds grow by 4 KB each (Classic `204.9 KB`, Multi-Channel `220.9 KB`).

### Which APK to Download

| File | Package Name | Size | Description |
|---|---|---|---|
| `MineApp-6.3.apk` | `com.henry.appmanager` | 204.9 KB (`209,855 B`) | Classic Edition (**Recommended** · pure ADB / Wireless ADB, smallest footprint) |
| `MineApp-6.3-multi.apk` | `com.henry.appmanager.multi` | 220.9 KB (`226,239 B`) | Multi-Channel Edition (Compatibility build · adds Shizuku & Root) |

Both packages can be installed side by side without conflict. Direct downloads are also available at **<https://www.mineapp.download/?lang=en>**.

### SHA-256 Checksums

```text
EDBA7F98AA1892D5B32CBF858F22F06BACE3D71922AEF40C8967B2F5767AA853  MineApp-6.3.apk
341CDBD1E63714879A26477B95DC46789A2EFAD67B50CF59241FD146E93B1545  MineApp-6.3-multi.apk
```

### Verification

- **Real-device E2E (MI 8 Lite `platina`, crDroid 17.0 / Android 17 / SDK 37)**:
  - Downloaded the live `pkg-safety-meta.json`, the public dictionary, and the exclusive cipher store over HTTPS; both file hashes matched the metadata, and the persisted `SharedPreferences` recorded the new hashes and counts correctly.
  - Opening the rules button for `com.lemon.lvoverseas` decrypted the `MineApp Exclusive` card with the correct level, while `com.android.bluetooth` (already covered publicly) showed both the public description and the exclusive card.
  - Searching the same package in the rules browser returned zero results, confirming exclusive data never leaks into the public browser.
  - The rules info card showed the two-line `5,411 public rules` / `2 MineApp Exclusive · 460 KB` status and the updated toast; live light/dark switching and cold start showed zero crashes (the 2 test entries used for verification were cleared before release, so the production store starts empty).
  - `http://feedback.mineapp.download` returned `403 HTTPS Required`; `https://` returned normally with HSTS.
- **Build & static gates**: Both APKs passed `check_js_iface.py` (67 methods), embedded JS `node --check`, ZIP `testzip()`, `aapt2 dump badging` (`330 / 6.3`), and `apksigner verify` (v2/v3). The stub build without `EX_KEY_FILE` compiled successfully at `205,759 B`, identical to the 6.2.1 Classic edition.
