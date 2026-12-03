# Mine App 5.5.1 · 无线配对健壮性

## 中文

### 这次修复

**1. 不再把标题栏误当成按钮**

开发者选项和无线路由页的标题栏也会出现“无线调试”文字。5.5.1 会跳过标题栏文本，
优先选择可点击的设置行，并只点击可见、启用、可操作的节点。

**2. 无线调试开关按行定位**

不再直接取页面里的第一个 `Switch`。现在先定位“无线调试”文字行，再在该行附近寻找
开关，避免 OEM 页面有多个开关时误点其他项。

**3. 自动失败后切换手动接力**

自动导航超过约 30 秒、找不到无线调试入口，或配对码为空时，停止自动代点并提示用户：

> 请手动进入「无线调试 → 使用配对码配对设备」

用户手动打开配对码页面后，App 仍会从无障碍树读取六位配对码和地址，继续完成
SPAKE2 配对、动态端口切换和 SHELL 回切。

**4. 配对期间持续 Toast**

状态机运行期间每约 2.6 秒显示一次提示：

> MineApp 正在配对，请保持当前页面，不要退出或打断

进入手动接力后提示会改为“请手动进入配对页，App 正在等待并继续配对”。
配对成功、失败或回切时停止提示。

**5. 节点过滤**

节点匹配现在同时检查可见性、启用状态、屏幕内边界、文本和 contentDescription；
禁用行不会再被点击，离屏标题不会抢占当前操作。

### 验证

- HyperOS 15 / Redmi 真机：从无线调试总开关关闭状态开始，自动打开开关、读取配对码、
  SPAKE2 配对、切换到动态端口并回切 App；
- 经典版：配对码读取和 30 秒自动流程正常；
- 代码已通过 `py_compile`、JS 接口检查、构建和签名校验。

> 这是审核候选版，尚未提交、打 tag 或发布 Release。

---

## English

### Fixed

**1. Do not treat the action-bar title as a button**

The title bar can contain the same “Wireless debugging” text as the clickable settings row.
5.5.1 skips action-bar headings, prefers clickable rows, and only interacts with visible,
enabled, on-screen nodes.

**2. Locate the Wireless debugging switch by row**

The first `Switch` on the page is no longer used blindly. The switch is looked up near the
“Wireless debugging” row, avoiding the wrong toggle when an OEM page contains several switches.

**3. Manual hand-off on auto-detection failure**

If automatic navigation cannot identify the expected page within about 30 seconds, or the
pairing code stays empty, the app stops auto-tapping and asks the user to manually open
**Wireless debugging → Pair device with pairing code**. It still reads the six-digit code and
address and completes SPAKE2 pairing, dynamic-port switching, and the shell return.

**4. Continuous pairing Toasts**

While pairing, a Toast appears approximately every 2.6 seconds:

> MineApp is pairing. Keep this screen open and do not interrupt the flow.

The message switches to manual hand-off guidance when needed. Toasts stop on success, failure,
or return to the app.

### Verification

- HyperOS 15 / Redmi real device: starting with Wireless debugging off, the app enabled it,
  read the pairing code, completed SPAKE2 pairing, switched to the dynamic port, and returned;
- Classic edition: code reading and the 30-second automatic path passed;
- Source passed `py_compile`, JS interface checks, build, and signature verification.

> Review candidate only; not committed, tagged, or released.
