#!/usr/bin/env python3
"""Draw console_ps2.png, the PlayStation 2, in the OpenEmu icon style.

OpenEmu has no PS2 icon. This one is the slim console lying flat, seen from
the front and a little above: the smooth lid with its glossy band, the two
thin ribs of the front, and the recessed base with the controller ports, the
USB ports and the vents. Eight coloured pixels on the front, the amount of
detail the PlayStation icon has. No wordmark. Drawn 8x larger and box-filtered
down; deterministic: running it twice writes the same bytes.

    tools/gen-console-ps2.py [output dir]
"""
import importlib.util
import sys
from pathlib import Path

from PIL import Image, ImageDraw

TOOLS = Path(__file__).resolve().parent


def _style():
    """gen-console-dc-arcade.py's canvas, boxes, gradients and outline: one style for the drawn icons."""
    spec = importlib.util.spec_from_file_location("gen_console_dc_arcade", TOOLS / "gen-console-dc-arcade.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


STYLE = _style()
S = STYLE.S
canvas, box, vgradient, shrink, outline = STYLE.canvas, STYLE.box, STYLE.vgradient, STYLE.shrink, STYLE.outline

EDGE_LIGHT = (128, 132, 146, 255)
RIB = (92, 95, 107, 255)
GROOVE = (20, 21, 25, 255)
SLOT = (14, 14, 18, 255)
VENT = (12, 12, 15, 255)
CONTACT = (120, 123, 134, 255)
EJECT = (84, 160, 255, 255)
POWER = (60, 205, 150, 255)
# The coloured detail, placed pixel by pixel at (22, 20) after the reduction.
MARK_AT = (22, 20)
MARK = (
    (None, (236, 72, 98), (244, 44, 78), None),
    (None, (206, 66, 92), (232, 48, 82), None),
    ((246, 212, 64), (236, 120, 72), (56, 190, 140), (72, 150, 240)),
)


def points(*pts):
    return [(x * S, y * S) for x, y in pts]


def quad(img, pts, top, bottom):
    """A polygon (32-px units) filled with a vertical gradient."""
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).polygon(points(*pts), fill=255)
    xs, ys = zip(*pts)
    vgradient(img, (min(xs), min(ys), max(xs), max(ys)), top, bottom, mask)


def place(img, pattern, at):
    for dy, row in enumerate(pattern):
        for dx, color in enumerate(row):
            if color:
                img.putpixel((at[0] + dx, at[1] + dy), color + (255,))


def ps2():
    img = canvas()
    d = ImageDraw.Draw(img)
    # The lid, lit from above, and the light along its back edge.
    quad(img, [(4, 7), (28, 7), (31, 20), (1, 20)], (92, 95, 108), (58, 60, 70))
    d.line(points((4, 7.5), (28, 7.5)), fill=(118, 122, 135, 255), width=S)
    # The glossy band across the lid.
    quad(img, [(12, 7), (15, 7), (14, 20), (11, 20)], (38, 40, 48), (22, 23, 28))
    d.line(points((15.4, 7), (14.4, 20)), fill=(126, 130, 144, 255), width=S // 2)
    d.line(points((12.9, 7.5), (12.4, 13)), fill=(120, 126, 146, 255), width=S // 2)
    # The front: lip, groove and rib, with the eject and power lights.
    d.rectangle(box(1, 20, 31, 21), fill=EDGE_LIGHT)
    d.rectangle(box(1, 21, 31, 22), fill=GROOVE)
    d.rectangle(box(1, 22, 31, 23), fill=RIB)
    d.rectangle(box(16, 21, 17, 22), fill=EJECT)
    d.rectangle(box(28, 21, 29, 22), fill=POWER)
    # The recessed base: controller ports, USB ports, vents.
    vgradient(img, (2, 23, 30, 27), (44, 46, 54), (28, 29, 34))
    for x in (3, 9):
        d.rectangle(box(x, 23.5, x + 5, 26), fill=SLOT)
        for k in (0.5, 2, 3.5):
            d.rectangle(box(x + k, 24, x + k + 1, 25), fill=CONTACT)
    for x in (15, 18):
        d.rectangle(box(x, 24, x + 2, 25), fill=CONTACT)
    for x in range(22, 29, 2):
        d.rectangle(box(x, 24, x + 1, 26), fill=VENT)
    small = shrink(img)
    place(small, MARK, MARK_AT)
    return outline(small)


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else STYLE.DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    ps2().save(out / "console_ps2.png", optimize=True)


if __name__ == "__main__":
    main()
