# MineApp 6.6

版本：`6.6` / `versionCode 360`

## 目标

从 6.6 起，公开应用识别词典和 MineApp 独家反馈查询只允许最新版使用：

- 旧版不再获得新的公开词典；
- 旧版不能再查询独家反馈；
- 6.6 客户端收到 `version_too_old` 时显示“版本过低，请先更新到最新版”；
- 旧 APK 没有这段提示代码，只能显示通用下载/查询失败，无法追溯修改。

## 公开词典

- `100000` 个唯一公开应用种子；
- 合并后 `105096` 条公开规则；
- gzip `1720107 B`；
- SHA-256 `ae68aa333cef5a22eee3d15cbf266dbd157d214cbdf4f1ccf56e66bd3c4ecb93`；
- 客户端只保留本机已安装包的匹配项，不长期保存完整词典。

新版公开文件：

```text
https://www.mineapp.download/rules/pkg-safety-meta-v2.json
https://www.mineapp.download/rules/pkg-safety-v2.json.gz
```

旧版入口 `pkg-safety-meta.json` 与 `pkg-safety-v1.json.gz` 不再发布。

## 独家反馈

独家反馈仍采用单包查询，不会整库下载：

```text
POST https://feedback.mineapp.download/v1/ex/lookup
```

以下接口要求 `X-MineApp-Version-Code >= 360`：

- `/v1/ex/challenge`
- `/v1/ex/enroll`
- `/v1/ex/lookup`
- `/v1/ex/status`

公开词典生成器不读取 `exclusive_rules.json`，公开词典来源统计中也没有
`exclusive` 来源。

## 构建验证

- 双版本 `aapt2 dump badging`：`versionCode 360 / 6.6`；
- 双版本 `apksigner verify` 通过；
- APK 内包含 `pkg-safety-meta-v2.json`、`pkg-safety-v2.json.gz`、
  `version_too_old` 与 `X-MineApp-Version-Code`；
- 旧公开词典 URL 返回 `404`；
- 旧版独家接口返回 `version_too_old`；
- 6.6 新版独家状态接口正常返回。

## 下载

```text
https://www.mineapp.download/downloads/MineApp-6.6.apk
https://www.mineapp.download/downloads/MineApp-6.6-multi.apk
```
