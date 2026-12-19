# MineApp 6.6.3

版本：`6.6.3` / `versionCode 363`

## 变更

- 将「GPU 调优」和「游戏周期优化」的说明统一为一句更清晰的文案：`建议保持系统默认设置`；英文同步为 `Keep the system default setting`。
- 保留 6.6.2 的稳定性修复：包名快照结束标记与完整性校验、词典缓存保护、列表刷新单飞合并、断线保留已有列表，以及减少 KeepAlive 与 usage 查询造成的锁竞争。
- 更新策略保持不变：优先 GitHub Releases；连接/HTTP 失败、10 秒内没有首个数据字节或 SHA-256 校验失败时，自动切换官网直链。

## APK

```text
MineApp-6.6.3.apk
size: 218047
sha256: d59426434270f1636da1cc781c4518d6c5afb1cfb9a20ebf675bff978d308edc

MineApp-6.6.3-multi.apk
size: 230335
sha256: bc921a72c160bd96a67c5b071f113b5b61513fbbad9bbe28f70b61b4ebe6156d
```

## 验证

- 双版本 `aapt2 dump badging`：`versionCode 363 / 6.6.3`；
- 双版本 `apksigner verify` 通过；
- JS 接口检查和生成后前端语法检查通过；
- 保留 6.6.2 的列表快照与刷新稳定性回归修复；
- 公开词典 v2 meta 最低版本同步为 `6.6.3 / 363`，词典内容与 gzip 哈希未变。

## English summary

MineApp 6.6.3 clarifies the GPU tuning and game periodic tuning notes to the single sentence “Keep the system default setting.” It keeps all 6.6.2 stability fixes and the GitHub-first update policy with official-site fallback.
