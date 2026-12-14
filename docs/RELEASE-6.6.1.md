# MineApp 6.6.1

版本：`6.6.1` / `versionCode 361`

## 更新策略

从 6.6.1 起，应用更新优先使用 GitHub：

1. 更新检查优先读取 GitHub Releases，并选择与当前版本类型匹配的 APK；
2. 应用内下载 GitHub APK；
3. GitHub 连接、HTTP 状态、首个数据字节 10 秒超时或 SHA-256 校验失败；
4. 自动切换官网直链 APK；
5. 官网备用下载也失败时，打开官网下载页，不让用户卡在更新按钮。

官网备用 APK 仍使用 `latest.json` 中的 SHA-256；版本门禁同步到
`6.6.1 / 361`。

## APK

```text
MineApp-6.6.1.apk
size: 213951
sha256: fc961a3a47a1826dbefb2f33c090793f32b822b93f4f7d756be1ca045d8fd54a

MineApp-6.6.1-multi.apk
size: 230335
sha256: dea0689902601d17fe68bc9d50be925bbdec05c4c0e84b2aa3a4c2fcdbeb4436
```

## 验证

- 双版本 `aapt2 dump badging`：`versionCode 361 / 6.6.1`；
- 双版本 `apksigner verify` 通过；
- APK 中包含 GitHub Releases 优先查询、10 秒下载启动门限和官网备用路径；
- 公开词典 v2 meta 最低版本：`6.6.1 / 361`；
- 官网和 Worker 发布后，旧公开词典路径仍保持 `404`。
