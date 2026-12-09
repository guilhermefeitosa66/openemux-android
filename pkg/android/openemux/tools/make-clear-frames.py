#!/usr/bin/env python3
"""Make the see-through "Clear" shells, cart_<console>_clear, in res/drawable-nodpi.

The desktop app draws "Clear" as see-through plastic (OpenEmux issue 1236), and
this makes the same art for Android (issue 1281). For each console it:

1. mixes the clear tint from the console's black and white shells, the way the
   app mixes a free colour (CartColors.mix, the desktop's mix_shell);
2. fades the shell by the desktop's ``clearness`` layer at the Clear swatch's
   opacity -- flat faces see-through, ridges, grooves and the outline nearly
   solid, so the silhouette reads on any background -- and puts the desktop's
   ``board`` layer underneath: the console's own circuit board.

The layers are the desktop's ``see-through/<CONSOLE>.svg`` (made there by
tools/make_see_through_layers.py from the white shell this app renders), so
both apps draw one board per console. The label window is never faded: the
app draws the label as a rectangle under the frame, so the clearness is
cleared over the whole label rectangle of data/Console.kt, which keeps the
label opaque and hides its corners behind the plastic.

Only the black and white shells are read, never the clear one, so running it
again gives the same files. tools/render-cartridge-frames.py runs it after
each console it renders.

    tools/make-clear-frames.py                      # every console with layers
    tools/make-clear-frames.py GB N64               # only these
    tools/make-clear-frames.py --layers DIR         # the desktop's see-through/ elsewhere
    tools/make-clear-frames.py --check              # are the committed Clear shells see-through?

Needs Pillow and numpy.
"""
import argparse
import base64
import io
import re
import subprocess
import sys
from pathlib import Path

import numpy as np
from PIL import Image

TOOLS = Path(__file__).resolve().parent
OUT_DIR = TOOLS.parent / "src/main/res/drawable-nodpi"
CONSOLE_KT = TOOLS.parent / "src/main/java/com/openemux/mobile/data/Console.kt"
def _desktop_layers():
    """The see-through/ folder of the OpenEmux checkout next to this repository's main checkout.

    Found from git's common dir, so a worktree (../openemux-android-wt/<name>) finds it too."""
    root = TOOLS.parents[3]
    try:
        common = subprocess.run(["git", "-C", str(TOOLS), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                                check=True, capture_output=True, text=True).stdout.strip()
        root = Path(common).parent
    except (OSError, subprocess.CalledProcessError):
        pass
    return root.parent / "OpenEmux/src/openemux/ui/assets/images/cartridges/see-through"


DESKTOP_LAYERS = _desktop_layers()

#: The swatches the mix runs between and the clear tint (tools/gen-cartridge-colors.py's PALETTE).
BLACK, WHITE, TINT = "#26262A", "#E8E4DA", "#B9C0C7"
#: The desktop's Clear swatch is #B9C0C76B: its opacity.
OPACITY = 0x6B / 255
WEBP_QUALITY = 90


def hex_rgb(value):
    return np.array([int(value[i:i + 2], 16) for i in (1, 3, 5)], np.float32)


def mix(dark, light, tint=TINT):
    """CartColors.mix over whole images: per channel x + k (y - x), clamped; the black shell's alpha."""
    floor, ceiling = hex_rgb(BLACK), hex_rgb(WHITE)
    k = (hex_rgb(tint) - floor) / (ceiling - floor)
    out = dark.astype(np.float32).copy()
    out[..., :3] = np.clip(np.rint(dark[..., :3] + k * (light[..., :3].astype(np.float32) - dark[..., :3])), 0, 255)
    return out


def layers(path, size):
    """The desktop's board (RGBA) and clearness (0..1) at ``size``."""
    text = path.read_text()
    found = {
        m.group(1): Image.open(io.BytesIO(base64.b64decode(re.sub(r"\s", "", m.group(2)))))
        for m in re.finditer(r'<image\b[^>]*?\bid="([^"]+)"[^>]*?href="data:image/png;base64,([^"]+)"', text, re.S)
    }
    missing = {"board", "clearness"} - set(found)
    if missing:
        raise ValueError(f"{path.name}: no {' or '.join(sorted(missing))} layer")
    board = found["board"].convert("RGBA").resize(size, Image.LANCZOS)
    clearness = found["clearness"].convert("LA").resize(size, Image.BILINEAR)
    # The clearness is an alpha mask (black, like the desktop's cairo mask): how much of the shell lets the light through.
    c = np.asarray(clearness, np.float32) / 255.0
    return np.asarray(board, np.float32), c[..., 1]


def label_rects(text=None):
    """Each frame's label rectangle as fractions (left, top, width, height), from data/Console.kt."""
    num = r"([\d.]+)f"
    pattern = re.compile(r'frame\("cart_(\w+)",\s*' + r",\s*".join([num] * 6) + r"\)")
    rects = {}
    for name, *vals in pattern.findall(text if text is not None else CONSOLE_KT.read_text()):
        w, h, x, y, lw, lh = (float(v) for v in vals)
        rects[name.upper()] = (x / w, y / h, lw / w, lh / h)
    return rects


def clear_label(clearness, rect):
    """``clearness`` with the label rectangle (and its anti-aliased edge pixel) left solid."""
    h, w = clearness.shape
    left, top, lw, lh = rect
    x0, y0 = max(0, int(np.floor(left * w)) - 1), max(0, int(np.floor(top * h)) - 1)
    x1, y1 = min(w, int(np.ceil((left + lw) * w)) + 1), min(h, int(np.ceil((top + lh) * h)) + 1)
    out = clearness.copy()
    out[y0:y1, x0:x1] = 0
    return out


def see_through(shell, board, clearness, opacity=OPACITY):
    """The desktop's apply_see_through on straight RGBA: the shell faded by the clearness over the board."""
    keep = 1 - (1 - opacity) * clearness
    sa = shell[..., 3] / 255.0 * keep
    ba = board[..., 3] / 255.0
    alpha = sa + ba * (1 - sa)
    safe = np.where(alpha > 0, alpha, 1)[..., None]
    rgb = (shell[..., :3] * sa[..., None] + board[..., :3] * (ba * (1 - sa))[..., None]) / safe
    out = np.dstack([rgb, alpha * 255])
    out[alpha == 0] = 0
    return Image.fromarray(np.clip(np.rint(out), 0, 255).astype(np.uint8), "RGBA")


def drawable(console, color):
    """The drawable of ``console`` in ``color``, whichever of .webp/.png it is, or None."""
    base = f"cart_{console.lower()}_{color}"
    return next((p for p in (OUT_DIR / f"{base}.webp", OUT_DIR / f"{base}.png") if p.is_file()), None)


def save(img, target):
    if target.suffix == ".webp":
        img.save(target, "WEBP", quality=WEBP_QUALITY, method=6, alpha_quality=100, exact=False)
    else:
        img.save(target, optimize=True)


def make(console, layers_dir, rects):
    """Write cart_<console>_clear in the format its black shell has; returns the path."""
    dark_path, light_path = drawable(console, "black"), drawable(console, "white")
    if dark_path is None or light_path is None:
        raise FileNotFoundError(f"{console}: no black and white shells to mix from")
    if console not in rects:
        raise KeyError(f"{console}: no frame in Console.kt")
    dark = np.asarray(Image.open(dark_path).convert("RGBA"))
    light = np.asarray(Image.open(light_path).convert("RGBA"))
    if dark.shape != light.shape:
        raise ValueError(f"{console}: the black and white shells differ in size")
    size = (dark.shape[1], dark.shape[0])
    board, clearness = layers(layers_dir / f"{console}.svg", size)
    out = see_through(mix(dark, light), board, clear_label(clearness, rects[console]))
    target = OUT_DIR / f"cart_{console.lower()}_clear{dark_path.suffix}"
    # One resource name, one file: a clear shell of the other format would not build.
    for stale in (OUT_DIR / f"cart_{console.lower()}_clear.webp", OUT_DIR / f"cart_{console.lower()}_clear.png"):
        if stale != target:
            stale.unlink(missing_ok=True)
    save(out, target)
    return target


#: A Clear shell has at least this share of its body (outside the label rectangle) see-through, alpha below
#: 250; a solid one has none. Low because the PC Engine's HuCard is nearly all label (about 1 %); the others
#: are 20 to 90 %.
MIN_SEE_THROUGH = 0.005


def check(console, rects):
    """Problems with the committed Clear shell of ``console``: see-through body, solid label rectangle."""
    if console not in rects:
        return [f"{console}: no frame in Console.kt"]
    clear_path, white_path = drawable(console, "clear"), drawable(console, "white")
    if clear_path is None or white_path is None:
        return [f"{console}: no clear or white shell"]
    clear = np.asarray(Image.open(clear_path).convert("RGBA"))[..., 3].astype(np.int32)
    white = np.asarray(Image.open(white_path).convert("RGBA"))[..., 3].astype(np.int32)
    if clear.shape != white.shape:
        return [f"{console}: the clear and white shells differ in size"]
    inside = clear_label(np.ones(clear.shape, np.float32), rects[console]) == 0
    body = (white >= 250) & ~inside
    problems = []
    share = float(((clear < 250) & body).sum()) / max(1, int(body.sum()))
    if share < MIN_SEE_THROUGH:
        problems.append(f"{console}: only {share:.0%} of the body is see-through")
    if np.abs(clear[inside] - white[inside]).max(initial=0) > 2:
        problems.append(f"{console}: the label rectangle is not as solid as the white shell's")
    return problems


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("consoles", nargs="*", metavar="CONSOLE")
    ap.add_argument("--layers", type=Path, default=DESKTOP_LAYERS,
                    help="the desktop's see-through/ folder (default: the OpenEmux checkout next to this one)")
    ap.add_argument("--check", action="store_true", help="only check the committed Clear shells (no layers needed)")
    args = ap.parse_args(argv)
    rects = label_rects()
    if args.check:
        consoles = [c.upper() for c in args.consoles] or sorted(rects)
        problems = [p for c in consoles for p in check(c, rects)]
        print("\n".join(problems) or f"{len(consoles)} Clear shells are see-through, their labels solid")
        return 1 if problems else 0
    if not args.layers.is_dir():
        ap.error(f"no see-through layers at {args.layers}; pass --layers")
    available = sorted(p.stem for p in args.layers.glob("*.svg"))
    consoles = [c.upper() for c in args.consoles] or available
    unknown = [c for c in consoles if c not in available]
    if unknown:
        ap.error(f"no layers for {' '.join(unknown)}; known: {' '.join(available)}")
    for console in consoles:
        print(make(console, args.layers, rects).name, flush=True)


if __name__ == "__main__":
    sys.exit(main())
