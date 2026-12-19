# MineApp 6.6.2

版本：`6.6.2` / `versionCode 362`

## 修复

- `pm list packages` 快照增加设备端结束标记与退出码校验，最多重试 3 次；不完整时直接报错，不再把残缺集合当全量应用列表。
- 已安装包快照异常偏小或词典修剪结果为 0 时保留现有离线词典，不再覆盖缓存。
- 列表刷新增加单飞与短窗口合并，避免 `onResume` / `visibilitychange` 重复触发；失败响应保留已有列表和归档/限制计数。
- 普通刷新不再强制执行 usage 查询；仅“闲置”排序按需查询并做 60 秒节流。
- 性能模式状态优先本地读取，减少 KeepAlive 与前台列表刷新争用同一 ADB 锁。

应用内更新策略保持不变：**GitHub Releases 优先**；连接/HTTP 失败、10 秒内没有收到首个数据字节或 SHA-256 校验失败时，自动切换官网直链。

## APK

```text
MineApp-6.6.2.apk
size: 218047
sha256: fc86523b7bb2cef51b0a31245670cd7b5d21f7708a1a71a1cd3f6eb67038058e

MineApp-6.6.2-multi.apk
size: 230335
sha256: c73474d81d14db005827401c71c0569b5ad05047f0ec6307196787608634a45d
```

## 验证

- 双版本 `aapt2 dump badging`：`versionCode 362 / 6.6.2`；
- 双版本 `apksigner verify` 通过；
- Java 包快照解析回归测试 4 个用例通过；
- 前端单飞合并、断线保留列表、闲置查询节流 3 组测试通过；
- 备用机 MI 8 Lite：完整包快照一次读出 412 个应用，列表稳定显示，刷新保留已有内容，未出现锁竞争日志；
- 公开词典 v2 meta 最低版本同步为 `6.6.2 / 362`，词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.2 fixes incomplete app-list loading and lists disappearing after refresh. Package snapshots now require an end marker and zero exit code with up to three retries; unsafe snapshots cannot overwrite the dictionary cache. List refreshes are single-flight with short-window coalescing, failed loads keep the last good list and counts, and heavyweight usage queries no longer run on every refresh. GitHub Releases remain the first update source, with the official-site APK as fallback.
