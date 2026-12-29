# TubeStream for Android

TubeStream is being migrated from a Morphe patch that embedded a Stremio-style browser and player inside YouTube into an independent Android application.

The standalone app has its own launcher entry point, application ID, Android manifest, theme adapter, storage sandbox, and Media3 player. It does not need YouTube or Morphe Manager installed.

> **Status: initial standalone port.** The first objective is to get the existing experience building and running as a separate APK. The app still needs device testing and a few UI/behaviour checks before it should be treated as a stable release.

## What is retained

The standalone app reuses the existing implementation rather than recreating it:

- Stremio addon manifest, catalog, metadata and stream handling.
- Addon management, encrypted addon URL storage and default Cinemeta catalog.
- Home, search, discover, details, catalog collections and configurable home rows.
- Library, saved items, watched state, Continue Watching and episode progress.
- Instant Play selection, source filtering and source fallback.
- Poster memory/disk caching and JSON catalog/meta caching.
- JSON backup and restore through Android's Storage Access Framework.
- Media3 ExoPlayer screen, playback controls, subtitles, audio-track selection, playback speed, picture-in-picture and external-player handoff.

The reusable Java sources remain in `morphe-patch/extensions/stremio/`. The Android app module copies those sources at build time and excludes the old host adapters. Standalone replacements are in `app/src/main/java/`.

## What has changed

- `StremioActivity` is now the app's launcher activity.
- The app has its own application ID: `app.tubestream.nuvio`.
- The Morphe bytecode patch and YouTube MainActivity hooks are not part of the standalone Gradle build.
- YouTube logo interception, YouTube shortcuts and host player handoff are removed from the app runtime.
- YouTube icon/theme/resource lookups are replaced by Android theme colors, system bars, native ripple resources and text fallbacks.
- Media3 is bundled as a normal app dependency; playback no longer relies on YouTube's classes or resources.
- Addon data and watch history live in the standalone app's storage. They do not automatically share the patched YouTube app's sandbox. Use the in-app JSON backup/export and import features to transfer supported data.

The original Morphe patch source is retained in this repository as a reference. It is not applied to YouTube and is not included in the standalone build.

## Requirements

- Android 8.0 (API 26) or newer, on a 64-bit ARM (arm64-v8a) device.
- Internet access for addon manifests, metadata, artwork and streams.
- A compatible Stremio addon manifest URL for catalogs and streams. Cinemeta is the only preinstalled catalog; no stream sources are bundled.

The project accepts HTTP addon/stream URLs for compatibility. Prefer HTTPS because HTTP traffic is not encrypted.

## Build locally

Install JDK 17, Android SDK platform 36, and Gradle 9.6.0. From the repository root:

```bash
gradle :app:assembleDebug
```

The debug APK is created at:

```
app/build/outputs/apk/debug/app-debug.apk
```

## Build with GitHub Actions

Push to the `main` or `standalone-app` branch or run the **Android APK** workflow manually from the Actions tab. The workflow builds the debug APK and uploads it as an artifact named `TubeStream-debug-apk`.

The first standalone milestone intentionally uses a debug APK. A separately signed release build should be configured only after the app has been tested on real devices and a release keystore is set up safely in GitHub Secrets.

## Version numbers

Each GitHub Actions build is versioned `1.0.<run number>`, which is also the Android `versionCode`. Local builds are `1.0.0`. Change `versionBase` in `app/build.gradle.kts` to start a new series such as `1.1`.

## Project layout

- `app/` — standalone Android application, manifest, launcher icon and host-independent adapters.
- `morphe-patch/extensions/stremio/` — original reusable Stremio UI, client, stores, poster loader and Media3 player sources.
- `morphe-patch/patches/` — original Morphe bytecode/resource patch, retained for reference but excluded from the standalone build.
- `.github/workflows/android-build.yml` — standalone APK build workflow.

## Migration notes

The first port keeps the existing activity and player implementation to reduce regression risk. The old internal class name `YouTubeStyledPlayerActivity` remains for now, but the standalone manifest launches it directly and it no longer uses YouTube runtime resources.

The standalone UI bridge deliberately returns no YouTube drawables. Existing screens use their text fallback controls and standalone theme palette. Visual polish, accessibility review, app icon refinement, performance testing and a Media3 upgrade are follow-up work after the first successful device build.
