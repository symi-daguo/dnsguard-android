#!/usr/bin/env python3
"""Launcher icon: three Chinese glyphs 去广告, centered, full-bleed.
Code-drawn with PIL, no AI generation. Reproducible via tools/make_logo.py."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os

ROOT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app/src/main/res")
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "logo_out")
os.makedirs(OUT, exist_ok=True)

EN = "/System/Library/Fonts/Hiragino Sans GB.ttc"
CN = "/System/Library/Fonts/STHeiti Medium.ttc"
S = 1024


def font(path, size):
    for i in range(6):
        try:
            return ImageFont.truetype(path, size, index=i)
        except Exception:
            continue
    return ImageFont.load_default()


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(len(a)))


def vgrad(size, top, bottom):
    img = Image.new("RGB", (1, size[1]))
    px = img.load()
    for y in range(size[1]):
        px[0, y] = lerp(top, bottom, y / max(1, size[1] - 1))
    return img.resize(size)


def text_3d(img, text, f, x, y, face_top, face_bottom, depth=11, shadow=True):
    d = ImageDraw.Draw(img, "RGBA")
    if shadow:
        for i in range(depth, 0, -1):
            d.text((x + i * 1.3, y + i * 1.9), text, font=f,
                   fill=(0, 0, 0, 170 - i * 9))
    d.text((x, y), text, font=f, fill=(8, 18, 28, 255))
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).text((x, y), text, font=f, fill=(255, 255, 255, 255))
    grad = vgrad(img.size, face_top, face_bottom).convert("RGBA")
    face = Image.composite(grad, layer, layer.split()[3])
    return Image.alpha_composite(img, face)


def master():
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))

    box = (72, 72, S - 72, S - 72)
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).ellipse(box, fill=255)
    img.paste(vgrad((S, S), (28, 26, 44), (10, 54, 84)).convert("RGBA"), (0, 0), mask)

    hi = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    hd = ImageDraw.Draw(hi)
    hd.ellipse((104, 104, S - 104, S - 104), outline=(255, 255, 255, 62), width=7)
    hd.ellipse((128, 128, S - 128, S - 580), fill=(255, 255, 255, 24))
    img = Image.alpha_composite(img, hi.filter(ImageFilter.GaussianBlur(13)))

    d = ImageDraw.Draw(img, "RGBA")
    d.ellipse((116, 116, S - 116, S - 116), outline=(214, 168, 86, 205), width=5)
    d.ellipse((136, 136, S - 136, S - 136), outline=(255, 255, 255, 26), width=2)

    # Hero: DAGUO pinyin, noticeably smaller -> generous breathing room
    f = font(EN, 176)
    text = "DAGUO"
    b = d.textbbox((0, 0), text, font=f)
    w, h = b[2] - b[0], b[3] - b[1]
    x = (S - w) / 2 - b[0]
    y = 300 - b[1]
    img = text_3d(img, text, f, x, y, (255, 249, 226), (198, 146, 62), depth=11)

    # Chinese brand small underneath
    d = ImageDraw.Draw(img, "RGBA")
    fc = font(CN, 96)
    cn = "大锅"
    cb = d.textbbox((0, 0), cn, font=fc)
    cw = cb[2] - cb[0]
    cx = (S - cw) / 2 - cb[0]
    d.text((cx, 470 - cb[1]), cn, font=fc, fill=(214, 168, 86, 245))

    d.line([(S / 2 - 150, 610), (S / 2 + 150, 610)], fill=(214, 168, 86, 140), width=3)

    # Shield with check
    d.polygon([(S / 2, 690), (S / 2 + 58, 716), (S / 2 + 58, 778),
               (S / 2, 820), (S / 2 - 58, 778), (S / 2 - 58, 716)],
              fill=(214, 168, 86, 235))
    d.line([(S / 2 - 24, 750), (S / 2 - 5, 770), (S / 2 + 28, 730)],
           fill=(12, 30, 44, 255), width=11, joint="curve")
    return img


def save_densities(img):
    sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for name, px in sizes.items():
        folder = os.path.join(ROOT, "mipmap-" + name)
        os.makedirs(folder, exist_ok=True)
        small = img.resize((px, px), Image.Resampling.LANCZOS)
        small.save(os.path.join(folder, "ic_launcher.png"))
        small.save(os.path.join(OUT, "ic_launcher_%s.png" % name))

    fg = img.crop((S * 0.17, S * 0.17, S * 0.83, S * 0.83)).resize((S, S), Image.Resampling.LANCZOS)
    for name, px in sizes.items():
        folder = os.path.join(ROOT, "mipmap-" + name)
        fg.resize((px, px), Image.Resampling.LANCZOS).save(os.path.join(folder, "ic_launcher_foreground.png"))

    v26 = os.path.join(ROOT, "mipmap-anydpi-v26")
    os.makedirs(v26, exist_ok=True)
    with open(os.path.join(v26, "ic_launcher.xml"), "w") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n'
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '  <background android:drawable="@color/ic_launcher_background"/>\n'
                '  <foreground android:drawable="@mipmap/ic_launcher_foreground"/>\n'
                '</adaptive-icon>\n')
    vals = os.path.join(ROOT, "values")
    os.makedirs(vals, exist_ok=True)
    with open(os.path.join(vals, "ic_launcher_background.xml"), "w") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources><color name="ic_launcher_background">#0C1826</color></resources>\n')
    img.resize((512, 512), Image.Resampling.LANCZOS).save(os.path.join(OUT, "daguo_logo_master.png"))


if __name__ == "__main__":
    save_densities(master())
    print("logo done")
