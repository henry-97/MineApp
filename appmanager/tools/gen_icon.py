# -*- coding: utf-8 -*-
"""生成应用图标：两种造型 × 三种颜色 = 6 套，全部打进包里供 App 内切换。

造型：
  sq —— 四个白色圆角方块，中心镂空挂锁，锁身嵌白色闪电（原版）
  cl —— 白色四叶草 + 短茎

颜色：
  g 墨绿 #0F6E56   y 金 #B8862F   k 近黑 #171716

每个组合产出：
  res/mipmap-*/ic_launcher_<v>.png        传统图标（48dp，圆角方底）
  res/mipmap-*/ic_launcher_fg_<v>.png     自适应前景（108dp）
  res/mipmap-anydpi-v26/ic_launcher_<v>.xml
  assets/icon-<v>.png                     设置页里的预览小图（128px）

坐标统一在 108 单位画布上描述（= 自适应图标 108dp），1 单位 = 1dp。
"""
import math
import os
from PIL import Image, ImageDraw, ImageChops

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(BASE, "res")
ASSETS = os.path.join(BASE, "assets")

SS = 8                          # 每个单位的采样像素，先大后缩，保证边缘平滑
UNITS = 108
S = UNITS * SS

# ---- 配色 ----
COLORS = [
    ("g", (15, 110, 86, 255)),      # #0F6E56 墨绿
    ("y", (184, 134, 47, 255)),     # #B8862F 金
    ("k", (23, 23, 22, 255)),       # #171716 近黑
]
SHAPES = ["sq", "cl"]

# ---- 方块造型的几何参数（单位：dp） ----
PAD = 22.6                      # 四块方块的左上起点
SQ = 26.8                       # 单块方块边长
GAP = 108 - 2 * PAD - 2 * SQ    # 中间十字间隙
RAD = 4.6                       # 方块圆角

CX = CY = 54.0                  # 画布中心
BODY_W, BODY_H = 21.0, 21.0     # 锁身
BODY_TOP = 46.5
BODY_R = 4.5
SH_R_OUT, SH_R_IN = 9.8, 5.0    # 锁梁外/内半径（= 描边 4.8）
SH_CY = BODY_TOP                # 锁梁圆心落在锁身顶边
BOLT_W, BOLT_H = 11.6, 15.8     # 闪电尺寸

# ---- 四叶草的几何参数 ----
# 每片花瓣 = 正方形减去两个圆：
#   朝外角那一头倒圆（圆头朝外），右边、下边各被一个大圆咬进去一个凹弧，
#   两条弧在朝中心的那一角收成一个尖（尖头朝中心）。
# 两个咬口圆的半径由圆心外移量 k 唯一确定（r = √(k² + (边长/2)²)），
# 保证圆弧正好穿过正方形的两个角，尖头才收得出来。
# 四片由同一片旋转 0/90/180/270 得到，四片之间留出镂空的绿十字。
#
# 四叶草：整体转 45°（花瓣落在上下左右四个正方向），中间留出绿色 X 负形
CL = {
    "cl":  dict(pad=11.0, sq=33.0, ck=0.78, rnd=9.0,  lock=0.98, halo=1.8, rot=45.0),
}
CL_ROT_S = 0.97                 # 旋转 45° 后角点会顶出画布，按此缩回

# 内容相对 108dp 画布的缩放系数：自适应图标只露出中间 72dp，不缩会被裁边
K = float(os.environ.get("ICON_K", "0.80"))
# 传统图标（整幅不裁边）：方块版铺满；四叶草版留一点绿边，别顶到圆角上
LEGACY_K = {"sq": 1.0, "cl": 0.94}
WHITE = (255, 255, 255, 255)
# 1 = 四叶草改白底彩叶（仅用于出对比图，不默认启用）
INVERT = os.environ.get("ICON_INVERT") == "1"

# 图案整体再缩一档：0.85 = 比原尺寸小 15%（底色 / 圆角底不变，只缩里面的白图案）。
# 所有造型、所有尺寸都经过 scaled_content()，只在这里缩一次，保证六套图标比例一致。
SHRINK = float(os.environ.get("ICON_SHRINK", "0.85"))

# 四块方块的间距系数：1.0 = 原间距；1.05 = 每块朝外挪 5%（方块尺寸不变）。
# 只影响「方块」造型，四叶草不经过 build_squares()。
SEP = float(os.environ.get("ICON_SEP", "1.05"))

# 四叶草的花瓣朝中心（锁）收拢的比例：0.95 = 每片沿半径内移 5%，叶片本身不变形。
# 收进去之后，锁外面那圈背景色描边会多咬掉一点叶尖 —— 这是环形的必然结果，
# 出图确认观感再定。
CL_IN = float(os.environ.get("ICON_CL_IN", "0.90"))

# 四叶草再单独缩一档（只作用于四叶草造型）。
# 测过：收拢 + 放大锁之后，四叶草的白色外轮廓正好 71.5dp，自适应图标的可视区
# 只有 72dp —— 等于顶满边框，任何掩码形状都会切到叶尖。所以单独再缩。
CL_SCALE = float(os.environ.get("ICON_CL_SCALE", "0.75"))

# 单片叶子的尺寸系数：1.05 = 叶片放大 5%。pad 是叶片外角的位置，
# 所以放大是「往里长」—— 叶片之间靠得更近，外轮廓基本不动。
LEAF_K = float(os.environ.get("ICON_LEAF_K", "1.10"))

# 叶片的「凹口深度」：ck 越小，两侧咬掉的越少 → 叶片变宽、四片之间靠得更近。
# 🔴 只放大 sq 是没用的：咬口圆的半径 r=hypot(ck*sq, sq/2) 也跟着放大，
#    整片是自相似的，间隙的相对宽度一点没变（这就是「放大了 5% 却看不出更紧」的原因）。
CL_CK = float(os.environ.get("ICON_CL_CK", "1.12"))

# 中间的锁（含闪电）整体放大：1.05 = 比原来大 5%。两种造型共用同一把锁，
# 所以放在 content_raw 里统一乘，不分别调各自的 s。
LOCK_K = float(os.environ.get("ICON_LOCK_K", "1.05"))

# 四叶草版：锁外面那圈「背景色描边」的粗细（dp）。原来是 1.8，
# 加粗后锁和花瓣之间才分得开；太粗会把叶尖啃掉，出图看观感。
# 2026-11-13 调整：1.8 → 2.6 → 3.4（无用）→ 7.5
# 🔴 关键：花瓣和锁本来就留了约 4.5dp 的空档，描边小于这个值时整圈都落在
#    空白里，改多少都看不出差别（2.6/3.4/4.2 三档的差异只有 40~90 个像素）。
#    要真正加宽这圈「背景色」，必须让它超过空档、开始吃叶尖才有效果。
HALO = float(os.environ.get("ICON_HALO", "5.25"))

# 中心白垫（填补十字间隙，让锁的镂空轮廓完整）
PLATE_W, PLATE_R = 26.0, 8.5
PLATE_TOP = 34.0
PLATE_BOT = BODY_TOP + BODY_H + 2.5


def u(v):
    return v * SS


# ---------------- 造型 1：方块 + 锁 + 闪电 ----------------

def build_plate(w=PLATE_W, top=PLATE_TOP, bot=PLATE_BOT):
    """中心白垫：填补十字间隙，让锁的镂空轮廓完整闭合。"""
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle(
        [u(CX - w / 2), u(top), u(CX + w / 2), u(bot)],
        radius=u(PLATE_R), fill=255)
    return m


def scale_mask(mask, s, cx=CX, cy=52.0, dy=0.0):
    """把蒙版围绕 (cx, cy) 缩放 s 倍，并可选下移 dy（用于给四叶草版单独调锁）。"""
    if abs(s - 1.0) < 1e-6 and abs(dy) < 1e-6:
        return mask
    w = int(round(S * s))
    small = mask.resize((w, w), Image.LANCZOS)
    out = Image.new("L", (S, S), 0)
    # 注意：偏移量必须换算成像素（u()），不能直接拿 dp 值去 paste
    out.paste(small, (int(round(u(cx) * (1 - s))),
                      int(round(u(cy) * (1 - s) + dy * SS))))
    return out


def build_squares():
    # 四块的位置以画布中心为基准向外扩 SEP 倍（方块本身尺寸不变）：
    # SEP=1.05 就是每块朝外挪 5%，中间十字间隙从 9.2 涨到 12.3 —— 原来四块
    # 贴得太紧，缩过 15% 之后更明显。
    pad = CX - (CX - PAD) * SEP
    m = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(m)
    x1, x2 = pad, pad + SQ
    y1, y2 = pad, pad + SQ
    x3, x4 = 108 - pad - SQ, 108 - pad
    y3, y4 = 108 - pad - SQ, 108 - pad
    for (a, b, c, e) in ((x1, y1, x2, y2), (x3, y1, x4, y2),
                         (x1, y3, x2, y4), (x3, y3, x4, y4)):
        d.rounded_rectangle([u(a), u(b), u(c), u(e)], radius=u(RAD), fill=255)
    return m


def build_lock(s=1.0, grow=0.0):
    """grow>0 时把锁整体向外撑大 grow（单位 dp），用来生成「描边」蒙版：
    先撑大一圈挖掉内容，再把原尺寸的锁填回来，锁四周就多出一条底色缝。"""
    g = grow
    m = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(m)
    # 锁梁：外圆填满，再挖掉内圆，形成环形
    ro = SH_R_OUT + g
    ri = max(0.6, SH_R_IN - g)
    d.ellipse([u(CX - ro), u(SH_CY - ro), u(CX + ro), u(SH_CY + ro)], fill=255)
    d.ellipse([u(CX - ri), u(SH_CY - ri), u(CX + ri), u(SH_CY + ri)], fill=0)
    d.rounded_rectangle([u(CX - BODY_W / 2 - g), u(BODY_TOP - g),
                         u(CX + BODY_W / 2 + g), u(BODY_TOP + BODY_H + g)],
                        radius=u(BODY_R + g), fill=255)
    return scale_mask(m, s)


def build_bolt(s=1.0):
    pts = [(6, 0), (0, 8), (4, 8), (3, 14), (10, 5.5), (6, 5.5)]
    bx = CX - BOLT_W / 2
    by = BODY_TOP + (BODY_H - BOLT_H) / 2
    poly = [(u(bx + x / 10.0 * BOLT_W), u(by + y / 14.0 * BOLT_H)) for x, y in pts]
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).polygon(poly, fill=255)
    return scale_mask(m, s)


# ---------------- 造型 2：四叶草 ----------------

def _one_leaf(cfg):
    """左上花瓣：外角倒圆（圆头朝外），两条凹弧在右下收成尖（尖头指向画布中心）。"""
    pad, sq = cfg["pad"], cfg["sq"]
    rnd = cfg["rnd"]
    x1, y1 = pad, pad
    x2, y2 = pad + sq, pad + sq

    leaf = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(leaf)
    if rnd > 0:
        d.rounded_rectangle([u(x1), u(y1), u(x2), u(y2)],
                            radius=u(rnd), fill=255)
        # rounded_rectangle 会把四个角都倒圆；把朝中心那个内角补回直角，
        # 两条咬口弧才能在那儿收出尖头
        d.rectangle([u(x2 - rnd), u(y2 - rnd), u(x2), u(y2)], fill=255)
    else:
        d.rectangle([u(x1), u(y1), u(x2), u(y2)], fill=255)

    k = cfg["ck"] * sq
    r = math.hypot(k, sq / 2.0)
    # 圆 A：圆心在右侧外 → 咬掉右边，形成向左凹的弧
    ax, ay = x2 + k, y1 + 0.5 * sq
    # 圆 B：圆心在下侧外 → 咬掉下边，形成向上凹的弧
    bx, by = x1 + 0.5 * sq, y2 + k
    for (cx, cy) in ((ax, ay), (bx, by)):
        cut = Image.new("L", (S, S), 0)
        ImageDraw.Draw(cut).ellipse(
            [u(cx - r), u(cy - r), u(cx + r), u(cy + r)], fill=255)
        leaf = ImageChops.subtract(leaf, cut)
    return leaf


def build_clover(shape="cl"):
    """一片叶旋转四次得到四叶草：圆头朝外、尖朝中心，中间留出镂空十字。不要茎。
    cl 再整体转 45°（花瓣挪到上下左右）；cl2 不转（花瓣留在四角）。"""
    cfg = dict(CL[shape])
    # 叶片尺寸先放大，再决定往里收多少（收拢量按放大后的中心算，比例才不会跑偏）
    cfg["sq"] *= LEAF_K
    cfg["ck"] = CL_CK
    cfg["pad"] += (CX - cfg["pad"] - cfg["sq"] / 2.0) * (1.0 - CL_IN)
    leaf = _one_leaf(cfg)
    m = Image.new("L", (S, S), 0)
    for ang in (0, 90, 180, 270):
        m = ImageChops.lighter(m, leaf.rotate(ang, resample=Image.BICUBIC))
    if abs(cfg["rot"]) > 1e-6:
        m = m.rotate(cfg["rot"], resample=Image.BICUBIC, fillcolor=0)
        m = scale_mask(m, CL_ROT_S, cy=CY)
    return m


# ---------------- 组装 ----------------

def palette(shape, color):
    """返回 (底色, 内容色)。
    默认：色底 + 白内容（所有造型一致）。
    设 ICON_INVERT=1 时四叶草反过来 —— 白底 + 色叶，仅供对比预览。"""
    if shape in CL and INVERT:
        return WHITE, color
    return color, WHITE


def content_raw(shape, fg=WHITE):
    """底形 + 中心白垫 → 挖出锁形 → 把闪电填白。所有造型共用同一把锁，
    四叶草版把锁缩小，正好落在四片花瓣尖头让出的空档里。"""
    if shape in CL:
        # 四片花瓣 + 中心锁；锁外面先撑大一圈挖出底色描边，锁才不会和花瓣糊在一起
        cfg = CL[shape]
        s = cfg["lock"] * LOCK_K
        halo = HALO
        alpha = build_clover(shape)
        alpha = ImageChops.subtract(alpha, build_lock(s, halo))
        alpha = ImageChops.lighter(alpha, build_lock(s))
        alpha = ImageChops.subtract(alpha, build_bolt(s))
    else:
        base = build_squares()
        plate = build_plate()
        lock = build_lock(LOCK_K)
        bolt = build_bolt(LOCK_K)
        alpha = ImageChops.lighter(base, plate)
        alpha = ImageChops.subtract(alpha, lock)
        alpha = ImageChops.lighter(alpha, bolt)
    img = Image.new("RGBA", (S, S), fg)
    img.putalpha(alpha)
    return img


def scaled_content(shape, k, fg=WHITE):
    c = content_raw(shape, fg)
    if shape in CL:
        k *= CL_SCALE                  # 四叶草额外缩一档，别顶到图标边框
    w = int(round(S * k * SHRINK))       # 统一缩 15%，自适应与传统图标共用这一处
    small = c.resize((w, w), Image.LANCZOS)
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    o = (S - w) // 2
    out.alpha_composite(small, (o, o))
    return out


def foreground(shape, fg=WHITE):
    """自适应图标只露出中间 72/108，内容按 K 缩放居中，避免被裁掉边。"""
    return scaled_content(shape, K, fg)


def legacy_master(shape, color):
    """传统图标：圆角方底 + 内容（整幅不裁边）。"""
    bg_color, fg_color = palette(shape, color)
    bg = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(bg)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=u(22), fill=bg_color)
    bg.alpha_composite(scaled_content(shape, LEGACY_K.get(shape, 1.0), fg_color))
    return bg


def save_webp_alpha(img, path, size, levels=32):
    """纯白前景 / 预览图标：固定 RGB=255，按 levels 级平滑量化抗锯齿 Alpha 后写无损 WebP。"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im = img.resize((size, size), Image.LANCZOS).convert("RGBA")
    px = im.load()
    w, h = im.size
    denom = float(levels - 1)
    for y in range(h):
        for x in range(w):
            a = px[x, y][3]
            qa = int(round(round(a * denom / 255.0) * 255.0 / denom))
            px[x, y] = (0, 0, 0, 0) if qa <= 0 else (255, 255, 255, min(255, qa))
    im.save(path, format="WEBP", lossless=True, quality=100, method=6)


def save_webp_legacy(img, path, size, bg_color, fg_color, edge_levels=16, blend_levels=24):
    """Android 7.x 传统图标：沿 bg→fg 精确色线与外缘 Alpha 解析量化后写无损 WebP（零色偏、零白边）。"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im = img.resize((size, size), Image.LANCZOS).convert("RGBA")
    px = im.load()
    w, h = im.size
    r0, g0, b0 = bg_color[0], bg_color[1], bg_color[2]
    r1, g1, b1 = fg_color[0], fg_color[1], fg_color[2]
    dr, dg, db = r1 - r0, g1 - g0, b1 - b0
    # 选取色差最大的通道反推精确混合系数 t ∈ [0, 1]
    ch = 0 if abs(dr) >= abs(dg) and abs(dr) >= abs(db) else (1 if abs(dg) >= abs(db) else 2)
    base_c = (r0, g0, b0)[ch]
    diff_c = float((dr, dg, db)[ch] or 1)
    ed = float(edge_levels - 1)
    bd = float(blend_levels - 1)
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a < 255:
                qa = int(round(round(a * ed / 255.0) * 255.0 / ed))
                px[x, y] = (0, 0, 0, 0) if qa <= 0 else (r0, g0, b0, min(255, qa))
            else:
                t = ((r, g, b)[ch] - base_c) / diff_c
                if t < 0.0:
                    t = 0.0
                elif t > 1.0:
                    t = 1.0
                qt = round(t * bd) / bd
                px[x, y] = (
                    int(round(r0 + dr * qt)),
                    int(round(g0 + dg * qt)),
                    int(round(b0 + db * qt)),
                    255,
                )
    im.save(path, format="WEBP", lossless=True, quality=100, method=6)


ADAPTIVE = (
    '<?xml version="1.0" encoding="utf-8"?>\n'
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <background android:drawable="@color/ic_bg_%s"/>\n'
    '    <foreground android:drawable="@mipmap/ic_launcher_fg_%s"/>\n'
    '    <monochrome android:drawable="@mipmap/ic_launcher_fg_%s"/>\n'
    '</adaptive-icon>\n')


def main():
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("--res-out", default=RES)
    ap.add_argument("--assets-out", default=ASSETS)
    ap.add_argument("--skip-out-preview", action="store_true")
    args = ap.parse_args()

    res_out = args.res_out
    assets_out = args.assets_out
    ad = os.path.join(res_out, "mipmap-anydpi-v26")
    os.makedirs(ad, exist_ok=True)

    # 两种造型的前景均为纯白轮廓，与背景色无关：
    # 1) Android 8+（API 26+）：2 张 xxhdpi（324px，32 级 Alpha 量化无损 WebP）前景 + mipmap-anydpi-v26 自适应图标 XML；
    # 2) Android 7.x（API 24–25）兜底：6 套 xhdpi（96px，解析量化无损 WebP）传统圆角图标，
    #    <application> 直接复用 @mipmap/ic_launcher_sq_g，消除重复的 ic_launcher.webp/.xml。
    d_fg = os.path.join(res_out, "mipmap-xxhdpi")
    d_legacy = os.path.join(res_out, "mipmap-xhdpi")
    for shape in SHAPES:
        fg = foreground(shape, WHITE)
        save_webp_alpha(fg, os.path.join(d_fg, "ic_launcher_fg_%s.webp" % shape), 324, levels=32)

        # 设置页预览图：2 张 128px 纯白无损 WebP（16 级 Alpha 量化，匹配 42dp×3x DPR），前端叠 CSS 背景色
        prev_fg = scaled_content(shape, LEGACY_K.get(shape, 1.0), WHITE)
        save_webp_alpha(prev_fg, os.path.join(assets_out, "icon-%s.webp" % shape), 128, levels=16)

        for cname, color in COLORS:
            key = "%s_%s" % (shape, cname)
            bg_key = "w" if (shape in CL and INVERT) else cname
            with open(os.path.join(ad, "ic_launcher_%s.xml" % key),
                      "w", encoding="utf-8", newline="\n") as f:
                f.write(ADAPTIVE % (bg_key, shape, shape))

            bg_c, fg_c = palette(shape, color)
            leg_img = legacy_master(shape, color)
            save_webp_legacy(leg_img, os.path.join(d_legacy, "ic_launcher_%s.webp" % key), 96, bg_c, fg_c)

    # 预览大图（不参与打包，供官网/本地核对）
    if not args.skip_out_preview:
        out = os.path.join(BASE, "out")
        os.makedirs(out, exist_ok=True)
        for shape in SHAPES:
            for cname, color in COLORS:
                legacy_master(shape, color).resize((256, 256), Image.LANCZOS).save(
                    os.path.join(out, "icon-%s_%s.png" % (shape, cname)))

    print("icon ok  gap=%.2f  K=%.2f  shapes=%d  variants=%d  (lossless WebP)" % (
        GAP, K, len(SHAPES), len(SHAPES) * len(COLORS)))


if __name__ == "__main__":
    main()
