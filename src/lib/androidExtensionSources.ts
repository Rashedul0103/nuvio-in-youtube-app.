import type { PatchConfig } from '../types/stremio';
import { ANDROID_SOURCES_SNAPSHOT } from './androidSourcesSnapshot';
import { buildHostReusePlayerSource } from './androidExtensionFallback';

export interface ExtensionSourceFile {
  relativePath: string;
  language: string;
  summary: string;
  content: string;
}

function applyPackage(source: string, pkg: string): string {
  return source.replace(
    /^package app\.tubestream\.extension\.stremio;/,
    `package ${pkg}.extension.stremio;`
  );
}

/**
 * Builds the Android extension Java source bundle directly from the canonical
 * morphe-patch/extensions/stremio/src/main/java/app/tubestream/extension/stremio/*.java
 * snapshot (auto-synced by scripts/sync-android-sources.mjs).
 */
export function buildAndroidExtensionSources(
  pkg: string,
  pkgPath: string,
  config: PatchConfig,
  timeoutMs: number
): ExtensionSourceFile[] {
  const encryptFlag = config.encryptManifestUrls ? 'true' : 'false';
  const reuseHostPlayer = config.playerMode === 'native-host-reuse';
  const useOrgJson = config.useAndroidOrgJson;
  const cacheMb = reuseHostPlayer ? 12 : 24;

  const hostUiBridgeSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['HostUiBridge.java'], pkg);
  const stremioExtensionSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['StremioExtension.java'], pkg);

  const addonStoreSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['AddonStore.java'], pkg).replace(
    /private static final boolean ENCRYPT_ENABLED = (?:true|false);/,
    `private static final boolean ENCRYPT_ENABLED = ${encryptFlag};`
  );

  const libraryStoreSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['LibraryStore.java'], pkg);

  const posterLoaderSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['PosterLoader.java'], pkg).replace(
    /private static final int CACHE_KB = \d+ \* 1024;/,
    `private static final int CACHE_KB = ${cacheMb} * 1024;`
  );

  const stremioClientSource = applyPackage(ANDROID_SOURCES_SNAPSHOT['StremioClient.java'], pkg)
    .replace(
      /private static final int CONNECT_TIMEOUT_MS = \d+;/,
      `private static final int CONNECT_TIMEOUT_MS = Math.min(5000, ${timeoutMs});`
    )
    .replace(
      /private static final int READ_TIMEOUT_MS = \d+;/,
      `private static final int READ_TIMEOUT_MS = Math.min(9000, ${timeoutMs});`
    );

  const stremioActivitySource = applyPackage(ANDROID_SOURCES_SNAPSHOT['StremioActivity.java'], pkg);
  const standaloneMedia3PlayerSource = applyPackage(
    ANDROID_SOURCES_SNAPSHOT['YouTubeStyledPlayerActivity.java'],
    pkg
  );

  return [
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/HostUiBridge.java`,
      language: 'java',
      summary: 'Zero-dependency runtime bridge reusing YouTube’s existing drawables (CC, gear, play/pause, back, fullscreen), theme colors, ripples, and player session hooks.',
      content: hostUiBridgeSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/StremioExtension.java`,
      language: 'java',
      summary: 'Update-safe host bridge wiring YouTube’s top-left logo launcher, CC button, Settings gear, and SponsorBlock/RYD skip guard with Throwable safety.',
      content: stremioExtensionSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/AddonStore.java`,
      language: 'java',
      summary: useOrgJson
        ? 'Hardware-backed Keystore AES-256-GCM addon URL store with first-launch Cinemeta seeding (removable) using built-in Android org.json.'
        : 'Hardware-backed Keystore AES-256-GCM addon URL store with first-launch Cinemeta seeding (removable).',
      content: addonStoreSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/LibraryStore.java`,
      language: 'java',
      summary: 'On-device library, collections, Continue Watching, Downloads tracker, Wi-Fi only safeguard, layout/playback settings, and JSON backup import/export.',
      content: libraryStoreSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/PosterLoader.java`,
      language: 'java',
      summary: `Zero-dependency ${cacheMb} MB memory LruCache + 30 MB SHA-256 disk poster cache (7-day TTL, auto-trim, no Glide/Coil).`,
      content: posterLoaderSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/StremioClient.java`,
      language: 'java',
      summary: 'Stremio addon protocol client with disk TTL JSON cache, proxyHeaders extraction, and separate P2P vs external non-HTTP stream counts.',
      content: stremioClientSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/StremioActivity.java`,
      language: 'java',
      summary: 'TubeStream programmatic UI: flat 4-tab bar, pull-to-refresh, parallel search with Retry, Library Downloads panel with Wi-Fi only toggle, persistent addon errors, and long-press DownloadManager downloads.',
      content: stremioActivitySource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/YouTubeStyledPlayerActivity.java`,
      language: 'java',
      summary: reuseHostPlayer
        ? 'Ultra-light VideoView fallback player reusing YouTube overlay icons plus external player (VLC/MX/mpv) handoff.'
        : 'Recommended Media3 ExoPlayer with proxyHeaders, HLS/MKV/multi-audio, real subtitle sync delay, and external player (VLC/MX/mpv) fallback.',
      content: reuseHostPlayer
        ? buildHostReusePlayerSource(pkg)
        : standaloneMedia3PlayerSource,
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/TubeStreamShortcutActivity.java`,
      language: 'java',
      summary: 'Invisible launcher shortcut trampoline that opens TubeStream Home directly from YouTube’s long-press icon menu without disturbing YouTube playback.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['TubeStreamShortcutActivity.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CatalogNames.java`,
      language: 'java',
      summary: 'Converts raw catalog IDs into clean, readable shelf titles.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CatalogNames.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/HomeRowOrder.java`,
      language: 'java',
      summary: 'Pure-Java Home shelf row ordering, move, and merge helpers.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['HomeRowOrder.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/LoadingRingView.java`,
      language: 'java',
      summary: 'Lightweight programmatic sweep-gradient loading ring view with zero external assets.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['LoadingRingView.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/SkipSegments.java`,
      language: 'java',
      summary: 'Parses and queries intro, recap, and outro skip intervals from IntroDB and AniSkip.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['SkipSegments.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/SourceFallback.java`,
      language: 'java',
      summary: 'Tracks failed playback sources per video and caps automatic fallback attempts.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['SourceFallback.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CloudstreamTitleMatcher.java`,
      language: 'java',
      summary: 'CNCVerse-style title normalization, F1/year/type match scoring, and synthetic cs: ID encoder/decoder.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CloudstreamTitleMatcher.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CloudstreamRepoStore.java`,
      language: 'java',
      summary: 'Private store for Cloudstream repo subscriptions, plugin toggles, consent tracking, and binary-free export.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CloudstreamRepoStore.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CloudstreamIdMapStore.java`,
      language: 'java',
      summary: 'Persistent bounded Stremio-to-Cloudstream ID lookup map with manual overrides and 7-day TTL.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CloudstreamIdMapStore.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CloudstreamBridge.java`,
      language: 'java',
      summary: 'Embedded in-process bridge syncing repo.json/plugins.json, synthesizing a virtual Stremio manifest, and caching .cs3 packages safely.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CloudstreamBridge.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/ColorPickerView.java`,
      language: 'java',
      summary: 'Programmatic HSV shade square and hue strip picker view with zero XML or library dependencies.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['ColorPickerView.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/CustomColors.java`,
      language: 'java',
      summary: 'Custom theme hex normalization and derived surface/contrast shade helpers.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['CustomColors.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/ExternalLinks.java`,
      language: 'java',
      summary: 'Safe HTTP/HTTPS external browser launcher for addon web links.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['ExternalLinks.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/InstantPlayRules.java`,
      language: 'java',
      summary: 'Shared Instant Play quality, size, and language priority filters used by automatic selection and player fallback.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['InstantPlayRules.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/PlayerViews.java`,
      language: 'java',
      summary: 'Canvas-drawn player overlays without media3-ui or XML resource lookups.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['PlayerViews.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/StreamFilter.java`,
      language: 'java',
      summary: 'Persisted quality, language, size, CAM, HDR, HEVC, and AV1 filters for details source lists.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['StreamFilter.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/UiIcons.java`,
      language: 'java',
      summary: 'Programmatic 24x24 vector Drawable icon set with zero resource dependencies.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['UiIcons.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/GlassBackdrop.java`,
      language: 'java',
      summary: 'Programmatic 24x24 vector Drawable icon set with zero resource dependencies.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['GlassBackdrop.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/SlidingHighlight.java`,
      language: 'java',
      summary: 'Programmatic 24x24 vector Drawable icon set with zero resource dependencies.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['SlidingHighlight.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/DetailsSheet.java`,
      language: 'java',
      summary: 'Details page layout: artwork with a draggable card that reveals the synopsis behind it.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['DetailsSheet.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/FontKit.java`,
      language: 'java',
      summary: 'Custom font family, size and thickness for every screen.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['FontKit.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/LogoMark.java`,
      language: 'java',
      summary: 'The TubeStream mark and name, drawn as paths.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['LogoMark.java'], pkg),
    },
    {
      relativePath: `extensions/stremio/src/main/java/${pkgPath}/extension/stremio/OpeningScreen.java`,
      language: 'java',
      summary: 'Opening animation shown while the home screen gets ready.',
      content: applyPackage(ANDROID_SOURCES_SNAPSHOT['OpeningScreen.java'], pkg),
    },
  ];
}
