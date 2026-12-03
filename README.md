<p align="center">
  <img src="pkg/android/openemux/docs/readme/logo.png" alt="OpenEmux" width="160"/>
</p>

<h1 align="center">OpenEmux for Android</h1>

<p align="center">
  Your retro game library on the phone: games as cartridges, a controller for each console, and RetroArch underneath.
</p>

<p align="center">
  <a href="https://openemux.libre-apps.org/">
    <img src="https://img.shields.io/badge/Website-openemux-8b5cf6?style=for-the-badge" alt="OpenEmux website"/>
  </a>
  &nbsp;
  <a href="https://github.com/guilhermefeitosa66/OpenEmux/releases/latest">
    <img src="https://img.shields.io/github/v/release/guilhermefeitosa66/OpenEmux?label=Download%20APK&style=for-the-badge&logo=android&logoColor=white" alt="Download the latest APK"/>
  </a>
  &nbsp;
  <a href="COPYING">
    <img src="https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge" alt="GPLv3 license"/>
  </a>
</p>

<p align="center">
  <a href="https://github.com/guilhermefeitosa66/openemux-android/actions/workflows/Android.yml">
    <img src="https://github.com/guilhermefeitosa66/openemux-android/actions/workflows/Android.yml/badge.svg?branch=openemux-mobile" alt="CI Android status"/>
  </a>
</p>

---

## About

This is the Android app of [OpenEmux](https://openemux.libre-apps.org/), a frontend for retro consoles.
On the desktop, [OpenEmux](https://github.com/guilhermefeitosa66/OpenEmux) is a GTK app for Linux and
Windows; on the phone it is this app, with the same library ideas, the same eight languages and theme
files the two share.

The repository is a fork of [RetroArch](https://github.com/libretro/RetroArch). RetroArch's engine runs
the games, with its [libretro](https://www.libretro.com/) cores, almost unchanged; everything you see
around it (the library, the settings, the on-screen controllers, the pause menu) is a new frontend in
Kotlin and Jetpack Compose, in [`pkg/android/openemux/`](pkg/android/openemux/). RetroArch's own menus
are still there, one tile away in the pause menu, for whoever wants them.

## Screenshots

| Library | In game | Nintendo DS |
|:---:|:---:|:---:|
| <img src="pkg/android/openemux/docs/readme/library.png" alt="The Super Nintendo shelf, games shown as cartridges" width="250"/> | <img src="pkg/android/openemux/docs/readme/game-snes.png" alt="A Super Nintendo game with its on-screen controller, upright" width="250"/> | <img src="pkg/android/openemux/docs/readme/game-nds.png" alt="A Nintendo DS game with both screens and its controller, upright" width="250"/> |

<p align="center">
  <img src="pkg/android/openemux/docs/readme/game-gba-landscape.png" alt="A Game Boy Advance game with its on-screen controller, landscape" width="760"/>
</p>

<sub>Games shown are fictional and for illustration only. They are not real games for these consoles,
and their artwork was created with AI.</sub>

## Download

- **[Download the latest APK](https://github.com/guilhermefeitosa66/OpenEmux/releases/latest/download/OpenEmux-mobile.apk)**
  from the [OpenEmux releases](https://github.com/guilhermefeitosa66/OpenEmux/releases), where it ships
  next to the desktop packages. Android 8 or newer, 64-bit (arm64). It is not on the Play Store yet:
  allow your browser or file manager to install apps when Android asks. Updates install the same way,
  over the previous version.
- **Betas** of features still being tested are pre-releases in
  [openemux-builds](https://github.com/guilhermefeitosa66/openemux-builds/releases).

The APK carries no emulator cores: the first time it opens, it downloads the ones every console needs
from the RetroArch buildbot. Then import your games from the Import tab, or copy each one into its
console's folder under `Android/data/com.openemux.mobile/files/roms/` on the phone (`roms/SFC/` for
the Super Nintendo, `roms/GBA/` for the Game Boy Advance and so on; the app creates one per console).
OpenEmux never downloads games or BIOS files; you bring your own.

## Features

- **31 consoles**, from the Atari 2600 to the Nintendo DS, the PlayStation Portable and the GameCube, each
  with a libretro core picked for it (and others to choose from, per console or per game).
- **A library that looks like one**: games as cartridges with their labels, or as covers, a list or a
  table; favourites, search, a shelf per console in the order you like, and a game page with its
  metadata, save states and achievements.
- **Artwork**: covers matched to your files, cartridge labels from ScreenScraper, and an artwork manager
  to search, pick, crop or replace any of them.
- **A controller for each console**, laid out like the original pad, in portrait and in landscape, in
  the console's colour variants. Edit any of them in the skin editor, make your own, or import one.
  Anchor mode holds a button while your finger stays down.
- **Gamepads**: connect one and the on-screen controller steps aside; the menus follow the D-pad.
- **A pause menu of its own**: continue, restart, save and load states with thumbnails, fast forward,
  slow motion, shaders, mute, the controller skin, and RetroArch's own menu.
- **RetroAchievements**, with hardcore mode and each game's progress in the library.
- **Cheats** per game, applied at launch, with `.cht` import and export.
- **Share nearby**: send games with their saves, states and artwork, BIOS files and controller skins to
  another phone or to the desktop app on the same network.
- **Backups and exports**: a game's file and save out, a save from another emulator in.
- **Themes**: light and dark, ready-made themes, and your own made in the theme editor, in a file the
  desktop app reads too.
- **Eight languages**: English, Deutsch, Español, Français, Português (Brasil), 日本語, 简体中文 and
  தமிழ், following the phone or chosen in Settings.

## Building

You need the Android SDK with platform 36, NDK 28 (`~/Android/Sdk/ndk/28.2.13676358` is the default;
set `NDK=` for another path) and JDK 17.

1. **`pkg/android/openemux/local.properties`** (not tracked) points Gradle at the SDK. Two optional
   settings go in it too: the ScreenScraper developer credential built into the app for label sync
   (`screenscraper.devid`, `screenscraper.devpassword`; without it, users type their own in Settings),
   and `openemux.signing`, the path of a properties file with the release key (`storeFile`,
   `storePassword`, `keyAlias`, `keyPassword`).

   ```properties
   sdk.dir=/home/you/Android/Sdk
   ```

2. **The bundled assets.** Three folders under `pkg/android/openemux/src/main/assets/` are git-ignored
   and not published yet: `covers/` (the cover title lists, `covers_<console>.txt`), `licenses/` (the
   GPLv3 and OpenEmu BSD texts shown in About) and `shaders/` (the shader presets offered per console).
   A checkout without them builds an APK that installs and opens, then crashes once the library has games.
   The released APKs carry them; `skins/` and `themes/` are in git.

3. **Build the engine and the APK.** From `pkg/android/openemux/`:

   ```sh
   tools/build.sh           # ndk-build the engine (arm64-v8a and x86_64) in ../phoenix-common, then assembleDebug
   ./gradlew assembleDebug  # a Kotlin-only change: reuses the engine already in ../phoenix-common/libs
   ```

   The APK lands in `build/outputs/apk/debug/`. Any change to the engine's C code needs the ndk-build
   step again: Gradle only packs the prebuilt `libretroarch-activity.so`.

4. **Tests**: `./gradlew testDebugUnitTest --no-daemon` runs the app's JVM unit tests, which CI runs too
   with lint and a compile check of the engine ([`.github/CI.md`](.github/CI.md)).

A release build is `./gradlew assembleRelease -PopenemuxVersion=<X.Y.Z>`: it packs arm64-v8a only
(`-PopenemuxAbis=all` adds x86_64, for an emulator) and is signed with the key `openemux.signing` names,
or with the debug key when it is not set.

More on how the app is put together:

- [`pkg/android/openemux/README.md`](pkg/android/openemux/README.md): the design, the launch flow, the
  pause menu and the engine hooks, the only changes made to RetroArch's C code.
- [`pkg/android/openemux/docs/skin-format.md`](pkg/android/openemux/docs/skin-format.md) and
  [`theme-format.md`](pkg/android/openemux/docs/theme-format.md): the controller skin and theme file formats.
- [`CLAUDE.md`](CLAUDE.md) and [`AGENTS.md`](AGENTS.md): conventions for working in this fork.

## Issues and contributions

Report bugs and ideas in the **OpenEmux repository**, not here: that is where the board, the issues and
the releases of both apps live. [Open an issue](https://github.com/guilhermefeitosa66/OpenEmux/issues/new)
and say it is about the Android app, so it gets the `repo-mobile` label. See the
[open Android issues](https://github.com/guilhermefeitosa66/OpenEmux/issues?q=is%3Aissue%20is%3Aopen%20label%3Arepo-mobile).

Pull requests go to the `openemux-mobile` branch of this repository.

## License and credits

OpenEmux for Android is licensed under the [GNU General Public License v3](COPYING), like RetroArch,
which it is based on.

- **Based on [RetroArch](https://www.retroarch.com/)** ([source](https://github.com/libretro/RetroArch))
  and the [libretro](https://www.libretro.com/) cores, by the libretro team and contributors. The engine
  and its Android glue are theirs; RetroArch's own README is kept in
  [`docs/RETROARCH_README.md`](docs/RETROARCH_README.md).
- **Console icons** are [OpenEmu](https://openemu.org/)'s artwork, redistributed under OpenEmu's BSD
  license. There is no OpenEmu for phones: apart from the icons, nothing in this app comes from it.
- OpenEmux is not affiliated with or endorsed by the libretro team or the OpenEmu Team.

Part of [Libre Apps](https://libre-apps.org/).
