#!/usr/bin/env python3
"""DREAM AI premium layered 2D avatar asset generator.

Renders high-resolution (2x supersampled) vector-style portrait layers into
transparent PNGs under app/src/main/assets/avatar2d/. The Android runtime
animates these independent layers (hair, body, outfit, dupatta, head, eyes,
eyelids/blinks, brows, mouth visemes, hair front) from the single
Avatar2DStateController.

No external assets, network, SDK or third-party licensed model is used.
"""
from __future__ import annotations

import json
import math
import os
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageChops

W, H = 1024, 1280          # design coordinate space
SS = 2                      # supersampling factor for anti-aliased rendering
SW, SH = W * SS, H * SS
OUT_DIR = Path(__file__).resolve().parents[2] / "app/src/main/assets/avatar2d"
OUT_DIR.mkdir(parents=True, exist_ok=True)
PREVIEW_DIR = Path(__file__).resolve().parent / "previews"
PREVIEW_DIR.mkdir(parents=True, exist_ok=True)

# Palette — warm Indian skin, dark espresso hair, light-blue & ivory DREAM identity.
SKIN_LIGHT = (249, 216, 190, 255)
SKIN_BASE = (231, 177, 142, 255)
SKIN_MID = (219, 158, 122, 255)
SKIN_SHADOW = (181, 116, 86, 255)
SKIN_DEEP = (142, 84, 63, 255)
LIP_TOP = (173, 78, 94, 255)
LIP_BOTTOM = (206, 107, 120, 255)
LIP_DARK = (116, 43, 58, 255)
LIP_HIGHLIGHT = (255, 196, 204, 160)
HAIR_DARK = (23, 17, 27, 255)
HAIR_MID = (45, 30, 39, 255)
HAIR_WARM = (91, 58, 62, 255)
HAIR_SHEEN = (150, 112, 115, 255)
HAIR_BLUE_RIM = (126, 172, 224, 255)
OUTFIT_LIGHT = (196, 225, 248, 255)
OUTFIT_MID = (124, 176, 225, 255)
OUTFIT_DEEP = (69, 116, 175, 255)
OUTFIT_SHADOW = (43, 72, 124, 255)
SILVER = (225, 237, 248, 255)
SILVER_SHADOW = (145, 172, 200, 255)
SAPPHIRE = (63, 133, 211, 255)
PEARL = (248, 248, 244, 255)
GOLD = (231, 196, 137, 255)
GOLD_DARK = (165, 123, 71, 255)
EYE_WHITE = (250, 244, 238, 255)
IRIS_OUTER = (39, 22, 16, 255)
IRIS_MID = (92, 55, 33, 255)
IRIS_INNER = (156, 102, 59, 255)
LINE_DARK = (38, 24, 25, 255)

# ---------------------------------------------------------------------------
# Low-level helpers
# ---------------------------------------------------------------------------

def s(v: float) -> float:
    return v * SS


def sp(pt):
    return (pt[0] * SS, pt[1] * SS)


def lerp(a, b, t):
    return a + (b - a) * t


def lerp_color(c0, c1, t):
    return tuple(int(round(lerp(c0[i], c1[i], t))) for i in range(len(c0)))


def new_layer():
    return Image.new("RGBA", (SW, SH), (0, 0, 0, 0))


def cubic(p0, p1, p2, p3, n=36):
    pts = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def path(start, segments, n=32):
    """segments: list of ('c', c1, c2, end) or ('l', end). Returns sampled points."""
    pts = [start]
    cur = start
    for seg in segments:
        if seg[0] == "c":
            _, c1, c2, end = seg
            pts.extend(cubic(cur, c1, c2, end, n)[1:])
            cur = end
        elif seg[0] == "l":
            end = seg[1]
            pts.append(end)
            cur = end
        elif seg[0] == "q":
            _, c, end = seg
            c1 = (cur[0] + 2 / 3 * (c[0] - cur[0]), cur[1] + 2 / 3 * (c[1] - cur[1]))
            c2 = (end[0] + 2 / 3 * (c[0] - end[0]), end[1] + 2 / 3 * (c[1] - end[1]))
            pts.extend(cubic(cur, c1, c2, end, n)[1:])
            cur = end
    return pts


def bbox_of(points, pad=0.0):
    xs = [p[0] for p in points]
    ys = [p[1] for p in points]
    return (min(xs) - pad, min(ys) - pad, max(xs) + pad, max(ys) + pad)


def clip_box(box, pad=4):
    x0, y0, x1, y1 = box
    x0 = max(0, int(math.floor(x0 * SS)) - pad)
    y0 = max(0, int(math.floor(y0 * SS)) - pad)
    x1 = min(SW, int(math.ceil(x1 * SS)) + pad)
    y1 = min(SH, int(math.ceil(y1 * SS)) + pad)
    return x0, y0, max(x0 + 1, x1), max(y0 + 1, y1)


def mask_polygon(points, blur=0.0, box=None, pad=0):
    if box is None:
        box = bbox_of(points, pad=blur + 2)
    x0, y0, x1, y1 = clip_box(box, pad=pad + int(blur * SS * 2) + 2)
    m = Image.new("L", (x1 - x0, y1 - y0), 0)
    d = ImageDraw.Draw(m)
    p = [((x * SS) - x0, (y * SS) - y0) for x, y in points]
    d.polygon(p, fill=255)
    if blur > 0:
        m = m.filter(ImageFilter.GaussianBlur(blur * SS))
    return m, (x0, y0, x1, y1)


def mask_ellipse(cx, cy, rx, ry, blur=0.0, rot=0.0, box=None):
    if box is None:
        box = (cx - rx - blur * 2, cy - ry - blur * 2, cx + rx + blur * 2, cy + ry + blur * 2)
    x0, y0, x1, y1 = clip_box(box, pad=int(blur * SS * 2) + 2)
    m = Image.new("L", (x1 - x0, y1 - y0), 0)
    d = ImageDraw.Draw(m)
    # supersample ellipse at high res, rotated if requested
    if abs(rot) > 0.01:
        # draw in local patch then rotate around center
        tmp = Image.new("L", (x1 - x0, y1 - y0), 0)
        td = ImageDraw.Draw(tmp)
        ccx, ccy = cx * SS - x0, cy * SS - y0
        td.ellipse((ccx - rx * SS, ccy - ry * SS, ccx + rx * SS, ccy + ry * SS), fill=255)
        tmp = tmp.rotate(-rot, resample=Image.BICUBIC, center=(ccx, ccy))
        m = tmp
    else:
        d.ellipse(((cx - rx) * SS - x0, (cy - ry) * SS - y0, (cx + rx) * SS - x0, (cy + ry) * SS - y0), fill=255)
    if blur > 0:
        m = m.filter(ImageFilter.GaussianBlur(blur * SS))
    return m, (x0, y0, x1, y1)


def gradient_rgba(size, c0, c1, vertical=True):
    w, h = size
    if vertical:
        strip = Image.new("RGBA", (1, 256))
        for i in range(256):
            strip.putpixel((0, i), lerp_color(c0, c1, i / 255))
        return strip.resize((w, h), Image.BILINEAR)
    strip = Image.new("RGBA", (256, 1))
    for i in range(256):
        strip.putpixel((i, 0), lerp_color(c0, c1, i / 255))
    return strip.resize((w, h), Image.BILINEAR)


def composite_mask(layer, mask, box, color=None, gradient=None, vertical=True, alpha=1.0, blend="normal"):
    x0, y0, x1, y1 = box
    if color is not None and len(color) > 4:
        color = color[:3] + (255,)
    m = mask
    if alpha < 1.0:
        m = m.point(lambda v: int(v * alpha))
    if gradient is not None:
        patch = gradient_rgba((x1 - x0, y1 - y0), gradient[0], gradient[1], vertical=vertical)
    else:
        patch = Image.new("RGBA", (x1 - x0, y1 - y0), color)
    a = patch.getchannel("A")
    patch.putalpha(ImageChops.multiply(a, m))
    layer.alpha_composite(patch, dest=(x0, y0))


def paint_polygon(layer, points, color=None, gradient=None, vertical=True, alpha=1.0, blur=0.0, box=None):
    m, b = mask_polygon(points, blur=blur, box=box)
    composite_mask(layer, m, b, color=color, gradient=gradient, vertical=vertical, alpha=alpha)


def paint_ellipse(layer, cx, cy, rx, ry, color=None, gradient=None, vertical=True, alpha=1.0, blur=0.0, rot=0.0):
    m, b = mask_ellipse(cx, cy, rx, ry, blur=blur, rot=rot)
    composite_mask(layer, m, b, color=color, gradient=gradient, vertical=vertical, alpha=alpha)


def paint_stroke(layer, pts, color, width=1.0, alpha=1.0, blur=0.0, clip_mask=None):
    """Draw a smooth polyline with round caps at supersampled layer resolution."""
    if len(pts) < 2:
        return
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    pad = width + blur * 2 + 4
    box = clip_box((min(xs) - pad, min(ys) - pad, max(xs) + pad, max(ys) + pad), pad=4)
    x0, y0, x1, y1 = box
    tmp = Image.new("RGBA", (x1 - x0, y1 - y0), (0, 0, 0, 0))
    d = ImageDraw.Draw(tmp)
    p = [((x * SS) - x0, (y * SS) - y0) for x, y in pts]
    c = (color[0], color[1], color[2], int(255 * alpha * (color[3] / 255 if len(color) > 3 else 1)))
    w = max(1, int(round(width * SS)))
    d.line(p, fill=c, width=w, joint="curve")
    r = w / 2
    for pt in (p[0], p[-1]):
        d.ellipse((pt[0] - r, pt[1] - r, pt[0] + r, pt[1] + r), fill=c)
    if blur > 0:
        tmp = tmp.filter(ImageFilter.GaussianBlur(blur * SS))
    if clip_mask is not None:
        cm = clip_mask.crop((x0, y0, x1, y1))
        a = tmp.getchannel("A")
        tmp.putalpha(ImageChops.multiply(a, cm))
    layer.alpha_composite(tmp, dest=(x0, y0))


def paint_tapered_stroke(layer, pts, widths, color, alpha=1.0, blur=0.0, clip_mask=None):
    """Draw a tapered curved strand as a polygon (widths list or start/end width)."""
    if len(pts) < 2:
        return
    if isinstance(widths, (tuple, list)) and len(widths) == 2 and not isinstance(widths[0], (tuple, list)):
        w0, w1 = widths
        widths = [lerp(w0, w1, i / (len(pts) - 1)) for i in range(len(pts))]
    left = []
    right = []
    for i, p in enumerate(pts):
        if i == 0:
            dx, dy = pts[1][0] - p[0], pts[1][1] - p[1]
        elif i == len(pts) - 1:
            dx, dy = p[0] - pts[i - 1][0], p[1] - pts[i - 1][1]
        else:
            dx, dy = pts[i + 1][0] - pts[i - 1][0], pts[i + 1][1] - pts[i - 1][1]
        ln = math.hypot(dx, dy) or 1.0
        nx, ny = -dy / ln, dx / ln
        hw = widths[i] / 2.0
        left.append((p[0] + nx * hw, p[1] + ny * hw))
        right.append((p[0] - nx * hw, p[1] - ny * hw))
    poly = left + list(reversed(right))
    if clip_mask is not None:
        m, b = mask_polygon(poly, blur=blur)
        x0, y0, x1, y1 = b
        cm = clip_mask.crop((x0, y0, x1, y1))
        cm = ImageChops.multiply(m, cm)
        composite_mask(layer, cm, b, color=color, alpha=alpha)
    else:
        paint_polygon(layer, poly, color=color, alpha=alpha, blur=blur)


def alpha_bounds(img, threshold=1):
    a = img.getchannel("A").point(lambda v: 255 if v >= threshold else 0)
    bb = a.getbbox()
    return bb


def save_layer(name, img, preview_composite=None):
    """Crop to real alpha bounds, downsample 2x to design-resolution, save PNG."""
    bb = alpha_bounds(img)
    if bb is None:
        raise RuntimeError(f"layer {name} is empty")
    crop = img.crop(bb)
    # downsample by SS to design-resolution pixels (1 px == 1 design unit)
    target = (max(1, round(crop.width / SS)), max(1, round(crop.height / SS)))
    out = crop.resize(target, Image.LANCZOS)
    path_out = OUT_DIR / f"{name}.png"
    out.save(path_out, optimize=True)
    meta = {
        "x": round(bb[0] / SS, 2),
        "y": round(bb[1] / SS, 2),
        "w": round((bb[2] - bb[0]) / SS, 2),
        "h": round((bb[3] - bb[1]) / SS, 2),
    }
    print(f"{name:16s} {out.width}x{out.height} at ({meta['x']},{meta['y']}) {path_out.stat().st_size//1024} KB")
    return meta, out


LAYER_META = {}

# ---------------------------------------------------------------------------
# Shared face/shape geometry
# ---------------------------------------------------------------------------
FACE_CX = 512
FACE_TOP = 222
CHIN_Y = 626
EYE_Y = 432
EYE_L = (443, EYE_Y)
EYE_R = (581, EYE_Y)
BROW_L_C = (437, 392)
BROW_R_C = (587, 392)
NOSE_TIP = (512, 503)
MOUTH_C = (512, 560)

FACE_OUTLINE = path(
    (512, 222),
    [
        ("c", (438, 222), (386, 268), (378, 352)),
        ("c", (370, 430), (376, 486), (404, 548)),
        ("c", (430, 604), (474, 626), (512, 626)),
        ("c", (550, 626), (594, 604), (620, 548)),
        ("c", (648, 486), (654, 430), (646, 352)),
        ("c", (638, 268), (586, 222), (512, 222)),
    ],
    n=48,
)

FACE_LEFT_CONTOUR = path(
    (382, 330),
    [
        ("c", (372, 400), (376, 470), (402, 528)),
        ("c", (420, 568), (448, 596), (486, 614)),
    ],
    n=28,
)
FACE_RIGHT_CONTOUR = path(
    (642, 330),
    [
        ("c", (652, 400), (648, 470), (622, 528)),
        ("c", (604, 568), (576, 596), (538, 614)),
    ],
    n=28,
)

# ---------------------------------------------------------------------------
# Hair — back layer
# ---------------------------------------------------------------------------

def build_hair_back():
    layer = new_layer()
    outline = path(
        (512, 96),
        [
            ("c", (426, 92), (338, 128), (288, 206)),
            ("c", (236, 290), (226, 414), (236, 520)),
            ("c", (244, 628), (206, 746), (228, 866)),
            ("c", (244, 956), (286, 1040), (342, 1092)),
            ("c", (390, 1128), (448, 1072), (460, 996)),
            ("c", (474, 1078), (552, 1116), (604, 1076)),
            ("c", (662, 1032), (704, 946), (728, 862)),
            ("c", (754, 770), (788, 644), (786, 512)),
            ("c", (784, 398), (760, 290), (704, 216)),
            ("c", (656, 142), (588, 98), (512, 96)),
        ],
        n=44,
    )
    # Base dark hair volume with subtle vertical depth.
    paint_polygon(
        layer, outline,
        gradient=((42, 29, 38, 255), (15, 11, 20, 255)),
        vertical=True,
    )
    # Hair silhouette mask for clipping highlights/strands.
    hair_mask, hb = mask_polygon(outline)
    # Keep a full-canvas mask for later clip operations.
    full_mask = Image.new("L", (SW, SH), 0)
    full_mask.paste(hair_mask, hb)

    # Large soft shadow folds inside the hair to create layered waves.
    fold_specs = [
        ((278, 300), (252, 500), (268, 760), (330, 1010), 22, (10, 7, 14), 0.55),
        ((342, 250), (318, 470), (336, 750), (390, 1040), 16, (93, 62, 65), 0.30),
        ((744, 300), (772, 500), (750, 760), (695, 1010), 22, (10, 7, 14), 0.55),
        ((682, 250), (708, 470), (692, 750), (636, 1040), 16, (100, 67, 70), 0.30),
        ((430, 170), (330, 390), (330, 700), (372, 1010), 10, (88, 58, 62), 0.18),
        ((594, 170), (694, 390), (694, 700), (652, 1010), 10, (88, 58, 62), 0.18),
    ]
    for p0, p1, p2, p3, width, color, alpha in fold_specs:
        pts = cubic(p0, p1, p2, p3, 34)
        paint_tapered_stroke(layer, pts, (width, width * 0.4), color + (255,), alpha=alpha, blur=5, clip_mask=full_mask)

    # Soft sheen band across crown (side-lit from upper left).
    sheen = path(
        (336, 214),
        [
            ("c", (396, 152), (500, 136), (596, 154)),
            ("c", (638, 164), (676, 190), (704, 224)),
            ("c", (650, 202), (578, 186), (512, 184)),
            ("c", (440, 182), (382, 194), (336, 214)),
        ],
        n=28,
    )
    paint_polygon(layer, sheen, color=HAIR_SHEEN + (255,), alpha=0.22, blur=7, box=bbox_of(sheen, 10))
    # Clip sheen to hair shape (it mostly is inside, just clean edges).
    # Fine highlight strands flowing from the part.
    strands = [
        ((354, 220), (308, 350), (296, 540), (320, 760), 1.8, HAIR_SHEEN, 0.38),
        ((382, 204), (330, 360), (316, 560), (344, 800), 1.4, HAIR_WARM, 0.45),
        ((430, 154), (360, 310), (350, 530), (370, 760), 1.2, HAIR_WARM, 0.32),
        ((466, 140), (420, 320), (408, 560), (420, 820), 1.0, HAIR_SHEEN, 0.24),
        ((670, 220), (716, 350), (728, 540), (704, 760), 1.8, HAIR_SHEEN, 0.34),
        ((646, 204), (698, 360), (712, 560), (684, 800), 1.4, HAIR_WARM, 0.42),
        ((602, 154), (672, 310), (682, 530), (662, 760), 1.2, HAIR_WARM, 0.30),
        ((556, 140), (606, 320), (618, 560), (604, 820), 1.0, HAIR_SHEEN, 0.22),
    ]
    for p0, p1, p2, p3, width, col, alpha in strands:
        paint_tapered_stroke(layer, cubic(p0, p1, p2, p3, 30), (width, 0.35), col + (255,), alpha=alpha, clip_mask=full_mask)
    # Cool blue rim light on the outer right edge (DREAM identity, subtle).
    rim = path(
        (760, 320),
        [
            ("c", (786, 452), (792, 596), (766, 740)),
            ("c", (744, 858), (706, 963), (654, 1034)),
        ],
        n=26,
    )
    paint_tapered_stroke(layer, rim, (7.0, 1.5), HAIR_BLUE_RIM + (255,), alpha=0.36, blur=3, clip_mask=full_mask)
    # Fine wispy edge strands at bottom / sides.
    for i in range(10):
        t = i / 9
        base_x = 260 + t * 105
        sway = 12 * math.sin(i * 1.7)
        pts = cubic(
            (base_x, 850 + 30 * math.sin(i)),
            (base_x - 24 + sway, 930),
            (base_x - 8 + sway, 1020),
            (base_x + 26 + sway, 1095 - 20 * math.cos(i)),
            22,
        )
        paint_tapered_stroke(layer, pts, (3.2, 0.4), HAIR_DARK + (255,), alpha=0.85, clip_mask=full_mask)
    for i in range(10):
        t = i / 9
        base_x = 660 + t * 104
        sway = 12 * math.sin(i * 1.3 + 1.0)
        pts = cubic(
            (base_x, 840 + 26 * math.cos(i)),
            (base_x + 22 + sway, 930),
            (base_x + 6 + sway, 1016),
            (base_x - 22 + sway, 1092 - 18 * math.sin(i)),
            22,
        )
        paint_tapered_stroke(layer, pts, (3.2, 0.4), HAIR_DARK + (255,), alpha=0.85, clip_mask=full_mask)
    return layer


# ---------------------------------------------------------------------------
# Body skin (neck / shoulders / upper chest) and outfit
# ---------------------------------------------------------------------------

def build_body_skin():
    layer = new_layer()
    # Neck
    neck = path(
        (466, 560),
        [
            ("l", (462, 672)),
            ("c", (452, 704), (426, 724), (386, 742)),
            ("l", (638, 742)),
            ("c", (598, 724), (572, 704), (562, 672)),
            ("l", (558, 560)),
        ],
        n=20,
    )
    paint_polygon(layer, neck, gradient=((238, 184, 150, 255), (205, 142, 109, 255)), vertical=True)
    # Neck side shading
    paint_polygon(layer, path((466, 585), [("c", (470, 640), (478, 682), (474, 710)), ("l", (492, 712)), ("c", (492, 662), (488, 620), (486, 585))], 16),
                  color=SKIN_SHADOW, alpha=0.42, blur=5)
    paint_polygon(layer, path((558, 585), [("c", (554, 640), (546, 682), (550, 710)), ("l", (532, 712)), ("c", (532, 662), (536, 620), (538, 585))], 16),
                  color=SKIN_SHADOW, alpha=0.36, blur=5)
    # Neck highlight
    paint_ellipse(layer, 512, 648, 26, 58, color=(255, 224, 201), alpha=0.26, blur=14)
    # Chin cast shadow onto neck
    paint_ellipse(layer, 512, 628, 58, 34, color=(126, 73, 57), alpha=0.42, blur=16)

    # Shoulders / upper bust silhouette (mostly covered by outfit)
    bust = path(
        (512, 640),
        [
            ("c", (430, 646), (340, 688), (284, 752)),
            ("c", (238, 806), (206, 902), (188, 1040)),
            ("l", (180, 1280)),
            ("l", (844, 1280)),
            ("l", (836, 1040)),
            ("c", (818, 902), (786, 806), (740, 752)),
            ("c", (684, 688), (594, 646), (512, 640)),
        ],
        n=38,
    )
    paint_polygon(layer, bust, gradient=((238, 186, 151, 255), (198, 135, 103, 255)), vertical=True)
    # Collarbone highlights and soft shoulder shading
    paint_tapered_stroke(layer, cubic((356, 774), (410, 768), (456, 780), (494, 792), 24),
                         (9, 2), (255, 224, 200, 255), alpha=0.30, blur=4)
    paint_tapered_stroke(layer, cubic((668, 774), (614, 768), (568, 780), (530, 792), 24),
                         (9, 2), (255, 224, 200, 255), alpha=0.28, blur=4)
    paint_tapered_stroke(layer, cubic((380, 798), (430, 804), (470, 812), (500, 824), 20),
                         (5, 1), (154, 93, 72, 255), alpha=0.24, blur=4)
    paint_tapered_stroke(layer, cubic((644, 798), (594, 804), (554, 812), (524, 824), 20),
                         (5, 1), (154, 93, 72, 255), alpha=0.22, blur=4)
    # Collarbone hollow center
    paint_ellipse(layer, 512, 812, 22, 12, color=(156, 96, 73), alpha=0.23, blur=8)
    # Shoulder edge shadows
    paint_ellipse(layer, 286, 760, 48, 80, color=SKIN_SHADOW, alpha=0.25, blur=20)
    paint_ellipse(layer, 738, 760, 48, 80, color=SKIN_SHADOW, alpha=0.25, blur=20)
    return layer


def outfit_base_path():
    return path(
        (512, 862),
        [
            ("c", (466, 800), (404, 756), (342, 736)),
            ("c", (292, 722), (246, 788), (216, 872)),
            ("c", (186, 960), (176, 1090), (172, 1280)),
            ("l", (852, 1280)),
            ("c", (848, 1090), (838, 960), (808, 872)),
            ("c", (778, 788), (732, 722), (682, 736)),
            ("c", (620, 756), (558, 800), (512, 862)),
        ],
        n=44,
    )


def build_outfit():
    layer = new_layer()
    base = outfit_base_path()
    paint_polygon(
        layer, base,
        gradient=((214, 235, 252, 255), (82, 131, 188, 255)),
        vertical=True,
    )
    outfit_mask, ob = mask_polygon(base)
    full_mask = Image.new("L", (SW, SH), 0)
    full_mask.paste(outfit_mask, ob)

    # Deep side/shoulder shading for silk volume.
    paint_ellipse(layer, 224, 1060, 80, 300, color=(39, 69, 122), alpha=0.50, blur=34)
    paint_ellipse(layer, 800, 1060, 80, 300, color=(39, 69, 122), alpha=0.55, blur=34)
    # Neckline shadow edge.
    paint_tapered_stroke(layer, path((342, 742), [("c", (398, 790), (458, 846), (512, 900))], 26),
                         (18, 8), (33, 64, 115, 255), alpha=0.40, blur=7, clip_mask=full_mask)
    paint_tapered_stroke(layer, path((682, 742), [("c", (626, 790), (566, 846), (512, 900))], 26),
                         (18, 8), (33, 64, 115, 255), alpha=0.40, blur=7, clip_mask=full_mask)
    # Silk folds — soft vertical/diagonal drape highlights and shadows.
    folds = [
        ((292, 820), (262, 970), (258, 1130), (268, 1280), 26, (247, 252, 255), 0.26),
        ((350, 840), (326, 1000), (322, 1150), (326, 1280), 16, (38, 72, 124), 0.28),
        ((424, 880), (410, 1020), (402, 1160), (398, 1280), 22, (231, 244, 255), 0.20),
        ((512, 910), (510, 1050), (508, 1170), (506, 1280), 20, (36, 69, 122), 0.26),
        ((600, 880), (616, 1020), (624, 1160), (628, 1280), 24, (232, 245, 255), 0.22),
        ((680, 840), (704, 1000), (706, 1150), (702, 1280), 16, (38, 72, 124), 0.28),
        ((752, 830), (784, 970), (790, 1130), (782, 1280), 26, (247, 252, 255), 0.24),
    ]
    for p0, p1, p2, p3, width, col, alpha in folds:
        pts = cubic(p0, p1, p2, p3, 28)
        paint_tapered_stroke(layer, pts, (width, width * 0.5), col + (255,), alpha=alpha, blur=9, clip_mask=full_mask)

    # Silver zari trim along the neckline.
    neck_line = path((340, 738), [("c", (398, 788), (456, 842), (512, 896)), ("c", (568, 842), (626, 788), (684, 738))], 30)
    paint_stroke(layer, neck_line, (48, 86, 140, 255), width=8.5, alpha=0.55, blur=1.5)
    paint_stroke(layer, neck_line, SILVER_SILVER := (225, 237, 248, 255), width=4.2, alpha=0.95)
    paint_stroke(layer, [ (x, y) for x, y in neck_line if True ], (255, 255, 255, 255), width=1.2, alpha=0.55)
    # Tiny pearl / silver beads along neckline.
    for i in range(5, len(neck_line) - 4, 10):
        x, y = neck_line[i]
        paint_ellipse(layer, x, y + 1.5, 2.1, 2.1, color=(250, 252, 255), alpha=0.95)
        paint_ellipse(layer, x - 0.5, y + 0.8, 0.7, 0.7, color=(255, 255, 255), alpha=1.0)
    # Subtle silver embroidery motifs on bodice sides.
    for (mx, my, sc) in [(292, 980, 1.0), (732, 980, 1.0), (318, 1110, 0.85), (706, 1110, 0.85), (368, 900, 0.75), (656, 900, 0.75)]:
        paint_ellipse(layer, mx, my, 10 * sc, 10 * sc, color=(230, 243, 255), alpha=0.16, blur=3)
        for k in range(6):
            a = k * math.pi / 3
            px, py = mx + math.cos(a) * 9 * sc, my + math.sin(a) * 9 * sc
            paint_ellipse(layer, px, py, 3.4 * sc, 2.2 * sc, color=(248, 252, 255), alpha=0.78, rot=math.degrees(a))
        paint_ellipse(layer, mx, my, 2.5 * sc, 2.5 * sc, color=SILVER, alpha=0.95)
    # Pearl necklace with sapphire pendant resting on collarbone.
    chain = path((460, 724), [("c", (474, 780), (492, 820), (512, 842)), ("c", (532, 820), (550, 780), (564, 724))], 30)
    paint_stroke(layer, chain, (96, 126, 162, 255), width=2.6, alpha=0.75)
    paint_stroke(layer, chain, (236, 243, 252, 255), width=1.25, alpha=0.95)
    for i in range(4, len(chain) - 4, 7):
        x, y = chain[i]
        r = 2.6 if i % 14 == 4 else 2.0
        paint_ellipse(layer, x, y, r, r, color=(246, 249, 250), alpha=0.95)
        paint_ellipse(layer, x - 0.6, y - 0.9, r * 0.35, r * 0.35, color=(255, 255, 255), alpha=1.0)
    # Sapphire pendant + silver setting.
    paint_ellipse(layer, 512, 884, 15, 18, color=(210, 236, 255), alpha=0.24, blur=7)
    paint_polygon(layer, path((512, 858), [("c", (528, 870), (532, 890), (512, 910)), ("c", (492, 890), (496, 870), (512, 858))], 20),
                  gradient=((168, 216, 255, 255), (42, 107, 191, 255)), vertical=True)
    paint_ellipse(layer, 507, 878, 4.2, 5.5, color=(226, 244, 255), alpha=0.75, blur=1.5, rot=-15)
    paint_stroke(layer, path((512, 842), [("l", (512, 860))]), (232, 242, 250, 255), width=2.0, alpha=0.95)
    # White pearl drops flanking pendant.
    for px in (488, 536):
        paint_ellipse(layer, px, 866, 3.2, 4.0, color=(247, 250, 250), alpha=0.95, blur=0.3)
        paint_ellipse(layer, px - 0.8, 864.5, 1.0, 1.0, color=(255, 255, 255), alpha=1.0)
    # Delicate shoulder highlights.
    paint_tapered_stroke(layer, cubic((264, 806), (248, 878), (236, 962), (226, 1040), 20),
                         (14, 2), (246, 252, 255, 255), alpha=0.30, blur=6, clip_mask=full_mask)
    paint_tapered_stroke(layer, cubic((760, 806), (776, 878), (788, 962), (798, 1040), 20),
                         (14, 2), (246, 252, 255, 255), alpha=0.28, blur=6, clip_mask=full_mask)
    return layer


def build_dupatta():
    layer = new_layer()
    # Sheer organza dupatta flowing from her left shoulder (viewer right) across the bodice.
    drape = path(
        (696, 716),
        [
            ("c", (748, 786), (764, 904), (738, 1030)),
            ("c", (716, 1134), (672, 1218), (620, 1280)),
            ("l", (402, 1280)),
            ("c", (456, 1196), (510, 1092), (538, 984)),
            ("c", (566, 872), (566, 782), (540, 736)),
            ("c", (578, 704), (646, 696), (696, 716)),
        ],
        n=34,
    )
    paint_polygon(layer, drape, gradient=((244, 251, 255, 198), (168, 211, 245, 128)), vertical=True)
    d_mask, db = mask_polygon(drape)
    full_mask = Image.new("L", (SW, SH), 0)
    full_mask.paste(d_mask, db)
    # Organza folds / shadow channels.
    for pts_w, col, alpha, blur in [
        ([(620, 748), (590, 900), (566, 1060), (502, 1240)], (62, 108, 168), 0.30, 9),
        ([(684, 756), (654, 910), (622, 1078), (556, 1250)], (255, 255, 255), 0.38, 8),
        ([(726, 808), (698, 956), (660, 1110), (600, 1262)], (68, 116, 176), 0.24, 7),
        ([(576, 800), (554, 920), (520, 1040), (462, 1210)], (255, 255, 255), 0.28, 10),
    ]:
        paint_tapered_stroke(layer, cubic(*pts_w, 26), (24, 8), col + (255,), alpha=alpha, blur=blur, clip_mask=full_mask)
    # Zari border along the outer flowing edge.
    border = path(
        (696, 720),
        [
            ("c", (746, 792), (760, 906), (734, 1032)),
            ("c", (712, 1136), (668, 1218), (618, 1276)),
        ],
        n=30,
    )
    paint_stroke(layer, border, (74, 121, 181, 255), width=8.0, alpha=0.40, blur=1.5)
    paint_stroke(layer, border, (236, 246, 255, 255), width=3.2, alpha=0.92)
    for i in range(5, len(border) - 4, 8):
        x, y = border[i]
        paint_ellipse(layer, x, y, 2.0, 2.0, color=(255, 255, 255), alpha=0.95)
    # Subtle inner border line.
    inner = path((650, 744), [("c", (694, 812), (706, 920), (684, 1038)), ("c", (664, 1128), (628, 1206), (582, 1262))], 24)
    paint_stroke(layer, inner, (228, 243, 255, 255), width=1.3, alpha=0.50)
    return layer


# ---------------------------------------------------------------------------
# Head base — face, ears, nose, shading
# ---------------------------------------------------------------------------

def build_head():
    layer = new_layer()
    # Ears behind face edge.
    for sign, ex in ((-1, 370), (1, 654)):
        ear = path(
            (ex, 382),
            [
                ("c", (ex + sign * 20, 380), (ex + sign * 30, 414), (ex + sign * 24, 454)),
                ("c", (ex + sign * 18, 488), (ex + sign * 4, 500), (ex - sign * 4, 488)),
                ("c", (ex - sign * 12, 456), (ex - sign * 12, 406), (ex, 382)),
            ],
            n=22,
        )
        paint_polygon(layer, ear, gradient=((229, 169, 133, 255), (186, 119, 89, 255)), vertical=True)
        paint_ellipse(layer, ex + sign * 10, 438, 8, 28, color=(139, 81, 61), alpha=0.38, blur=5)

    # Face base shape.
    paint_polygon(
        layer, FACE_OUTLINE,
        gradient=((246, 202, 172, 255), (204, 143, 110, 255)),
        vertical=True,
    )
    face_mask, fb = mask_polygon(FACE_OUTLINE)
    full_mask = Image.new("L", (SW, SH), 0)
    full_mask.paste(face_mask, fb)

    # Soft facial contour shading (cheek sides, temples, jaw) for 3D form.
    paint_tapered_stroke(layer, FACE_LEFT_CONTOUR, (19, 11), (141, 83, 63, 255), alpha=0.34, blur=10, clip_mask=full_mask)
    paint_tapered_stroke(layer, FACE_RIGHT_CONTOUR, (19, 11), (141, 83, 63, 255), alpha=0.38, blur=10, clip_mask=full_mask)
    # Chin/jaw underside warmth.
    paint_ellipse(layer, 512, 606, 76, 24, color=(157, 94, 72), alpha=0.30, blur=12, rot=0)
    # Forehead and cheekbone highlights.
    paint_ellipse(layer, 512, 306, 96, 56, color=(255, 232, 211), alpha=0.42, blur=24)
    paint_ellipse(layer, 432, 486, 54, 34, color=(255, 223, 196), alpha=0.30, blur=18, rot=-14)
    paint_ellipse(layer, 592, 486, 54, 34, color=(255, 223, 196), alpha=0.28, blur=18, rot=14)
    # Soft cheeks shading / blush base (subtle, dynamic blush added at runtime).
    paint_ellipse(layer, 420, 512, 44, 28, color=(209, 118, 112), alpha=0.10, blur=16)
    paint_ellipse(layer, 604, 512, 44, 28, color=(209, 118, 112), alpha=0.10, blur=16)
    # Eye socket shading + under-eye softness.
    for ex in (443, 581):
        paint_ellipse(layer, ex, 412, 60, 32, color=(175, 111, 88), alpha=0.25, blur=13)
        paint_ellipse(layer, ex, 463, 44, 14, color=(199, 131, 104), alpha=0.14, blur=9)
    # Nose shadow plane (subtle, sculpted — no hard outline).
    paint_tapered_stroke(layer, cubic((500, 398), (496, 438), (490, 474), (486, 498), 24),
                         (11, 8), (158, 96, 75, 255), alpha=0.22, blur=6, clip_mask=full_mask)
    paint_tapered_stroke(layer, cubic((524, 398), (528, 438), (534, 474), (538, 498), 24),
                         (11, 8), (158, 96, 75, 255), alpha=0.20, blur=6, clip_mask=full_mask)
    # Nose bridge highlight & tip highlight.
    paint_tapered_stroke(layer, cubic((512, 402), (511, 438), (512, 470), (512, 490), 20),
                         (5, 7), (255, 231, 207, 255), alpha=0.42, blur=4, clip_mask=full_mask)
    paint_ellipse(layer, 512, 500, 13, 9, color=(255, 229, 204), alpha=0.48, blur=5)
    # Nostril wings + nostrils.
    paint_ellipse(layer, 512, 507, 23, 7, color=(163, 101, 79), alpha=0.17, blur=6)
    for nx, sign in ((498, -1), (526, 1)):
        paint_tapered_stroke(
            layer,
            cubic((nx - sign * 3, 502), (nx + sign * 1, 499.6), (nx + sign * 6.5, 501), (nx + sign * 8.5, 506), 16),
            (2.4, 0.8), (139, 82, 63, 255), alpha=0.42, blur=1.3, clip_mask=full_mask,
        )
    # Philtrum subtle shadows and chin highlight.
    paint_ellipse(layer, 506, 528, 3.0, 12, color=(168, 104, 81), alpha=0.18, blur=4)
    paint_ellipse(layer, 518, 528, 3.0, 12, color=(168, 104, 81), alpha=0.14, blur=4)
    paint_ellipse(layer, 512, 594, 24, 16, color=(255, 224, 196), alpha=0.28, blur=8)
    # Subtle highlight on cupid's bow area (lips themselves are separate layers).
    paint_ellipse(layer, 512, 536, 26, 5, color=(255, 220, 196), alpha=0.16, blur=3)
    # Elegant sapphire bindi (DREAM identity) with a silver rim and soft highlight.
    paint_ellipse(layer, 512, 354, 6.0, 7.2, color=(232, 244, 255, 255), alpha=0.72, blur=0.45)
    paint_ellipse(layer, 512, 354, 4.6, 5.9, gradient=((92, 164, 236, 255), (24, 64, 134, 255)), vertical=True)
    paint_ellipse(layer, 510.4, 351.8, 1.5, 1.7, color=(226, 245, 255, 255), alpha=0.88, blur=0.2)
    # Hairline soft shadow cast by front hair.
    paint_tapered_stroke(layer, path((346, 300), [("c", (398, 236), (482, 212), (566, 220)), ("c", (620, 226), (662, 256), (682, 306))], 30),
                         (24, 14), (116, 66, 52, 255), alpha=0.24, blur=12, clip_mask=full_mask)
    return layer


# ---------------------------------------------------------------------------
# Hair front — layered fringe + face-framing locks
# ---------------------------------------------------------------------------

def build_hair_front():
    layer = new_layer()

    # Left face-framing lock flowing from temple to shoulder with a soft wave.
    left_lock = path(
        (356, 214),
        [
            ("c", (306, 300), (288, 420), (304, 548)),
            ("c", (320, 646), (344, 744), (340, 858)),
            ("c", (336, 936), (358, 1006), (402, 1056)),
            ("c", (420, 994), (414, 906), (402, 814)),
            ("c", (390, 714), (378, 618), (388, 524)),
            ("c", (398, 428), (424, 342), (454, 270)),
            ("c", (430, 232), (392, 214), (356, 214)),
        ],
        n=38,
    )

    # Right face-framing lock: slimmer S-wave that ends softly on the shoulder.
    right_lock = path(
        (646, 206),
        [
            ("c", (696, 292), (724, 432), (716, 536)),
            ("c", (708, 644), (722, 744), (716, 850)),
            ("c", (710, 948), (676, 1032), (622, 1080)),
            ("c", (652, 1004), (646, 916), (638, 824)),
            ("c", (628, 724), (646, 648), (642, 558)),
            ("c", (638, 454), (622, 356), (590, 284)),
            ("c", (604, 234), (624, 210), (646, 206)),
        ],
        n=40,
    )
    # Draw locks under crown + bang so their root seams disappear naturally.
    paint_polygon(layer, left_lock, gradient=((58, 39, 47, 255), (18, 13, 22, 255)), vertical=True)
    paint_polygon(layer, right_lock, gradient=((60, 40, 48, 255), (18, 13, 22, 255)), vertical=True)

    # Smooth crown covering the top of the head with a soft oval hairline.
    crown = path(
        (512, 96),
        [
            ("c", (418, 94), (326, 132), (280, 214)),
            ("c", (250, 272), (244, 346), (264, 414)),
            ("c", (288, 388), (320, 358), (356, 334)),
            ("c", (398, 306), (448, 290), (492, 280)),
            ("c", (546, 272), (602, 282), (640, 314)),
            ("c", (666, 336), (690, 372), (712, 414)),
            ("c", (738, 342), (748, 266), (716, 204)),
            ("c", (672, 128), (590, 94), (512, 96)),
        ],
        n=42,
    )
    paint_polygon(layer, crown, gradient=((54, 37, 45, 255), (18, 13, 22, 255)), vertical=True)

    # Side-swept fringe from a natural part, softening the upper-left forehead.
    bang = path(
        (548, 112),
        [
            ("c", (480, 124), (402, 158), (350, 216)),
            ("c", (314, 258), (300, 318), (322, 376)),
            ("c", (350, 352), (386, 326), (428, 302)),
            ("c", (472, 276), (518, 252), (558, 232)),
            ("c", (568, 196), (562, 150), (548, 112)),
        ],
        n=36,
    )
    paint_polygon(layer, bang, gradient=((62, 42, 50, 255), (22, 15, 25, 255)), vertical=True)

    # Combined front-hair mask for highlights/strands.
    mask = Image.new("L", (SW, SH), 0)
    for poly in (crown, bang, left_lock, right_lock):
        m, b = mask_polygon(poly)
        mask.paste(Image.new("L", (b[2] - b[0], b[3] - b[1]), 255), b, m)

    # Soft crown sheen (cool-warm balance, never plastic).
    sheen = path(
        (452, 138),
        [
            ("c", (392, 160), (340, 212), (318, 286)),
            ("c", (352, 238), (404, 198), (470, 176)),
            ("c", (526, 158), (586, 164), (636, 196)),
            ("c", (588, 140), (512, 124), (452, 138)),
        ],
        n=28,
    )
    paint_polygon(layer, sheen, color=(176, 135, 139, 255), alpha=0.24, blur=9, box=bbox_of(sheen, 12))

    # Chestnut strand groups: crown sweep, bang sweep and both face-framing locks.
    sweep_strands = [
        ((482, 126), (414, 156), (354, 226), (312, 330), 2.0, (140, 95, 91), 0.32),
        ((498, 140), (444, 170), (394, 236), (350, 330), 1.5, (118, 79, 80), 0.34),
        ((524, 150), (470, 182), (428, 236), (390, 300), 1.2, (158, 113, 109), 0.25),
        ((562, 136), (618, 158), (664, 218), (686, 306), 1.8, (128, 86, 88), 0.32),
        ((588, 154), (634, 184), (664, 246), (680, 326), 1.3, (148, 104, 103), 0.25),
        ((374, 352), (350, 500), (364, 664), (388, 840), 2.0, (130, 88, 87), 0.36),
        ((356, 420), (336, 580), (350, 752), (372, 920), 1.4, (100, 66, 72), 0.27),
        ((372, 800), (370, 896), (386, 982), (404, 1028), 1.4, (146, 101, 98), 0.24),
        ((668, 346), (692, 492), (674, 652), (646, 812), 2.0, (142, 97, 95), 0.38),
        ((696, 404), (712, 560), (696, 728), (666, 880), 1.4, (106, 71, 78), 0.27),
        ((666, 780), (658, 880), (640, 962), (616, 1010), 1.3, (146, 101, 98), 0.24),
        ((548, 124), (512, 150), (474, 186), (446, 232), 1.6, (160, 115, 111), 0.24),
    ]
    for p0, p1, p2, p3, width, col, alpha in sweep_strands:
        paint_tapered_stroke(layer, cubic(p0, p1, p2, p3, 28), (width, 0.4), col + (255,), alpha=alpha, clip_mask=mask)

    # Fine flyaway wisps near temples and shoulders.
    wisps = [
        ((344, 246), (310, 300), (294, 372), (288, 446)),
        ((364, 560), (344, 680), (344, 796), (362, 906)),
        ((392, 842), (386, 916), (402, 980), (430, 1022)),
        ((676, 270), (712, 344), (730, 430), (736, 512)),
        ((704, 560), (730, 688), (734, 808), (712, 916)),
        ((648, 948), (632, 1010), (598, 1058), (560, 1082)),
    ]
    for p0, p1, p2, p3 in wisps:
        paint_tapered_stroke(layer, cubic(p0, p1, p2, p3, 26), (2.0, 0.3), (34, 23, 33, 255), alpha=0.74)

    # Cool blue rim light on right side lock (subtle DREAM identity).
    paint_tapered_stroke(layer, cubic((696, 330), (724, 470), (720, 650), (696, 840), 26),
                         (4.6, 0.8), HAIR_BLUE_RIM + (255,), alpha=0.28, blur=2.5, clip_mask=mask)

    # Soft baby-hair wisps across the hairline so the fringe never reads as a hard cap.
    baby_hairs = [
        ((330, 370), (342, 338), (368, 312), (402, 292)),
        ((360, 326), (390, 300), (428, 278), (470, 262)),
        ((412, 290), (450, 272), (492, 260), (530, 254)),
        ((594, 282), (620, 296), (644, 316), (662, 342)),
        ((566, 272), (604, 280), (636, 298), (658, 320)),
        ((322, 420), (310, 386), (312, 350), (330, 316)),
        ((700, 372), (716, 398), (720, 424), (714, 450)),
    ]
    for p0, p1, p2, p3 in baby_hairs:
        paint_tapered_stroke(layer, cubic(p0, p1, p2, p3, 22), (1.0, 0.22), (47, 31, 38, 255), alpha=0.50)

    # Delicate loose tendrils on the shoulders for a hand-illustrated finish.
    tendrils = [
        ((330, 890), (306, 948), (302, 1012), (322, 1068)),
        ((700, 880), (728, 944), (724, 1012), (704, 1064)),
    ]
    for p0, p1, p2, p3 in tendrils:
        paint_tapered_stroke(layer, cubic(p0, p1, p2, p3, 24), (2.2, 0.35), (37, 25, 35, 255), alpha=0.82)
    return layer


# ---------------------------------------------------------------------------
# Eyes
# ---------------------------------------------------------------------------

def eye_shape_points(cx, cy, mirror=False, open_scale=1.0, narrow=0.0):
    """Almond eye outline in design space. Local +x = outer corner for both eyes."""
    outer_x = 40
    inner_x = 39
    top = 12.4 * open_scale * (1 - narrow * 0.35)
    bottom = 7.2 * open_scale * (1 + narrow * 0.15)
    def X(x):
        return cx + (-x if not mirror else x)
    pts = path(
        (X(outer_x), cy + 3),
        [
            ("c", (X(20), cy - top * 0.95), (X(-18), cy - top), (X(-inner_x), cy - 4)),
            ("c", (X(-24), cy + bottom * 0.72), (X(10), cy + bottom), (X(outer_x), cy + 3)),
        ],
        n=30,
    )
    return pts


def eye_inner_path(cx, cy, mirror=False, open_scale=1.0):
    # Inner sclera pink tear duct region near the inner corner (-x local).
    X = (lambda x: cx + (-x if not mirror else x))
    return path((X(-39), cy + 3), [("c", (X(-32), cy - 1), (X(-28), cy + 1), (X(-25), cy + 4)), ("c", (X(-30), cy + 6), (X(-35), cy + 5), (X(-39), cy + 3))], n=14)


def draw_eye(layer, cx, cy, mirror=False, style="open", gaze_x=0.0, gaze_y=0.0):
    """Draw one eye. Local +x always points to the outer corner; gaze_x/gaze_y are screen-space offsets."""
    X = (lambda x: cx + (-x if not mirror else x))
    y = cy
    if style in ("open", "wide", "half"):
        open_scale = {"open": 1.0, "wide": 1.16, "half": 0.46}[style]
        outline = eye_shape_points(cx, cy, mirror=mirror, open_scale=open_scale)
        # Eye socket crease (lowers with a half-closed lid).
        crease_drop = 0 if style != "half" else 7
        crease = path((X(43), y - 10 + crease_drop), [("c", (X(22), y - 29 + crease_drop), (X(-20), y - 29 + crease_drop), (X(-45), y - 12 + crease_drop))], 30)
        paint_tapered_stroke(layer, crease, (3.4, 0.8), (166, 103, 82, 255), alpha=0.25, blur=2.2)
        # Sclera base.
        m, b = mask_polygon(outline)
        composite_mask(layer, m, b, gradient=((229, 207, 194, 255), (252, 245, 238, 255)), vertical=True)
        sclera_layer = new_layer()
        composite_mask(sclera_layer, m, b, gradient=((223, 197, 184, 255), (252, 246, 240, 255)), vertical=True)
        # Soft inner-corner tear duct.
        paint_polygon(sclera_layer, eye_inner_path(cx, cy, mirror), color=(231, 172, 166, 255), alpha=0.50, blur=1.5)
        # Iris — shifts with real gaze direction while staying clipped inside the sclera.
        iris_cx = cx + gaze_x
        iris_cy = y + gaze_y
        iris_r = 13.0 if style == "open" else (13.8 if style == "wide" else 12.4)
        iris_layer = new_layer()
        paint_ellipse(iris_layer, iris_cx, iris_cy, iris_r, iris_r, color=IRIS_OUTER)
        paint_ellipse(iris_layer, iris_cx, iris_cy, iris_r - 1.2, iris_r - 1.2, gradient=(IRIS_OUTER, IRIS_MID), vertical=True)
        paint_ellipse(iris_layer, iris_cx, iris_cy + 0.6, iris_r - 3.4, iris_r - 3.5, gradient=(IRIS_INNER, IRIS_MID), vertical=True)
        # Warm amber inner ring.
        paint_ellipse(iris_layer, iris_cx, iris_cy + 1.2, iris_r * 0.50, iris_r * 0.46, color=(185, 124, 72, 255), alpha=0.42, blur=1.2)
        # Dark limbal ring.
        for ang in range(0, 360, 20):
            a = math.radians(ang)
            px, py = iris_cx + math.cos(a) * (iris_r - 0.8), iris_cy + math.sin(a) * (iris_r - 0.8)
            paint_ellipse(iris_layer, px, py, 1.0, 1.0, color=(20, 11, 9, 255), alpha=0.60, blur=0.35)
        # Pupil (contracts slightly in surprise/wide eyes).
        pupil_r = 4.7 if style == "open" else (4.1 if style == "wide" else 4.5)
        paint_ellipse(iris_layer, iris_cx, iris_cy, pupil_r, pupil_r, color=(12, 7, 7, 255))
        # Catchlights: main upper-left soft window + small lower-right cool reflection.
        paint_ellipse(iris_layer, iris_cx - 3.9, iris_cy - 4.6, 2.9, 2.4, color=(255, 255, 255, 255), alpha=0.95, blur=0.25)
        paint_ellipse(iris_layer, iris_cx - 4.6, iris_cy - 5.5, 1.2, 1.0, color=(255, 255, 255, 255), alpha=0.98, blur=0.1)
        paint_ellipse(iris_layer, iris_cx + 4.0, iris_cy + 3.7, 1.3, 1.0, color=(186, 222, 252, 255), alpha=0.72, blur=0.25)
        # Clip iris onto sclera alpha.
        sclera_alpha = sclera_layer.getchannel("A")
        ia = iris_layer.getchannel("A")
        iris_layer.putalpha(ImageChops.multiply(ia, sclera_alpha))
        sclera_layer.alpha_composite(iris_layer)
        # Upper lid cast shadow across top of sclera/iris.
        lid_shadow_pts = path((X(43), y - 9), [("c", (X(16), y - 27 * open_scale), (X(-18), y - 26 * open_scale), (X(-45), y - 9)), ("l", (X(-43), y - 2)), ("c", (X(-16), y - 17 * open_scale), (X(18), y - 18 * open_scale), (X(41), y - 2))], 28)
        paint_polygon(sclera_layer, lid_shadow_pts, color=(92, 49, 38, 255), alpha=0.30, blur=3)
        # Clip everything to the almond outline.
        sclera_mask_full = Image.new("L", (SW, SH), 0)
        sclera_mask_full.paste(m, b)
        sclera_layer.putalpha(ImageChops.multiply(sclera_layer.getchannel("A"), sclera_mask_full))
        layer.alpha_composite(sclera_layer)
        # Lower lash/lid line.
        lower = path((X(39), y + 3.5), [("c", (X(18), y + 11.6 * open_scale), (X(-18), y + 11.6 * open_scale), (X(-40), y - 1))], 28)
        paint_tapered_stroke(layer, lower, (1.1, 2.0), (84, 54, 51, 255), alpha=0.62, blur=0.45)
        # Upper lash line: thin at inner corner, thick and winged at the outer corner.
        upper = path((X(-39), y + 3), [
            ("c", (X(-20), y - 17.5 * open_scale), (X(14), y - 19.2 * open_scale), (X(40), y - 4)),
            ("c", (X(44), y - 2.4), (X(47), y - 4), (X(49), y - 7.4)),
        ], 32)
        paint_tapered_stroke(layer, upper, (1.15, 2.15), (40, 25, 26, 255), alpha=0.94, blur=0.3)
        # Individual upper lashes, clustered toward the outer corner.
        lash_specs = [
            (36, -4, 42, -9, 1.8), (30, -7, 37, -13, 1.6), (23, -10, 29, -16, 1.4),
            (15, -12, 19, -17, 1.15), (6, -13, 8, -16, 0.85),
        ]
        ls = max(0.65, open_scale)
        for ox, oy, tx, ty, w in lash_specs:
            pts = cubic((X(ox), y + oy * ls), (X(ox * 0.92 + tx * 0.08), y + oy * ls - 2.2), (X(tx * 0.86 + ox * 0.14), y + ty * ls + 1.6), (X(tx), y + ty * ls), 12)
            paint_tapered_stroke(layer, pts, (w, 0.28), (39, 24, 26, 255), alpha=0.86)
        # Lower lashes — tiny, sparse and delicate near the outer half.
        for ox, oy, tx, ty in [(33, 6, 38, 9.4), (24, 9, 27, 12.8), (14, 10.4, 16, 13.4)]:
            pts = cubic((X(ox), y + oy * ls), (X(ox), y + oy * ls + 1.5), (X(tx), y + ty * ls - 1.5), (X(tx), y + ty * ls), 10)
            paint_tapered_stroke(layer, pts, (0.85, 0.18), (64, 42, 42, 255), alpha=0.48)
        # Tiny soft eyelid highlight just under brow/on lid.
        paint_tapered_stroke(layer, path((X(-36), y - 9), [("c", (X(-16), y - 20 * open_scale), (X(10), y - 22 * open_scale), (X(34), y - 13 * open_scale))], 20),
                             (1, 3), (255, 230, 208, 255), alpha=0.24, blur=2.2)
    elif style == "closed":
        # Relaxed closed eye: skin-toned lid + gentle downward lash line.
        crease = path((X(43), y - 10), [("c", (X(22), y - 27), (X(-20), y - 27), (X(-45), y - 11))], 30)
        paint_tapered_stroke(layer, crease, (3.2, 0.8), (169, 105, 84, 255), alpha=0.29, blur=2.2)
        lid_shade = path((X(40), y - 1), [("c", (X(16), y - 12.5), (X(-18), y - 12), (X(-43), y - 2)), ("c", (X(-16), y + 6), (X(16), y + 7), (X(40), y - 1))], 28)
        paint_polygon(layer, lid_shade, color=(209, 146, 114, 255), alpha=0.20, blur=3)
        lash = path((X(-39), y + 2), [("c", (X(-16), y + 8.6), (X(20), y + 8.4), (X(40), y - 0.4)), ("c", (X(44), y - 1.4), (X(46), y - 3.2), (X(48.5), y - 6.6))], 32)
        paint_tapered_stroke(layer, lash, (1.0, 2.15), (40, 25, 26, 255), alpha=0.93, blur=0.3)
        for ox, oy, tx, ty, w in [(40, -2, 46, -7, 1.8), (33, 1.5, 40, 5.5, 1.5), (23, 4, 28, 8, 1.15), (12, 5, 14.5, 8.6, 0.85)]:
            pts = cubic((X(ox), y + oy), (X(ox), y + oy + 1.2), (X(tx), y + ty - 1), (X(tx), y + ty), 10)
            paint_tapered_stroke(layer, pts, (w, 0.25), (44, 28, 30, 255), alpha=0.80)
    elif style == "smile":
        # Happy/laughing closed crescent eyes (smiling eyes) with raised lower lid.
        lower_raise = path((X(-43), y - 1), [("c", (X(-18), y - 11.5), (X(16), y - 11.5), (X(40), y + 0))], 28)
        paint_tapered_stroke(layer, lower_raise, (1.3, 3.2), (43, 26, 27, 255), alpha=0.92, blur=0.25)
        lower_fold = path((X(-36), y + 3), [("c", (X(-16), y + 10), (X(14), y + 10), (X(36), y + 4))], 26)
        paint_tapered_stroke(layer, lower_fold, (0.8, 2.4), (150, 89, 70, 255), alpha=0.42, blur=1.3)
        crease = path((X(43), y - 10), [("c", (X(22), y - 26), (X(-20), y - 26), (X(-45), y - 11))], 26)
        paint_tapered_stroke(layer, crease, (3.0, 0.8), (172, 107, 86, 255), alpha=0.27, blur=2.2)
        for ox, oy, tx, ty, w in [(37, -2, 42, -7, 1.6), (29, -6.5, 34, -11.5, 1.35), (19, -9, 22, -13.5, 1.0), (8, -10, 9, -13.5, 0.75)]:
            pts = cubic((X(ox), y + oy), (X(ox), y + oy - 1.5), (X(tx), y + ty + 1), (X(tx), y + ty), 10)
            paint_tapered_stroke(layer, pts, (w, 0.2), (42, 27, 29, 255), alpha=0.78)
        # Soft under-eye smile fullness.
        paint_ellipse(layer, X(0), y + 14, 30, 5, color=(250, 207, 180, 255), alpha=0.28, blur=3)


def build_eyes_variant(style="open", gaze_x=0.0, gaze_y=0.0):
    layer = new_layer()
    draw_eye(layer, EYE_L[0], EYE_L[1], mirror=False, style=style, gaze_x=gaze_x, gaze_y=gaze_y)
    draw_eye(layer, EYE_R[0], EYE_R[1], mirror=True, style=style, gaze_x=gaze_x, gaze_y=gaze_y)
    return layer


def build_eyes():
    return build_eyes_variant("open", 0.0, 0.0)


def build_eyes_open_left():
    return build_eyes_variant("open", -3.2, 0.3)


def build_eyes_open_right():
    return build_eyes_variant("open", 3.2, 0.3)


def build_eyes_open_up():
    return build_eyes_variant("open", -0.4, -2.4)


def build_eyes_open_down():
    return build_eyes_variant("open", 0.4, 2.2)


def build_eyes_half():
    return build_eyes_variant("half", 0.0, 0.0)


def build_eyes_closed():
    return build_eyes_variant("closed", 0.0, 0.0)


def build_eyes_smile():
    return build_eyes_variant("smile", 0.0, 0.0)


def build_eyes_wide():
    return build_eyes_variant("wide", 0.0, 0.0)


# ---------------------------------------------------------------------------
# Eyebrows
# ---------------------------------------------------------------------------

def draw_brow(layer, cx, cy, mirror=False, width=1.0):
    # Inner end near face center, tail toward temple.
    X = (lambda x: cx + (-x if not mirror else x))
    top = path(
        (X(48), cy + 8),
        [
            ("c", (X(30), cy - 8), (X(2), cy - 13.5), (X(-30), cy - 10)),
            ("c", (X(-42), cy - 7.5), (X(-50), cy - 2), (X(-55), cy + 5)),
        ],
        n=34,
    )
    bottom = path(
        (X(-55), cy + 5),
        [
            ("c", (X(-44), cy + 1), (X(-30), cy - 3.6), (X(-10), cy - 4.4)),
            ("c", (X(14), cy - 4.2), (X(34), cy + 2.2), (X(48), cy + 8)),
        ],
        n=34,
    )
    poly = top + bottom
    paint_polygon(layer, poly, gradient=((68, 46, 43, 255), (38, 25, 25, 255)), vertical=True, alpha=0.88, blur=0.45)
    # Fine brow hair strokes lighter toward inner/front.
    for i in range(18):
        t = i / 17
        bx = lerp(X(42), X(-48), t)
        by = lerp(cy + 3, cy - 2, t) - math.sin(t * math.pi) * 5
        dx = -10 if not mirror else 10
        pts = cubic((bx, by), (bx + dx * 0.2, by - 4), (bx + dx * 0.7, by - 1), (bx + dx, by + 2), 8)
        paint_tapered_stroke(layer, pts, (1.05, 0.22), (126, 90, 78, 255), alpha=0.26)
    # Soft under-brow highlight.
    paint_tapered_stroke(layer, path((X(40), cy + 11), [("c", (X(12), cy + 1), (X(-20), cy - 1), (X(-48), cy + 8))], 24),
                         (3.0, 0.8), (255, 229, 205, 255), alpha=0.26, blur=2.4)


def build_brow_left():
    layer = new_layer()
    draw_brow(layer, BROW_L_C[0], BROW_L_C[1], mirror=False)
    return layer


def build_brow_right():
    layer = new_layer()
    draw_brow(layer, BROW_R_C[0], BROW_R_C[1], mirror=True)
    return layer


# ---------------------------------------------------------------------------
# Mouths — expression targets + speaking visemes
# ---------------------------------------------------------------------------

def lip_shape(cx, cy, width=1.0, corner_lift=0.0, upper=1.0, lower=1.0, open_h=0.0, open_w=1.0, roundness=0.0, teeth=False):
    """Return (outer_lips_poly, cavity_poly, upper_poly, lower_poly, highlight_pts) in design space."""
    w = 92 * width
    cx = cx
    cy = cy
    lift = corner_lift
    # Corner points (corners shift up/down; negative lift = corners up = smile)
    lc = (cx - w / 2, cy - lift)
    rc = (cx + w / 2, cy - lift)
    # Upper lip top curves: cupid's bow
    cup_y = cy - (8.0 * upper + open_h * 0.15)
    if open_h <= 0.5:
        # closed lips
        top_path = path(lc, [
            ("c", (cx - w * 0.30, cy - 4.2 * upper - lift * 0.4), (cx - w * 0.13, cup_y), (cx - 5, cup_y + 0.8)),
            ("q", (cx, cup_y + 2.4), (cx + 5, cup_y + 0.8)),
            ("c", (cx + w * 0.13, cup_y), (cx + w * 0.30, cy - 4.2 * upper - lift * 0.4), rc),
            ("c", (cx + w * 0.29, cy + 1.2 + lift * 0.2), (cx + w * 0.12, cy + 2.6 + lift * 0.1), (cx, cy + 2.2)),
            ("c", (cx - w * 0.12, cy + 2.6 + lift * 0.1), (cx - w * 0.29, cy + 1.2 + lift * 0.2), lc),
        ], 24)
        outer = top_path
        # Upper lip section (above mouth line) & lower lip section.
        upper_poly = path(lc, [
            ("c", (cx - w * 0.30, cy - 4.2 * upper - lift * 0.4), (cx - w * 0.13, cup_y), (cx - 5, cup_y + 0.8)),
            ("q", (cx, cup_y + 2.4), (cx + 5, cup_y + 0.8)),
            ("c", (cx + w * 0.13, cup_y), (cx + w * 0.30, cy - 4.2 * upper - lift * 0.4), rc),
            ("c", (cx + w * 0.22, cy - 0.5), (cx + 8, cy + 0.4), (cx, cy + 0.2)),
            ("c", (cx - 8, cy + 0.4), (cx - w * 0.22, cy - 0.5), lc),
        ], 20)
        lower_poly = path(lc, [
            ("c", (cx - w * 0.22, cy + 0.8), (cx - 8, cy + 1.0), (cx, cy + 0.8)),
            ("c", (cx + 8, cy + 1.0), (cx + w * 0.22, cy + 0.8), rc),
            ("c", (cx + w * 0.30, cy + 5.0 * lower - lift * 0.4), (cx + w * 0.14, cy + 12.5 * lower), (cx, cy + 13.0 * lower)),
            ("c", (cx - w * 0.14, cy + 12.5 * lower), (cx - w * 0.30, cy + 5.0 * lower - lift * 0.4), lc),
        ], 24)
        return outer, None, upper_poly, lower_poly
    # Open mouth: inner cavity + lips around it.
    oh = open_h
    ow = w * open_w
    half_cav = max(4.0, ow * 0.36 * (1.0 - roundness * 0.25))
    cav_top_y = cy - oh * (0.30 if teeth else 0.42) - lift * 0.3
    cav_bot_y = cy + oh * 0.58 - lift * 0.25
    if roundness > 0.45:
        # Rounded O mouth
        cavity = path((cx, cav_top_y), [
            ("c", (cx + half_cav * 0.8, cav_top_y), (cx + half_cav, cy - oh * 0.05), (cx + half_cav, cy + oh * 0.10)),
            ("c", (cx + half_cav, cy + oh * 0.42), (cx + half_cav * 0.6, cav_bot_y), (cx, cav_bot_y)),
            ("c", (cx - half_cav * 0.6, cav_bot_y), (cx - half_cav, cy + oh * 0.42), (cx - half_cav, cy + oh * 0.10)),
            ("c", (cx - half_cav, cy - oh * 0.05), (cx - half_cav * 0.8, cav_top_y), (cx, cav_top_y)),
        ], 28)
    else:
        cavity = path((cx - half_cav, cy - lift * 0.2), [
            ("c", (cx - half_cav * 0.55, cav_top_y - 2), (cx + half_cav * 0.55, cav_top_y - 2), (cx + half_cav, cy - lift * 0.2)),
            ("c", (cx + half_cav * 0.66, cy + oh * 0.35), (cx + half_cav * 0.30, cav_bot_y), (cx, cav_bot_y)),
            ("c", (cx - half_cav * 0.30, cav_bot_y), (cx - half_cav * 0.66, cy + oh * 0.35), (cx - half_cav, cy - lift * 0.2)),
        ], 28)
    # Outer lip silhouette.
    outer = path(lc, [
        ("c", (cx - w * 0.30, cy - 5.0 * upper - lift * 0.4), (cx - w * 0.14, cup_y), (cx - 5, cup_y + 0.6)),
        ("q", (cx, cup_y + 2.2), (cx + 5, cup_y + 0.6)),
        ("c", (cx + w * 0.14, cup_y), (cx + w * 0.30, cy - 5.0 * upper - lift * 0.4), rc),
        ("c", (cx + w * 0.34, cy + oh * 0.22 - lift * 0.2), (cx + w * 0.23, cy + 8.0 * lower + oh * 0.1), (cx + 8, cy + 12.0 * lower + oh * 0.28)),
        ("c", (cx + w * 0.05, cy + 13.5 * lower + oh * 0.30), (cx - w * 0.05, cy + 13.5 * lower + oh * 0.30), (cx - 8, cy + 12.0 * lower + oh * 0.28)),
        ("c", (cx - w * 0.23, cy + 8.0 * lower + oh * 0.1), (cx - w * 0.34, cy + oh * 0.22 - lift * 0.2), lc),
    ], 30)
    # Upper lip (between outer top edge and cavity top edge)
    upper_poly = path(lc, [
        ("c", (cx - w * 0.30, cy - 5.0 * upper - lift * 0.4), (cx - w * 0.14, cup_y), (cx - 5, cup_y + 0.6)),
        ("q", (cx, cup_y + 2.2), (cx + 5, cup_y + 0.6)),
        ("c", (cx + w * 0.14, cup_y), (cx + w * 0.30, cy - 5.0 * upper - lift * 0.4), rc),
        ("c", (cx + half_cav * 0.92, cy - lift * 0.2), (cx + half_cav * 0.55, cav_top_y - 0.6), (cx, cav_top_y - 0.6)),
        ("c", (cx - half_cav * 0.55, cav_top_y - 0.6), (cx - half_cav * 0.92, cy - lift * 0.2), lc),
    ], 26)
    # Lower lip
    lower_poly = path(lc, [
        ("c", (cx - half_cav * 0.92, cy - lift * 0.2), (cx - half_cav * 0.30, cav_bot_y + 0.4), (cx, cav_bot_y + 0.4)),
        ("c", (cx + half_cav * 0.30, cav_bot_y + 0.4), (cx + half_cav * 0.92, cy - lift * 0.2), rc),
        ("c", (cx + w * 0.34, cy + oh * 0.22 - lift * 0.2), (cx + w * 0.23, cy + 8.0 * lower + oh * 0.1), (cx + 8, cy + 12.0 * lower + oh * 0.28)),
        ("c", (cx + w * 0.05, cy + 13.5 * lower + oh * 0.30), (cx - w * 0.05, cy + 13.5 * lower + oh * 0.30), (cx - 8, cy + 12.0 * lower + oh * 0.28)),
        ("c", (cx - w * 0.23, cy + 8.0 * lower + oh * 0.1), (cx - w * 0.34, cy + oh * 0.22 - lift * 0.2), lc),
    ], 26)
    return outer, cavity, upper_poly, lower_poly


def draw_mouth(layer, name, width=1.0, corner_lift=0.0, upper=1.0, lower=1.0, open_h=0.0, open_w=1.0, roundness=0.0, teeth=False, tongue=False):
    cx, cy = MOUTH_C
    outer, cavity, upper_poly, lower_poly = lip_shape(cx, cy, width, corner_lift, upper, lower, open_h, open_w, roundness)
    if cavity is not None:
        # Inner mouth cavity.
        paint_polygon(layer, cavity, gradient=((73, 25, 35, 255), (39, 12, 19, 255)), vertical=True)
        # Tongue hint near bottom for open mouths.
        if tongue or open_h > 20:
            paint_ellipse(layer, cx, cy + open_h * 0.34, min(24, width * 22), max(6, open_h * 0.27), color=(177, 76, 86, 255), alpha=0.72, blur=1.5)
        if teeth:
            # Upper teeth row — soft ivory, clipped inside cavity.
            cav_mask, cb = mask_polygon(cavity)
            teeth_poly = path((cx - 30 * open_w, cy - open_h * 0.42), [
                ("c", (cx - 12, cy - open_h * 0.52), (cx + 12, cy - open_h * 0.52), (cx + 30 * open_w, cy - open_h * 0.42)),
                ("c", (cx + 22 * open_w, cy - open_h * 0.12), (cx + 8, cy - open_h * 0.05), (cx, cy - open_h * 0.06)),
                ("c", (cx - 8, cy - open_h * 0.05), (cx - 22 * open_w, cy - open_h * 0.12), (cx - 30 * open_w, cy - open_h * 0.42)),
            ], 18)
            tm, tb = mask_polygon(teeth_poly)
            clipped = ImageChops.multiply(tm, cav_mask.crop(tb))
            composite_mask(layer, clipped, tb, gradient=((248, 240, 226, 255), (222, 203, 188, 255)), vertical=True, alpha=0.96)
    # Soft lip shadow under lower lip.
    paint_ellipse(layer, cx, cy + 15.5 * lower + open_h * 0.15, 27 * width, 5.2, color=(155, 91, 71, 255), alpha=0.30, blur=4.5)
    # Lips shading.
    paint_polygon(layer, lower_poly, gradient=(LIP_BOTTOM, LIP_TOP), vertical=True)
    # Lower lip highlight (soft rounded sheen).
    paint_ellipse(layer, cx - 7, cy + 7.5 * lower + open_h * 0.16, 14 * width, 3.2, color=(255, 211, 212, 255), alpha=0.52, blur=2.2, rot=-4)
    paint_ellipse(layer, cx + 10, cy + 8.2 * lower + open_h * 0.16, 7 * width, 2.2, color=(255, 224, 224, 255), alpha=0.32, blur=1.8)
    paint_polygon(layer, upper_poly, gradient=(LIP_TOP, (149, 61, 77, 255)), vertical=True)
    # Cupid's bow soft highlight.
    paint_ellipse(layer, cx, cy - 7.8 * upper + 1.0, 8 * width, 1.6, color=(255, 198, 201, 255), alpha=0.28, blur=1.8)
    # Lip line / mouth opening edge.
    if cavity is None:
        paint_tapered_stroke(layer, path((cx - width * 40, cy - corner_lift), [("c", (cx - 18, cy + 1.2), (cx - 6, cy + 1.5), (cx, cy + 0.6)), ("c", (cx + 6, cy + 1.5), (cx + 18, cy + 1.2), (cx + width * 40, cy - corner_lift))], 24),
                             (1.4, 1.8), LIP_DARK, alpha=0.72, blur=0.35)
    else:
        # Dark rim around the opening where lip meets cavity.
        cav_outline = cavity
        paint_stroke(layer, cav_outline, (91, 30, 42, 255), width=1.7, alpha=0.65, blur=0.4)
    # Corner soft shadows (definition without harsh drawing).
    paint_ellipse(layer, cx - 40 * width, cy - corner_lift + 1.0, 3.4, 2.0, color=(94, 37, 50, 255), alpha=0.42, blur=1.1)
    paint_ellipse(layer, cx + 40 * width, cy - corner_lift + 1.0, 3.4, 2.0, color=(94, 37, 50, 255), alpha=0.42, blur=1.1)
    return outer


MOUTH_SPECS = {
    "mouth_neutral": dict(width=0.98, corner_lift=0.0, upper=0.98, lower=1.0, open_h=0.0),
    "mouth_smile": dict(width=1.05, corner_lift=3.0, upper=0.95, lower=1.03, open_h=0.0),
    "mouth_happy": dict(width=1.06, corner_lift=4.2, upper=0.95, lower=1.05, open_h=13.0, open_w=1.02, teeth=True),
    "mouth_laugh": dict(width=1.12, corner_lift=5.2, upper=0.92, lower=1.08, open_h=23.0, open_w=1.00, teeth=True, tongue=True),
    "mouth_surprised": dict(width=0.82, corner_lift=0.5, upper=1.12, lower=1.05, open_h=18.0, open_w=0.62, roundness=0.85),
    "mouth_concerned": dict(width=0.96, corner_lift=-2.8, upper=0.96, lower=0.94, open_h=0.0),
    "mouth_sad": dict(width=0.94, corner_lift=-4.0, upper=0.94, lower=0.92, open_h=0.0),
    "mouth_caring": dict(width=1.0, corner_lift=1.8, upper=0.98, lower=1.03, open_h=0.0),
    "mouth_romantic": dict(width=1.0, corner_lift=2.4, upper=0.98, lower=1.05, open_h=5.0, open_w=0.78, teeth=False),
    "mouth_rest": dict(width=0.98, corner_lift=0.0, upper=0.98, lower=1.0, open_h=0.0),
    "mouth_aa": dict(width=0.98, corner_lift=0.5, upper=0.92, lower=1.02, open_h=22.0, open_w=0.82, teeth=False, tongue=True),
    "mouth_ee": dict(width=1.10, corner_lift=2.5, upper=0.96, lower=0.96, open_h=10.0, open_w=1.12, teeth=True),
    "mouth_oo": dict(width=0.78, corner_lift=0.0, upper=1.05, lower=1.02, open_h=15.0, open_w=0.62, roundness=0.85),
    "mouth_mm": dict(width=0.96, corner_lift=0.4, upper=0.96, lower=1.0, open_h=0.0),
    "mouth_fv": dict(width=1.0, corner_lift=1.0, upper=0.96, lower=0.96, open_h=5.0, open_w=0.86, teeth=True),
    "mouth_ss": dict(width=1.06, corner_lift=2.2, upper=0.98, lower=0.98, open_h=7.0, open_w=1.0, teeth=True),
    "mouth_nn": dict(width=0.98, corner_lift=0.8, upper=1.0, lower=1.0, open_h=8.0, open_w=0.82, teeth=False),
}


def build_mouth(name):
    layer = new_layer()
    draw_mouth(layer, name, **MOUTH_SPECS[name])
    return layer


# ---------------------------------------------------------------------------
# Earrings
# ---------------------------------------------------------------------------

def build_earrings():
    layer = new_layer()
    for ex, ey, flip in ((366, 438, -1), (658, 438, 1)):
        # Silver jhumka bell with pearl drops and tiny sapphire accent.
        # Hook / stud
        paint_ellipse(layer, ex, ey, 4.6, 4.6, color=(236, 243, 250, 255), alpha=0.95)
        paint_ellipse(layer, ex - 1.2, ey - 1.4, 1.6, 1.6, color=(255, 255, 255), alpha=1.0)
        paint_ellipse(layer, ex, ey + 5, 2.4, 2.4, color=SAPPHIRE, alpha=0.85)
        # Jhumka dome (bell)
        bell = path((ex, ey + 8), [
            ("c", (ex - 2, ey + 8), (ex - 14, ey + 15), (ex - 15, ey + 30)),
            ("c", (ex - 6, ey + 34), (ex + 6, ey + 34), (ex + 15, ey + 30)),
            ("c", (ex + 14, ey + 15), (ex + 2, ey + 8), (ex, ey + 8)),
        ], 22)
        paint_polygon(layer, bell, gradient=((248, 251, 255, 255), (158, 184, 210, 255)), vertical=True)
        # Dome ridges.
        for dx in (-8, -3, 3, 8):
            paint_tapered_stroke(layer, cubic((ex + dx * 0.35, ey + 12), (ex + dx * 0.5, ey + 18), (ex + dx * 0.75, ey + 24), (ex + dx, ey + 31), 12),
                                 (1.1, 0.6), (87, 115, 146, 255), alpha=0.45)
        paint_ellipse(layer, ex - 5, ey + 16, 4.0, 2.2, color=(255, 255, 255), alpha=0.70, blur=1.2, rot=-30)
        # Pearl drops along the rim.
        for dx, dy, r in ((-12, 35, 2.6), (-6, 38, 2.9), (0, 39, 3.1), (6, 38, 2.9), (12, 35, 2.6)):
            paint_ellipse(layer, ex + dx, ey + dy, r, r * 1.15, color=PEARL, alpha=0.95, blur=0.25)
            paint_ellipse(layer, ex + dx - r * 0.3, ey + dy - r * 0.3, r * 0.35, r * 0.35, color=(255, 255, 255), alpha=1.0)
        # Soft glow behind earring.
    return layer


# ---------------------------------------------------------------------------
# Build all layers, export metadata, preview composites
# ---------------------------------------------------------------------------

def main():
    print("Rendering DREAM AI premium layered avatar...")
    builders = [
        ("hair_back", build_hair_back),
        ("body_skin", build_body_skin),
        ("outfit", build_outfit),
        ("dupatta", build_dupatta),
        ("head", build_head),
        ("eyes_open", build_eyes),
        ("eyes_open_left", build_eyes_open_left),
        ("eyes_open_right", build_eyes_open_right),
        ("eyes_open_up", build_eyes_open_up),
        ("eyes_open_down", build_eyes_open_down),
        ("eyes_half", build_eyes_half),
        ("eyes_closed", build_eyes_closed),
        ("eyes_smile", build_eyes_smile),
        ("eyes_wide", build_eyes_wide),
        ("brow_left", build_brow_left),
        ("brow_right", build_brow_right),
        ("hair_front", build_hair_front),
        ("earrings", build_earrings),
    ]
    for name, fn in builders:
        img = fn()
        meta, out = save_layer(name, img)
        LAYER_META[name] = meta

    # Mouth expression + viseme layers
    for name in MOUTH_SPECS:
        img = build_mouth(name)
        meta, out = save_layer(name, img)
        LAYER_META[name] = meta

    manifest = {
        "version": 2,
        "canvas": {"width": W, "height": H},
        "layers": LAYER_META,
    }
    (OUT_DIR / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    # Build a full composite preview at design resolution for visual QA.
    def load_layer(name):
        m = LAYER_META[name]
        im = Image.open(OUT_DIR / f"{name}.png").convert("RGBA")
        return im, m

    def make_preview(mood="neutral", mouth_name="mouth_neutral", eyes_name="eyes_open", brow_tilt=0.0, brow_lift=0.0, expression_blend=None, file_name="preview_neutral.png", bg=(242, 248, 255)):
        canvas = Image.new("RGBA", (W, H), bg + (255,))
        order = ["hair_back", "body_skin", "outfit", "dupatta", "head", eyes_name, "brow_left", "brow_right", mouth_name, "hair_front", "earrings"]
        for name in order:
            im, m = load_layer(name)
            if name == "brow_left" or name == "brow_right":
                # apply tiny preview brow transform around center
                cx = (m["x"] + m["w"] / 2)
                cy = (m["y"] + m["h"] / 2)
                if name == "brow_left":
                    deg = -brow_tilt
                else:
                    deg = brow_tilt
                im2 = im.rotate(deg, resample=Image.BICUBIC, center=(im.width / 2, im.height / 2))
                canvas.alpha_composite(im2, (int(round(m["x"])), int(round(m["y"] + brow_lift))))
            else:
                canvas.alpha_composite(im, (int(round(m["x"])), int(round(m["y"]))))
        canvas.save(PREVIEW_DIR / file_name)
        print("preview ->", PREVIEW_DIR / file_name)

    make_preview("neutral", "mouth_neutral", "eyes_open", file_name="preview_neutral.png")
    make_preview("happy", "mouth_smile", "eyes_open", 0.0, -1.0, file_name="preview_happy.png")
    make_preview("laugh", "mouth_laugh", "eyes_smile", 0.0, -2.0, file_name="preview_laugh.png")
    make_preview("surprised", "mouth_surprised", "eyes_wide", -3.0, -4.0, file_name="preview_surprised.png")
    make_preview("sad", "mouth_sad", "eyes_open", 6.0, 3.0, file_name="preview_sad.png")
    make_preview("speaking_aa", "mouth_aa", "eyes_open", file_name="preview_speaking_aa.png")
    make_preview("closed", "mouth_neutral", "eyes_closed", file_name="preview_blink.png")
    # Contact sheet of expressions for quick inspection.
    def add_label(img, text):
        try:
            from PIL import ImageFont
            ImageDraw.Draw(img).text((18, 14), text, fill=(31, 61, 102, 255))
        except Exception:
            pass
        return img
    sheet_items = [
        ("Neutral", "preview_neutral.png"), ("Happy", "preview_happy.png"),
        ("Laugh", "preview_laugh.png"), ("Surprised", "preview_surprised.png"),
        ("Sad", "preview_sad.png"), ("Speaking Aa", "preview_speaking_aa.png"),
    ]
    tw, th = 409, 512
    sheet = Image.new("RGBA", (tw * 3, th * 2), (255, 255, 255, 255))
    for i, (label, fn) in enumerate(sheet_items):
        im = Image.open(PREVIEW_DIR / fn).convert("RGBA").resize((tw, th), Image.LANCZOS)
        add_label(im, label)
        sheet.alpha_composite(im, ((i % 3) * tw, (i // 3) * th))
    sheet.convert("RGB").save(PREVIEW_DIR / "preview_sheet.png")
    print("preview sheet ->", PREVIEW_DIR / "preview_sheet.png")


if __name__ == "__main__":
    main()
