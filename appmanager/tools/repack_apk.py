#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""将 base.apk + classes.dex 重打包为最高压缩率（Deflate level 9）的未签名 APK。

规则：
  - resources.arsc 必须保持 STORED（Android 11+ targetSdk>=30 硬性要求：未压缩且 4 字节对齐）
  - .webp / .png / .jpg 等已压缩二进制保持 STORED（避免二次压缩反增体积与解压开销）
  - classes.dex、assets/index.html、AndroidManifest.xml、res/*.xml 等全部以 Deflate level 9 压缩
"""
import os
import sys
import zipfile

STORED_EXTS = (".webp", ".png", ".jpg", ".jpeg", ".gif", ".ogg", ".mp3", ".mp4")


def main() -> int:
    if len(sys.argv) != 4:
        print("usage: repack_apk.py <base.apk> <classes.dex> <out_unsigned.apk>", file=sys.stderr)
        return 2
    base_apk, dex_path, out_apk = sys.argv[1], sys.argv[2], sys.argv[3]

    with zipfile.ZipFile(base_apk, "r") as zin, \
            zipfile.ZipFile(out_apk, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zout:
        for info in zin.infolist():
            name = info.filename
            if name == "classes.dex" or name.startswith("META-INF/"):
                continue
            data = zin.read(name)
            zi = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            lower = name.lower()
            if name == "resources.arsc" or lower.endswith(STORED_EXTS):
                zi.compress_type = zipfile.ZIP_STORED
                zout.writestr(zi, data)
            else:
                zi.compress_type = zipfile.ZIP_DEFLATED
                zout.writestr(zi, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)

        dex_data = open(dex_path, "rb").read()
        zi_dex = zipfile.ZipInfo("classes.dex", date_time=(2026, 1, 1, 0, 0, 0))
        zi_dex.compress_type = zipfile.ZIP_DEFLATED
        zout.writestr(zi_dex, dex_data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)

    print("repack ok  %s  (%d bytes)" % (os.path.basename(out_apk), os.path.getsize(out_apk)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
