"""渲染一个 Android Vector Drawable 的 pathData 到 PNG，用于目视检查。

只实现绘图所需的子集：M/L/H/V/A/Z（相对与绝对），A 用折线近似。
不支持 group 的 pivot；本项目里 pivot 都是 0，所以直接用 rotation + translate。
"""
import math
import re
import sys

from PIL import Image, ImageDraw

NUM = r"-?\d*\.?\d+(?:[eE][-+]?\d+)?"


def tokenize(path: str):
    """拆成 (命令, [数字...]) 序列。"""
    out = []
    for m in re.finditer(rf"[MmLlHhVvAaZz]|{NUM}", path):
        out.append(m.group(0))
    return out


def parse(path: str):
    toks = tokenize(path)
    pts = []
    i = 0
    cmd = None
    cx = cy = 0.0
    start = None

    def num(k=0):
        return float(toks[i + k])

    while i < len(toks):
        tok = toks[i]
        if re.fullmatch(r"[MmLlHhVvAaZz]", tok):
            cmd = tok
            i += 1
            if cmd in "Zz":
                if start:
                    pts.append(start)
                cmd = None
                continue
            continue
        if cmd is None:
            i += 1
            continue

        if cmd in "Mm":
            x, y = num(), num(1)
            i += 2
            if cmd == "m":
                x, y = cx + x, cy + y
            cx, cy = x, y
            start = (cx, cy)
            pts.append((cx, cy))
            cmd = "L" if cmd == "M" else "l"
        elif cmd in "Ll":
            x, y = num(), num(1)
            i += 2
            if cmd == "l":
                x, y = cx + x, cy + y
            cx, cy = x, y
            pts.append((cx, cy))
        elif cmd in "Hh":
            x = num()
            i += 1
            if cmd == "h":
                x = cx + x
            cx = x
            pts.append((cx, cy))
        elif cmd in "Vv":
            y = num()
            i += 1
            if cmd == "v":
                y = cy + y
            cy = y
            pts.append((cx, cy))
        elif cmd in "Aa":
            # rx ry x-axis-rotation large-arc-flag sweep-flag x y
            rx, ry = num(0), num(1)
            large, sweep = int(num(3)), int(num(4))
            x, y = num(5), num(6)
            i += 7
            if cmd == "a":
                x, y = cx + x, cy + y
            pts.extend(_arc_points(cx, cy, rx, ry, x, y, large, sweep))
            cx, cy = x, y
        else:
            i += 1
    return pts


def _arc_points(x1, y1, rx, ry, x2, y2, large, sweep, steps=24):
    """把端点式椭圆弧展开成折线（SVG/Android 的 arc 语义）。"""
    if rx == 0 or ry == 0:
        return [(x2, y2)]
    rx, ry = abs(rx), abs(ry)
    dx2, dy2 = (x1 - x2) / 2, (y1 - y2) / 2
    lam = (dx2 * dx2) / (rx * rx) + (dy2 * dy2) / (ry * ry)
    if lam > 1:                      # 半径不够大，按比例放大
        rx *= math.sqrt(lam)
        ry *= math.sqrt(lam)
    sign = -1 if large == sweep else 1
    num_ = max(0.0, (rx * rx * ry * ry - rx * rx * dy2 * dy2 - ry * ry * dx2 * dx2))
    coef = sign * math.sqrt(num_ / (rx * rx * dy2 * dy2 + ry * ry * dx2 * dx2)) if num_ > 0 else 0.0
    cxp = coef * rx * dy2 / ry
    cyp = -coef * ry * dx2 / rx
    cx = cxp + (x1 + x2) / 2
    cy = cyp + (y1 + y2) / 2

    def ang(ux, uy, vx, vy):
        d = math.hypot(ux, uy) * math.hypot(vx, vy)
        if d == 0:
            return 0.0
        c = max(-1.0, min(1.0, (ux * vx + uy * vy) / d))
        a = math.acos(c)
        return a if (ux * vy - uy * vx) < 0 else -a

    # 换算到旋转后的坐标系（本图标不旋转，简化为直接算）
    th1 = ang(1, 0, (dx2 - cxp) / rx, (dy2 - cyp) / ry)
    dth = ang((dx2 - cxp) / rx, (dy2 - cyp) / ry, (-dx2 - cxp) / rx, (-dy2 - cyp) / ry)
    if not sweep and dth > 0:
        dth -= 2 * math.pi
    elif sweep and dth < 0:
        dth += 2 * math.pi

    out = []
    for k in range(1, steps + 1):
        t = th1 + dth * k / steps
        out.append((cx + rx * math.cos(t), cy + ry * math.sin(t)))
    return out


def render(xml_path: str, out_path: str, scale: int = 4):
    xml = open(xml_path, encoding="utf-8-sig").read()
    vw = float(re.search(r'android:viewportWidth="([\d.]+)"', xml).group(1))
    vh = float(re.search(r'android:viewportHeight="([\d.]+)"', xml).group(1))

    W, H = int(vw * scale), int(vh * scale)
    img = Image.new("RGBA", (W, H), (255, 255, 255, 255))
    draw = ImageDraw.Draw(img)

    def transform_group(g, pts):
        rot = float(re.search(r'android:rotation="([-\d.]+)"', g).group(1))
        tx = float(re.search(r'android:translateX="([-\d.]+)"', g).group(1))
        ty = float(re.search(r'android:translateY="([-\d.]+)"', g).group(1))
        a = math.radians(rot)
        return [
            ((x * math.cos(a) - y * math.sin(a) + tx) * scale,
             (x * math.sin(a) + y * math.cos(a) + ty) * scale)
            for x, y in pts
        ]

    # 先画 group 外的 path，再画 group 内的（每个 group 可能含多个 path）
    body = re.sub(r"<group.*?</group>", "", xml, flags=re.S)
    for pd in re.findall(r'android:pathData="([^"]+)"', body):
        pts = [(x * scale, y * scale) for x, y in parse(pd)]
        if len(pts) >= 3:
            draw.polygon(pts, fill=(0, 0, 0, 255))

    for g in re.findall(r"<group.*?</group>", xml, re.S):
        for pd in re.findall(r'android:pathData="([^"]+)"', g):
            pts = transform_group(g, parse(pd))
            if len(pts) >= 3:
                draw.polygon(pts, fill=(0, 0, 0, 255))

    img.resize((int(vw), int(vh)), Image.LANCZOS).save(out_path)
    print("rendered", out_path, f"{int(vw)}x{int(vh)}")


if __name__ == "__main__":
    render(sys.argv[1], sys.argv[2])