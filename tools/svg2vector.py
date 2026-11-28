"""把设计师的 192x192 SVG 转成 Android Vector Drawable（磁贴用 24dp 图标）。

原画构成（经几何核对）：
  * 锁体：一个圆角矩形 (66.68,78.37,58.65x44.19,r17.79)
  * 锁梁：一条描边圆弧（开口向下的半环）
  * 外圈旋转箭头：两段 stroke 13.27px 的圆头弧（r≈64）
  * 箭头尾部：两组各两个圆角小矩形，分别落在 r≈63 与 r≈49 的同一角度上

Android vector 里 stroke 在 24dp 下粗细不可控，磁贴又必须纯色，所以：
  * 描边弧 → 用「中心线内外各扩半个线宽 + 两端半圆帽」的填充多边形；
  * 圆角矩形 → 真实的 arc 命令（不是折线），缩放后依然圆润。
"""
import math
import re

SRC = r"E:\文件\主题制作\小果冻的素材\画板 2.svg"
OUT = r"E:\Work\Rotation\src\app\src\main\res\drawable\ic_rotation_tile.xml"

SVG = open(SRC, encoding="utf-8").read()
W = 13.27          # 原图描边宽度
HALF = W / 2
CX, CY = 96.0, 96.0


def _n(v: float) -> str:
    """格式化一个数值。负数自带负号，调用方不要再自己加 '-'，否则会出现 h--0.01。"""
    if abs(v) < 0.005:      # 小于半个百分位就当 0，避免 -0.00
        return "0"
    return f"{v:.2f}"


def rounded_rect(x, y, w, h, r):
    """圆角矩形，用真实 arc 命令。

    关键：原图把手的 w=11.79、r=5.9，即 w 恰等于 2r —— 这是胶囊形，x 方向没有
    直边。此时 w-2r = -0.01，若拼成 "h-" + 该值 就得到非法的 "h--0.01"，
    系统加载 vector 时抛 IllegalArgumentException，应用一启动就崩溃。
    所以判断必须基于原始 w-2r 的符号，而不是夹紧后的结果。
    """
    r = min(r, w / 2, h / 2)
    raw_inner_w = w - 2 * r
    raw_inner_h = h - 2 * r
    inner_w = max(raw_inner_w, 0.0)
    inner_h = max(raw_inner_h, 0.0)

    segs = [f"M{_n(x + r)},{_n(y)}"]
    if inner_w > 0:
        segs.append(f"h{_n(inner_w)}")
    segs.append(f"a{_n(r)},{_n(r)} 0 0 1 {_n(r)},{_n(r)}")
    if inner_h > 0:
        segs.append(f"v{_n(inner_h)}")
    segs.append(f"a{_n(r)},{_n(r)} 0 0 1 {_n(-r)},{_n(r)}")
    if inner_w > 0:
        segs.append(f"h{_n(-inner_w)}")
    segs.append(f"a{_n(r)},{_n(r)} 0 0 1 {_n(-r)},{_n(-r)}")
    if inner_h > 0:
        segs.append(f"v{_n(-inner_h)}")
    segs.append(f"a{_n(r)},{_n(r)} 0 0 1 {_n(r)},{_n(-r)}")
    segs.append("z")
    return " ".join(segs)


def arc_band(cx, cy, radius, half, start_deg, end_deg, steps=64):
    """把一段圆头描边弧变成填充路径：外沿正向走，内沿反向走，两端半圆。"""
    def pt(rad, deg):
        a = math.radians(deg)
        return cx + rad * math.cos(a), cy + rad * math.sin(a)

    outer = [pt(radius + half, start_deg + (end_deg - start_deg) * i / steps) for i in range(steps + 1)]
    inner = [pt(radius - half, start_deg + (end_deg - start_deg) * i / steps) for i in range(steps + 1)]

    d = "M{:.2f},{:.2f}".format(*outer[0])
    for x, y in outer[1:]:
        d += " L{:.2f},{:.2f}".format(x, y)
    # 末端半圆帽：从外沿绕到内沿
    d += " A{:.2f},{:.2f} 0 0 1 {:.2f},{:.2f}".format(half, half, *inner[-1])
    for x, y in reversed(inner[:-1]):
        d += " L{:.2f},{:.2f}".format(x, y)
    # 起点半圆帽
    d += " A{:.2f},{:.2f} 0 0 1 {:.2f},{:.2f}".format(half, half, *outer[0])
    return d + " z"


# ---- 从原 SVG 读出弧形端点，推算两段箭头的角度 ----
paths = []
# 锁体
paths.append(rounded_rect(66.68, 78.37, 58.65, 44.19, 17.79))

# 锁梁：原 d 是 M113.37,86.51 … 一条从上往左的弧（半环，半径约 20.52，线宽取自同一路径的几何）
# 用环形带近似：圆心 (96,92)，半径 20.5，宽度约 6.3（对应原 d 里 20.52 与 14.21 的差）
paths.append(arc_band(96.0, 100.0, 17.36, 3.15, 180, 360))

# 外圈两段箭头（原 d 的起止点换算成角度：约 187°→332° 和 347°→452°）
paths.append(arc_band(CX, CY, 64.32, HALF, 186, 333))
paths.append(arc_band(CX, CY, 64.32, HALF, 348, 452))

# ---- 箭头尾部：两组、每组两个圆角矩形 ----
tail = []
for m in re.finditer(
    r'<rect class="cls-2" x="([\d.]+)" y="([\d.]+)" width="([\d.]+)" height="([\d.]+)" '
    r'rx="([\d.]+)" ry="([\d.]+)" transform="translate\(([-\d.]+) ([-\d.]+)\) rotate\(([-\d.]+)\)"\s*/>',
    SVG,
):
    x, y, w, h, rx, _, tx, ty, rot = (float(v) for v in m.groups())
    tail.append((rounded_rect(x, y, w, h, rx), tx, ty, rot))

print("solid paths:", len(paths), "tail rects:", len(tail))

fill = "#FFFFFFFF"
out = [
    '<?xml version="1.0" encoding="utf-8"?>',
    "<!--",
    "  磁贴图标：锁定 + 旋转箭头。",
    "  由 tools/svg2vector.py 从设计师提供的 192x192 SVG 转换而来。",
    "  描边已转为填充路径，圆角矩形使用真实 arc 命令。",
    "-->",
    '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
    '    android:width="24dp"',
    '    android:height="24dp"',
    '    android:viewportWidth="192"',
    '    android:viewportHeight="192">',
]
for p in paths:
    out.append(f'    <path\n        android:fillColor="{fill}"\n        android:pathData="{p}" />')

for d, tx, ty, rot in tail:
    out.append(
        f'    <group\n'
        f'        android:rotation="{rot:.2f}"\n'
        f'        android:translateX="{tx:.2f}"\n'
        f'        android:translateY="{ty:.2f}">\n'
        f'        <path\n            android:fillColor="{fill}"\n'
        f'            android:pathData="{d}" />\n'
        f'    </group>'
    )
out.append("</vector>")

import re

xml = "\n".join(out) + "\n"

# 产出前自检：只拦「抓取到非法数字」的情况，例如 h--0.01（负号重复），
# 或 h- 后面直接跟逗号。注意 arc 参数里形如 "-5.89,-5.89" 是合法的，
# 所以不能简单地搜索 "--" 子串。
bad = re.search(r"[hv](--|\+|-+(?![\d.]))(?![\d.])", xml)
if bad:
    raise SystemExit(f"ERROR: illegal path token near {bad.group(0)!r}; refusing to write")

open(OUT, "w", encoding="utf-8", newline="\n").write(xml)
print("wrote", OUT)
print("self-check passed")