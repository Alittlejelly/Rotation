"""Generate launcher icons for 强横屏 (landscape-lock glyph).

For every density mdpi..xxxhdpi this writes:
  mipmap-*/ic_launcher.png             legacy square icon (brand rounded square)
  mipmap-*/ic_launcher_round.png       legacy round icon
  mipmap-*/ic_launcher_foreground.png  adaptive-icon foreground (transparent)

Glyph = a landscape tablet outline with a padlock cut out of its bottom-right
corner. The lock is drawn as negative space (brand-coloured knockout), so it
stays legible at 24dp without needing a busy badge. Everything is drawn at 8x
and downsampled for smooth edges.
"""
import os
from PIL import Image, ImageDraw

RES = r"E:\Work\Rotation\src\app\src\main\res"
DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
BRAND = (46, 107, 230, 255)
WHITE = (255, 255, 255, 255)
SS = 8


def glyph(size_px: int, scale: float, color=WHITE) -> Image.Image:
    """Transparent square holding the glyph, sized by `scale` (1.0 = fills the box)."""
    n = size_px * SS
    img = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    u = n / 100.0 * scale
    cx = cy = n / 2

    # --- tablet body, landscape, with a rounded-rect screen cut out ---
    w, h, r = 68 * u, 46 * u, 6 * u
    left, top = cx - w / 2, cy - h / 2
    right, bottom = cx + w / 2, cy + h / 2
    d.rounded_rectangle([left, top, right, bottom], radius=r, fill=color)
    bezel = 5.5 * u
    d.rounded_rectangle([left + bezel, top + bezel, right - bezel, bottom - bezel],
                        radius=r * 0.5, fill=(0, 0, 0, 0))

    # --- padlock knocked out of the bottom-right corner ---
    # 先把锁作为不透明块画在单独图层上，再用 alpha 阈值取成蒙版：
    # arc 的圆头会盖住中间，于是锁梁看起来像一个「∩」而不是整团实心。
    hook = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    hd = ImageDraw.Draw(hook)
    lx, ly = left + w * 0.70, bottom - h * 0.26
    sw = int(round(3.2 * u))
    # 锁梁：一整圈描边，下半圈随后被锁体盖住
    hd.ellipse([lx - 5.6 * u, ly - 11.4 * u, lx + 5.6 * u, ly - 0.2 * u],
               outline=color, width=sw)
    hd.rectangle([lx - 5.6 * u - sw, ly - 6 * u, lx + 5.6 * u + sw, ly + 1 * u], fill=(0, 0, 0, 0))
    # 锁体
    bw, bh = 15.8 * u, 12.2 * u
    hd.rounded_rectangle([lx - bw / 2, ly, lx + bw / 2, ly + bh],
                         radius=2.6 * u, fill=color)
    # 钥匙孔
    hd.ellipse([lx - 2.2 * u, ly + 3.2 * u, lx + 2.2 * u, ly + 7.6 * u], fill=(0, 0, 0, 0))
    hd.rounded_rectangle([lx - 0.95 * u, ly + 5.4 * u, lx + 0.95 * u, ly + 9.4 * u],
                         radius=0.95 * u, fill=(0, 0, 0, 0))

    # punch the lock out of the tablet, leaving a brand/背景-coloured gap around it
    mask = hook.split()[-1].point(lambda a: 255 if a > 0 else 0)
    border = mask.filter(__import__("PIL.ImageFilter", fromlist=["MaxFilter"]).MaxFilter(int(2.6 * u) * 2 + 1))
    img.paste((0, 0, 0, 0), (0, 0), border)
    img.alpha_composite(hook)

    return img.resize((size_px, size_px), Image.LANCZOS)


def legacy_square(px: int) -> Image.Image:
    base = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    ImageDraw.Draw(base).rounded_rectangle([0, 0, px - 1, px - 1],
                                           radius=max(1, int(px * 0.22)), fill=BRAND)
    base.alpha_composite(glyph(px, 0.74))
    return base


def legacy_round(px: int) -> Image.Image:
    big = px * SS
    disc = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    ImageDraw.Draw(disc).ellipse([0, 0, big - 1, big - 1], fill=BRAND)
    base = disc.resize((px, px), Image.LANCZOS)
    base.alpha_composite(glyph(px, 0.68))
    return base


def main() -> None:
    for name, factor in DENSITIES.items():
        folder = os.path.join(RES, "mipmap-" + name)
        os.makedirs(folder, exist_ok=True)

        px = int(round(48 * factor))
        legacy_square(px).save(os.path.join(folder, "ic_launcher.png"))
        legacy_round(px).save(os.path.join(folder, "ic_launcher_round.png"))

        fg_px = int(round(108 * factor))
        glyph(fg_px, 0.58).save(os.path.join(folder, "ic_launcher_foreground.png"))
        print(f"{name}: icon {px}px, foreground {fg_px}px")


if __name__ == "__main__":
    main()