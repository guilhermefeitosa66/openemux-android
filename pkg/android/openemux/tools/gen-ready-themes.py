#!/usr/bin/env python3
"""The ready-made themes (issues 1018, 1146): the desktop's themes, converted to the files the app ships.

The desktop app (guilhermefeitosa66/OpenEmux, checked out next to this repository) is the source of every
ready-made theme: its `src/openemux/ui/assets/themes/<id>/theme.yaml` and the `library.svg` scene drawn for
it (issues 1012, 1127, 1129). This script copies the colors and renders the scene at three shapes, so a
phone in portrait, a phone in landscape and a tablet or unfolded foldable each get a picture laid out for
it, sharp and uncropped: the scenes have no viewBox on their root, their layers are pinned to the edges,
so writing a size on the root is all it takes to lay one out (`core/theme_images.py:sized_svg`).

The files it writes under src/main/assets are force-added to git (`git add -f`): RetroArch's .gitignore
ignores every folder named assets.

    tools/gen-ready-themes.py [--desktop PATH] [ID...]   # writes art/themes/<id>/, assets/themes/<id>/
    tools/gen-ready-themes.py --check                    # only checks the contrast, writes nothing

For each theme it writes:
  art/themes/<id>/library.svg                         the desktop's scene, as it was converted
  src/main/assets/themes/<id>/theme.yaml
  src/main/assets/themes/<id>/images/library.webp            portrait, 1080 x 2340
  src/main/assets/themes/<id>/images/library-landscape.webp  2340 x 1080
  src/main/assets/themes/<id>/images/library-square.webp     1600 x 1600

and fails when a text color reads under WCAG AA (4.5:1) on the surface it sits on. The worst contrast on the
dimmed picture (every pixel of it, not an average) is printed too, but not enforced: the scenes are the
desktop's, which ships them unchecked. Needs google-chrome and Pillow.
"""

import io
import os
import re
import shutil
import subprocess
import sys
import tempfile

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ART = os.path.join(ROOT, "art", "themes")
ASSETS = os.path.join(ROOT, "src", "main", "assets", "themes")
DESKTOP = os.path.normpath(os.path.join(ROOT, "..", "..", "..", "..", "OpenEmux"))
DESKTOP_THEMES = os.path.join("src", "openemux", "ui", "assets", "themes")

#: The ids, in the desktop's order (core/theme.py READY_MADE); data/theme/ReadyThemes.kt lists the same.
IDS = ["pastel", "dracula", "kitty", "neon", "tokyo-night", "rose-pine", "rose-pine-dawn", "nord", "nord-light",
       "gruvbox", "gruvbox-light", "solarized", "solarized-light", "everforest", "everforest-light"]

#: The shapes each scene is rendered at: (file suffix, width, height). The app draws the one whose shape is
#: closest to the area's (ui/theme/ThemeImages.kt), so the crop left is a few percent at most.
SHAPES = [("", 1080, 2340), ("-landscape", 2340, 1080), ("-square", 1600, 1600)]
QUALITY = 85

_ROOT_TAG = re.compile(r"<svg\b[^>]*>", re.DOTALL)
_SIZE_ATTRS = re.compile(r'\s(?:width|height|preserveAspectRatio)\s*=\s*("[^"]*"|\'[^\']*\')')


def sized_svg(text, width, height):
    """The scene with its root set to width x height (the desktop's core/theme_images.py:sized_svg)."""
    match = _ROOT_TAG.search(text)
    tag = _SIZE_ATTRS.sub("", match.group(0))
    extra = f' width="{width}" height="{height}"'
    if "viewBox" in tag:
        extra += ' preserveAspectRatio="xMidYMid slice"'
    tag = tag[:4] + extra + tag[4:]
    return text[:match.start()] + tag + text[match.end():]


def read_yaml(path):
    """The flat theme.yaml the desktop writes: `key: value` lines, strings quoted or not."""
    values = {}
    for line in open(path, encoding="utf-8"):
        line = line.rstrip("\n")
        if not line or line.startswith("#") or ":" not in line:
            continue
        key, raw = line.split(":", 1)
        raw = raw.strip()
        if len(raw) >= 2 and raw[0] == raw[-1] and raw[0] in "'\"":
            raw = raw[1:-1].replace("''", "'")
        values[key.strip()] = raw
    return values


# ---------------------------------------------------------------------------------------------------------------
# Contrast, as the app checks it (data/theme/UserTheme.kt): WCAG 2's ratio.


def lum(rgb):
    def ch(c):
        s = c / 255
        return s / 12.92 if s <= 0.03928 else ((s + 0.055) / 1.055) ** 2.4
    r, g, b = rgb
    return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)


def ratio(a, b):
    la, lb = lum(a), lum(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)


def rgb(hexstr):
    return tuple(int(hexstr[i:i + 2], 16) for i in (1, 3, 5))


PAIRS = [
    ("text_primary", ["window_bg", "library_bg", "card_bg", "popover_bg", "details_bg", "console_list_bg"]),
    ("text_secondary", ["window_bg", "library_bg", "card_bg", "popover_bg", "details_bg", "console_list_bg"]),
    ("sidebar_text_primary", ["sidebar_bg"]),
    ("sidebar_text_secondary", ["sidebar_bg"]),
    ("accent", ["window_bg", "card_bg"]),
    ("accent_button_fg", ["accent_button_bg"]),
]


def check(theme_id, values, image):
    problems = []
    for fg, bgs in PAIRS:
        for bg in bgs:
            r = ratio(rgb(values[fg]), rgb(values[bg]))
            if r < 4.5:
                problems.append(f"{fg} on {bg}: {r:.2f}")
    # Text drawn straight on the library reads on the picture dimmed toward library_bg: every pixel counts.
    dim, base = values["library_image_dim"], rgb(values["library_bg"])
    small = image.convert("RGB").resize((180, 390))
    worst = {}
    for px in small.get_flattened_data() if hasattr(small, 'get_flattened_data') else small.getdata():
        seen = tuple(round(p * (1 - dim) + b * dim) for p, b in zip(px, base))
        for fg in ("text_primary", "text_secondary", "accent"):
            r = ratio(rgb(values[fg]), seen)
            worst[fg] = min(worst.get(fg, 99), r)
    # The desktop's scenes are its own call (they have no check there): a picture under AA is reported, not refused.
    return problems, worst


def render(svg_text, width, height):
    with tempfile.TemporaryDirectory() as tmp:
        src = os.path.join(tmp, "art.html")
        with open(src, "w", encoding="utf-8") as f:
            f.write(f"<html><body style='margin:0;overflow:hidden'>{sized_svg(svg_text, width, height)}</body></html>")
        png = os.path.join(tmp, "art.png")
        subprocess.run(["google-chrome", "--headless=new", "--disable-gpu", "--hide-scrollbars", f"--window-size={width},{height}",
                        "--force-device-scale-factor=1", f"--screenshot={png}", "file://" + src],
                       check=True, capture_output=True, timeout=180)
        return Image.open(png).convert("RGB").copy()


#: Desktop keys the app does not read: the Table view's striped rows (issue 1059) have no Android counterpart.
DESKTOP_ONLY = ("row_alt_bg", "font_family", "density_fine", "sidebar_width")

#: theme.yaml keys whose value is a number.
NUMBERS = {"corner_radius", "border_width", "shadow_strength", "library_image_dim", "library_image_blur",
           "sidebar_image_dim", "sidebar_image_blur"}


def yaml_text(values):
    lines = ["version: 1"]
    for k, v in values.items():
        if k == "version":
            continue
        if k in NUMBERS:
            lines.append(f"{k}: {float(v):.1f}")
        elif k == "name":
            lines.append("name: '" + v.replace("'", "''") + "'")
        elif v.startswith("#"):
            lines.append(f"{k}: '{v}'")
        else:
            lines.append(f"{k}: {v}")
    return "\n".join(lines) + "\n"


def main():
    args = sys.argv[1:]
    only_check = "--check" in args
    desktop = DESKTOP
    if "--desktop" in args:
        desktop = args[args.index("--desktop") + 1]
    ids = [a for a in args if a in IDS] or IDS
    source = os.path.join(desktop, DESKTOP_THEMES)
    if not os.path.isdir(source):
        sys.exit(f"no desktop themes at {source}: pass --desktop PATH")
    failed = False
    for theme_id in ids:
        values = read_yaml(os.path.join(source, theme_id, "theme.yaml"))
        values["library_image"] = "images/library.webp"
        for key in DESKTOP_ONLY:
            values.pop(key, None)
        values.setdefault("library_image_dim", "0.4")  # the desktop's default; Android's own is 0.5
        svg_text = open(os.path.join(source, theme_id, "library.svg"), encoding="utf-8").read()
        rendered = {suffix: render(svg_text, w, h) for suffix, w, h in SHAPES}
        checked = dict(values, library_image_dim=float(values["library_image_dim"]))
        problems, worst = check(theme_id, checked, rendered[""])
        print(f"{theme_id}: worst on the picture " + ", ".join(f"{k} {v:.1f}" for k, v in worst.items()))
        for p in problems:
            print(f"  FAIL {p}")
        failed |= bool(problems)
        if only_check:
            continue
        os.makedirs(os.path.join(ART, theme_id), exist_ok=True)
        shutil.copyfile(os.path.join(source, theme_id, "library.svg"), os.path.join(ART, theme_id, "library.svg"))
        out = os.path.join(ASSETS, theme_id)
        shutil.rmtree(os.path.join(out, "images"), ignore_errors=True)
        os.makedirs(os.path.join(out, "images"), exist_ok=True)
        with open(os.path.join(out, "theme.yaml"), "w", encoding="utf-8") as f:
            f.write(yaml_text(values))
        sizes = []
        for suffix, image in rendered.items():
            buf = io.BytesIO()
            image.save(buf, "WEBP", quality=QUALITY, method=6)
            with open(os.path.join(out, "images", f"library{suffix}.webp"), "wb") as f:
                f.write(buf.getvalue())
            sizes.append(f"library{suffix}.webp {len(buf.getvalue()) // 1024} KiB")
        print("  " + ", ".join(sizes))
    credits = os.path.join(source, "CREDITS.md")
    if not only_check and os.path.isfile(credits):
        shutil.copyfile(credits, os.path.join(ART, "CREDITS.md"))
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
