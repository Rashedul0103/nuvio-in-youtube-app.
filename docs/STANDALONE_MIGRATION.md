# Standalone migration notes

## Architecture

The app module reuses Java sources from `morphe-patch/extensions/stremio/src/main/java` through a Gradle Copy task. This keeps the original working implementation in one place while avoiding a second copy of several hundred kilobytes of screen, network, cache and player code.

The copy task excludes:

- `HostUiBridge.java` — replaced with a standalone adapter using Android system theme/ripple resources and text fallbacks.
- `StremioExtension.java` — replaced with a small helper that detects the Android system night mode and provides no YouTube host background.
- `TubeStreamShortcutActivity.java` — it was only a trampoline from a YouTube/launcher shortcut and is not needed by the standalone app.

The app manifest starts `StremioActivity` directly. It also registers `YouTubeStyledPlayerActivity` as an internal PiP-capable activity. That class name is retained to minimize changes to the existing screen code; it does not mean the app requires YouTube.

## Deliberately not copied into the app build

The Morphe patch DSL, patch registration, target YouTube version fingerprints, MainActivity bytecode hooks and YouTube resource-patching code are not part of the standalone app module. The old source is retained under `morphe-patch/patches/` for reference.

## Storage and migration

Standalone Android applications have separate app sandboxes. The addon store and library store therefore start fresh on first install. Transfer supported data using the in-app JSON export/import features. Addon URLs may contain private tokens; treat exported backup files as sensitive and do not share them.

## Build baseline

- Android Gradle Plugin: 9.6.0
- Gradle: 9.9.3
- JDK: 17
- Compile SDK: 36
- Target SDK: 35
- Minimum SDK: 26
- AndroidX Media3: 1.5.1 (kept unchanged for the initial port)

Keep Media3 on the existing version during initial parity testing. Upgrade it separately after checking HLS/DASH, Matroska, multi-audio, subtitle timing, custom headers, seeking and picture-in-picture on real devices.
