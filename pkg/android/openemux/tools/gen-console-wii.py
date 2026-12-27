#!/usr/bin/env python3
"""Draw console_wii.png, the Nintendo Wii, in the OpenEmu icon style (issue 1511).

OpenEmu has no Wii icon. This one is drawn the way tools/gen-console-ps2.py
draws the PlayStation 2: at 32 px like the other console_*.png, soft shading
and a 1-px translucent black outline. It is the console standing upright on
its stand, seen from the front and a little to the left: the white front face
with the disc slot down it and its light-blue glow, the narrow left side in its
own shade, the flap over the SD slot at the bottom, and the oval stand under
it. No logo, no wordmark. Drawn 8x larger and box-filtered down; deterministic:
running it twice writes the same bytes.

    tools/gen-console-wii.py [output dir]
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

# The white shell: the front face lit, the left side a shade darker, the stand a cool grey.
FRONT = ((250, 251, 252), (214, 217, 222))
SIDE = ((206, 209, 215), (168, 172, 180))
STAND = ((196, 200, 207), (134, 139, 148))
SEAM = (160, 164, 172, 255)
SLOT = (52, 56, 64, 255)
GLOW = (96, 196, 240, 255)
GLOW_SOFT = (168, 222, 246, 255)
FLAP = (226, 229, 233, 255)


def mask(draw_shape):
    m = Image.new("L", (32 * S, 32 * S), 0)
    draw_shape(ImageDraw.Draw(m))
    return m


def wii():
    img = canvas()
    d = ImageDraw.Draw(img)
    # The oval stand, under everything.
    stand = mask(lambda m: m.ellipse(box(7, 24.6, 25, 30), fill=255))
    vgradient(img, (7, 24.6, 25, 30), *STAND, stand)
    # The narrow left side, then the front face over it.
    side = mask(lambda m: m.rounded_rectangle(box(9.6, 2.4, 14, 27.4), radius=1.6 * S, fill=255))
    vgradient(img, (9.6, 2.4, 14, 27.4), *SIDE, side)
    front = mask(lambda m: m.rounded_rectangle(box(12.4, 2, 22.4, 27), radius=1.6 * S, fill=255))
    vgradient(img, (12.4, 2, 22.4, 27), *FRONT, front)
    # The edge where the side meets the front.
    d.rectangle(box(12.4, 3.4, 12.9, 25.6), fill=SEAM)
    # The disc slot down the front, its blue glow beside it.
    d.rounded_rectangle(box(16.6, 4.2, 17.4, 21.6), radius=S // 3, fill=SLOT)
    d.rectangle(box(17.4, 4.6, 18.0, 21.2), fill=GLOW)
    d.rectangle(box(18.0, 5.2, 18.4, 20.6), fill=GLOW_SOFT)
    # The power and reset keys at the top, the eject key under the slot.
    d.rounded_rectangle(box(19.6, 3.6, 21.0, 4.6), radius=S // 3, fill=SEAM)
    d.rounded_rectangle(box(19.6, 5.4, 21.0, 6.2), radius=S // 3, fill=SEAM)
    d.rounded_rectangle(box(16.4, 22.4, 17.6, 23.4), radius=S // 3, fill=SEAM)
    # The flap over the SD slot, along the bottom of the front.
    d.rounded_rectangle(box(13.6, 24.0, 21.4, 25.8), radius=S // 2, fill=FLAP, outline=SEAM, width=S // 4)
    return outline(shrink(img))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else STYLE.DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    wii().save(out / "console_wii.png", optimize=True)


if __name__ == "__main__":
    main()
