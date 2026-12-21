#!/usr/bin/env python3
"""Draw console_ps2.png, the PlayStation 2, in the OpenEmu icon style (issue 1414).

OpenEmu has no PS2 icon. This one is drawn the way tools/gen-console-dc-arcade.py
draws the Dreamcast: at 32 px like the other console_*.png, soft shading and a
1-px translucent black outline. It is the original console lying flat, seen
from the front and a little above, like the PlayStation icon: the black top
with its ridged left end, and below it the front face with the disc tray's
line, the two controller ports, the memory card slots and, at the right, the
reset and eject keys with the blue light. No logo, no wordmark. Drawn 8x larger
and box-filtered down; deterministic: running it twice writes the same bytes.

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

# The black shell: its top lit from above, the front face in its own shade.
TOP = ((74, 77, 88), (40, 42, 49))
FRONT = ((36, 38, 44), (20, 21, 25))
RIDGE = (24, 25, 30, 255)
RIDGE_LIGHT = (98, 102, 114, 255)
SLOT = (12, 12, 15, 255)
PORT = (58, 61, 70, 255)
KEY = (66, 69, 78, 255)
BLUE = (70, 150, 255, 255)


def mask(draw_shape):
    m = Image.new("L", (32 * S, 32 * S), 0)
    draw_shape(ImageDraw.Draw(m))
    return m


def ps2():
    img = canvas()
    d = ImageDraw.Draw(img)
    top = mask(lambda m: m.rounded_rectangle(box(1, 6, 31, 20), radius=2 * S, fill=255))
    front = mask(lambda m: m.rounded_rectangle(box(1, 18, 31, 27), radius=2 * S, fill=255))
    vgradient(img, (1, 6, 31, 20), *TOP, top)
    vgradient(img, (1, 18, 31, 27), *FRONT, front)
    # A light rim along the top's back edge.
    rim = mask(lambda m: m.rounded_rectangle(box(1, 6, 31, 20), radius=2 * S, outline=255, width=S // 2))
    vgradient(img, (1, 6, 31, 20), (132, 136, 150), (60, 63, 72), rim)
    # The ridged left end of the top: grooves, each with a lit edge under it.
    for y in (8.4, 10.6, 12.8, 15.0):
        d.rectangle(box(2.6, y, 10.4, y + 0.9), fill=RIDGE)
        d.rectangle(box(2.6, y + 0.9, 10.4, y + 1.3), fill=RIDGE_LIGHT)
    # The step between the ridged end and the flat top.
    d.rectangle(box(11.2, 7.4, 11.8, 18.4), fill=RIDGE)
    # The front: the edge where it meets the top, then the disc tray's line across the right part.
    d.rectangle(box(1.6, 18.6, 30.4, 19.2), fill=RIDGE_LIGHT)
    d.rectangle(box(10.4, 20.6, 29.6, 21.3), fill=SLOT)
    # Two memory card slots over the two controller ports, at the left.
    for x in (3.0, 6.8):
        d.rectangle(box(x, 20.8, x + 2.8, 21.4), fill=SLOT)
        d.rounded_rectangle(box(x, 22.6, x + 2.8, 25.0), radius=S // 2, fill=PORT)
        d.rectangle(box(x + 0.6, 23.4, x + 2.2, 24.2), fill=SLOT)
    # Reset and eject at the right, the blue light beside them.
    for y in (22.4, 24.4):
        d.rounded_rectangle(box(26.2, y, 29.4, y + 1.3), radius=S // 2, fill=KEY)
    d.ellipse(box(24.4, 22.6, 25.4, 23.6), fill=BLUE)
    return outline(shrink(img))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else STYLE.DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    ps2().save(out / "console_ps2.png", optimize=True)


if __name__ == "__main__":
    main()
