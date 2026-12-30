# Third-party notices

TubeStream includes or references the following third-party components in the CloudStream
extension bridge build. Their original copyright and license terms continue to apply.

## CloudStream

- Project: https://github.com/recloudstream/cloudstream
- Version/API line: v4.7.0
- Component: `com.github.recloudstream.cloudstream:library:v4.7.0`
- License: GNU General Public License version 3.0 (GPL-3.0-only as identified by the upstream project).
- The app includes the published library and a TubeStream-authored Android host compatibility
  layer required by extensions that expect CloudStream's app module. The compatibility layer
  is intended to preserve the APIs required by the bundled runtime, not the full CloudStream UI.

The applicable GPL-3.0 license text is included in the repository root as `LICENSE`. When
distributing binaries, provide the corresponding source code and notices as required by
GPL-3.0. Review the precise obligations for the exact dependencies and distribution method
before publishing an APK.

## Other build dependencies

- AndroidX Core KTX: `androidx.core:core-ktx:1.17.0`
- AndroidX Preference KTX: `androidx.preference:preference-ktx:1.2.1`
- NiceHttp: `com.github.Blatzar:NiceHttp:0.4.17`
- Jackson Kotlin module: `com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1`
- jsoup: `org.jsoup:jsoup:1.21.2`
- Kotlin Coroutines Android: `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2`
- AndroidX Media3: `1.5.1`

Refer to each upstream artifact's metadata and repository for its exact license and notices.
Transitive dependencies may introduce additional obligations; generate and check a complete
dependency-license report before public distribution.

## Repositories reviewed as architectural references

- CNCVerse Bridge: https://github.com/NivinCNC/CNCVerse-Bridge
  - Its own repository license is all-rights-reserved. Its implementation code was inspected
    for architecture only and is not copied into TubeStream.
  - CNCVerse Bridge separately identifies CloudStream-originating third-party files and
    their applicable upstream licenses.
- NuvioTV: https://github.com/NuvioMedia/NuvioTV
  - GPL-3.0 project reviewed to understand app-side CloudStream compatibility requirements.
  - No NuvioTV source files are included verbatim in this bridge.

## Extension repositories

CloudStream repositories and downloaded `.cs3` extensions are user-selected executable code.
They are not bundled with TubeStream. Their authors' licenses, content rights and security
properties are determined by the individual repository and extension. TubeStream cannot
grant rights to that code or guarantee that it is safe.

## Audio and video decoders

- NextLib: https://github.com/anilbeesetti/nextlib (GPL-3.0), bundled as `nextlib-media3ext`.
  It includes FFmpeg (https://ffmpeg.org), which keeps its own upstream licences.

## Optional embedded PencariMovie Server

- Project: https://github.com/aiskendi/pencarimovie-server
- License: MIT License (refer to the upstream repository for the full copyright notice and license text).
- When `ENABLE_PENCARIMOVIE` is set to `true` at build time, the standalone `arm64-v8a` binary is
  compiled from upstream source during CI and packaged as `libpencarimovie.so`. It is disabled by
  default behind an explicit user opt-in in Settings, binds strictly to `127.0.0.1`, and can be
  excluded completely by setting `ENABLE_PENCARIMOVIE: 'false'` in `.github/workflows/android-build.yml`
  (and optionally deleting `app/src/main/java/app/tubestream/extension/pencari/PencariMovieModule.kt`).

