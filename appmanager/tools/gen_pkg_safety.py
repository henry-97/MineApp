#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Build MineApp's lightweight offline-cacheable system-package safety dictionary.

Data sources (all GPL-3.0 compatible; attributed in THIRD-PARTY-NOTICES.md):
  1. Universal Android Debloater Next Generation (uad_lists.json) — GPL-3.0
  2. Eynnzerr/TelemetryCleaner (carrier telemetry packages via bloat_extra.json) — MIT
  3. 303562915/unicanta curated Chinese translations (bloat_descriptions.json)
     & maintainer-verified level overrides (bloat_overrides.json) — LGPL-3.0
     (Unverified auto-merged community votes are intentionally excluded.)

Outputs into --out-dir (default: D:/deepcode_default/Codex_alt/.codex/tmp/MineApp_web_staging/rules):
  - pkg-safety-v2.json.gz : compact gzip-9 JSON
    {"v":1,"updated":"YYYY-MM-DD","count":N,"p":{pkg:[lvl,zh,en,source]}}
  - pkg-safety-meta-v2.json : metadata with sha256, bytes, count, updated, min version
"""
from __future__ import annotations

import argparse
import datetime
import gzip
import hashlib
import json
import re
import urllib.request
from pathlib import Path

UAD_URL = (
    "https://raw.githubusercontent.com/Universal-Debloater-Alliance/"
    "universal-android-debloater-next-generation/main/resources/assets/uad_lists.json"
)
ZH_DESC_URL = (
    "https://raw.githubusercontent.com/303562915/unicanta/master/"
    "composeApp/src/commonMain/composeResources/files/bloat_descriptions.json"
)
EXTRA_URL = (
    "https://raw.githubusercontent.com/303562915/unicanta/master/"
    "site/bloat/bloat_extra.json"
)
OVERRIDES_URL = (
    "https://raw.githubusercontent.com/303562915/unicanta/master/"
    "composeApp/src/commonMain/composeResources/files/bloat_overrides.json"
)

LEVEL_MAP = {
    "recommended": "r",
    "advanced": "a",
    "expert": "e",
    "unsafe": "u",
}

DAU_SEED_PATH = Path(__file__).with_name("dau_active100000.json")
MANIFEST_PATH = Path(__file__).resolve().parents[1] / "src" / "AndroidManifest.xml"
DAU_ZH = "该应用属于日常 App，通常可按需管理；归档前请确认具体功能。"
DAU_EN = "This is a daily-use app and is generally manageable; verify its actual behavior before archiving."


def current_app_version() -> tuple[str, int]:
    try:
        manifest = MANIFEST_PATH.read_text(encoding="utf-8")
        name = re.search(r'android:versionName="([^"]+)"', manifest)
        code = re.search(r'android:versionCode="(\d+)"', manifest)
        return (name.group(1) if name else "0.0.0", int(code.group(1)) if code else 0)
    except Exception:
        return ("0.0.0", 0)

# Curated safety floor for well-known Chinese OEM critical packages that must never
# be rated safer than Unsafe/Expert in the hosted dictionary.
CURATED_FLOORS = {
    "com.miui.home": ("u", "小米/澎湃系统桌面启动器。冻结后无桌面可用，可能黑屏或卡开机。"),
    "com.miui.securitycenter": ("u", "小米安全中心与权限管理核心。冻结会导致权限体系异常甚至卡开机。"),
    "com.miui.securitycore": ("u", "MIUI/HyperOS 安全核心框架。冻结会导致系统服务异常或卡开机。"),
    "com.miui.permcenter": ("u", "MIUI/HyperOS 权限管理中心。冻结后应用权限申请失效。"),
    "com.xiaomi.finddevice": ("u", "小米查找设备服务。在部分 MIUI/HyperOS 固件上冻结或卸载可能触发卡开机。"),
    "com.android.systemui": ("u", "Android 系统界面（状态栏、通知栏、锁屏、导航栏）。严禁冻结，必卡开机。"),
    "com.android.settings": ("u", "Android 系统设置。冻结后无法进入系统设置。"),
    "com.android.phone": ("u", "通话与蜂窝网络核心服务。冻结后无法接打电话与收发短信。"),
    "com.android.shell": ("u", "ADB 与 Shell 权限核心组件。冻结后调试与恢复通道将失效。"),
    "com.android.networkstack": ("u", "Android 主线网络栈（DHCP/Wi-Fi/移动数据连通性）。严禁冻结，否则无法联网。"),
    "com.google.android.networkstack": ("u", "Android 主线网络栈（DHCP/Wi-Fi/移动数据连通性）。严禁冻结，否则无法联网。"),
    "com.android.permissioncontroller": ("u", "系统运行时权限控制器。冻结后所有应用权限弹窗失效。"),
    "com.google.android.permissioncontroller": ("u", "系统运行时权限控制器。冻结后所有应用权限弹窗失效。"),
    "com.android.packageinstaller": ("u", "系统应用安装器。冻结后无法安装或更新任何 APK。"),
    "com.google.android.packageinstaller": ("u", "系统应用安装器。冻结后无法安装或更新任何 APK。"),
    "com.miui.packageinstaller": ("u", "小米系统应用安装器。冻结后无法安装或更新应用。"),
    "com.qualcomm.location": (
        "e",
        "高通定位辅助组件。部分国产 ROM（如荣耀）用于紧急呼叫定位，日常定位不受影响，建议谨慎处理。",
    ),
}


def fetch_json(url: str) -> dict:
    req = urllib.request.Request(url, headers={"User-Agent": "MineApp-SafetyBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=45) as resp:
        return json.loads(resp.read().decode("utf-8"))


def trim_desc(text: str, max_len: int = 240) -> str:
    clean = " ".join(str(text or "").split()).strip()
    if len(clean) <= max_len:
        return clean
    cut = clean[: max_len - 1].rstrip(" ,;，；。")
    return cut + "…"


def build_dictionary() -> dict:
    uad = fetch_json(UAD_URL)
    zh_doc = fetch_json(ZH_DESC_URL)
    extra_doc = fetch_json(EXTRA_URL)
    overrides_doc = fetch_json(OVERRIDES_URL)

    zh_map = zh_doc.get("descriptions") or {}
    extra_pkgs = extra_doc.get("packages") or {}
    override_pkgs = overrides_doc.get("packages") or {}

    merged: dict[str, list[str]] = {}

    # 1. UAD-ng baseline (GPL-3.0)
    for pkg, entry in uad.items():
        if not isinstance(entry, dict):
            continue
        lvl = LEVEL_MAP.get(str(entry.get("removal", "")).strip().lower())
        if not lvl:
            continue
        en_desc = trim_desc(entry.get("description", ""), 220)
        zh_desc = trim_desc(zh_map.get(pkg, ""), 220)
        merged[pkg] = [lvl, zh_desc, en_desc, "uad"]

    # 2. TelemetryCleaner carrier telemetry additions (MIT)
    for pkg, entry in extra_pkgs.items():
        if not isinstance(entry, dict):
            continue
        lvl = LEVEL_MAP.get(str(entry.get("removal", "")).strip().lower())
        if not lvl:
            continue
        en_desc = trim_desc(entry.get("description", ""), 220)
        zh_desc = trim_desc(zh_map.get(pkg, ""), 220)
        merged[pkg] = [lvl, zh_desc, en_desc, "telemetry"]

    # 3. Maintainer-verified overrides only (LGPL-3.0; no unverified community votes)
    for pkg, ov in override_pkgs.items():
        if not isinstance(ov, dict):
            continue
        lvl = LEVEL_MAP.get(str(ov.get("removal", "")).strip().lower())
        notes = ov.get("notes") or {}
        zh_note = trim_desc(notes.get("zh", ""), 220)
        en_note = trim_desc(notes.get("en", ""), 220)
        cur = merged.get(pkg)
        if cur is None:
            if lvl:
                merged[pkg] = [lvl, zh_note, en_note, "unicanta"]
        else:
            if lvl:
                cur[0] = lvl
            if zh_note:
                cur[1] = zh_note
            if en_note:
                cur[2] = en_note
            cur[3] = "unicanta"

    # 4. Curated critical safety floors
    for pkg, (lvl, zh_note) in CURATED_FLOORS.items():
        cur = merged.get(pkg)
        if cur is None:
            merged[pkg] = [lvl, zh_note, "", "curated"]
        else:
            cur[0] = lvl
            cur[1] = zh_note
            cur[3] = "curated"

    # 5. Public daily-app seed (ranked fallback, never overrides a real source).
    if DAU_SEED_PATH.is_file():
        dau = json.loads(DAU_SEED_PATH.read_text(encoding="utf-8"))
        for pkg in dau.get("packages", []):
            pkg = str(pkg).strip()
            if not pkg or pkg in merged:
                continue
            merged[pkg] = ["r", DAU_ZH, DAU_EN, "web_daily"]

    today = datetime.date.today().isoformat()
    ordered = {k: merged[k] for k in sorted(merged.keys())}
    return {
        "v": 1,
        "updated": today,
        "count": len(ordered),
        "p": ordered,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument(
        "--out-dir",
        default="D:/deepcode_default/Codex_alt/.codex/tmp/MineApp_web_staging/rules",
        help="Output directory for pkg-safety-v1.json.gz and pkg-safety-meta.json",
    )
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    doc = build_dictionary()
    raw_bytes = json.dumps(doc, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    gz_bytes = gzip.compress(raw_bytes, compresslevel=9, mtime=0)
    sha = hashlib.sha256(gz_bytes).hexdigest()

    gz_path = out_dir / "pkg-safety-v2.json.gz"
    meta_path = out_dir / "pkg-safety-meta-v2.json"
    gz_path.write_bytes(gz_bytes)

    counts = {"r": 0, "a": 0, "e": 0, "u": 0}
    source_counts: dict[str, int] = {}
    zh_covered = 0
    for val in doc["p"].values():
        counts[val[0]] = counts.get(val[0], 0) + 1
        src = val[3] if len(val) > 3 else "dict"
        source_counts[src] = source_counts.get(src, 0) + 1
        if val[1]:
            zh_covered += 1

    app_version, app_version_code = current_app_version()
    meta = {
        "v": 1,
        "updated": doc["updated"],
        "count": doc["count"],
        "zh_count": zh_covered,
        "levels": counts,
        "source_counts": source_counts,
        "file": "pkg-safety-v2.json.gz",
        "min_version": app_version,
        "min_version_code": app_version_code,
        "bytes": len(gz_bytes),
        "raw_bytes": len(raw_bytes),
        "sha256": sha,
        "sources": [
            "UAD-ng (GPL-3.0)",
            "TelemetryCleaner (MIT)",
            "unicanta curated zh descriptions & maintainer overrides (LGPL-3.0)",
            "public web daily-app seed (fallback only)",
        ],
    }
    meta_path.write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(
        f"Built {gz_path} ({len(gz_bytes)/1024:.1f} KB gz, {len(raw_bytes)/1024:.1f} KB raw) "
        f"| count={doc['count']} zh={zh_covered} levels={counts} "
        f"min_version={app_version}/{app_version_code} sha256={sha[:12]}..."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
