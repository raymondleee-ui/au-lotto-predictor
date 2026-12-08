from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(r"c:\Users\raymo\lotto")
OUT_DIR = ROOT / "outputs" / "play_store"
HERO_DIR = ROOT / "android_app" / "app" / "src" / "main" / "res"
OUT_DIR.mkdir(parents=True, exist_ok=True)


def find_hero_banner():
    for ext in ("*.jpg", "*.png", "*.webp"):
        matches = list(HERO_DIR.rglob(ext))
        for m in matches:
            if "lucky_hero_banner" in m.name:
                return m
    return None


def load_font(size: int, bold: bool = False):
    candidates = [
        r"C:\Windows\Fonts\segoeuib.ttf" if bold else r"C:\Windows\Fonts\segoeui.ttf",
        r"C:\Windows\Fonts\arialbd.ttf" if bold else r"C:\Windows\Fonts\arial.ttf",
    ]
    for path in candidates:
        p = Path(path)
        if p.exists():
            return ImageFont.truetype(str(p), size=size)
    return ImageFont.load_default()


def draw_clover_emblem(base: Image.Image, cx: int, cy: int, scale: float):
    overlay = Image.new("RGBA", base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)

    # Outer gold glow halo & ring
    halo_r = int(178 * scale)
    d.ellipse((cx - halo_r, cy - halo_r, cx + halo_r, cy + halo_r), fill=(16, 185, 129, 34))
    gold_r = int(152 * scale)
    d.ellipse(
        (cx - gold_r, cy - gold_r, cx + gold_r, cy + gold_r),
        outline=(251, 191, 36, 185),
        width=max(2, int(4 * scale)),
    )

    # Stem behind the clover petals
    stem_pts = [
        (cx - int(7 * scale), cy + int(42 * scale)),
        (cx + int(7 * scale), cy + int(42 * scale)),
        (cx + int(22 * scale), cy + int(154 * scale)),
        (cx - int(2 * scale), cy + int(158 * scale)),
    ]
    d.polygon(stem_pts, fill=(4, 120, 87, 255))

    # 4 emerald-gold clover leaves
    offsets = [
        (-52, -52, (16, 185, 129, 248)),
        (52, -52, (245, 158, 11, 248)),
        (-52, 52, (5, 150, 105, 248)),
        (52, 52, (16, 185, 129, 248)),
    ]
    r_leaf = int(64 * scale)
    for dx, dy, color in offsets:
        lx = cx + int(dx * scale)
        ly = cy + int(dy * scale)
        d.ellipse(
            (lx - r_leaf, ly - r_leaf, lx + r_leaf, ly + r_leaf),
            fill=color,
            outline=(254, 243, 199, 155),
            width=max(1, int(3 * scale)),
        )

    # Central golden lotto ball
    ball_r = int(42 * scale)
    d.ellipse(
        (cx - ball_r, cy - ball_r, cx + ball_r, cy + ball_r),
        fill=(251, 191, 36, 255),
        outline=(255, 251, 235, 240),
        width=max(2, int(4 * scale)),
    )
    hi_r = int(13 * scale)
    d.ellipse(
        (cx - int(18 * scale), cy - int(21 * scale), cx - int(18 * scale) + hi_r, cy - int(21 * scale) + hi_r),
        fill=(255, 255, 255, 190),
    )

    blurred = overlay.filter(ImageFilter.GaussianBlur(radius=max(1, int(2 * scale))))
    base.alpha_composite(blurred)
    base.alpha_composite(overlay)


def generate_icon():
    size = 512
    img = Image.new("RGBA", (size, size), (7, 22, 17, 255))
    d = ImageDraw.Draw(img)
    for y in range(size):
        t = y / (size - 1)
        r = int(7 + 8 * t)
        g = int(24 + 26 * (1 - abs(t - 0.4)))
        b = int(18 + 14 * t)
        d.line([(0, y), (size, y)], fill=(r, g, b, 255))

    draw_clover_emblem(img, cx=256, cy=246, scale=1.08)
    out = OUT_DIR / "play_store_icon_512x512.png"
    img.save(out, format="PNG")
    print(f"Saved {out} ({img.size})")


def generate_feature_graphic():
    w, h = 1024, 500
    canvas = Image.new("RGBA", (w, h), (7, 22, 17, 255))

    hero_path = find_hero_banner()
    if hero_path and hero_path.exists():
        hero = Image.open(hero_path).convert("RGBA").resize((w, h), Image.Resampling.LANCZOS)
        scrim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        sd = ImageDraw.Draw(scrim)
        for x in range(w):
            alpha = int(242 - 65 * (x / w))
            sd.line([(x, 0), (x, h)], fill=(7, 22, 17, alpha))
        canvas.alpha_composite(hero)
        canvas.alpha_composite(scrim)

    draw_clover_emblem(canvas, cx=168, cy=250, scale=0.78)

    d = ImageDraw.Draw(canvas)
    title_font = load_font(54, bold=True)
    sub_font = load_font(23, bold=True)
    body_font = load_font(18, bold=False)
    pill_font = load_font(17, bold=True)

    tx = 324
    d.text((tx, 108), "AU Lotto Lucky Picks", font=title_font, fill=(248, 250, 252, 255))
    d.text((tx, 182), "Smart Numbers & Auto Checker for All 5 AU Draws", font=sub_font, fill=(255, 213, 79, 255))
    d.text((tx, 232), "Powerball  •  Oz Lotto  •  Saturday Lotto  •  Weekday Windfall  •  Set for Life", font=body_font, fill=(209, 232, 223, 255))

    balls = [(7, False), (15, False), (22, False), (29, False), (34, False), (39, False), (44, False), (11, True)]
    bx = tx
    by = 308
    ball_num_font = load_font(21, bold=True)
    for num, is_pb in balls:
        fill_col = (245, 158, 11, 255) if is_pb else (16, 185, 129, 255)
        edge_col = (254, 243, 199, 230) if is_pb else (167, 243, 208, 220)
        text_col = (28, 25, 23, 255) if is_pb else (4, 28, 20, 255)
        d.ellipse((bx, by, bx + 54, by + 54), fill=fill_col, outline=edge_col, width=3)
        label = f"P{num}" if is_pb else str(num)
        bbox = d.textbbox((0, 0), label, font=ball_num_font)
        tw = bbox[2] - bbox[0]
        th = bbox[3] - bbox[1]
        d.text((bx + (54 - tw) / 2, by + (50 - th) / 2 - 2), label, font=ball_num_font, fill=text_col)
        bx += 66

    d.text((tx, 402), "Statistical & Entertainment Companion  •  No Real-Money Gambling  •  18+ Only", font=pill_font, fill=(148, 184, 171, 255))

    out = OUT_DIR / "feature_graphic_1024x500.png"
    canvas.convert("RGB").save(out, format="PNG")
    print(f"Saved {out} ({canvas.size})")


if __name__ == "__main__":
    generate_icon()
    generate_feature_graphic()
