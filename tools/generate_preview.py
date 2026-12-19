#!/usr/bin/env python3
"""Generate the static SE1 Monitor watch face preview (480x480 PNG).

This preview mirrors the Watch Face Format layout for the Wear OS watch face
picker. It uses design sample values only; live values come from the API.
"""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "android" / "watchface" / "src" / "main" / "res" / "drawable" / "preview.png"

W = H = 480
BG = (0, 0, 0)
RING = (20, 35, 41)
CYAN = (31, 224, 208)
GREEN = (46, 230, 166)
TEXT = (230, 242, 245)
MUTED = (143, 166, 173)
DATE = (155, 176, 183)
TRACK = (26, 39, 46)
BAT = (127, 148, 155)

FONT_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
FONT_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"


def font(path: str, size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(path, size)


def main() -> None:
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)

    # Outer ring
    d.ellipse((18, 18, 18 + 444, 18 + 444), outline=RING, width=2)

    # Top accent
    d.rounded_rectangle((212, 29, 212 + 56, 29 + 4), radius=2, fill=CYAN)

    # Header
    d.text((240, 48), "SERVER MONITOR", font=font(FONT_BOLD, 14), fill=CYAN, anchor="mm")

    # Time
    d.text((240, 104), "12:45", font=font(FONT_BOLD, 78), fill=(255, 255, 255), anchor="mm")

    # Date
    d.text((240, 162), "Fri, 18 Dec", font=font(FONT_REG, 19), fill=DATE, anchor="mm")

    # Status
    d.ellipse((198, 186, 208, 196), fill=GREEN)
    d.text((214, 189), "ONLINE", font=font(FONT_BOLD, 20), fill=GREEN, anchor="lm")

    rows = [
        ("CPU", "24%", 0.24, CYAN, 211),
        ("RAM", "68%", 0.68, GREEN, 247),
        ("DISK", "42%", 0.42, CYAN, 283),
    ]
    for label, value, ratio, color, y in rows:
        d.text((132, y + 10), label, font=font(FONT_REG, 18), fill=MUTED, anchor="lm")
        d.text((348, y + 9), value, font=font(FONT_BOLD, 24), fill=TEXT, anchor="rm")
        d.rectangle((132 + 64, y + 26, 132 + 64 + 140, y + 26 + 5), fill=TRACK)
        d.rectangle(
            (132 + 64, y + 26, 132 + 64 + int(140 * ratio), y + 26 + 5),
            fill=color,
        )

    def simple_row(y: int, label: str, value: str, label_size: int, value_size: int) -> None:
        d.text((132, y + 12), label, font=font(FONT_REG, label_size), fill=MUTED, anchor="lm")
        d.text((348, y + 11), value, font=font(FONT_REG, value_size), fill=TEXT, anchor="rm")

    simple_row(324, "NET", "\u2191120K \u2193850K", 16, 19)
    simple_row(353, "UPTIME", "12d 08h", 16, 18)
    simple_row(382, "SYNC", "12:45:30", 16, 18)

    d.text((240, 426), "BAT 85%", font=font(FONT_REG, 15), fill=BAT, anchor="mm")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT, "PNG", optimize=True)
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
