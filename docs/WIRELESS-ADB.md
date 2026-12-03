# 无线 ADB 连接（`_adb-tls-connect`）第二意见汇总

- 日期：2026-12-01
- 来源：Gemini 4 Neon（高思考强度）、IMA KIMI K3.1 PRO（含 IMA 个人知识库检索）
- 性质：**两方均只做源码 / 仓库元数据 / 发布产物元数据核查；未构建 APK、未实机连接、未跑对照矩阵。** 下列「体积」均为估算，不是构建结果。

---

## 一、两方一致的结论

1. **必须撤回「Java Conscrypt 与 adbd 的 BoringSSL 写方向不兼容」这个判断。**
   - 平台 Conscrypt 本身就用 BoringSSL；
   - 既然已经收到 **TLS 通道内**的 `CNXN`，说明客户端证书已被接受、`adbd` 已执行 `handle_online()`；
   - 因此问题在 **ADB 状态机 / 帧格式**，不在加密层。

2. **根因是协议层，按优先级**（两方高度重合）：
   1. TLS 成功后**误发了第二个 host `CNXN`** → `adbd` 再次 `handle_new_connection()` → transport 置 `offline` → 后续 `OPEN` 被静默丢弃；
   2. `OPEN.arg0 == 0`，或 `arg1 != 0`（AOSP：`if (!t->online || p->msg.arg0 == 0) break;`）；
   3. `data_length` 与实际 payload 长度不一致 → `adbd` 的 `ReadFully` 死等，表现为零响应；
   4. 漏读 `OKAY` / `CLSE` / 第二个 `STLS`；
   5. 帧解析错误：必须是 `readFully(24)` 再按 `data_length` 读满 payload，不能假设一次 `read()` 等于一个包；
   6. 误用 adb server 的 `host:*` 服务名，直连 adbd 应该用 `shell:id\0` 之类。

3. **路线：源码级裁剪一个 AdbClient，TLS 用平台公开 JSSE（`SSLContext.getInstance("TLSv1.3")`）**，
   不打包 `conscrypt-android`（AAR 3.58 MiB）、BoringSSL（7.21 MiB）、Bouncy Castle、SPAKE2。
   参考实现优先级：`libadb-android`（连接子集）→ `Shizuku AdbClient`（交叉核对）→ `Kadb`（协议细节）。

4. **`_adb-tls-connect` 只对 Android 11+（API 30）成立。**
   Android 10 无 `A_STLS`，只能走传统明文 TCP 5555 + RSA `AUTH`（补这条分支约 +3~5KB）。

5. **被排除的两条路，两方都否定**：
   - 裁剪 AOSP adb + 最小 BoringSSL 压到 200KB：不可行（BoringSSL 自身就 220–350KB；native 产物合理区间 0.5–1.5 MiB）；
   - `/system/bin` 复用 adb 客户端：不存在（`adb` 是 host 工具，设备端只有 `adbd`；sepolicy 有 `neverallow appdomain adbd_socket:sock_file write`）；
   - loopback / 系统 API / `PeerInfo` / `reverse` 绕开 TLS：都不行（loopback 只改目的地址，transport 仍是 `use_tls=true`；`AdbManager` 需 `MANAGE_DEBUGGING`）。

---

## 二、两方的分歧（唯一一处）

对 **46B / 72B** 两个抓包数字的解读：

| | Gemini | IMA |
|---|---|---|
| 解读 | 46B = 22B TLS 开销 + 24B `amessage` 头（**payload 为 0**），说明官方是 `write(header); flush(); write(payload)` 分两段；你的 72B = 22 + 50，说明**你把头和 payload 合并成了一条记录** | 如果两条都是完整 TLS 记录且各承载一个 ADB 包，则 46B→24B 明文（0 payload）、72B→50B（26B payload），说明**两者不是同一个 OPEN**，不能直接对照 |
| 强度 | 断言「分两段写」是差异点 | 指出「若 46B 不是完整记录长度，该计算不适用」，需明文帧日志才能定性 |

**共同结论**：都必须先把**解密后的 ADB 明文帧**打出来逐字段核对，不能靠密文长度猜。

---

## 三、可执行方案

### 路径 1（首选）：平台 JSSE + 裁剪连接子集

保留：`NsdManager` 发现 `_adb-tls-connect._tcp`、`CNXN`/`STLS` 交换、平台 `SSLContext("TLSv1.3")`、`OPEN`/`OKAY`/`WRTE`/`CLSE`、最小 shell stream、`KeyManager`/`TrustManager`。

复用现有配对阶段的 RSA 私钥 + 自签 X.509（`KeyFactory` / `CertificateFactory` / `X509ExtendedKeyManager`）。

体积估算：

| 来源 | 估算 |
|---|---|
| Gemini | +15 ~ 35 KB（纯 DEX，R8 后） |
| IMA | +50 ~ 150 KB（含 mDNS、异常处理余量） |
| **综合判断** | **按 50–150 KB 规划，内部预算控在 180 KB 以内，用 release APK 实测验收** |

### 路径 2（备选）：复用已有 wolfSSL 做全栈

只排查 TLS 1.3 读循环（`WANT_READ`、`NewSessionTicket`）与证书一致性，体积 +5~15 KB，但要自己维护流控与 NDK，长期成本高。

### 路径 3（Gemini 独有，架构级）：一次无线连接引导常驻 shell 守护

连上后执行
`CLASSPATH=$(pm path <pkg> | cut -d: -f2) setsid /system/bin/app_process /system/bin com.<pkg>.ShellDaemon &`
以 `uid=2000` 常驻，通过抽象 Unix socket 与主 App 通信。增量 +5~10 KB，收益是断 Wi-Fi / 关无线调试后仍可用直到重启。

风险：国产 ROM 会清理后台 `shell` 进程；仍需保留路径 1 作为重连通道。**这条不建议作为第一步**，先把路径 1 打通。

---

## 四、验收步骤（按序，约 10 分钟可定性）

1. **打印 50 字节明文**，逐字段核对：
   `command(4B LE) | arg0(非0) | arg1(必须0) | data_length(必须 26) | data_check | magic(command^0xFFFFFFFF) | payload(含末尾 \0)`
2. **拆成两次写**：`write(header24); flush(); write(payload); flush();`，抓包看是否立即回 `OKAY`。
3. **记录全部明文帧**：初始 `CNXN`、`STLS`×2、TLS 内 `CNXN`、`OPEN`、`OKAY`/`CLSE`。重点确认**TLS 后没有第二个 host `CNXN`**。
4. 首个确定性请求用 `OPEN(arg0=1, arg1=0, "shell:id\0")`，`data_length=9`，`magic=0xb1baafb0`。

---

## 五、未验证项（不要当成已结论）

- 根因尚未实锤：上述 6 条都是高优先级假设，需明文帧日志确认；
- 体积全部是估算，未做双 APK 对比构建；
- Android 11–15 各版本 / OEM 的行为未跑矩阵；
- 密钥集成：JSSE 必须拿到与配对白名单**完全相同**的 RSA 身份，若当前私钥不可导出需改方案。

---

## 六、一句话总结

**TLS 层没问题，问题在 `OPEN` 帧；把现有 Java Conscrypt 代码的 `OPEN` 改对（分两段写 + `arg0≠0` + `arg1=0` + `data_length` 只算 payload），200KB 预算内就能收工，不需要换库、不需要打包 BoringSSL。**

---

## 七、实机结论（2026-12-01 深夜补充，已全部实测）

### 7.1 真因不是「分两段写」，而是命令码字节序

三份实现（`AdbTls.java` / `AdbTlsEngine.java` / `AdbTlsJava.java`）把 4 个命令码按大端书写：

| 常量 | 错误值（线上字节） | 正确值（AOSP `adb.h`） |
|---|---|---|
| `A_OPEN` | `0x4f50454e` → `4e 45 50 4f` = **"NEPO"** | `0x4e45504f` → "OPEN" |
| `A_OKAY` | `0x4f4b4159` → "YA KO" | `0x59414b4f` |
| `A_CLSE` | `0x434c5345` → "ESLC" | `0x45534c43` |
| `A_WRTE` | `0x57525445` → "ETRW" | `0x45545257` |

adbd 的 `switch (p->msg.command)` 落进 `default:` 分支静默丢弃（日志级别 D，`logcat` 看不到），表现就是「握手成功、收到 CNXN、发 OPEN 后零响应」。

**验证**：改正后 Android 14 模拟器与 Android 15 retail 真机均一次通过，`OKAY → WRTE → CLSE`，`getprop ro.product.model` 返回 `23049RAD8C`。

### 7.2 连接效率实测

| 方式 | 单条命令 | 说明 |
|---|---|---|
| 每条命令新建连接 | 75 ms | 另有大坑：快速连发约 50% 被 adbd 直接 EOF，需 ≥50 ms 间隔或重试 |
| 单连接 + 每命令开流 | 13 ms | adbd 为每个流 fork 一个 `sh` |
| 单连接 + 并发开流 | 4.8 ms | 适合批量 |
| **单连接 + 常驻 PTY** | **7.3 ms** | 串行，但不用每次 fork |

握手本身约 61 ms（TCP + STLS + TLS1.3 + CNXN），所以「每条重连」的成本主要是它。

### 7.3 常驻 PTY 的四个硬约束（全部踩过）

1. **不能省略命令**：`shell,v2,pty:` 会起登录 shell，个别 ROM 起始即报 `/system/bin/sh: /0: inaccessible or not found`。
   必须显式写 `shell,v2,pty:/system/bin/sh -i`。
2. **必须回 `OKAY` 做流控**：设备每发来一帧 WRTE，我方要回 `OKAY(local, remote)`；不回则 adbd 不再处理后续 stdin，表现为「命令发进去没反应」。
3. **id 方向**：我方发出的包，`arg0 = 我方 local-id`，`arg1 = 设备 remote-id`（adbd 用 `find_local_socket(arg1, arg0)` 查找）。
4. **`SSLSocket` 读超时不能落在 TLS 记录中间**：用 500 ms 轮询超时读帧，会在记录中途触发 `SocketTimeoutException`，
   之后流错位、**静默丢一帧**（表现为「输出缺一段但提示符正常」）。
   正确做法：读 24 字节头用短超时，读到头之后立刻把超时放宽（≥3 s）再读载荷。

### 7.3.1 标记切分

命令行里直接写 `echo __M1__$?` 时，PTY 会把命令**原样回显**，回显里同样含 `__M1__`，会在命令真正执行前就命中。
判据要用「**标记 + 数字**」：回显里是字面 `$?`，真实输出里是数字（`__M1__0`）。
早期用 `printf '__M%s__%s\n' 1 $?` 规避，实测在该 pty 上只吐出首字符，不可用。

### 7.3.2 App 内实测（模拟器，Android 14）

| 指标 | 数值 |
|---|---|
| 建立常驻会话（TCP+STLS+TLS+OPEN pty） | **31 ms** |
| 常驻 PTY 单条命令 | **2 ms** |
| 每条重连（同设备同端口） | **32 ms** |

即常驻 PTY 比「每条重连」快约 **14 倍**，且没有快速连发被 adbd 拒绝的问题。

### 7.4 输出解析

- shell v2 帧：`[stream_id 1B][length 4B][payload]`，`stdout=1`、`stderr=2`、`stdin=0`。
- PTY 输出含**命令回显**与**提示符**，必须用唯一标记切分，例如 `cmd; echo __M<seq>__$?`。
- 只跳过首字节的写法在短输出下「看着对」，长输出或多包必然错位。

### 7.5 落地策略

```
连接：全局唯一，握手一次；断线指数退避（≥50 ms 起）
单条命令：常驻 PTY（7 ms）
批量/并发：同一连接多流（4.8 ms/条）
调优以后可选：PTY + stdin 批处理，理论可再降，但收益 <2 ms，暂不做
```

### 7.6 自动配对的两个硬约束（2026-12-02 实机踩到）

`AutoPair` 用无障碍代点「开发者选项 → 无线调试 → 使用配对码配对设备」。实测两个坑都会让配对**静默失败**：

**① 必须先检查总开关，再找配对入口**

无线调试**关闭**时，「使用配对码配对设备」这一项**仍然显示在页面上**（只是功能不可用）。若代码先 `find("使用配对码配对设备")` 再找 Switch，就永远走不到开关那一步：点开对话框只有标签、没有码，白耗三次重试。

```
开关 = 0 时的实测：连续 4 次点开配对对话框，配对码全部为空
开关 = 1 后：第 1 次点击就拿到 6 位码
```

正确顺序：**先 `findSwitch` → 未勾选则点它 → 下一轮再找配对入口**。

**② 关闭空码对话框不能用返回键，否则会退过头**

点「取消」失败时若退化为 `GLOBAL_ACTION_BACK`，实测会**同时关掉对话框和无线调试子页**，回到「开发者选项」主页面。此时 `find("使用配对码配对设备")` 为 null、`findSwitch` 也为 null，状态机就原地空转到超时。

兜底：关闭动作之后一律把状态置回 `OPEN_DEV`，由它按当前页面自动选下一步（已在无线调试页 → 直接找入口；还在开发者选项主页 → 重新点「无线调试」进去）。

**③ 空码是 ROM 的偶发行为，必须重试**

同一次会话里，第一次点开可能是空码，关掉重开就有。判据与做法：

```
进入 PAIRING 时记 pairingAt
4 秒后 code 仍为 null → 判为空码 → 关闭对话框 → 重开
最多 3 次；仍为空则明确提示用户手动点一次再重试
```

`readPairInfo` 另有一个隐蔽陷阱：`code` 与 `port` 必须**一起赋值**。若只拿到码而没拿到端口就先写了 `code`，下一轮 `if (code == null)` 不再重读，会一直卡住。

### 7.7 端口缓存会因开关变化失效（待修）

`_adb-tls-connect` 的端口**每次开关无线调试都会变**。实测：配对成功后缓存 39115，关掉再打开开关，实际端口变成 42917，缓存值直接失效。

当前 `AdbService.conn()` 只用缓存端口、失败即抛异常，**没有重新发现逻辑** → 一旦端口变化，无线通道就永久不可用，直到用户重新配对。

正确做法：TLS 连接失败时用 `Mdns` 重新发现一次（6~8 s 超时），拿到新端口就更新缓存并重试，仍失败才报错。

**验证时必须注意通道优先级**：`sh()` 的顺序是 **Shizuku → Root → ADB**。只要 Shizuku 在跑（`shizuku_server` 进程存在），ADB 路径**完全不会被执行**，日志里也看不到任何连接记录——这不是改动没生效，而是根本轮不到它。

要单独验证 ADB，用经典版：`bash build.sh main`。它的 `ShizukuShell` 是 `src/java-stub/` 里的 stub，`active()` 恒返回 `false`，会强制走 ADB。

### 7.8 客户端证书：必须自定义 KeyManager（2026-12-02 真机实测）

零售真机（`ro.adb.secure=1`）上第一次跑 App 自己的 TLS 连接，adbd 直接回：

```
javax.net.ssl.SSLProtocolException
error:1000045c:SSL routines:OPENSSL_internal:TLSV1_ALERT_CERTIFICATE_REQUIRED
```

注意这个 alert 的含义是**「没收到客户端证书」**，不是「证书被拒」。根因：

- `KeyManagerFactory.getInstance("X509")` 的默认实现，`chooseClientAlias` 会按
  `keyType` / issuers 匹配，匹配不到就返回 `null` → **客户端根本不发证书**；
- 模拟器上之所以能连，是因为 `ro.adb.secure=0`，压根不要求客户端证书，
  所以这个缺陷在模拟器上永远不会暴露。

正确做法（与 Shizuku 一致）：自定义 `X509ExtendedKeyManager`，`chooseClientAlias`
**无条件返回唯一别名**，`getCertificateChain` / `getPrivateKey` 直接给证书与私钥。

### 7.9 mDNS 会返回过期端口，必须做可用性过滤（2026-12-02 实测）

无线调试关开一次端口就变，但 mDNS 里可能还留着上一条记录。实测出现过：

```
mDNS 返回 39115（早已不存在） → 连接 ECONNREFUSED
实际端口是 40445
```

后果是 App 一直连旧端口，且每次失败重查 mDNS 又立刻拿回同一个旧值，
形成约 40ms 一轮的重试风暴。

两层防护（都已实现）：

1. `Mdns.onServiceResolved` 里先做 `tcpAlive(port)` 探测（`connect` 超时 800ms），
   连不通就忽略该条，继续等下一个候选；
2. `AdbService.conn()` 里加退避：同一端口 10 秒内只重发现一次，避免风暴。

### 7.10 实测结果（经典版，Android 15 retail）

```
配对           码=496263，2.3 秒完成
端口重发现     39115（失效）→ 40445（实际），1.1 秒
命令执行       补做限制 63 个 / 最严档迁移 112 个 allOk=true
```

遗留：大量串行命令时出现 `Long monitor contention`（最长 20s），
原因是 `sh()` 的 `synchronized (lock)` 全串行；正确性无影响，属后续性能优化项。

### 7.11 PTY 长命令「超时」的真因：命令尾分号拼出 `;;`（2026-12-02 定案）

之前把「59 条命令约 2.6KB 走 PTY 必然超时」归因为分包写入不够，**这个判断是错的**。

现场日志（`readUntilMarker` 超时时会把已收字节打出来）：

```
marble:/ $ am ctm.miui.i\rterserver restricted;am set-standby-bucket com.androi  <...
/system/bin/sh: syntax error: unexpected ';;'
```

真正原因有两层，第一层是致命的：

1. **命令拼接**。上层是按 `sb.append("... restricted;")` 循环拼的（`reassertRestrictions`、
   清任务 `am stack remove`、`strictBucket` 迁移三处都是这个写法），拼完**必然以 `;` 结尾**。
   `AdbPty.exec()` 又会追加 `"; echo __M" + seq + "__$?"`，于是得到：

   ```
   ...restricted;; echo __M5__$?
   ```

   mksh 在**交互模式**下把顶层 `;;` 判为语法错误（`;;` 只能出现在 `case` 里），
   整行一条都不执行、`echo` 也不执行 → 标记永不出现 → 表现为「等待标记超时」。

   普通连接走的是 `sh -c "<原命令>"`，结尾单个 `;` 合法，所以**同一个 bug 只在 PTY 路径暴露**，
   这也是它一直被误判成传输问题的原因。

2. **输出里那些 `<` 和 `\r` 是障眼法**。它们是 mksh 在终端能力未知时的**重绘**输出
   （`<` 是光标左移的替代字符），不是输入被搅乱。看到这类回显不要直接下「字节被打乱」的结论。

修复（`AdbPty.exec`，唯一汇聚点，一次覆盖三处调用方）：

```java
String c = cmd.trim();
while (c.endsWith(";")) c = c.substring(0, c.length() - 1).trim();
if (c.length() == 0) c = ":";   // 全剥空时占位，避免又拼出 "; echo"
```

修复后实测（经典版 / 真机 Android 15 retail，全程走 PTY 常驻会话）：

```
59 条 am set-standby-bucket  2887ms   ✅ 一次成功
52 条（约 2.3KB）            2479ms   ✅
15 条                         605ms   ✅
```

结论：**512B 分包写入是够的**，3800 字符的 PTY 长度上限可以保留，不需要降回 512。
另外记录一条排查教训：验证「PTY 行为」时用宿主机 `adb shell -t` 并不可靠 ——
stdin 是管道时 adbd 不会真的分配 pty（`stty` 会报
`tcgetattr standard input: Inappropriate ioctl for device`），
这种对照实验得出的「通过」是假通过，必须用真机 App 内实测。

### 7.12 连接与锁的分区（2026-12-02 收尾）

**结论先说：`lock`（普通连接）和 `ptyLock`（PTY 会话）本来就是两把锁**，
`sh()` 的 PTY 分支在进入 `synchronized (lock)` 之前就返回了，两者不存在互相阻塞。
之前看到的 `Long monitor contention 15.5s` 是**另一回事**：

```
Long monitor contention ... AdbService.execPty(AdbService.java:398) ... for 15.488s
```

`execPty` 在 `ptyLock` 内调用 `pty.exec()`，**整条命令期间都持锁**。
所以这 15.5 秒的真相是「前面那条命令自己跑了 15 秒」，而不是锁设计有问题。
谁跑得久：`reassertRestrictions` 里那句

```
printf '%s\n' <112 个包> | xargs -P 4 -n 1 sh -c '... am get-standby-bucket ...'
```

实测单条 6~15 秒。它放 PTY 就堵住所有小命令，放普通连接就堵住
`dumpsys` / `pm list` 这些刷新主命令（实测改到普通连接后立刻出现
`Long monitor contention ... sh() for 6.017s`，比原来更糟）。

最终按「隔离」而不是「合锁」来解，共四个互不阻塞的执行域：

| 域 | 锁 | 连接 | 用途 |
|---|---|---|---|
| 普通 | `lock` | `conn` | 刷新主命令（dumpsys / pm list 等大输出） |
| PTY | `ptyLock` | `pty` | 小命令常驻会话（单条约 2ms） |
| 长任务 | `longLock` | `longConn` | AOT 编译、`input tap/swipe` 触摸监听 |
| 重查询 | `slowLock` | `slowConn` | `xargs` 批量查询（6~15s） |

不复用 `longLock` 跑重查询：那条连接给触摸监听用，让点击排在批量查询后面 15 秒不可接受。

同时修掉一个由「两把锁」引出的竞态：

```java
// 旧：drop() 的调用方都持有 lock，却在这里直接改 pty
private void drop() { ...; closePtyQuiet(); }

// 新：关 pty 必须拿 ptyLock
private void drop() {
    ...
    synchronized (ptyLock) { closePtyQuiet(); }
    synchronized (slowLock) { ... }
}
```

旧写法下，持 `lock` 的线程可以在另一个线程 `pty.exec()` 中途把会话掐断：
命令可能已经执行却被判失败，而按设计写命令**不重试** → 等于静默漏执行。
锁序固定为 `lock → ptyLock`、`lock → slowLock`；`execPty` / `shSlow` 全程不碰 `lock`，不会成环。

实测（真机 Android 15，健康窗口内）：

```
PTY 会话建立      port=40339
重查询连接建立    port=40339
补做限制          15 个 / 653ms
PTY 排队 >500ms   0 次
PTY 慢命令 >1s    0 次
lock 最长等待     1.84s（启动期自检命令正常串行，不再是 9~15s）
```

另外给 PTY 加了两个测量点（`PTY 排队 Nms` / `PTY 慢命令 Nms`）：
以后再遇到卡顿，能直接区分「这条命令自己慢」还是「被前一条堵住」，
不必再靠 `Long monitor contention` 猜。

排障中发现的环境坑：**MIUI 在 Wi-Fi 抖动/换网时会自己把无线调试关掉**
（`adb_wifi_enabled` 变回 0、TLS 监听消失），表现为跑一半突然 `ECONNREFUSED`。
应用侧不能改系统开关，只能靠端口重发现 + 下一次重试恢复。

### 7.13 首次安装：无障碍是手机内配对的入口

新安装同时没有 ADB / Root / Shizuku 时，应用无法自行写 Secure Settings。
因此首屏红框必须提供两条路径：

1. **开启无障碍**：用户手动启用 `MineAppAccessibilityService` 后，AutoPair 可代点无线调试并读配对码；
2. **电脑授权**：提示用户在电脑执行 `adb tcpip 5555`。

无障碍显示名固定为 **`MineApp无障碍`**。正式组件名是
`com.henry.appmanager.MineAppAccessibilityService`；旧 `A11yService` 仅保留为基类。

系统状态分三层：

- `a11y_enabled`：系统设置已经勾选服务；
- `a11y_ready`：无障碍服务实例已经真正连接；
- 只有 `a11y_ready=true` 才代表 AutoPair 的 `SvcHolder` 可用。

历史包 `com.henry.appmanager.next / mig1 / mig2` 可能残留旧无障碍项。
获得 shell 通道后，应移除这些包对应的 `enabled_accessibility_services` 组件并卸载旧包，
否则 Settings 会持续显示 "MineApp应用查找"。

### 7.14 Wi-Fi 与网络边界

真机与模拟器实测：

| 状态 | 无线调试结果 |
|---|---|
| Wi-Fi 关闭 | `adb_wifi_enabled=0`，TLS 监听消失 |
| Wi-Fi 打开但未连 AP | `adb_wifi_enabled=0`，不能配对 |
| 已连接 WLAN / 本地热点 | 可以配对和连接，**不要求外网** |

应用自身连接 `127.0.0.1:<动态端口>`，mDNS 也只在局域网内工作。因此：

- 有可用 WLAN：直接配对；
- 没有可连 WLAN：用另一台手机或电脑开一个**无外网热点**；
- 无法提供任何 WLAN：只能走电脑 `adb tcpip 5555`、Shizuku 或 Root；
- 仅打开 Wi-Fi 开关，或尝试让手机连接自己的热点，都不是标准可用路径。

Android 第一次在某个 WLAN 开启无线调试时，还会弹出
“Allow wireless debugging on this network?”。必须勾选
“Always allow on this network” 后点 “Allow/允许”。

### 7.15 英文 Settings 与滚动兼容

AOSP 英文 Settings 的文本与 MIUI 中文不同。AutoPair 同时识别：

- `开发者选项` / `Developer options` / `Use developer options`
- `无线调试` / `Wireless debugging`
- `使用配对码配对设备` / `Pair device with pairing code`
- `取消` / `Cancel`、`允许` / `Allow`

AOSP Developer options 的语义滚动有时只成功一次；找不到 Wireless debugging 时，
AutoPair 会用屏幕上滑手势兜底继续查找（最多 8 次），不再第一屏失败就退出。

### 7.16 无障碍授权页与配对完成后的回切

首屏按钮的行为必须严格按无障碍状态分流：

- `a11y_ready=false`：打开系统无障碍页，让用户启用 `MineApp无障碍`；
- `a11y_ready=true`：直接进入 AutoPair，不再重复打开无障碍页。

无障碍页由 `MainActivity` 启动时不加 `FLAG_ACTIVITY_NEW_TASK`，让 Settings 压在
MineApp 当前任务上面；用户开启服务后按返回键会直接回到 App。HyperOS 不允许普通
应用直接启动 `ACCESSIBILITY_DETAILS_SETTINGS`，失败后回退到无障碍总列表是预期行为。

AutoPair 打开开发者选项时仍使用独立的 Settings 任务，保证跨进程无障碍窗口能稳定
被读取。配对并切到 `_adb-tls-connect` 动态端口后，MIUI 会拒绝
`AccessibilityService` 发起的后台 `startActivity`（DeviceGuard：
`Permission Denied Activity`）。因此回切改为用刚建立的无线 ADB shell 执行：

```text
am start -n <当前包名>/com.henry.appmanager.MainActivity
```

主界面 `onResume()` 再触发一次 `load(true)`，刷新调试状态并隐藏首屏红框。
这套路径已在 HyperOS 15 真机分别验证经典版和多通道版的固定 Java 类名，
不再依赖后台 Activity 启动权限。

**2026-12-03 回归结果：**

- 真机经典版：无障碍授权后不再回到无障碍页，AutoPair 自动打开无线调试、读取配对码、
  SPAKE2 配对、切换到动态连接端口，并由无线 shell 将 App 拉回前台；
- 真机多通道版：安装、冷启动、无障碍绑定正常，独立包名状态未与经典版混用；
- 模拟器多通道版：历史包 `com.henry.appmanager.next` 的旧
  `A11yService` 被移出 `enabled_accessibility_services`，旧包被卸载；
- 模拟器经典版：同包历史上的
  `com.henry.appmanager/.A11yService` 被替换为
  `com.henry.appmanager/.MineAppAccessibilityService`。

### 7.17 Android 10 及以下

无线调试是 Android 11（API 30）起才有的系统能力。旧系统即使开启了无障碍，
也没有“使用配对码配对设备”页面，不能执行 AutoPair。

Java 状态字段增加 `wireless_supported`；前端在
`Build.VERSION.SDK_INT < 30`（Termux 页面则按 UA 的 Android 主版本）时：

- 隐藏“开启无障碍并自动配对”按钮；
- 首屏明确提示系统不支持无线调试；
- 只保留“电脑授权：`adb tcpip {p}`”路径。

`wirelessPair()` 也会直接返回 `wireless_unsupported`，防止旧系统误入 Settings。

### 7.18 5.5.1 配对健壮性

标题栏和设置行可能都包含“无线调试”文本。AutoPair 现在：

- 过滤标题栏、不可见节点、禁用节点和屏幕外节点；
- 优先选择当前可见、可点击的设置行；
- 先定位“无线调试”行，再在行附近寻找 `Switch`，不取页面第一个开关；
- 自动定位超过约 30 秒后进入手动接力；
- 手动接力期间只读取配对码和地址，不再尝试猜测或点击按钮；
- 配对期间持续显示 Toast，提醒用户不要退出当前页面。

手动接力提示和中文 / 英文文案都已覆盖；其他语言的 OEM 页面也可以通过手动接力完成。

### 7.19 5.5.2 跨 ROM 配对修复、Wi-Fi 预检与回切提速

在无 Root 零售机（HyperOS OS3.0 / Android 15）与类原生（crDroid 13.1 / Android 17）双机实测中，补齐了四类系统级兼容与性能问题：

1. **AOSP 无线调试三重 Wi-Fi 闸门核验与非 Root 预检**：
   - 反编译 AOSP 17 `services.jar` 与 `Settings.apk` 确认系统侧三重硬门槛：`AdbWirelessDebuggingPreferenceController.isWifiConnected()`（校验 `TRANSPORT_WIFI`）、`AdbDebuggingManager.getCurrentWifiApInfo()`（校验 STA `networkId != -1` + 非空 `BSSID`/`SSID`）以及 `AdbWifiNetworkMonitor`（要求 `TRANSPORT_WIFI + NET_CAPABILITY_INTERNET`，不要求 `NET_CAPABILITY_VALIDATED`）。
   - 结论：任意离线外部热点均可无 Root 完成配对，但单射频自开热点（SoftAP / LocalOnlyHotspot）在未 Root 系统中无法被本机 STA 扫描关联，无法满足系统闸门。
   - 落地：新增 `ACCESS_NETWORK_STATE` 权限与 `/api/wifisettings` 桥接，配对前通过 `ConnectivityManager` 检查 `TRANSPORT_WIFI`，未连入 WLAN 时首屏直接提示并提供一键「打开 WLAN 设置」。
2. **Android 17 Material 3 与文案适配**：
   - 补充「输入配对码配对设备」「启用无线调试」「开启开发者选项」等标签；不再把刚弹出的配对码对话框误杀为旧弹窗，先切入 `PAIRING` 等待读码；
   - `findBestScrollable` 后序优先选中最内层 `RecyclerView/ListView`，并用 `screenSignature` 判定滚动未生效时自动切换手势滑动；
   - `findClickableRow` 过滤 Material 3 折叠大标题；`backToApp()` 在主线程超时失败时切后台线程调用 `bringSelfToFront()`，避免 `NetworkOnMainThreadException`。
3. **HyperOS 15 开发者选项竞态与悬浮窗兜底**：
   - 修复 `AutoPair.start()` 中 `startPolling(+500ms)` 因 `lastOpenDevAt == 0` 抢在 `openDevSettings(+600ms)` 前发第二次 `FLAG_ACTIVITY_CLEAR_TASK` 导致过渡动画中止与 `AccessibilityManagerService: wait for adding window timeout` 的竞态；
   - 新增 `resolveRoot()`，当 `getRootInActiveWindow()` 为空或被系统悬浮窗/灵动岛/第三方辅助遮挡时遍历 `getWindows()` 定位顶层 `com.android.settings` 窗口；将 120s/30s 超时前移到空根分支之前；
   - Toast 改为 10 秒间隔、每阶段最多 3 次，避免触发 Android 14–17 / HyperOS 的 Toast 配额拦截。
4. **首屏与回切提速（`/proc/<pid>/stat` 批量读取）**：
   - 将 `AdbService` 中旧的 `for f in /proc/[0-9]*/stat; do cat $f; done`（对全机数百进程逐个 fork `cat`，耗时 18~25 秒且绕过 `PTY_BLOCK("cat /proc")` 堵死 `ptyLock`，拖慢配对后的 `am start` 拉回前台）改为按 `pkgByPid` 每 150 个 PID 单次 `cat /proc/<pid>/stat ... 2>/dev/null; true`，直接命中 `PTY_BLOCK` 走普通连接，回切前台耗时在 MI 8 Lite / Android 17 上从 41.5s 降至 6.3s。

### 7.20 5.5.3 无线配对自动升级 `tcpip:5555` 与 AOT 批量同步修复

1. **无线配对自动持久化（`tcpip:5555`，零 Root · 零弹窗）**：
   - 痛点：HyperOS/MIUI 与部分 Android ROM 会在换网、熄屏或空闲后自动关闭无线调试（`adb_wifi_enabled = 0`）；同时旧版 `enableWireless()` 漏写 `execChannel = "wifi"`，重进 App 时 `Bridge.syncChannel()` 会直接调 `disableWireless()` 踢回未开启的 5555。
   - 方案：`AdbClient` 新增协议级 `tcpip(port)`（经已认证无线 TLS 连接直接发 `A_OPEN("tcpip:5555\0")` 给 `adbd`，无需 Root）与双密钥静默认证（`allowPrompt = false`）；`AdbKey.loadKeyMaterial()` 导出 SPAKE2 已写入设备 `/data/misc/adb/adb_keys` 的 `files/pair/adb_key.der`，在配对成功后由 `AdbService.promoteWirelessToTcpip()` 自动开启 `127.0.0.1:5555`、零弹窗静默握手通过后切入持久本地 ADB 通道（即使后续无线调试关闭、Wi-Fi 断开、无障碍被回收仍持续在线直到重启；同时 `KeepAliveService` 也会在空闲时为从旧版升级的无线 TLS 会话自动补升）。若极少数 ROM 不放行 `5555`，则无损回退无线 TLS 并持久化 `execChannel = "wifi"`。
2. **无线模式长连接与 AOT 全量同步修复**：
   - 修复 `AdbService.shLong()` 遗漏 `if (tlsMode)`（导致无线模式下 `/api/aotsync`、`setAot()`、后台 AOT 保持与自更新全部误用明文连 TLS 端口失败）及 `drop()` 未关闭 `longConn` 的缺陷；
   - `Bridge.aotsync()` 改走独立重查询通道 `shellSlow`、拉取全部 `[status=...]` 并在失败时显式返回 `{"__err":true}`；前端 `load()` 不再在 `adb_ok === false` 时提前锁死 `aotSynced = true`，重装/换版后连通即自动恢复全部已编译 AOT 开关；
   - 同步修复 `MainActivity.healA11yBinding()` 遗留的旧类名 `A11yService`（更正为 `MineAppAccessibilityService`）。
