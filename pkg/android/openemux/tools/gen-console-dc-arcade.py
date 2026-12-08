#!/usr/bin/env python3
"""Draw console_dc.png and console_arcade.png in the OpenEmu icon style.

OpenEmu has no Dreamcast icon (its dc_library.png is a copy of the arcade
one), and its arcade icon exists only at 16 px. Both are drawn here at 32 px,
the size of the other console_*.png: a front/top view, soft shading, a
1-px translucent black outline. Drawn 8x larger and box-filtered down, so
the edges get the same light anti-aliasing as OpenEmu's art. Deterministic:
running it twice writes the same bytes.

    tools/gen-console-dc-arcade.py [output dir]
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

DRAWABLES = Path(__file__).resolve().parent.parent / "src" / "main" / "res" / "drawable-nodpi"
SIZE = 32
S = 8  # supersampling factor
# OpenEmu's outline: 0x99 beside the art, softer on the diagonals.
EDGE, DIAGONAL = 0x99, 0x75


def canvas():
    return Image.new("RGBA", (SIZE * S, SIZE * S), (0, 0, 0, 0))


def box(x0, y0, x1, y1):
    """A rectangle in 32-px units, as supersampled pixel bounds."""
    return [round(x0 * S), round(y0 * S), round(x1 * S) - 1, round(y1 * S) - 1]


def vgradient(img, rect, top, bottom, mask=None):
    """Fill rect (32-px units) with a vertical gradient, clipped by mask."""
    x0, y0, x1, y1 = box(*rect)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(layer)
    height = max(1, y1 - y0)
    for y in range(y0, y1 + 1):
        t = (y - y0) / height
        color = tuple(round(a + (b - a) * t) for a, b in zip(top, bottom))
        draw.line([(x0, y), (x1, y)], fill=color + (255,))
    if mask is not None:
        layer.putalpha(Image.composite(layer.getchannel("A"), Image.new("L", img.size, 0), mask))
    img.alpha_composite(layer)


def shrink(img):
    return img.resize((SIZE, SIZE), Image.BOX)


def outline(art):
    """OpenEmu's soft black outline under the art."""
    alpha = art.getchannel("A").load()
    out = Image.new("RGBA", art.size, (0, 0, 0, 0))
    px = out.load()
    for y in range(SIZE):
        for x in range(SIZE):
            best = 0
            for dx, dy, level in ((1, 0, EDGE), (-1, 0, EDGE), (0, 1, EDGE), (0, -1, EDGE),
                                  (1, 1, DIAGONAL), (1, -1, DIAGONAL), (-1, 1, DIAGONAL), (-1, -1, DIAGONAL)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < SIZE and 0 <= ny < SIZE:
                    best = max(best, alpha[nx, ny] * level // 255)
            px[x, y] = (0, 0, 0, best)
    out.alpha_composite(art)
    return out


def dreamcast():
    """The Dreamcast from above: white body, round lid, orange swirl, four ports."""
    img = canvas()
    d = ImageDraw.Draw(img)
    body = Image.new("L", img.size, 0)
    ImageDraw.Draw(body).rounded_rectangle(box(1, 3, 31, 29), radius=4 * S, fill=255)
    # Body: off-white, darker toward the front.
    vgradient(img, (1, 3, 31, 29), (236, 237, 240), (196, 198, 204), body)
    # A light rim along the top and left, a shade along the right.
    rim = Image.new("L", img.size, 0)
    ImageDraw.Draw(rim).rounded_rectangle(box(1, 3, 31, 29), radius=4 * S, outline=255, width=S)
    vgradient(img, (1, 3, 31, 29), (250, 250, 252), (170, 172, 178), rim)
    # The front panel: a darker band across the bottom with the four ports.
    front = Image.new("L", img.size, 0)
    ImageDraw.Draw(front).rounded_rectangle(box(1, 22, 31, 29), radius=4 * S, fill=255)
    ImageDraw.Draw(front).rectangle(box(1, 22, 31, 25), fill=255)
    vgradient(img, (1, 22, 31, 29), (184, 186, 192), (150, 152, 158), front)
    d.line([box(2, 22, 30, 22)[0], box(2, 22, 30, 22)[1], box(2, 22, 30, 22)[2], box(2, 22, 30, 22)[1]],
           fill=(120, 122, 128, 255), width=S // 2)
    for x in (4.5, 10.5, 17.5, 23.5):
        d.rounded_rectangle(box(x, 24.5, x + 4, 27), radius=S // 2, fill=(54, 56, 62, 255))
        d.rectangle(box(x + 1, 25.5, x + 3, 26), fill=(30, 31, 35, 255))
    # The lid: a large disc, lighter, with a soft groove around it.
    d.ellipse(box(5.6, 4.2, 26.4, 21.8), fill=(132, 134, 142, 255))
    lid = Image.new("L", img.size, 0)
    ImageDraw.Draw(lid).ellipse(box(6.8, 5.2, 25.2, 20.8), fill=255)
    vgradient(img, (6.8, 5.2, 25.2, 20.8), (248, 248, 250), (206, 208, 214), lid)
    # Power and open buttons at the back corners.
    for x in (2.6, 26.4):
        d.ellipse(box(x, 6, x + 3, 9), fill=(150, 152, 158, 255))
        d.ellipse(box(x + 0.5, 6.3, x + 2.5, 8.3), fill=(226, 228, 232, 255))
    # The power LED.
    d.ellipse(box(4, 23, 5.2, 23.8), fill=(255, 140, 30, 255))
    small = shrink(img)
    # The orange swirl, placed pixel by pixel: drawn large and shrunk it
    # turned into a blot. O = orange, o = its soft edge.
    px = small.load()
    for dy, row in enumerate(SWIRL):
        for dx, c in enumerate(row):
            if c != ".":
                px[SWIRL_AT[0] + dx, SWIRL_AT[1] + dy] = SWIRL_COLORS[c]
    return outline(small)


SWIRL = (
    "..oOOo..",
    ".O....O.",
    "O..OO..O",
    "O.O..O.O",
    "O.O.oO.O",
    "o.O....o",
    ".O.O..O.",
    "..o.OO..",
)
SWIRL_AT = (12, 9)
SWIRL_COLORS = {"O": (232, 88, 22, 255), "o": (240, 150, 110, 255)}


def arcade():
    """OpenEmu's 16-px arcade cabinet, redrawn at 32 px with the same palette."""
    img = canvas()
    d = ImageDraw.Draw(img)
    # Side panels, olive gold, darker in the middle like the original.
    sides = Image.new("L", img.size, 0)
    ImageDraw.Draw(sides).rectangle(box(1, 1, 31, 31), fill=255)
    vgradient(img, (1, 1, 31, 31), (157, 150, 0), (146, 137, 0), sides)
    for x0 in (1, 28):
        vgradient(img, (x0, 6, x0 + 3, 20), (66, 71, 26), (155, 152, 17))
        vgradient(img, (x0, 20, x0 + 3, 26), (54, 52, 20), (93, 88, 0))
    # The cabinet's inner frame.
    d.rectangle(box(4, 1, 28, 31), fill=(0, 0, 0, 255))
    # Marquee.
    d.rectangle(box(5, 2, 27, 4), fill=(41, 41, 41, 255))
    vgradient(img, (5, 4, 27, 6), (0, 60, 95), (0, 34, 54))
    d.rectangle(box(5, 6, 27, 7), fill=(0, 17, 28, 255))
    # Screen bezel and the screen, blue and brighter toward the bottom.
    d.rectangle(box(5, 7, 27, 18), fill=(29, 50, 62, 255))
    vgradient(img, (7, 8, 25, 17.5), (0, 86, 136), (0, 149, 235))
    d.rectangle(box(7, 8, 25, 8.6), fill=(11, 99, 149, 255))
    # A sprite on the screen: a little ship and two dots, as the original hints.
    d.rectangle(box(9, 14, 11, 16), fill=(129, 56, 88, 255))
    d.rectangle(box(9.5, 14.5, 10.5, 15.5), fill=(255, 0, 0, 255))
    d.rectangle(box(19, 13, 20, 14), fill=(0, 162, 255, 255))
    d.rectangle(box(22, 10, 23, 11), fill=(19, 169, 255, 255))
    # Control panel: black, a joystick and three buttons.
    d.rectangle(box(5, 18, 27, 21), fill=(9, 0, 0, 255))
    d.rectangle(box(8.5, 17, 9.5, 19), fill=(114, 113, 113, 255))
    d.ellipse(box(7.8, 16.2, 10.2, 18.4), fill=(255, 0, 0, 255))
    for x, color in ((14, (242, 200, 34)), (18, (0, 205, 0)), (22, (255, 0, 0))):
        d.ellipse(box(x, 18.6, x + 2, 20.4), fill=color + (255,))
    d.rectangle(box(5, 21, 27, 22), fill=(0, 0, 0, 255))
    # Coin door and kick panel.
    vgradient(img, (5, 22, 27, 26), (54, 54, 54), (25, 25, 25))
    d.rectangle(box(13, 23, 15, 25), fill=(242, 120, 20, 255))
    d.rectangle(box(17, 23, 19, 25), fill=(242, 120, 20, 255))
    vgradient(img, (5, 26, 27, 31), (86, 74, 0), (151, 142, 0))
    d.rectangle(box(5, 26, 27, 27), fill=(51, 45, 0, 255))
    return outline(shrink(img))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    dreamcast().save(out / "console_dc.png", optimize=True)
    arcade().save(out / "console_arcade.png", optimize=True)


if __name__ == "__main__":
    main()
