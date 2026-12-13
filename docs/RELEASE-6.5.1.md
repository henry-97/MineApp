# MineApp 6.5.1 开发说明

版本：`6.5.1` / `versionCode 351`

## 目标

在保留 6.5 单包按需查询和旧客户端兼容性的前提下，加入以下防护层：

- Android Keystore P-256 PoP（安装级签名请求）
- 设备支持时的可选 Android Key Attestation
- 服务端全局配额与风险聚合
- 私有金丝雀包名
- 同义句式模板水印
- 条目 90 天归档与在线内容降值

## 客户端

- `ExclusiveClient` 首轮生成/注册 P-256 密钥，并在后续查询中签名。
- 注册失败时自动退回 6.5 的 legacy lookup，不阻断公开安全信息。
- Attestation 仅作为可选加分项；不支持、解锁 BL、自定义 ROM 或无 GMS 的设备仍可使用普通 PoP 通道。
- 命中缓存 24 小时，未命中缓存 6 小时；`429` / `503` 不写入负缓存。
- 请求携带目标包的 `versionCode` 和可选 `cert8` 上下文。

## Worker

- 新增 `FeedbackGuard` Durable Object 绑定，用于计数和挑战核销。
- 新增 `/v1/ex/challenge`、`/v1/ex/enroll`。
- `/v1/ex/lookup` 兼容旧请求，并支持 PoP 签名。
- `/v1/ex/status` 返回 `enabled`，便于后续客户端空库门控。
- IPv4 `/24`、IPv6 `/48` 和 ASN 只作为风险观测信号，不直接封禁整个网络。
- 全站枚举熔断只限制新建、未证明的 actor；已有正常 actor 继续使用自身配额。
- 金丝雀只记录/降级，不向真实用户返回虚假安全结论。
- 水印模板只替换审核过的同义槽位，不改变等级或安全结论。
- `archive_at` 到期后不再通过在线查询返回独家正文。
- Attestation 的 `attestationApplicationId` 和 `RootOfTrust` 只用于 tier A 加分；root、解锁 BL、自定义 ROM 和证明失败均保持 tier B 基础查询能力。

## 管理流程

```powershell
# 审核条目并设置水印/归档周期
python manage_feedback.py approve <R2 key> --level e --zh "说明" `
  --wm-zh "[实测|经核验]说明" --wm-en "[Tested|Verified] note" --archive-days 90

# 设置服务端金丝雀包名
python manage_feedback.py set-canaries --canaries-file canaries.json

# 导出已到期条目，供公开归档或后续发布
python manage_feedback.py export-archive --output archive-2026-12.json
```

`set-canaries` 和 `approve` 会发布到线上 Worker；执行前需要明确授权。

## 部署门禁

`deploy_feedback.ps1` 现在会：

1. 安装 Worker 依赖；
2. 写入 DO/R2 绑定；
   - Free plan 的 Durable Object 使用 `new_sqlite_classes` migration；
3. 生成或复用 `.rate.pepper` 与 `.watermark.secret`；
4. 在真实部署时写入 `ADMIN_TOKEN`、`RATE_PEPPER`、`WATERMARK_SECRET`。

部署前先运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File `
  'D:/deepcode_default/workbuddy/oss/mineapp-feedback/deploy_feedback.ps1' `
  -DryRun -SkipNpmInstall
```

本轮已完成 Worker 部署、线上健康检查、APK commit、tag 和 GitHub Release
发布。

- Release commit：`b288b6e`
- Tag：`v6.5.1`
- GitHub Release：<https://github.com/henry-97/MineApp/releases/tag/v6.5.1>

## 本轮验证结果

- `feedback.mineapp.download/health` 返回 `ok:true`；
- `/v1/ex/status` 返回 15 条已审核独家规则且 `enabled:true`；
- 真实包查询命中，私有金丝雀返回普通 miss；
- PoP challenge、enroll 和签名 lookup 均返回成功；
- 备用机 MI 8 Lite 实测：公开等级为进阶的目标包打开详情后显示独家
  「谨慎」、MineApp 独家来源及水印；主列表徽标同步为「谨慎」，重启
  后从缓存搜索仍为「谨慎」；
- 公开红线的不可降级逻辑通过 JavaScript 断言测试。

## 本地端到端测试

仅在测试构建中，可通过环境变量把 exclusive API 指向本机 Worker：

```text
MINEAPP_EX_BASE_URL=http://127.0.0.1:8794
MINEAPP_ALLOW_CLEARTEXT=1
```

两者默认都不启用；正式 APK 使用
`https://feedback.mineapp.download`，并保持 cleartext 关闭。
