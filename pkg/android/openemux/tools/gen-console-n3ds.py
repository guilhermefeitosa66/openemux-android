#!/usr/bin/env python3
"""Draw console_n3ds.png, the Nintendo 3DS, in the OpenEmu icon style (issue 1391).

OpenEmu has no 3DS icon. This one is drawn the way tools/gen-console-dc-arcade.py
draws the Dreamcast: at 32 px like the other console_*.png, a front view of the
open console in its launch colour (Aqua Blue), soft shading and a 1-px
translucent black outline. The top half holds the wide top screen; the bottom
half the smaller touch screen between the Circle Pad over the D-pad and the four
face buttons, as the console has them. No logo, no wordmark. Drawn 8x larger
and box-filtered down; deterministic: running it twice writes the same bytes.

    tools/gen-console-n3ds.py [output dir]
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

# Aqua Blue: the shell lit from above, and the darker inner panels.
SHELL = ((92, 178, 222), (40, 112, 168))
PANEL = ((58, 136, 190), (30, 88, 140))
BEZEL = (24, 26, 32, 255)
SCREEN = ((86, 92, 104), (52, 56, 66))
CONTROL = (34, 36, 42, 255)
CONTROL_LIGHT = (96, 100, 110, 255)
HINGE = ((30, 84, 130), (22, 62, 98))


def mask(draw_shape):
    m = Image.new("L", (32 * S, 32 * S), 0)
    draw_shape(ImageDraw.Draw(m))
    return m


def n3ds():
    img = canvas()
    d = ImageDraw.Draw(img)
    # The two halves: the lid on top, the base below, both rounded, the hinge between them.
    lid = mask(lambda m: m.rounded_rectangle(box(1, 1, 31, 15.5), radius=3 * S, fill=255))
    base = mask(lambda m: m.rounded_rectangle(box(1, 16.5, 31, 31), radius=3 * S, fill=255))
    vgradient(img, (1, 1, 31, 15.5), *SHELL, lid)
    vgradient(img, (1, 16.5, 31, 31), *SHELL, base)
    vgradient(img, (3, 15, 29, 17), *HINGE)
    # A light rim along each half's top edge.
    for y0, y1 in ((1, 15.5), (16.5, 31)):
        rim = mask(lambda m, y0=y0, y1=y1: m.rounded_rectangle(box(1, y0, 31, y1), radius=3 * S, outline=255, width=S // 2))
        vgradient(img, (1, y0, 31, y1), (170, 220, 244), (60, 130, 180), rim)
    # The top screen: wide, in a black bezel.
    d.rounded_rectangle(box(4.5, 2.6, 27.5, 14), radius=S, fill=BEZEL)
    vgradient(img, (6, 3.8, 26, 12.8), *SCREEN)
    # The base's inner panel, the touch screen in its bezel.
    panel = mask(lambda m: m.rounded_rectangle(box(2.4, 17.6, 29.6, 30), radius=2 * S, fill=255))
    vgradient(img, (2.4, 17.6, 29.6, 30), *PANEL, panel)
    d.rounded_rectangle(box(9.5, 18.2, 22.5, 28.4), radius=S, fill=BEZEL)
    vgradient(img, (10.6, 19.2, 21.4, 27.4), *SCREEN)
    # Left: the Circle Pad over the D-pad.
    d.ellipse(box(3.2, 18.4, 8.4, 23.6), fill=CONTROL)
    d.ellipse(box(4.2, 19.4, 7.4, 22.6), fill=CONTROL_LIGHT)
    d.rectangle(box(5.1, 24.2, 6.5, 29), fill=CONTROL)
    d.rectangle(box(3.4, 25.9, 8.2, 27.3), fill=CONTROL)
    # Right: the four face buttons in a diamond.
    for cx, cy in ((26.2, 20.2), (28.1, 22.2), (26.2, 24.2), (24.3, 22.2)):
        d.ellipse(box(cx - 0.95, cy - 0.95, cx + 0.95, cy + 0.95), fill=CONTROL)
    # Start and Select under the buttons, and the power LED.
    for x in (24, 26.6):
        d.rounded_rectangle(box(x, 27.2, x + 1.8, 28.2), radius=S // 2, fill=CONTROL)
    d.ellipse(box(27.6, 15.4, 28.6, 16.4), fill=(70, 200, 255, 255))
    return outline(shrink(img))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else STYLE.DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    n3ds().save(out / "console_n3ds.png", optimize=True)


if __name__ == "__main__":
    main()
