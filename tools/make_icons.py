#!/usr/bin/env python3
"""Side B 런처 아이콘 생성 — downloads/music_icon_cassette_full.png → mipmap 해상도별."""
from PIL import Image, ImageDraw
import os

SRC = "/workspace/downloads/music_icon_cassette_full.png"
ROOT = "/workspace/work/side-b/app/src/main/res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

art = Image.open(SRC).convert("RGBA")
side = min(art.size)
art = art.crop(((art.width - side) // 2, (art.height - side) // 2,
                (art.width + side) // 2, (art.height + side) // 2))


def rounded(img, radius_ratio=0.22):
    """라운디드 스퀘어 마스크."""
    size = img.width
    mask = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(mask)
    r = int(size * 4 * radius_ratio)
    d.rounded_rectangle([0, 0, size * 4 - 1, size * 4 - 1], radius=r, fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def circular(img):
    size = img.width
    mask = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(mask)
    d.ellipse([0, 0, size * 4 - 1, size * 4 - 1], fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


for name, px in DENSITIES.items():
    folder = os.path.join(ROOT, f"mipmap-{name}")
    os.makedirs(folder, exist_ok=True)

    big = art.resize((px * 4, px * 4), Image.LANCZOS)
    sq = rounded(big).resize((px, px), Image.LANCZOS)
    sq.save(os.path.join(folder, "ic_launcher.png"))

    rd = circular(big).resize((px, px), Image.LANCZOS)
    rd.save(os.path.join(folder, "ic_launcher_round.png"))

    # 적응형 아이콘 전경: 안전영역(66%)에 맞춰 72% 크기로 축소해 투명 배경 위에 배치
    fg = Image.new("RGBA", (px * 4, px * 4), (0, 0, 0, 0))
    inner = int(px * 4 * 0.72)
    fg.paste(art.resize((inner, inner), Image.LANCZOS),
             ((px * 4 - inner) // 2, (px * 4 - inner) // 2))
    fg.resize((px, px), Image.LANCZOS).save(os.path.join(folder, "ic_launcher_foreground.png"))
    print("wrote", name, px)
