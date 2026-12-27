#!/usr/bin/env python3
"""Draw console_pokemini.png, the Pokémon Mini, in the OpenEmu icon style (issue 1512).

OpenEmu has no Pokémon Mini icon. This one is drawn the way tools/gen-console-ps2.py
draws the PlayStation 2: at 32 px like the other console_*.png, soft shading and a
1-px translucent black outline. It is the handheld in Blue, its launch colour, seen
from the front and a little above: the rounded shell, its top edge lit, the dark
bezel round the small monochrome screen, the D-pad at the lower left, B and A on the
diagonal at the lower right with the smaller C above A, and the Power key on the top
edge. No logo, no wordmark. Drawn 8x larger and box-filtered down; deterministic:
running it twice writes the same bytes.

    tools/gen-console-pokemini.py [output dir]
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

# The blue shell, lit from above; its rim a lighter blue.
SHELL = ((112, 158, 226), (46, 88, 160))
RIM = ((176, 204, 244), (70, 112, 182))
BEZEL = (30, 36, 52, 255)
LCD = ((176, 188, 164), (138, 150, 128))
DPAD = (34, 42, 62, 255)
DPAD_LIGHT = (84, 98, 128, 255)
BUTTON = (38, 48, 72, 255)
BUTTON_LIGHT = (120, 136, 170, 255)
POWER = (40, 54, 86, 255)


def mask(draw_shape):
    m = Image.new("L", (32 * S, 32 * S), 0)
    draw_shape(ImageDraw.Draw(m))
    return m


def button(d, x, y, r):
    """A round button seen a little from above: its face, and a lit crescent at its top."""
    d.ellipse(box(x - r, y - r, x + r, y + r), fill=BUTTON)
    d.chord(box(x - r * 0.7, y - r * 0.8, x + r * 0.7, y + r * 0.2), 200, 340, fill=BUTTON_LIGHT)


def pokemini():
    img = canvas()
    d = ImageDraw.Draw(img)
    # The Power key on the top edge, behind the shell.
    d.rounded_rectangle(box(21.0, 4.2, 25.6, 6.4), radius=S // 2, fill=POWER)
    body = mask(lambda m: m.rounded_rectangle(box(1.5, 5.2, 30.5, 28.0), radius=9 * S, fill=255))
    vgradient(img, (1.5, 5.2, 30.5, 28.0), *SHELL, body)
    rim = mask(lambda m: m.rounded_rectangle(box(1.5, 5.2, 30.5, 28.0), radius=9 * S, outline=255, width=S // 2))
    vgradient(img, (1.5, 5.2, 30.5, 28.0), *RIM, rim)
    # The bezel and the 96 x 64 screen (3:2) in it.
    d.rounded_rectangle(box(8.0, 7.6, 24.0, 17.2), radius=S, fill=BEZEL)
    lcd = mask(lambda m: m.rectangle(box(10.0, 9.2, 22.0, 15.6), fill=255))
    vgradient(img, (10.0, 9.2, 22.0, 15.6), *LCD, lcd)
    # The D-pad: a cross with a lit top edge on each arm.
    d.rectangle(box(6.0, 18.0, 8.4, 25.2), fill=DPAD)
    d.rectangle(box(3.6, 20.4, 10.8, 22.8), fill=DPAD)
    d.rectangle(box(6.0, 18.0, 8.4, 18.5), fill=DPAD_LIGHT)
    d.rectangle(box(3.6, 20.4, 10.8, 20.9), fill=DPAD_LIGHT)
    # B and A on the diagonal, the smaller C above A.
    button(d, 20.8, 23.4, 1.9)
    button(d, 25.0, 20.8, 1.9)
    button(d, 27.4, 17.0, 1.3)
    return outline(shrink(img))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else STYLE.DRAWABLES
    out.mkdir(parents=True, exist_ok=True)
    pokemini().save(out / "console_pokemini.png", optimize=True)


if __name__ == "__main__":
    main()
