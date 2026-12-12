#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""将 base.apk + classes.dex 重打包为最优标准 Deflate 的未签名 APK。

规则：
  - resources.arsc 必须保持 STORED（Android 11+ targetSdk>=30 硬性要求：未压缩且 4 字节对齐）
  - .webp / .png / .jpg 等已压缩二进制保持 STORED（避免二次压缩反增体积与解压开销）
  - classes.dex、assets/index.html、AndroidManifest.xml、res/*.xml 等优先使用 Zopfli
    最优 RFC 1951 Deflate（100% 标准 Deflate，零额外解压开销/零功耗增量），
    未安装 zopfli 时无痛回退 zlib level 9。
"""
import os
import struct
import sys
import zipfile
import zlib

try:
    import zopfli.zlib as _zopfli_zlib
except Exception:
    _zopfli_zlib = None

STORED_EXTS = (".webp", ".png", ".jpg", ".jpeg", ".gif", ".ogg", ".mp3", ".mp4")
# 固定时间戳（2026-01-01 00:00:00）保证构建确定性
DOS_TIME = 0
DOS_DATE = ((2026 - 1980) << 9) | (1 << 5) | 1


def _deflate_best(data: bytes) -> bytes:
    """返回原始 RFC 1951 Deflate 字节流；在 Zopfli 与 zlib-9 间取更小者。"""
    z9 = zlib.compress(data, 9)[2:-4]
    if _zopfli_zlib is None or len(data) < 64:
        return z9
    iters = 30 if len(data) >= 4096 else 15
    zp = _zopfli_zlib.compress(data, numiterations=iters)[2:-4]
    return zp if len(zp) < len(z9) else z9


def _write_zip(out_path: str, entries: list) -> None:
    """直接写入标准 ZIP（支持注入 Zopfli 原始 Deflate 字节流），写完立即 testzip 自检。"""
    cd_records = []
    offset = 0
    with open(out_path, "wb") as f:
        for name, raw_data, stored in entries:
            name_b = name.encode("utf-8")
            crc = zlib.crc32(raw_data) & 0xFFFFFFFF
            uncomp_sz = len(raw_data)
            if stored:
                method = 0
                comp_data = raw_data
            else:
                method = 8
                comp_data = _deflate_best(raw_data)
                if len(comp_data) >= uncomp_sz:
                    method = 0
                    comp_data = raw_data
            comp_sz = len(comp_data)
            # Local File Header (30 bytes + filename)
            lfh = struct.pack(
                "<IHHHHHIIIHH",
                0x04034B50, 20, 0x0800, method, DOS_TIME, DOS_DATE,
                crc, comp_sz, uncomp_sz, len(name_b), 0,
            )
            f.write(lfh)
            f.write(name_b)
            f.write(comp_data)
            # Central Directory Header (46 bytes + filename)
            cdh = struct.pack(
                "<IHHHHHHIIIHHHHHII",
                0x02014B50, 20, 20, 0x0800, method, DOS_TIME, DOS_DATE,
                crc, comp_sz, uncomp_sz, len(name_b), 0, 0, 0, 0, 0, offset,
            )
            cd_records.append(cdh + name_b)
            offset += len(lfh) + len(name_b) + comp_sz

        cd_offset = offset
        cd_blob = b"".join(cd_records)
        f.write(cd_blob)
        eocd = struct.pack(
            "<IHHHHIIH",
            0x06054B50, 0, 0, len(entries), len(entries),
            len(cd_blob), cd_offset, 0,
        )
        f.write(eocd)

    # 强制用标准库 zipfile 完整性自检（验证所有条目 CRC32 与 Deflate 流合法）
    with zipfile.ZipFile(out_path, "r") as zchk:
        bad = zchk.testzip()
        if bad is not None:
            raise RuntimeError(f"ZIP integrity check failed on {bad}")


def main() -> int:
    if len(sys.argv) != 4:
        print("usage: repack_apk.py <base.apk> <classes.dex> <out_unsigned.apk>", file=sys.stderr)
        return 2
    base_apk, dex_path, out_apk = sys.argv[1], sys.argv[2], sys.argv[3]

    entries = []
    with zipfile.ZipFile(base_apk, "r") as zin:
        for info in zin.infolist():
            name = info.filename
            if name == "classes.dex" or name.startswith("META-INF/"):
                continue
            data = zin.read(name)
            lower = name.lower()
            stored = (name == "resources.arsc") or lower.endswith(STORED_EXTS)
            entries.append((name, data, stored))

    with open(dex_path, "rb") as df:
        entries.append(("classes.dex", df.read(), False))

    _write_zip(out_apk, entries)
    eng = "zopfli" if _zopfli_zlib is not None else "zlib-9"
    print("repack ok  %s  (%d bytes, %s)" % (os.path.basename(out_apk), os.path.getsize(out_apk), eng))
    return 0


if __name__ == "__main__":
    sys.exit(main())
