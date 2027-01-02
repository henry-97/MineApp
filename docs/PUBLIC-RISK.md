# MineApp 应用管理公开档位库 | Public risk library

[在线查询 · 离线 HTML · Excel](https://www.mineapp.download/#risk-library) · [原始 JSON.gz 源码](https://github.com/henry-97/MineApp/releases/download/v7.3.7/pkg-safety-v2.json.gz) · [生成脚本](../appmanager/tools/gen_pkg_safety.py) · [来源与许可](../THIRD-PARTY-NOTICES.md)

按 Android 包名查询限制后台、归档或停用应用时的风险。查询页面在浏览器本地匹配，不提交搜索内容。不同设备的系统保护规则、桌面和输入法可能改变实际风险。请以本机保护提示为准。

Search by Android package name before restricting or archiving an app. Search runs locally. The tiers refer to the consequences of managing a package. They do not assess whether an app contains malware. Device-specific protections take priority.

## 下载 | Downloads

2026-12-14 数据快照，共 105,096 个包名。在线查询、离线 HTML 和 Excel 统一由官网公开档位库提供；GitHub 仅在 7.3.7 发布资产中固定提供原始 JSON.gz 与校验元数据。

| 文件 | 用途 | 获取方式 |
|---|---|---|
| HTML | 离线查询。保存后用浏览器打开 | [官网公开档位库](https://www.mineapp.download/#risk-library) |
| Excel | 通过表头按档位、来源和包名筛选 | [官网公开档位库](https://www.mineapp.download/#risk-library) |
| JSON.gz | 二次开发用 UTF-8 原始词典，保留中英文说明 | [GitHub 原始直链](https://github.com/henry-97/MineApp/releases/download/v7.3.7/pkg-safety-v2.json.gz) |
| JSON | 校验值、来源、档位数量和客户端版本要求 | [GitHub 元数据直链](https://github.com/henry-97/MineApp/releases/download/v7.3.7/pkg-safety-meta-v2.json) |

原始 JSON.gz 与校验元数据由 GitHub 固定提供；在线查询、离线 HTML 与 Excel 统一通过官网公开档位库获取。请配对下载。对压缩文件本身计算 SHA-256，核对元数据中的 `sha256` 后再解压。

## 数据结构 | Schema

`v` 是文件内部格式版本，本快照为 1。`updated` 是词典数据日期。`count` 是条目总数。`p` 按包名索引，原样保留包名大小写。每个值依次为 `[level, zh, en, source]`，说明可以为空字符串。64 条记录缺少中英文说明。常用名仅在查询文档中补充，来源为公开的 [AppNames](../appmanager/src/java/com/henry/appmanager/AppNames.java)。

Each entry in `p` maps a case-sensitive package ID to a four-element array containing the tier code, Chinese description, English description and source code. Empty strings are valid for descriptions. Treat missing packages as unknown.

| 代码 | 档位 | 记录数 | 建议 |
|---|---|---:|---|
| `u` | 红线 / Unsafe | 306 | 保留默认状态，避免影响系统启动和核心功能 |
| `e` | 谨慎 / Expert | 919 | 核对用途，不清楚时保留 |
| `a` | 进阶 / Advanced | 1,161 | 确认功能依赖和还原方法 |
| `r` | 可管 / Recommended | 102,710 | 按实际用途判断，留意默认档位 |

`web_daily` 为公开应用目录的 99,685 条兜底记录，未逐包实测。其余来源包括 `uad`（5,384）、`telemetry`（10）和 `curated`（17）。未收录或未知代码不应自动归入可管。不要将查询结果直接用于无人确认的批量停用。

The 99,685 `web_daily` entries use a fallback tier from public catalogs. They have not been individually tested. See [third-party notices](../THIRD-PARTY-NOTICES.md) for UAD-ng (GPL-3.0), TelemetryCleaner (MIT) and unicanta (LGPL-3.0). Preserve applicable attribution and license notices when redistributing.

## Python 示例 | Local lookup

将两个 JSON 文件按下载时的文件名放在同一目录。在该目录运行以下示例，无需联网或额外依赖。

```python
import gzip
import hashlib
import json
from pathlib import Path

meta = json.loads(Path("pkg-safety-meta-v2.json").read_text(encoding="utf-8"))
blob = Path("pkg-safety-v2.json.gz").read_bytes()
if hashlib.sha256(blob).hexdigest() != meta["sha256"]:
    raise ValueError("Dictionary and metadata do not match")
data = json.loads(gzip.decompress(blob).decode("utf-8"))
if data["v"] != 1 or len(data["p"]) != data["count"] or data["count"] != meta["count"]:
    raise ValueError("Unexpected dictionary format or count")
entry = data["p"].get("com.tencent.mm")
if entry is None:
    print("未收录")
else:
    level, zh, en, source = entry
    label = {"u": "红线", "e": "谨慎", "a": "进阶", "r": "可管"}.get(level, "未知")
    print(label, zh or en or "公开词典未提供说明", source)
```
