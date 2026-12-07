#!/usr/bin/env python3
"""The Arcade system's game names (issue 1146, the desktop's issue 1142): set name -> title.

An arcade game is a zip named by a short code (`sf2.zip`); the library shows the game's real name instead. The names
come from libretro-database (https://github.com/libretro/libretro-database, `metadat/fbneo-split/FBNeo - Arcade
Games.dat`), licensed CC-BY-SA-4.0 and credited in the app's licenses. FinalBurn Neo's own DAT is not used: its
non-commercial license does not fit OpenEmux's MIT (the maintainer's decision on issue 1142).

    tools/gen-arcade-names.py                 # downloads the DAT, writes src/main/assets/arcade/names.tsv.gz
    tools/gen-arcade-names.py --dat FILE      # from a DAT already on disk

The file it writes (force-added to git: RetroArch's .gitignore ignores every folder named assets) is UTF-8 text,
gzipped: comment lines start with '#', then one `set<TAB>title<TAB>year<TAB>publisher` line per game.
"""

import gzip
import os
import re
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(os.path.dirname(HERE), "src", "main", "assets", "arcade", "names.tsv.gz")
URL = ("https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/fbneo-split/"
       "FBNeo%20-%20Arcade%20Games.dat")

GAME = re.compile(r'game \(\s*name "((?:[^"\\]|\\.)*)"(.*?)\n\)', re.S)
FIELD = re.compile(r'^\s*(releaseyear|publisher) "((?:[^"\\]|\\.)*)"', re.M)
ROM = re.compile(r'rom \( name (\S+)\.zip ')


def clean(text):
    return text.replace('\\"', '"').replace("\t", " ").strip()


def parse(text):
    games = {}
    for title, body in GAME.findall(text):
        rom = ROM.search(body)
        if not rom:
            continue
        fields = dict(FIELD.findall(body))
        games.setdefault(rom.group(1).lower(), (clean(title), clean(fields.get("releaseyear", "")), clean(fields.get("publisher", ""))))
    return games


def main():
    args = sys.argv[1:]
    if "--dat" in args:
        text = open(args[args.index("--dat") + 1], encoding="utf-8", errors="replace").read()
    else:
        with urllib.request.urlopen(URL, timeout=120) as response:
            text = response.read().decode("utf-8", errors="replace")
    version = re.search(r'version (\S+)', text)
    games = parse(text)
    lines = [
        "# Arcade game names for OpenEmux, from libretro-database (metadat/fbneo-split/FBNeo - Arcade Games.dat"
        + (f", version {version.group(1)}" if version else "") + ").",
        "# License: CC-BY-SA-4.0, https://github.com/libretro/libretro-database",
        "# set\ttitle\tyear\tpublisher",
    ] + [f"{key}\t{title}\t{year}\t{publisher}" for key, (title, year, publisher) in sorted(games.items())]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with gzip.open(OUT, "wt", encoding="utf-8", compresslevel=9) as f:
        f.write("\n".join(lines) + "\n")
    print(f"{len(games)} games, {os.path.getsize(OUT) // 1024} KiB")


if __name__ == "__main__":
    main()
