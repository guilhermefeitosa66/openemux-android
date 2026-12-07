#!/bin/sh
# The RetroArch assets the engine draws (issue 1107), copied from libretro/retroarch-assets (CC BY 4.0) into
# src/main/assets/retroarch/. Only what is used: the glui menu's icons and the widget icons (the achievement popup,
# pause, rewind, fast forward...). The fonts are not taken from there: the app installs
# its own Inter as ozone/regular.ttf, ozone/bold.ttf and glui/font.ttf (launch/EngineAssets.kt).
#   tools/fetch-retroarch-assets.sh            # the pinned commit
#   REF=<commit> tools/fetch-retroarch-assets.sh
set -eu
cd "$(dirname "$0")/.."
REF=${REF:-8c918e2872482139273374ef4cc6c7aff34d7585}
OUT=src/main/assets/retroarch
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

git -C "$TMP" init -q
git -C "$TMP" remote add origin https://github.com/libretro/retroarch-assets
git -C "$TMP" config core.sparseCheckout true
printf '%s\n' /glui/ /xmb/monochrome/png/ > "$TMP/.git/info/sparse-checkout"
git -C "$TMP" fetch -q --depth 1 --filter=blob:none origin "$REF"
git -C "$TMP" checkout -q FETCH_HEAD

rm -rf "$OUT"
mkdir -p "$OUT/glui" "$OUT/xmb/monochrome/png"
cp "$TMP"/glui/*.png "$OUT/glui/"
# The icons gfx/gfx_widgets.c (gfx_widgets_icons_names) and gfx/widgets/gfx_widget_volume.c load, nothing else
# of the theme.
for icon in menu_pause menu_frameskip menu_rewind resume menu_hourglass menu_check menu_add menu_exit menu_info \
    menu_achievements menu_volume_med menu_volume_max menu_volume_min menu_volume_mute; do
  cp "$TMP/xmb/monochrome/png/$icon.png" "$OUT/xmb/monochrome/png/"
done
printf 'libretro/retroarch-assets %s\nLicense: CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/)\n' "$REF" \
  > "$OUT/SOURCE.txt"
du -sh "$OUT"
