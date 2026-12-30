# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

@AGENTS.md

## This fork: OpenEmux Mobile

This is a fork of RetroArch (public at https://github.com/guilhermefeitosa66/openemux-android,
branch `openemux-mobile`) whose own work lives in `pkg/android/openemux/`: an
Android frontend (Kotlin + Jetpack Compose) on top of the RetroArch engine, changed only where listed below.
`pkg/android/openemux/README.md` is the design reference; read it before changing the
launch flow, the pause sheet or the engine hooks.

- The `upstream` remote fetches from libretro; its push URL is disabled on purpose.
  Never re-enable it or push upstream.
- Branch `openemux-mobile`; commits are prefixed `OpenEmux Mobile:` / `OpenEmux mobile:`.
- Commit messages and code comments in English. User-facing UI strings are
  string resources (`res/values*/strings_*.xml`): English is the base, plus de, ja, fr, zh-rCN,
  pt-rBR, es and ta, the desktop's languages. New text goes into every locale.

### Build

Needs Android SDK platform 36, NDK 28 (`~/Android/Sdk/ndk/28.2.13676358` by default,
override with `NDK=`) and JDK 17. From `pkg/android/openemux/`:

```sh
tools/build.sh          # ndk-build the engine (arm64-v8a, x86_64) in ../phoenix-common, then assembleDebug
./gradlew assembleDebug # Kotlin-only change: skip the engine rebuild
```

Any change to C code (the engine hooks) needs the ndk-build step; Gradle only picks up
the prebuilt `libretroarch-activity.so` from `../phoenix-common/libs`. The frontend's JVM
unit tests (`src/test`) run with `./gradlew testDebugUnitTest --no-daemon`, and in CI.

### CI

One workflow, `.github/workflows/Android.yml` ("CI Android"): unit tests and lint of the
app, a compile check of the engine with the netplay compression test
(`samples/network/netplay_compression`), and an allowlist that fails when an upstream sync
brings RetroArch's workflows back. No APK is built in CI. See `.github/CI.md`, including
what to do with upstream's workflows after merging `upstream/master`.

`local.properties` (untracked) holds the ScreenScraper dev credential
(`screenscraper.devid`, `screenscraper.devpassword`), injected as `BuildConfig.SS_*`.

### Architecture

- **Gradle reuses RetroArch's Android Java glue.** `build.gradle.kts` adds
  `../phoenix/src`, `../phoenix-common/src`, `../play-core-stub` and the SAF VFS sources
  as source dirs, so `namespace` must stay `com.retroarch` (those sources import
  `com.retroarch.R` / `BuildConfig`); the `applicationId` is `com.openemux.mobile`.
- **Two processes.** `MainActivity` (library, settings, import) runs in the main
  process; `game/GameActivity` (extends `RetroActivityFuture`, a `NativeActivity`) runs in
  `:game`, because RetroArch exits its process when content closes.
- **Launch = generated config.** `launch/GameLauncher.kt` writes a per-game
  `retroarch.cfg`, shader preset (`global.glslp`), core options and the controller
  overlay (drawn by `launch/SkinRenderer.kt` at the exact screen size), then starts
  `GameActivity` with `OE_*` intent extras (`GameExtras` in `game/RaCommand.kt`).
- **Frontend → engine** goes over RetroArch's network command interface, UDP
  127.0.0.1:55355 (`game/RaCommand.kt`), not JNI. The pause sheet's window must stay
  non-focusable: an unfocused engine stops polling commands.
- **Engine → frontend** is a few small C hooks, the only engine changes besides the netplay lines below:
  `android_app_external_menu()` (`frontend/drivers/platform_unix.c`, called from
  `runloop.c` / `retroarch.c`) asks the activity's `onExternalMenuRequested()` before
  opening RetroArch's menu, and `android_input_back_to_menu()`
  (`input/drivers/android_input.c`) turns system BACK into a menu request;
  `android_app_overlay_changed()` tells the activity's `onOverlayChanged()` which skin
  overlay is shown (the NDS screen layouts follow it), and `android_app_pad_shortcut()`
  (offered by `android_input_to_pad_shortcut()` in `input/drivers/android_input.c`) hands
  R3 to the activity's `onPadShortcut()` while the content plays (on the NDS it steps the
  screen layout). The base
  `RetroActivityCommon` returns false, so stock RetroArch behaviour is preserved; keep
  it that way, and keep these hooks under the C89/AGENTS.md rules.
- **Menu baseline** (`retroarch.c` `retroarch_save_menu_baseline()`, called from `retroarch_menu_running()` in
  `menu/menu_driver.c`, issue 1567): the first time RetroArch's menu opens with a game running, the settings and core
  options are written next to the config (`retroarch.baseline.cfg`, `core-options.baseline.cfg`), and
  `retroarch_save_menu_session_end()` writes the settings again on suspend and quit (`retroarch.ended.cfg`, quietly; the
  launch config is never saved back); the app diffs them to keep, per game, what the player changed there
  (`data/RetroArchUserLayer.kt`). Keep it on upstream syncs.
- **Netplay** (`network/netplay/netplay_frontend.c`): RetroArch logs `[Netplay] Stalled out`
  where it drops a peer silent for 5 s (host) or 10 s (client) (issue 1285); the app reads it
  to say "Connection lost" instead of "The other player left". Keep it on upstream syncs. The
  password answer of issue 1103 (a client with `netplay_password` set answers the server's
  challenge instead of opening the "Enter netplay server password" dialog) is unused since
  issue 1285, which sets no password: the app's play-together check is the gate.
  `network/netplay/netplay_private.h` advertises `NETPLAY_COMPRESSION_ZLIB` in every build
  (issue 1341), served without the zlib library by the built-in codec
  (`libretro-common/encodings/encoding_deflate.c`, `streams/trans_stream_deflate.c`). Upstream's
  block advertises nothing without `HAVE_ZLIB`, which puts both peers on the pipe backend, and a
  stock desktop RetroArch's `pipe_trans()` crashes on it. Keep it on upstream syncs;
  `samples/network/netplay_compression` (run in CI) fails if it goes.
- **Patch extras** (`frontend/drivers/platform_unix.c`, `tasks/task_content.c`,
  `retroarch_types.h`, issue 1175): the `PATCH` and `NO_PATCH` intent extras become
  `--ips`/`--bps`/`--ups`/`--xdelta <file>` and `--no-patch`, the way `NETPLAY_CONNECT`
  becomes `--connect`. Keep them on upstream syncs: ROM hacks play through them, and a
  plain game relies on `--no-patch` to stay unpatched.
- **Achievement popup** (`gfx/widgets/gfx_widget_achievement_popup.c`, `cheevos/cheevos.c`,
  issue 1107): the popup is laid out for the screen it shows on (each block word-wraps to
  two lines beside the badge, then "...") and shows the achievement's description, which
  `gfx_widgets_push_achievement()` takes as an extra argument. Keep it on upstream syncs:
  upstream's popup is as wide as its text and runs off a portrait phone. The engine's
  assets directory (fonts and icons) is filled by the app (`launch/EngineAssets.kt`).
- `data/` holds the library model (`Console`, `Library`, `Importer`), cover matching
  against the No-Intro lists in `assets/covers` (`Covers`) and ScreenScraper label sync
  (`Labels`). Runtime data lives under `Android/data/com.openemux.mobile/files/`.
- **No cores in the APK.** `data/Setup.kt` downloads them (device ABI), `info.zip` and the
  PPSSPP/Dolphin system files from the buildbot on first open; the UI stays on
  `ui/SetupScreen.kt` until it finishes.
