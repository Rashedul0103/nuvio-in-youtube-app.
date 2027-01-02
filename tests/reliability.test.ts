import { test } from 'node:test';
import * as assert from 'node:assert/strict';

import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

import { ANDROID_SOURCE_FILES, ANDROID_SOURCES_SNAPSHOT } from '../src/lib/androidSourcesSnapshot';
import { generateMorpheRepoFiles } from '../src/lib/morpheRepoGenerator';
import {
  addonSupportsResource,
  detectStreamLanguages,
  normalizeManifestUrl,
  parseStreamQuality,
  parseStreamSizeBytes,
} from '../src/lib/stremioClient';
import {
  DEFAULT_NUVIO_LAYOUT,
  DEFAULT_PATCH_CONFIG,
  POSTER_RADIUS_OPTIONS,
  POSTER_WIDTH_OPTIONS,
  getInstantPlayQualityLabel,
  getPosterCardMetrics,
  instantPlayQualityBucket,
  instantPlayQualityPriority,
  loadNuvioLayout,
  resolveCustomPosterUrl,
  sanitizeNuvioLayout,
  saveNuvioLayout,
} from '../src/lib/storage';

test('generated Morphe patch uses the lifecycle-backed launcher hook', () => {
  const files = generateMorpheRepoFiles({
    ...DEFAULT_PATCH_CONFIG,
    patchGroup: 'app.tubestream',
    placement: 'logo-slot',
    youtubeTargetVersion: '21.35.448',
  });

  const fingerprints = files.find(file => file.path.endsWith('/Fingerprints.kt'));
  const patch = files.find(file => file.path.endsWith('/StremioPatch.kt'));

  assert.ok(fingerprints, 'Fingerprints.kt should be generated');
  assert.ok(patch, 'StremioPatch.kt should be generated');
  assert.match(fingerprints.content, /MainActivityTargets/);
  assert.match(fingerprints.content, /WatchWhileActivity/);
  assert.doesNotMatch(fingerprints.content, /youtube_logo|toolbar_logo|TopBarLogoFingerprint/);
  assert.match(patch.content, /onHostActivityResume/);
  assert.match(patch.content, /invoke-static\/range \{p0 \.\. p0\}/);
  assert.match(patch.content, /Could not locate a supported YouTube lifecycle method/);
  assert.doesNotMatch(patch.content, /TopBarLogoFingerprint|TopBarMenuFingerprint|YouMenuEntryFingerprint/);
});

test('generated Android manifest is present for Gradle manifest processing', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const manifest = files.find(file => file.path === 'extensions/stremio/src/main/AndroidManifest.xml');
  assert.ok(manifest);
  assert.match(manifest.content, /<manifest\s*\/>/);
});

test('manifest URL normalization accepts Stremio links and appends manifest.json', () => {
  assert.equal(
    normalizeManifestUrl('stremio://example.com/addon'),
    'https://example.com/addon/manifest.json'
  );
  assert.equal(
    normalizeManifestUrl('https://example.com/addon/manifest.json'),
    'https://example.com/addon/manifest.json'
  );
});

test('addon resource matching respects resource type and id prefixes', () => {
  const manifest = {
    id: 'test.addon',
    version: '1.0.0',
    name: 'Test Addon',
    types: ['movie', 'series'],
    resources: [
      { name: 'stream', types: ['movie'], idPrefixes: ['tt'] },
      'catalog',
    ],
  };

  assert.equal(addonSupportsResource(manifest, 'stream', 'movie', 'tt123'), true);
  assert.equal(addonSupportsResource(manifest, 'stream', 'series', 'tt123'), false);
  assert.equal(addonSupportsResource(manifest, 'stream', 'movie', 'kitsu:123'), false);
  assert.equal(addonSupportsResource(manifest, 'catalog', 'series'), true);
});

test('generated Android templates keep redirect guards and truthful subtitle controls', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const client = files.find(file => file.path.endsWith('/StremioClient.java'));
  const poster = files.find(file => file.path.endsWith('/PosterLoader.java'));
  const player = files.find(file => file.path.endsWith('/YouTubeStyledPlayerActivity.java'));

  assert.ok(client, 'StremioClient.java should be generated');
  assert.ok(poster, 'PosterLoader.java should be generated');
  assert.ok(player, 'YouTubeStyledPlayerActivity.java should be generated');
  assert.match(client.content, /isSafeRedirectTarget/);
  assert.match(client.content, /Blocked HTTPS-to-HTTP addon redirect/);
  assert.match(poster.content, /setInstanceFollowRedirects\(false\)/);
  assert.match(poster.content, /isSafeRedirectTarget/);
  assert.match(player.content, /private String formatMs\(long ms\)/);
  assert.match(player.content, /subtitleDelayMs/);
  assert.match(player.content, /Sync delay/);
  assert.match(player.content, /openSubtitleDelayMenu/);
  assert.match(player.content, /shiftSubtitleTimestamps/);
});

test('Android sources snapshot matches morphe-patch Java files byte-for-byte', () => {
  const sourceDir = join(
    process.cwd(),
    'morphe-patch/extensions/stremio/src/main/java/app/tubestream/extension/stremio'
  );
  const diskFiles = readdirSync(sourceDir).filter((f) => f.endsWith('.java')).sort();
  assert.deepEqual([...ANDROID_SOURCE_FILES], diskFiles);
  for (const name of diskFiles) {
    const diskContent = readFileSync(join(sourceDir, name), 'utf8').replace(/\r\n/g, '\n');
    const snapContent = ANDROID_SOURCES_SNAPSHOT[name as keyof typeof ANDROID_SOURCES_SNAPSHOT];
    assert.equal(snapContent, diskContent, `${name} snapshot drifted from morphe-patch source`);
  }
  const generated = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  for (const name of diskFiles) {
    assert.ok(
      generated.some((f) => f.path.endsWith(`/extension/stremio/${name}`)),
      `${name} is missing from generated Morphe repository export`
    );
  }
});


test('generated standalone ExoPlayer matches the optimized SurfaceView player', () => {
  const files = generateMorpheRepoFiles({
    ...DEFAULT_PATCH_CONFIG,
    playerMode: 'v1-standalone',
    patchGroup: 'app.tubestream',
  });
  const player = files.find(file => file.path.endsWith('/YouTubeStyledPlayerActivity.java'));

  assert.ok(player, 'YouTubeStyledPlayerActivity.java should be generated');
  assert.match(player.content, /new SurfaceView\(this\)/);
  assert.match(player.content, /DefaultLoadControl/);
  assert.match(player.content, /int bufferForPlaybackMs = 1_500;/);
  assert.match(player.content, /int bufferAfterRebufferMs = 3_000;/);
  assert.match(player.content, /setBufferDurationsMs\(minBufferMs, maxBufferMs, bufferForPlaybackMs, bufferAfterRebufferMs\)/);
  assert.match(player.content, /targetBufferBytes = \(lowRamDevice \? 48 : 96\) \* 1024 \* 1024;/);
  assert.match(player.content, /\.setTargetBufferBytes\(targetBufferBytes\)/);
  assert.match(player.content, /setHandleAudioBecomingNoisy\(true\)/);
  assert.match(player.content, /syncUiTicker\(\)/);
  assert.match(player.content, /main\.postDelayed\(this, 15_000L\)/);
  assert.match(player.content, /buildCenterControls\(\)/);
  assert.doesNotMatch(player.content, /androidx\.media3\.ui\.PlayerView/);
  assert.doesNotMatch(player.content, /playerView\.setPlayer\(player\)/);

  const gradle = files.find(file => file.path === 'extensions/stremio/build.gradle.kts');
  const versions = files.find(file => file.path === 'gradle/libs.versions.toml');
  assert.ok(gradle, 'Android extension Gradle file should be generated');
  assert.ok(versions, 'Gradle version catalog should be generated');
  assert.doesNotMatch(gradle.content, /media3\.ui/);
  assert.doesNotMatch(versions.content, /media3-ui/);
});

test('generated Android sources include configurable Instant Play rules and fallback', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const store = files.find(file => file.path.endsWith('/LibraryStore.java'));
  const activity = files.find(file => file.path.endsWith('/StremioActivity.java'));

  assert.ok(store, 'LibraryStore.java should be generated');
  assert.ok(activity, 'StremioActivity.java should be generated');
  assert.match(store.content, /getInstantPlayEnabled\(\)/);
  assert.match(store.content, /getInstantPlayScope\(\)/);
  assert.match(store.content, /getInstantPlayQualities\(\)/);
  assert.match(store.content, /getInstantPlayMinQuality\(\)/);
  assert.match(store.content, /getInstantPlayMaxSizeGbDouble\(\)/);
  assert.match(store.content, /getInstantPlayMaxSizeGb\(\)/);
  assert.match(store.content, /getInstantPlayAddons\(\)/);
  assert.match(store.content, /getInstantPlayAddon\(\)/);
  assert.match(store.content, /getInstantPlayLanguages\(\)/);
  assert.match(store.content, /setInstantPlayLanguages\(/);
  assert.match(store.content, /getInstantPlayRequireLang\(\)/);
  assert.match(store.content, /getInstantPlayWifiOnly\(\)/);
  assert.match(store.content, /"instantPlayQualities"/);
  assert.match(store.content, /"instantPlayAddons"/);
  assert.match(store.content, /"instantPlayLanguages"/);
  assert.match(store.content, /"instantPlayRequireLang"/);
  assert.match(store.content, /"instantPlayEnabled"/);
  assert.match(activity.content, /Instant Play \(Skip Details\)/);
  assert.match(activity.content, /Applicable qualities/);
  assert.match(activity.content, /Quality priority/);
  assert.match(activity.content, /Default track languages/);
  assert.match(activity.content, /Instant Play stream language/);
  assert.match(activity.content, /Require preferred language/);
  assert.match(activity.content, /showInstantPlayLanguagePicker\(/);
  const rules = files.find(file => file.path.endsWith('/InstantPlayRules.java'));
  assert.ok(rules, 'InstantPlayRules.java should be generated');
  assert.match(activity.content, /InstantPlayRules\.qualityPriority\(/);
  assert.match(activity.content, /InstantPlayRules\.languagePriority\(/);
  assert.match(rules.content, /static int qualityPriority\(/);
  assert.match(rules.content, /static int languagePriority\(/);
  assert.match(activity.content, /showCustomMaxSizeDialog\(/);
  assert.match(activity.content, /sortInstantPlayCandidates\(/);
  assert.match(activity.content, /new InstantPlayRules\(/);
  assert.match(activity.content, /shouldInstantPlay\(/);
  assert.match(activity.content, /fallbackToDetailsFromInstantPlay\(/);
  assert.match(activity.content, /isOnUnmeteredNetwork\(/);
  assert.match(activity.content, /volatile int instantPlayGeneration = 0;/);
  assert.match(activity.content, /firstRegularAiredUnwatchedIdx/);
  assert.match(activity.content, /bgMetaFuture/);
  assert.match(activity.content, /remainingTopAddons/);
  assert.match(activity.content, /Stream lookup failed — opening Details\./);
  assert.match(activity.content, /Couldn't launch player — opening Details\./);
  const client = files.find(file => file.path.endsWith('/StremioClient.java'));
  assert.ok(client, 'StremioClient.java should be generated');
  assert.match(client.content, /detectLanguages\(/);
});

test('detectStreamLanguages matches names, codes, dual audio, and flags without false positives', () => {
  assert.deepEqual(detectStreamLanguages('Movie.2025.1080p.WEB-DL.Hindi.English.Dual.Audio'), ['en', 'hi', 'multi']);
  assert.deepEqual(detectStreamLanguages('Show S01E01 1080p [BN] [EN] 1.2GB'), ['en', 'bn']);
  assert.deepEqual(detectStreamLanguages('Film 2024 🇮🇳 Tamil 1080p'), ['ta']);
  assert.deepEqual(detectStreamLanguages('Film 2024 🇮🇳 1080p'), ['hi']);
  assert.deepEqual(detectStreamLanguages('Anime.1080p.JPN.Multi-Sub.HEVC'), ['ja']);
  assert.deepEqual(detectStreamLanguages('This is the main engine train 1080p'), []);
});

test('storage preserves custom Instant Play quality and language priority order', () => {
  const mem = new Map<string, string>();
  const origLS = (globalThis as { localStorage?: Storage }).localStorage;
  (globalThis as { localStorage?: Storage }).localStorage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => { mem.set(k, v); },
    removeItem: (k: string) => { mem.delete(k); },
    clear: () => { mem.clear(); },
    key: (i: number) => Array.from(mem.keys())[i] ?? null,
    get length() { return mem.size; },
  };
  try {
    const base = loadNuvioLayout();
    saveNuvioLayout({
      ...base,
      instantPlayQualities: ['1080p', '720p', '4k'],
      instantPlayLanguages: ['bn', 'en', 'hi'],
      instantPlayRequireLang: true,
    });
    const loaded = loadNuvioLayout();
    assert.deepEqual(loaded.instantPlayQualities, ['1080p', '720p', '4k']);
    assert.deepEqual(loaded.instantPlayLanguages, ['bn', 'en', 'hi']);
    assert.equal(loaded.instantPlayRequireLang, true);
  } finally {
    (globalThis as { localStorage?: Storage }).localStorage = origLS;
  }
});

test('detectStreamLanguages rejects short-word title collisions while matching tags and ALL-CAPS codes', () => {
  assert.deepEqual(detectStreamLanguages('Ben 10 (2005) 1080p WEB-DL'), []);
  assert.deepEqual(detectStreamLanguages('Ben-Hur 1959 1080p'), []);
  assert.deepEqual(detectStreamLanguages('El Mal (2024) 1080p'), []);
  assert.deepEqual(detectStreamLanguages('Bad Pun 2024 1080p'), []);
  assert.deepEqual(detectStreamLanguages('Gracias por todo 2024 1080p'), []);
  assert.deepEqual(detectStreamLanguages('Movie.2024.1080p.BEN.mkv'), ['bn']);
  assert.deepEqual(detectStreamLanguages('Movie 2024 [ben] 1080p'), ['bn']);
  assert.deepEqual(detectStreamLanguages('Movie 2024 (MAL) 1080p'), ['ml']);
  assert.deepEqual(detectStreamLanguages('Movie 2024 | Por | 1080p'), ['pt']);
  assert.deepEqual(detectStreamLanguages('Movie 2024 INDO 1080p'), ['id']);
  assert.deepEqual(detectStreamLanguages('Movie 2024 [chi] 1080p'), ['zh']);
});

test('parseStreamQuality matches Android without misclassifying DTS-HD or SD words', () => {
  assert.equal(parseStreamQuality('Movie.2024.1080p.DTS-HD.MA.mkv'), '1080p');
  assert.equal(parseStreamQuality('Movie.2024.DTS-HD.mkv'), 'Auto');
  assert.equal(parseStreamQuality('Movie.2024.SD.Card.mkv'), 'Auto');
  assert.equal(parseStreamQuality('Movie.2024.576p.PAL.mkv'), '576p');
  assert.equal(parseStreamQuality('Movie.2024.360p.WEB.mp4'), '360p');
  assert.equal(parseStreamQuality('Movie.2024.2160p.UHD.mkv'), '4K');
});

test('parseStreamSizeBytes enforces 20 MB floor, parses commas, and prefers disk-icon size', () => {
  const MB = 1024 ** 2;
  const GB = 1024 ** 3;
  assert.equal(parseStreamSizeBytes('Subtitles 5 MB srt'), undefined);
  assert.equal(parseStreamSizeBytes('Video bitrate 15 Mbps'), undefined);
  assert.equal(parseStreamSizeBytes('Movie 1,450 MB'), 1450 * MB);
  assert.equal(parseStreamSizeBytes('Season pack 45 GB · 💾 2.5 GB'), 2.5 * GB);
  assert.equal(parseStreamSizeBytes('Movie 500 MB', 1024), 500 * MB);
});

test('sanitizeNuvioLayout clamps invalid values and preserves valid priority order', () => {
  const cleaned = sanitizeNuvioLayout(
    {
      shelfRows: 99 as 1,
      bufferMode: -1 as 1,
      doubleTapSeekSec: 999 as 10,
      hostTheme: 'invalid' as 'youtube',
      instantPlayMaxSizeGb: 9999,
      instantPlayQualities: ['bad' as '4k', '1080p', '1080p', '720p'],
      instantPlayLanguages: ['EN', 'en', ' ', 'bn'],
    },
    DEFAULT_NUVIO_LAYOUT
  );
  assert.equal(cleaned.shelfRows, DEFAULT_NUVIO_LAYOUT.shelfRows);
  assert.equal(cleaned.bufferMode, DEFAULT_NUVIO_LAYOUT.bufferMode);
  assert.equal(cleaned.doubleTapSeekSec, DEFAULT_NUVIO_LAYOUT.doubleTapSeekSec);
  assert.equal(cleaned.hostTheme, DEFAULT_NUVIO_LAYOUT.hostTheme);
  assert.equal(cleaned.instantPlayMaxSizeGb, 200);
  assert.deepEqual(cleaned.instantPlayQualities, ['1080p', '720p']);
  assert.deepEqual(cleaned.instantPlayLanguages, ['en', 'bn']);
});

test('Instant Play supports auto quality bucket, priority order, and Android parity', () => {
  assert.equal(getInstantPlayQualityLabel('auto'), 'Auto');
  assert.equal(instantPlayQualityBucket('Auto'), 'auto');
  assert.equal(instantPlayQualityBucket('adaptive HLS'), 'auto');
  assert.equal(instantPlayQualityBucket('Unknown'), 'unknown');
  assert.equal(instantPlayQualityBucket(''), 'unknown');
  assert.equal(instantPlayQualityBucket('2160p UHD'), '4k');
  assert.equal(instantPlayQualityBucket('1080p'), '1080p');
  assert.equal(instantPlayQualityBucket('720p'), '720p');
  assert.equal(instantPlayQualityBucket('576p'), '480p');
  assert.equal(instantPlayQualityBucket('360p'), '480p');

  assert.equal(instantPlayQualityPriority('Auto', ['1080p', 'auto', '720p']), 1);
  assert.equal(instantPlayQualityPriority('720p', ['1080p', 'auto', '720p']), 2);
  assert.equal(instantPlayQualityPriority('Unknown', ['1080p', 'auto', '720p']), Number.MAX_SAFE_INTEGER);

  const sanitized = sanitizeNuvioLayout(
    { instantPlayQualities: ['1080p', 'auto', 'AUTO' as 'auto', 'unknown', 'bogus' as 'auto'] },
    DEFAULT_NUVIO_LAYOUT
  );
  assert.deepEqual(sanitized.instantPlayQualities, ['1080p', 'auto', 'unknown']);

  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const store = files.find((f) => f.path.endsWith('/LibraryStore.java'));
  const activity = files.find((f) => f.path.endsWith('/StremioActivity.java'));
  const rules = files.find((f) => f.path.endsWith('/InstantPlayRules.java'));
  assert.ok(store && activity && rules);
  assert.match(store.content, /"auto"/);
  assert.match(store.content, /"adaptive"\.equals\(q\)/);
  assert.match(activity.content, /\{"auto",\s*"Auto"\}/);
  assert.match(activity.content, /if \("auto"\.equals\(qKey\)\) return "Auto";/);
  assert.match(rules.content, /static String qualityKey\(String q\)/);
  assert.match(rules.content, /return "auto";/);
});

test('Android player dock exposes Quality button directly', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const player = files.find((f) => f.path.endsWith('/YouTubeStyledPlayerActivity.java'));
  assert.ok(player);
  assert.match(
    player.content,
    /createDockAction\(makeQualityDrawable\(Color\.WHITE\), "Quality", v -> openQualityMenu\(null\)\)/
  );
  assert.match(
    player.content,
    /new Choice\("Video quality", null, "›", false, false, \(\) -> openQualityMenu\(this::openSettingsMenu\)\)/
  );
  assert.match(player.content, /private Drawable makeQualityDrawable\(final int color\)/);
  assert.match(player.content, /openDrawer\("Video quality", menu, back\);/);
});

test('Android sources include Section 1 reliability and parity fixes', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };
  const addonStore = byName('AddonStore.java');
  assert.match(addonStore, /consumeDecryptError\(\)/);
  assert.match(addonStore, /resetEncryptedStore\(\)/);
  assert.match(addonStore, /getDisabledUrls\(\)/);

  const poster = byName('PosterLoader.java');
  assert.match(poster, /stopAllAnimated\(\)/);
  assert.doesNotMatch(poster, /if \(files\.length < 40\) return;/);

  const player = byName('YouTubeStyledPlayerActivity.java');
  assert.match(player, /fallback\.reset\(\)/);

  const library = byName('LibraryStore.java');
  assert.match(library, /"disabledAddons"/);
  assert.match(library, /"importedCollections"/);
  assert.match(library, /safeIdHash\(/);
  assert.match(library, /resolveRelativeUrl\(/);
  assert.match(library, /settings\.has\("posterSize"\)/);

  const activity = byName('StremioActivity.java');
  assert.match(activity, /consumeDecryptError\(\)/);
  assert.match(activity, /PosterLoader\.stopAllAnimated\(\)/);
  assert.match(activity, /res\.error/);
});

test('Section 2 UX, branding, redaction, size-cap, and download extension fixes are in place', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };
  const addonStore = byName('AddonStore.java');
  assert.match(addonStore, /shouldMaskPathSegment\(/);
  assert.doesNotMatch(addonStore, /A-Za-z0-9_=%:-\]\+\{14,/);

  const ext = byName('StremioExtension.java');
  assert.doesNotMatch(ext, /"Stremio: could not detect/);
  assert.doesNotMatch(ext, /"Could not open Stremio/);
  assert.match(ext, /"TubeStream: could not detect/);
  assert.match(ext, /"Could not open TubeStream/);
  assert.match(ext, /Menu\.CATEGORY_SECONDARY, "TubeStream"/);

  const activity = byName('StremioActivity.java');
  const rules = byName('InstantPlayRules.java');
  assert.match(rules, /if \(sc\.sizeBytes <= 0\)/);
  assert.match(activity, /probeVideoExtension\(/);
  assert.match(activity, /detectVideoExtensionFromUrl\(/);
  assert.match(activity, /import java\.net\.HttpURLConnection;/);
  assert.match(activity, /import java\.net\.URL;/);
  assert.doesNotMatch(activity, /bgExecutor/);

  const patchKt = readFileSync(
    join(process.cwd(), 'morphe-patch/patches/src/main/kotlin/app/tubestream/youtube/stremio/StremioPatch.kt'),
    'utf8'
  );
  assert.match(patchKt, /name = "TubeStream inside YouTube"/);
  assert.match(patchKt, /with TubeStream UI/);
  assert.match(patchKt, /addString\("tubestream_tab_label", "TubeStream"\)/);

  const compat = readFileSync(join(process.cwd(), 'src/components/CompatibilityView.tsx'), 'utf8');
  assert.doesNotMatch(compat, /leftmost-child geometry/);

  const genPatch = byName('StremioPatch.kt');
  assert.match(genPatch, /name = "TubeStream inside YouTube"/);
  assert.match(genPatch, /addString\("tubestream_tab_label", "TubeStream"\)/);
});

test('Section 3 security, reliability, cache, and lifecycle safeguards are in place', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const client = byName('StremioClient.java');
  assert.match(client, /LruCache<String, String> COLLECTIONS_RAW_CACHE = new LruCache<>\(24\)/);
  assert.match(client, /LruCache<String, Long> COLLECTIONS_MISS_CACHE = new LruCache<>\(64\)/);
  assert.match(client, /PROBE_CONNECT_TIMEOUT_MS/);
  assert.match(client, /deadBaseHost/);
  assert.ok((client.match(/isSafeRedirectTarget\(parsed\)/g) ?? []).length >= 2);

  const poster = byName('PosterLoader.java');
  assert.match(poster, /CACHE_GEN/);
  assert.match(poster, /isSafeRedirectTarget\(parsed\)/);
  assert.match(poster, /IN_FLIGHT\.clear\(\)/);
  assert.match(poster, /IN_FLIGHT_ANIM\.clear\(\)/);

  const ext = byName('StremioExtension.java');
  assert.match(ext, /removeOnGlobalLayoutListener/);
  assert.match(ext, /onViewDetachedFromWindow/);
  assert.match(ext, /lastToolbarBindMs/);

  const bridge = byName('HostUiBridge.java');
  assert.match(bridge, /WindowInsetsController/);
  assert.match(bridge, /Build\.VERSION\.SDK_INT < 35/);

  const player = byName('YouTubeStyledPlayerActivity.java');
  assert.match(player, /HostUiBridge\.setActiveSession\(/);
  assert.match(player, /HostUiBridge\.clearActiveSession\(\)/);

  const server = readFileSync(join(process.cwd(), 'server.ts'), 'utf8');
  assert.match(server, /Blocked HTTPS-to-HTTP redirect/);
  assert.ok((server.match(/upstream\.body\?\.cancel\(\)/g) ?? []).length >= 2);
  assert.match(server, /upstream\.status === 429/);

  const webClient = readFileSync(join(process.cwd(), 'src/lib/stremioClient.ts'), 'utf8');
  assert.match(webClient, /MAX_CATALOG_CACHE_KEYS/);
  assert.match(webClient, /pruneCatalogCache\(/);
});

test('Stream loading avoids thread starvation, skips permanent retries, and allows NAT64 public IPv4', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const client = byName('StremioClient.java');
  assert.match(client, /isNonRetryableStreamError\(/);
  assert.match(client, /isNat64/);
  assert.match(client, /isMappedV4/);
  assert.match(client, /isRestrictedIpv4\(/);

  const poster = byName('PosterLoader.java');
  assert.match(poster, /isNat64/);
  assert.match(poster, /isRestrictedIpv4\(/);

  const activity = byName('StremioActivity.java');
  assert.match(activity, /while \(doneCount < futures\.size\(\)\)/);
  assert.match(activity, /ecs\.poll\(Math\.min\(250L, Math\.max\(80L, rem\)\), TimeUnit\.MILLISECONDS\)/);
  assert.match(activity, /ecs\.poll\(Math\.min\(250L, rem\), TimeUnit\.MILLISECONDS\)/);
  assert.match(activity, /Executors\.newFixedThreadPool\(4\)/);
  assert.match(activity, /if \(!st\.addonReport\.isEmpty\(\)\)/);
});

test('all user-facing settings are exposed on Android and Web', () => {
  // Web sanitization keeps valid aspectMode values and clamps invalid ones
  assert.equal(sanitizeNuvioLayout({ aspectMode: 0 }, DEFAULT_NUVIO_LAYOUT).aspectMode, 0);
  assert.equal(sanitizeNuvioLayout({ aspectMode: 1 }, DEFAULT_NUVIO_LAYOUT).aspectMode, 1);
  assert.equal(sanitizeNuvioLayout({ aspectMode: 2 }, DEFAULT_NUVIO_LAYOUT).aspectMode, 2);
  assert.equal(
    sanitizeNuvioLayout({ aspectMode: 9 as 0 }, DEFAULT_NUVIO_LAYOUT).aspectMode,
    DEFAULT_NUVIO_LAYOUT.aspectMode
  );

  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const store = byName('LibraryStore.java');
  assert.match(store, /getRemovedRowsCount\(\)/);
  assert.match(store, /restoreAllRemovedRows\(\)/);
  assert.match(store, /\.remove\("pref_removed_rows"\)/);
  assert.match(store, /settings\.has\("aspect"\)\s*\?\s*settings\.optInt\("aspect",\s*0\)\s*:\s*settings\.optInt\("aspectMode",\s*0\)/);

  const activity = byName('StremioActivity.java');
  assert.match(activity, /"Default library sort"/);
  assert.match(activity, /"Reset row order"/);
  assert.match(activity, /"Restore deleted \(/);
  assert.match(activity, /"Default aspect ratio"/);
  assert.match(activity, /"Add at least 1 language above for this rule to take effect\."/);
  assert.doesNotMatch(activity, /requireLangRow\.setVisibility\(list\.isEmpty\(\)\s*\?\s*View\.GONE/);

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  assert.match(preview, /Default library sort/);
  assert.match(preview, /Reset row order/);
  assert.match(preview, /Restore deleted \(/);
  assert.match(preview, /Default aspect ratio/);
  assert.match(preview, /Add at least 1 language above for this rule to take effect/);
  assert.match(preview, /defaultAspectMode=/);
  assert.match(preview, /onAspectModeChange=/);

  // Navigation Bar liquid glass + Morphe tweaks parity
  assert.equal(sanitizeNuvioLayout({ navPillStyle: 'accent' }, DEFAULT_NUVIO_LAYOUT).navPillStyle, 'accent');
  assert.equal(sanitizeNuvioLayout({ navPillStyle: 'bad' as 'glass' }, DEFAULT_NUVIO_LAYOUT).navPillStyle, 'glass');
  assert.equal(sanitizeNuvioLayout({ navTintMode: 'dark' }, DEFAULT_NUVIO_LAYOUT).navTintMode, 'dark');
  assert.equal(sanitizeNuvioLayout({ navOpacity: 'subtle' }, DEFAULT_NUVIO_LAYOUT).navOpacity, 'subtle');
  assert.equal(sanitizeNuvioLayout({ navLabelMode: 'active' }, DEFAULT_NUVIO_LAYOUT).navLabelMode, 'active');
  assert.equal(sanitizeNuvioLayout({ navTranslucent: false }, DEFAULT_NUVIO_LAYOUT).navTranslucent, false);
  assert.equal(sanitizeNuvioLayout({ navBlur: false }, DEFAULT_NUVIO_LAYOUT).navBlur, false);
  assert.equal(sanitizeNuvioLayout({ navNarrow: true }, DEFAULT_NUVIO_LAYOUT).navNarrow, true);
  assert.equal(sanitizeNuvioLayout({ navAutoHideScroll: true }, DEFAULT_NUVIO_LAYOUT).navAutoHideScroll, true);
  assert.equal(sanitizeNuvioLayout({ navHideTelegram: true }, DEFAULT_NUVIO_LAYOUT).navHideTelegram, true);
  assert.equal(sanitizeNuvioLayout({ navHideLibrary: true }, DEFAULT_NUVIO_LAYOUT).navHideLibrary, true);
  assert.equal(sanitizeNuvioLayout({ navHideSearch: true }, DEFAULT_NUVIO_LAYOUT).navHideSearch, true);

  for (const fn of [
    'getNavPillStyle', 'getNavTintMode', 'getNavOpacity', 'getNavTranslucent',
    'getNavBlur', 'getNavLabelMode', 'getNavNarrow', 'getNavAutoHideScroll',
    'getNavHideTelegram', 'getNavHideLibrary', 'getNavHideSearch', 'resetNavBarPrefs',
  ]) {
    assert.ok(store.includes(`${fn}(`), `LibraryStore.java should define ${fn}`);
  }

  const shared = ['Active pill style', 'Glass tint', 'Frost opacity', 'Translucent navigation bar',
    'Backdrop blur', 'Navigation bar labels', 'Auto-hide on scroll',
    'Compact height', 'Show Telegram button', 'Show Library button',
    'Show floating Search button', 'Reset Navigation Bar',
    'LIVE PREVIEW', 'Auto shades'];
  for (const label of shared) {
    assert.ok(activity.includes(label), `StremioActivity.java should expose "${label}"`);
    assert.ok(preview.includes(label), `MobilePreview.tsx should expose "${label}"`);
  }
  const sectionHeaders = [
    /COLOUR THEME/i,
    /POSTER SHELF/i,
    /FONT FAMILY/i,
    /SIZE &(?:amp;)? THICKNESS/i,
    /LIVE SPECIMEN/i,
    /QUICK PRESETS/i,
    /GLASS SURFACE/i,
    /ACTIVE PILL &(?:amp;)? MOTION/i,
    /VISIBLE DOCK ITEMS/i,
    /SIZING &(?:amp;)? BEHAVIOUR/i,
  ];
  for (const rx of sectionHeaders) {
    assert.match(activity, rx, `StremioActivity.java should expose section ${rx}`);
    assert.match(preview, rx, `MobilePreview.tsx should expose section ${rx}`);
  }
});

test('dynamic TubeStream long-press shortcut uses a safe trampoline and adaptive icon', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const ext = byName('StremioExtension.java');
  assert.match(ext, /SHORTCUT_ID_HOME = "tubestream_home"/);
  assert.match(ext, /registerLauncherShortcut\(activity\)/);
  assert.match(ext, /addDynamicShortcuts\(/);
  assert.match(ext, /Icon\.createWithAdaptiveBitmap\(/);
  assert.match(ext, /TubeStreamShortcutActivity\.class/);

  const trampoline = byName('TubeStreamShortcutActivity.java');
  assert.match(trampoline, /new Intent\(this, StremioActivity\.class\)/);
  assert.match(trampoline, /StremioExtension\.isDarkMode\(this\)/);
  assert.match(trampoline, /finish\(\);/);
  assert.doesNotMatch(trampoline, /getIntent\(\)/);

  const patchKt = readFileSync(
    join(process.cwd(), 'morphe-patch/patches/src/main/kotlin/app/tubestream/youtube/stremio/StremioPatch.kt'),
    'utf8'
  );
  assert.match(patchKt, /TubeStreamShortcutActivity/);
  assert.match(patchKt, /exported = true/);
  assert.match(patchKt, /excludeFromRecents = true/);
  assert.match(patchKt, /noHistory = true/);
  assert.match(patchKt, /Theme\.Translucent\.NoTitleBar/);

  const genPatch = byName('StremioPatch.kt');
  assert.match(genPatch, /TubeStreamShortcutActivity/);
  assert.match(genPatch, /exported = true/);
});

test('Android and Web share 4 demo hero presets, 55%/60% height caps, and 5 element toggles', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const store = byName('LibraryStore.java');
  for (const fn of [
    'getHeroStyle',
    'setHeroStyle',
    'getHeroShowWatch',
    'setHeroShowWatch',
    'getHeroShowSave',
    'setHeroShowSave',
    'getHeroShowInfo',
    'setHeroShowInfo',
    'getHeroShowDescription',
    'setHeroShowDescription',
    'getHeroShowDots',
    'setHeroShowDots',
  ]) {
    assert.ok(store.includes(`${fn}(`), `LibraryStore.java should define ${fn}`);
  }
  for (const key of [
    '"heroStyle"',
    '"heroShowWatch"',
    '"heroShowSave"',
    '"heroShowInfo"',
    '"heroShowDescription"',
    '"heroShowDots"',
  ]) {
    assert.ok(store.includes(key), `LibraryStore.java backup JSON should include ${key}`);
  }

  const activity = byName('StremioActivity.java');
  for (const preset of ['"centered-peek"', '"portrait-fade"', '"portrait-rounded"', '"fanned-deck"']) {
    assert.ok(activity.includes(preset), `StremioActivity.java should implement ${preset}`);
  }
  assert.match(activity, /0\.55f\s*:\s*0\.60f/);
  assert.match(activity, /class HeroRingDotView/);
  assert.match(activity, /class HeroSwipeFrameLayout/);
  assert.match(activity, /class HeroCarouselState/);
  assert.match(activity, /applyCarouselCardTransforms/);
  assert.match(activity, /transitionHeroCarouselInPlace/);
  assert.ok(!activity.includes('setTranslationX(dx'), 'HeroSwipeFrameLayout must not shift the whole hero section');

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  for (const label of [
    'Hero style',
    'Hero elements',
    'Watch button',
    'Save button',
    'Info button',
    'Description',
    'Slide dots',
  ]) {
    assert.ok(activity.includes(`"${label}"`), `StremioActivity.java should expose "${label}"`);
    assert.ok(preview.includes(label), `MobilePreview.tsx should expose "${label}"`);
  }
});

test('Android and Web expose Appearance Type card and auto-discover assets/fonts', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const store = byName('LibraryStore.java');
  for (const fn of [
    'getFontStyle',
    'setFontStyle',
    'getFontScope',
    'setFontScope',
    'getFontFamily',
    'getFontName',
    'getFontScale',
    'getFontWeight',
  ]) {
    assert.ok(store.includes(`${fn}(`), `LibraryStore.java should define ${fn}`);
  }
  assert.ok(byName('FontKit.java').includes('class FontKit'), 'FontKit.java should be synced');
  assert.ok(store.includes('"fontStyle"'), 'LibraryStore.java backup JSON should include fontStyle');
  assert.ok(store.includes('"fontScope"'), 'LibraryStore.java backup JSON should include fontScope');

  const activity = byName('StremioActivity.java');
  assert.ok(activity.includes('getAssets().list("fonts")'), 'StremioActivity.java should discover fonts in assets/fonts');
  assert.ok(activity.includes('Typeface.createFromAsset('), 'StremioActivity.java should load asset .otf/.ttf fonts');

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  assert.ok(preview.includes('/api/embedded-font/meta'), 'MobilePreview.tsx should probe /api/embedded-font/meta');

  for (const label of ['Type', 'Embedded', 'Geometric', 'System', 'Whole app', 'Titles & cards']) {
    assert.ok(activity.includes(`"${label}"`), `StremioActivity.java should expose "${label}"`);
    assert.ok(preview.includes(label), `MobilePreview.tsx should expose "${label}"`);
  }
});

test('Android and Web share redesigned Tracking settings, Auto sync defaults, and JobScheduler wiring', () => {
  assert.equal(DEFAULT_NUVIO_LAYOUT.trackingAutoSync, true);
  assert.equal(DEFAULT_NUVIO_LAYOUT.trackingAutoSyncFreq, '1h');
  assert.equal(DEFAULT_NUVIO_LAYOUT.trackingAutoSyncWifiOnly, true);
  assert.equal(
    sanitizeNuvioLayout({ trackingAutoSyncFreq: 'bad' as '1h' }, DEFAULT_NUVIO_LAYOUT).trackingAutoSyncFreq,
    '1h'
  );
  assert.equal(
    sanitizeNuvioLayout({ trackingAutoSyncFreq: 'daily' }, DEFAULT_NUVIO_LAYOUT).trackingAutoSyncFreq,
    'daily'
  );

  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const store = byName('LibraryStore.java');
  for (const fn of [
    'getTrackingAutoSync',
    'setTrackingAutoSync',
    'getTrackingAutoSyncFreq',
    'setTrackingAutoSyncFreq',
    'getTrackingAutoSyncWifiOnly',
    'setTrackingAutoSyncWifiOnly',
    'getTrackingAutoSyncLastRunMs',
    'setTrackingAutoSyncLastRunMs',
  ]) {
    assert.ok(store.includes(`${fn}(`), `LibraryStore.java should define ${fn}`);
  }
  for (const key of ['"trackingAutoSync"', '"trackingAutoSyncFreq"', '"trackingAutoSyncWifiOnly"']) {
    assert.ok(store.includes(key), `LibraryStore.java backup JSON should include ${key}`);
  }

  const icons = byName('UiIcons.java');
  assert.ok(icons.includes('case "alert":'), 'UiIcons.java should include alert triangle icon');

  const activity = byName('StremioActivity.java');
  assert.ok(activity.includes('buildAutoSyncCard()'), 'StremioActivity.java should render Auto sync card');
  assert.ok(activity.includes('buildTrackingTrustCard()'), 'StremioActivity.java should render trust footer card');
  assert.ok(activity.includes('showDataConfirmSheet('), 'StremioActivity.java should confirm disconnect via bottom sheet');
  assert.ok(activity.includes('Use code'), 'StremioActivity.java should keep Use code fallback');
  assert.ok(activity.includes('Use a different API client ID'), 'StremioActivity.java should keep custom client ID fallback');

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  for (const shared of [
    'Auto sync',
    'Frequency',
    '15m',
    '1h',
    '6h',
    'Daily',
    'Wi-Fi only',
    'Pause background sync on mobile data',
    'Encrypted on-device sign-in',
  ]) {
    assert.ok(activity.includes(`"${shared}"`), `StremioActivity.java should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }

  const syncMgr = readFileSync(
    join(process.cwd(), 'app/src/main/java/app/tubestream/extension/tracking/TrackerSyncManager.kt'),
    'utf8'
  );
  assert.ok(syncMgr.includes('rescheduleAutoSync'), 'TrackerSyncManager.kt should define rescheduleAutoSync');
  assert.ok(syncMgr.includes('NETWORK_TYPE_UNMETERED'), 'TrackerSyncManager.kt should enforce Wi-Fi unmetered constraint');
  assert.ok(syncMgr.includes('listOf(401, 403, 420)'), 'TrackerSyncManager.kt should back off on 401/403/420 errors');

  const jobSvc = readFileSync(
    join(process.cwd(), 'app/src/main/java/app/tubestream/extension/tracking/TrackerAutoSyncJobService.kt'),
    'utf8'
  );
  assert.ok(jobSvc.includes('class TrackerAutoSyncJobService : JobService()'), 'TrackerAutoSyncJobService.kt should extend JobService');

  const manifest = readFileSync(join(process.cwd(), 'app/src/main/AndroidManifest.xml'), 'utf8');
  assert.ok(manifest.includes('TrackerAutoSyncJobService'), 'AndroidManifest.xml should register TrackerAutoSyncJobService');
  assert.ok(manifest.includes('BIND_JOB_SERVICE'), 'AndroidManifest.xml should guard job service with BIND_JOB_SERVICE');
});

test('Android and Web share redesigned Account & Backup UI and Drive restore sheet', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const icons = byName('UiIcons.java');
  assert.ok(icons.includes('case "doc":'), 'UiIcons.java should include doc icon');
  assert.ok(icons.includes('case "logout":'), 'UiIcons.java should include logout icon');

  const activity = byName('StremioActivity.java');
  for (const symbol of [
    'accountInitials(',
    'buildAccountHeroSurface(',
    'driveBackupInProgress',
    'Replace local setup',
    'Stored privately inside your Drive app folder. Third-party tracking tokens remain encrypted on-device and are never uploaded.',
  ]) {
    assert.ok(activity.includes(symbol), `StremioActivity.java should include ${symbol}`);
  }

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  assert.ok(preview.includes('Replace local'), 'MobilePreview.tsx should include Replace local confirm action');

  for (const shared of [
    'Connect Google Drive',
    'Last backup',
    'Device',
    'Auto-backup changes',
    'Back up now',
    'Backing up…',
    'Restore now',
    'Restore from Google Drive?',
    'Merge newest changes',
    'Sign out of Google?',
    'Use local JSON backup',
    'Stored privately inside your Drive app folder.',
  ]) {
    assert.ok(activity.includes(shared), `StremioActivity.java should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }
});

test('Android and Web share redesigned Telegram settings UI, bottom sheets, and dock scrim', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const icons = byName('UiIcons.java');
  assert.ok(icons.includes('case "key":'), 'UiIcons.java should include key icon');

  const activity = byName('StremioActivity.java');
  assert.ok(activity.includes('navDockScrim'), 'StremioActivity.java should render gradient dock scrim');

  const tgModule = readFileSync(
    join(process.cwd(), 'app/src/main/java/app/tubestream/extension/telegram/TelegramModule.kt'),
    'utf8'
  );
  for (const symbol of [
    'showConfirmSheet(',
    'pillSwitchRow(',
    'heroCardSurface(',
    'syncingChannels',
  ]) {
    assert.ok(tgModule.includes(symbol), `TelegramModule.kt should include ${symbol}`);
  }

  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  for (const shared of [
    'Sync now',
    'Syncing…',
    'Saved on this phone',
    'Encrypted locally',
    'Search channels',
    'Turn all on',
    'Turn all off',
    'Show in Telegram tab',
    'Use as a video source',
    'Clear cached videos',
    'Sign out of Telegram?',
    'Remove saved API keys?',
    'Clear cached videos?',
    'The limit is applied after playback, so one large video can exceed it',
  ]) {
    assert.ok(tgModule.includes(shared), `TelegramModule.kt should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }
});

test('Android and Web share redesigned Addons & Sources, CloudStream, and Plugins settings UI', () => {
  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const icons = byName('UiIcons.java');
  for (const icon of ['case "chevron_up":', 'case "chevron_down":', 'case "sort":']) {
    assert.ok(icons.includes(icon), `UiIcons.java should include ${icon}`);
  }

  const activity = byName('StremioActivity.java');
  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  const csPanel = readFileSync(join(process.cwd(), 'src/components/CloudstreamBridgePanel.tsx'), 'utf8');

  // Shared Addons & Sources copy & controls
  for (const shared of [
    'Issues',
    'Sort sources by priority',
    'Sorting sources by priority',
    'Installed addons',
  ]) {
    assert.ok(activity.includes(shared), `StremioActivity.java should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }

  // Android Addons & Sources helpers and guards
  for (const symbol of [
    'private String addonFilter = "all";',
    'private String nuvioPluginRepo = null;',
    'readableAccentColor()',
    'switchParams()',
    'openNuvioPluginRepo(',
    'copyPluginManifestUrl(',
    'HapticFeedbackConstants.LONG_PRESS',
  ]) {
    assert.ok(activity.includes(symbol), `StremioActivity.java should include ${symbol}`);
  }

  // Shared CloudStream copy & two-level UI
  for (const shared of [
    'Before you start',
    'Refresh repositories',
    'View downloaded',
    'Not downloaded',
    'Search extensions',
  ]) {
    assert.ok(activity.includes(shared), `StremioActivity.java should expose "${shared}"`);
    assert.ok(csPanel.includes(shared), `CloudstreamBridgePanel.tsx should expose "${shared}"`);
  }

  // Shared Plugins copy & two-level UI
  for (const shared of [
    'Before you enable plugins',
    'Enable plugin providers',
    'Group providers by repository',
    'Update plugins daily',
    'Clear saved results',
    'Install Plugin Repository',
    'Tap a repository to open its providers · Long-press to copy manifest URL',
    'Search providers in this repo',
    'Copy URL',
    'Test Provider',
  ]) {
    assert.ok(activity.includes(shared), `StremioActivity.java should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }
});

test('Android and Web share redesigned 4-tab Home & Layout UI and Poster Card Style presets', () => {
  assert.equal(DEFAULT_NUVIO_LAYOUT.posterWidthPreset, 'compact');
  assert.equal(DEFAULT_NUVIO_LAYOUT.posterRadiusPreset, 'pill');
  assert.equal(DEFAULT_NUVIO_LAYOUT.landscapePosters, false);
  assert.equal(DEFAULT_NUVIO_LAYOUT.hidePosterLabels, true);
  assert.equal(DEFAULT_NUVIO_LAYOUT.alwaysBackdropLogo, false);
  assert.equal(DEFAULT_NUVIO_LAYOUT.showInLibraryBadge, true);
  assert.equal(DEFAULT_NUVIO_LAYOUT.depthEnabled, true);
  assert.equal(DEFAULT_NUVIO_LAYOUT.depthEdgeGlow, 'subtle');
  assert.equal(DEFAULT_NUVIO_LAYOUT.depthTopSheen, 'soft');
  assert.equal(DEFAULT_NUVIO_LAYOUT.depthEdgeCoverage, 'half');

  assert.deepEqual(
    POSTER_WIDTH_OPTIONS.map((o) => [o.label, o.widthDp]),
    [
      ['Compact', 104],
      ['Dense', 114],
      ['Standard', 124],
      ['Balanced', 136],
      ['Comfort', 148],
      ['Large', 162],
    ]
  );
  assert.deepEqual(
    POSTER_RADIUS_OPTIONS.map((o) => [o.label, o.radiusDp]),
    [
      ['Sharp', 0],
      ['Subtle', 6],
      ['Classic', 10],
      ['Rounded', 14],
      ['Pill', 16],
    ]
  );

  const compactPill = getPosterCardMetrics(
    sanitizeNuvioLayout(
      { posterWidthPreset: 'compact', posterRadiusPreset: 'pill', landscapePosters: false },
      DEFAULT_NUVIO_LAYOUT
    )
  );
  assert.equal(compactPill.widthDp, 104);
  assert.equal(compactPill.heightDp, 156);
  assert.equal(compactPill.radiusDp, 16);

  const landscapeStandard = getPosterCardMetrics(
    sanitizeNuvioLayout(
      { posterWidthPreset: 'standard', posterRadiusPreset: 'classic', landscapePosters: true },
      DEFAULT_NUVIO_LAYOUT
    )
  );
  assert.equal(landscapeStandard.widthDp, 124);
  assert.equal(landscapeStandard.heightDp, 70);
  assert.equal(landscapeStandard.radiusDp, 10);

  const fallbackInvalid = sanitizeNuvioLayout(
    { posterWidthPreset: 'bad' as 'standard', posterRadiusPreset: 'nope' as 'classic', posterSize: 'compact' },
    DEFAULT_NUVIO_LAYOUT
  );
  assert.equal(fallbackInvalid.posterWidthPreset, 'compact');
  assert.equal(fallbackInvalid.posterRadiusPreset, 'pill');

  // Custom poster URL template substitution and fallback
  assert.equal(
    resolveCustomPosterUrl('https://cdn.example/{id_type}/{type}/{id}.jpg', {
      id: 'tt1234567',
      type: 'movie',
      poster: 'https://orig/poster.jpg',
    }),
    'https://cdn.example/imdb/movie/tt1234567.jpg'
  );
  assert.equal(
    resolveCustomPosterUrl('https://cdn.example/{id_type}/{type}/{id}.jpg', {
      id: 'tmdb:550',
      type: 'movie',
      poster: 'https://orig/poster.jpg',
    }),
    'https://cdn.example/tmdb/movie/550.jpg'
  );
  assert.equal(
    resolveCustomPosterUrl('ftp://invalid.example/{id}.jpg', {
      id: 'tt1234567',
      type: 'movie',
      poster: 'https://orig/poster.jpg',
    }),
    'https://orig/poster.jpg'
  );
  assert.equal(
    resolveCustomPosterUrl('https://cdn.example/{id_type}/{id}.jpg', {
      id: 'custom-slug',
      type: 'movie',
      poster: 'https://orig/poster.jpg',
    }),
    'https://orig/poster.jpg'
  );

  const files = generateMorpheRepoFiles(DEFAULT_PATCH_CONFIG);
  const byName = (name: string) => {
    const found = files.find((f) => f.path.endsWith(`/${name}`));
    assert.ok(found, `${name} should exist`);
    return found.content;
  };

  const store = byName('LibraryStore.java');
  for (const fn of [
    'getPosterWidthPreset',
    'setPosterWidthPreset',
    'getPosterRadiusPreset',
    'setPosterRadiusPreset',
    'getLandscapePosters',
    'setLandscapePosters',
    'getHidePosterLabels',
    'getAlwaysBackdropLogo',
    'getShowInLibraryBadge',
    'getCustomPosterUrl',
    'resolveCustomPosterUrl',
    'getDepthEnabled',
    'getDepthEdgeGlow',
    'getDepthTopSheen',
    'getDepthEdgeCoverage',
    'getDepthApplyPosters',
    'getDepthApplyCW',
    'getDepthApplyEpisodes',
    'getDepthApplyCast',
    'getDepthApplyTrailers',
    'getPosterWidthDp',
    'getPosterHeightDp',
    'getPosterRadiusDp',
  ]) {
    assert.ok(store.includes(`${fn}(`), `LibraryStore.java should define ${fn}`);
  }
  for (const key of [
    '"posterWidthPreset"',
    '"posterRadiusPreset"',
    '"landscapePosters"',
    '"hidePosterLabels"',
    '"alwaysBackdropLogo"',
    '"showInLibraryBadge"',
    '"customPosterUrl"',
    '"depthEnabled"',
    '"depthEdgeGlow"',
    '"depthTopSheen"',
    '"depthEdgeCoverage"',
    '"depthApplyPosters"',
    '"depthApplyCW"',
    '"depthApplyEpisodes"',
    '"depthApplyCast"',
    '"depthApplyTrailers"',
  ]) {
    assert.ok(store.includes(key), `LibraryStore.java backup JSON should include ${key}`);
  }

  const activity = byName('StremioActivity.java');
  const preview = readFileSync(join(process.cwd(), 'src/components/MobilePreview.tsx'), 'utf8');
  const storageSrc = readFileSync(join(process.cwd(), 'src/lib/storage.ts'), 'utf8');

  assert.ok(preview.includes('POSTER_WIDTH_OPTIONS'), 'MobilePreview.tsx should render POSTER_WIDTH_OPTIONS');
  assert.ok(preview.includes('POSTER_RADIUS_OPTIONS'), 'MobilePreview.tsx should render POSTER_RADIUS_OPTIONS');

  for (const shared of [
    'LIVE HERO PREVIEW',
    'HERO STYLE',
    'HERO ACTION BUTTONS',
    'HOME SHELF GRID',
    'Inside collections',
    'Default library sort',
    'LIVE CARD PREVIEW',
    'POSTER CARD STYLE',
    'Reset to Default',
    'Landscape Posters',
    'Hide labels',
    'Always backdrop with logo for landscape posters',
    'CUSTOM POSTER SOURCE',
    'CARD DEPTH EFFECT',
    'By add-on',
    'All rows',
    'Search rows or add-ons...',
    'Solstice Drift',
    'In library',
  ]) {
    assert.ok(activity.includes(shared), `StremioActivity.java should expose "${shared}"`);
    assert.ok(preview.includes(shared), `MobilePreview.tsx should expose "${shared}"`);
  }
  for (const presetLabel of [
    'Compact',
    'Dense',
    'Standard',
    'Balanced',
    'Comfort',
    'Large',
    'Sharp',
    'Subtle',
    'Classic',
    'Rounded',
    'Pill',
  ]) {
    assert.ok(activity.includes(presetLabel), `StremioActivity.java should expose "${presetLabel}"`);
    assert.ok(storageSrc.includes(presetLabel), `storage.ts should expose "${presetLabel}"`);
  }
  assert.ok(activity.includes('HERO DISPLAY & CAROUSEL'), 'StremioActivity.java should expose HERO DISPLAY & CAROUSEL');
  assert.ok(
    preview.includes('HERO DISPLAY &amp; CAROUSEL') || preview.includes('HERO DISPLAY & CAROUSEL'),
    'MobilePreview.tsx should expose HERO DISPLAY & CAROUSEL'
  );
  assert.ok(activity.includes('COLLECTIONS & LIBRARY'), 'StremioActivity.java should expose COLLECTIONS & LIBRARY');
  assert.ok(preview.includes('COLLECTIONS &amp; LIBRARY'), 'MobilePreview.tsx should expose COLLECTIONS & LIBRARY');
});


