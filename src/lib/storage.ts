import type { CloudstreamIdMapping, CloudstreamRepo } from '../types/cloudstream';
import type {
  CardEdgeCoverage,
  CardEdgeGlow,
  CardTopSheen,
  CollectionFolder,
  HeroStylePreset,
  InstalledAddon,
  InstantPlayQualityKey,
  LibraryEntry,
  NuvioLayoutPrefs,
  PatchConfig,
  PosterRadiusPreset,
  PosterWidthPreset,
  AppFontFamily,
  NavBlurStrength,
  NavGlossMode,
  TorrentPrefs,
  WatchProgressEntry,
} from '../types/stremio';

export const POSTER_WIDTH_OPTIONS: ReadonlyArray<{
  id: PosterWidthPreset;
  label: string;
  widthDp: number;
  webPx: number;
}> = [
  { id: 'compact', label: 'Compact', widthDp: 104, webPx: 86 },
  { id: 'dense', label: 'Dense', widthDp: 114, webPx: 94 },
  { id: 'standard', label: 'Standard', widthDp: 124, webPx: 102 },
  { id: 'balanced', label: 'Balanced', widthDp: 136, webPx: 112 },
  { id: 'comfort', label: 'Comfort', widthDp: 148, webPx: 122 },
  { id: 'large', label: 'Large', widthDp: 162, webPx: 134 },
];

export const POSTER_RADIUS_OPTIONS: ReadonlyArray<{
  id: PosterRadiusPreset;
  label: string;
  radiusDp: number;
}> = [
  { id: 'sharp', label: 'Sharp', radiusDp: 0 },
  { id: 'subtle', label: 'Subtle', radiusDp: 6 },
  { id: 'classic', label: 'Classic', radiusDp: 10 },
  { id: 'rounded', label: 'Rounded', radiusDp: 14 },
  { id: 'pill', label: 'Pill', radiusDp: 16 },
];

export const CARD_EDGE_GLOW_OPTIONS: ReadonlyArray<{ id: CardEdgeGlow; label: string; alpha: number }> = [
  { id: 'subtle', label: 'Subtle', alpha: 0.22 },
  { id: 'balanced', label: 'Balanced', alpha: 0.42 },
  { id: 'bold', label: 'Bold', alpha: 0.68 },
];

export const CARD_TOP_SHEEN_OPTIONS: ReadonlyArray<{ id: CardTopSheen; label: string; alpha: number }> = [
  { id: 'off', label: 'Off', alpha: 0 },
  { id: 'soft', label: 'Soft', alpha: 0.16 },
  { id: 'bright', label: 'Bright', alpha: 0.32 },
];

export const CARD_EDGE_COVERAGE_OPTIONS: ReadonlyArray<{ id: CardEdgeCoverage; label: string }> = [
  { id: 'top', label: 'Top only' },
  { id: 'half', label: 'Half' },
  { id: 'full', label: 'Full outline' },
];

export function getPosterCardMetrics(prefs: Partial<NuvioLayoutPrefs>) {
  const widthPreset: PosterWidthPreset =
    prefs.posterWidthPreset ?? (prefs.posterSize === 'compact' ? 'compact' : 'compact');
  const radiusPreset: PosterRadiusPreset = prefs.posterRadiusPreset ?? 'pill';
  const landscape = Boolean(prefs.landscapePosters);
  const wOpt =
    POSTER_WIDTH_OPTIONS.find((o) => o.id === widthPreset) ?? POSTER_WIDTH_OPTIONS[0];
  const rOpt =
    POSTER_RADIUS_OPTIONS.find((o) => o.id === radiusPreset) ?? POSTER_RADIUS_OPTIONS[4];
  const effectiveWidthDp = wOpt.widthDp;
  const effectiveHeightDp = landscape
    ? Math.round((wOpt.widthDp * 9) / 16)
    : Math.round(wOpt.widthDp * 1.5);
  const effectiveWebPx = wOpt.webPx;
  return {
    widthPreset: wOpt.id,
    widthLabel: wOpt.label,
    radiusPreset: rOpt.id,
    radiusLabel: rOpt.label,
    landscape,
    widthDp: effectiveWidthDp,
    heightDp: effectiveHeightDp,
    radiusDp: rOpt.radiusDp,
    webWidthPx: effectiveWebPx,
  };
}

export function resolveCustomPosterUrl(
  template: string | undefined,
  item: { id?: string; type?: string; poster?: string }
): string | undefined {
  const rawTpl = (template ?? '').trim();
  if (!rawTpl || !/^https?:\/\//i.test(rawTpl)) return item.poster;
  const id = (item.id ?? '').trim();
  const type = (item.type ?? '').trim();
  if (!id || !type) return item.poster;
  const idType = id.startsWith('tt') ? 'imdb' : id.startsWith('tmdb:') || /^\d+$/.test(id) ? 'tmdb' : '';
  const cleanId = id.startsWith('tmdb:') ? id.slice(5) : id;
  if (rawTpl.includes('{id_type}') && !idType) return item.poster;
  return rawTpl
    .replace(/\{id\}/g, encodeURIComponent(cleanId))
    .replace(/\{id_type\}/g, encodeURIComponent(idType))
    .replace(/\{type\}/g, encodeURIComponent(type));
}

export function getCardDepthParams(prefs: Partial<NuvioLayoutPrefs>) {
  const enabled = prefs.depthEnabled !== false;
  const glowOpt =
    CARD_EDGE_GLOW_OPTIONS.find((o) => o.id === prefs.depthEdgeGlow) ?? CARD_EDGE_GLOW_OPTIONS[0];
  const sheenOpt =
    CARD_TOP_SHEEN_OPTIONS.find((o) => o.id === prefs.depthTopSheen) ?? CARD_TOP_SHEEN_OPTIONS[1];
  const coverage: CardEdgeCoverage =
    prefs.depthEdgeCoverage === 'top' ||
    prefs.depthEdgeCoverage === 'half' ||
    prefs.depthEdgeCoverage === 'full'
      ? prefs.depthEdgeCoverage
      : 'half';
  return {
    enabled,
    glow: glowOpt.id,
    glowLabel: glowOpt.label,
    glowAlpha: enabled ? glowOpt.alpha : 0,
    sheen: sheenOpt.id,
    sheenLabel: sheenOpt.label,
    sheenAlpha: enabled ? sheenOpt.alpha : 0,
    coverage,
  };
}

export const INSTANT_PLAY_QUALITY_OPTIONS: ReadonlyArray<{
  id: InstantPlayQualityKey;
  label: string;
}> = [
  { id: '4k', label: '4K' },
  { id: '1080p', label: '1080p' },
  { id: '720p', label: '720p' },
  { id: '480p', label: '480p/SD' },
  { id: 'auto', label: 'Auto' },
  { id: 'unknown', label: 'Unknown' },
];

export function getInstantPlayQualityLabel(q: InstantPlayQualityKey): string {
  if (q === '4k') return '4K';
  if (q === '480p') return '480p/SD';
  if (q === 'auto') return 'Auto';
  if (q === 'unknown') return 'Unknown';
  return q;
}

export function instantPlayQualityBucket(quality?: string): InstantPlayQualityKey {
  const q = (quality || '').trim().toLowerCase();
  if (q.includes('4k') || q.includes('2160') || q.includes('uhd')) return '4k';
  if (q.includes('1080') || q.includes('fhd')) return '1080p';
  if (q.includes('720')) return '720p';
  if (q.includes('480') || q.includes('sd') || q.includes('360') || q.includes('576')) return '480p';
  if (q.includes('auto') || q.includes('adaptive')) return 'auto';
  return 'unknown';
}

export function instantPlayQualityPriority(
  quality: string | undefined,
  allowedQuals: InstantPlayQualityKey[]
): number {
  if (allowedQuals.length === 0) return 0;
  const bucket = instantPlayQualityBucket(quality);
  const idx = allowedQuals.indexOf(bucket);
  return idx >= 0 ? idx : Number.MAX_SAFE_INTEGER;
}

const KEYS = {
  addons: 'tubestream_stremio_addons_v1',
  library: 'tubestream_stremio_library_v1',
  collections: 'tubestream_stremio_collections_v1',
  progress: 'tubestream_stremio_progress_v1',
  watched: 'tubestream_stremio_watched_v1',
  config: 'tubestream_patch_config_v1',
  layout: 'tubestream_nuvio_layout_v1',
  recentSearches: 'tubestream_recent_searches_v1',
  theme: 'tubestream_theme_v1',
  csRepos: 'tubestream_cs_repos_v1',
  csIdMap: 'tubestream_cs_idmap_v1',
  csConsent: 'tubestream_cs_consent_v1',
  torrentPrefs: 'tubestream_torrent_prefs_v1',
} as const;

export const DEFAULT_NUVIO_LAYOUT: NuvioLayoutPrefs = {
  shelfRows: 1,
  autoRotateHero: true,
  heroStyle: 'centered-peek',
  heroShowWatch: true,
  heroShowSave: true,
  heroShowInfo: true,
  heroShowDescription: false,
  heroShowDots: true,
  hostTheme: 'youtube',
  posterSize: 'compact',
  posterWidthPreset: 'compact',
  posterRadiusPreset: 'pill',
  landscapePosters: false,
  hidePosterLabels: true,
  alwaysBackdropLogo: false,
  showInLibraryBadge: true,
  customPosterUrl: '',
  depthEnabled: true,
  depthEdgeGlow: 'subtle',
  depthTopSheen: 'soft',
  depthEdgeCoverage: 'half',
  depthApplyPosters: true,
  depthApplyCW: true,
  depthApplyEpisodes: true,
  depthApplyCast: true,
  depthApplyTrailers: true,
  hideWatched: false,
  autoplayNext: true,
  rememberProgress: true,
  streamSort: 'quality',
  librarySort: 'recent',
  doubleTapSeekSec: 10,
  aspectMode: 0,
  autoExternalOnError: false,
  wifiOnlyDownloads: true,
  showPosterTitles: false,
  showPosterYear: true,
  themeMode: 'material',
  customAccent: '#7C4DEE',
  customBackground: '#39394A',
  fontStyle: 'embedded',
  fontScope: 'app',
  fontFamily: 'system',
  fontName: '',
  fontSizeScale: 100,
  fontWeight: 500,
  folderView: 'auto',
  bufferMode: 1,
  skipIntro: true,
  audioLang: '',
  subLang: '',
  subSizeIdx: 1,
  subColorIdx: 0,
  subBold: false,
  subBackground: true,
  instantPlayEnabled: false,
  instantPlayScope: 'continue',
  instantPlayMinQuality: 'any',
  instantPlayQualities: [],
  instantPlayMaxSizeGb: 0,
  instantPlayAddon: '',
  instantPlayAddons: [],
  instantPlayLanguages: [],
  instantPlayRequireLang: false,
  instantPlayWifiOnly: false,
  navPillStyle: 'glass',
  navTintMode: 'auto',
  navOpacity: 'balanced',
  navTranslucent: true,
  navBlur: true,
  navBlurStrength: 'medium',
  navGloss: 'strong',
  navGlow: true,
  navMotion: true,
  navLabelMode: 'hide',
  navNarrow: false,
  navAutoHideScroll: true,
  navHideTelegram: true,
  navHideLibrary: false,
  navHideSearch: false,
  trackingAutoSync: true,
  trackingAutoSyncFreq: '1h',
  trackingAutoSyncWifiOnly: true,
  traktScrobbling: true,
  traktSyncHistory: true,
  traktSyncRatings: true,
  simklScrobbling: true,
  simklSyncHistory: true,
  simklSyncRatings: true,
};

export const DEFAULT_PATCH_CONFIG: PatchConfig = {
  patchGroup: 'app.tubestream',
  repoOwner: 'your-username',
  repoName: 'tubestream-morphe-patches',
  authorName: 'TubeStream',
  placement: 'logo-slot',
  allowCleartextHttp: false,
  requestTimeoutSec: 12,
  youtubeTargetVersion: '21.35.448',
  playerMode: 'v1-standalone',
  reuseHostOverlay: true,
  useAndroidOrgJson: true,
  skipOfficialVideoIdLookups: true,
  syncYouTubeTheme: true,
  encryptManifestUrls: true,
};

function readJson<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function writeJson<T>(key: string, value: T): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Storage quota or private browsing; fail silently without crashing.
  }
}

export function loadAddons(): InstalledAddon[] {
  return readJson<InstalledAddon[]>(KEYS.addons, []);
}

export function saveAddons(addons: InstalledAddon[]): void {
  writeJson(KEYS.addons, addons);
}

export function loadLibrary(): LibraryEntry[] {
  return readJson<LibraryEntry[]>(KEYS.library, []);
}

export function saveLibrary(entries: LibraryEntry[]): void {
  writeJson(KEYS.library, entries);
}

export function loadCollections(): CollectionFolder[] {
  return readJson<CollectionFolder[]>(KEYS.collections, []);
}

export function saveCollections(collections: CollectionFolder[]): void {
  writeJson(KEYS.collections, collections);
}

export function loadWatchProgress(): WatchProgressEntry[] {
  return readJson<WatchProgressEntry[]>(KEYS.progress, []);
}

export function saveWatchProgress(entries: WatchProgressEntry[]): void {
  writeJson(KEYS.progress, entries);
}

export function loadWatchedIds(): Record<string, boolean> {
  return readJson<Record<string, boolean>>(KEYS.watched, {});
}

export function saveWatchedIds(map: Record<string, boolean>): void {
  writeJson(KEYS.watched, map);
}

export function loadPatchConfig(): PatchConfig {
  const saved = readJson<Partial<PatchConfig> & { placement?: string }>(KEYS.config, {});
  // Only the lifecycle-backed top-left entry point is currently verified.
  const validPlacement = 'logo-slot' as const;
  return { ...DEFAULT_PATCH_CONFIG, ...saved, placement: validPlacement };
}

export function savePatchConfig(config: PatchConfig): void {
  writeJson(KEYS.config, config);
}

export function sanitizeNuvioLayout(
  raw: Partial<NuvioLayoutPrefs> | null | undefined,
  base: NuvioLayoutPrefs = DEFAULT_NUVIO_LAYOUT
): NuvioLayoutPrefs {
  const saved = raw && typeof raw === 'object' ? raw : {};
  const seek = saved.doubleTapSeekSec;
  const doubleTapSeekSec: 5 | 10 | 15 | 30 =
    seek === 5 || seek === 10 || seek === 15 || seek === 30 ? seek : base.doubleTapSeekSec;
  const librarySort =
    saved.librarySort === 'recent' || saved.librarySort === 'title' || saved.librarySort === 'year'
      ? saved.librarySort
      : base.librarySort;
  const validHostTheme =
    saved.hostTheme === 'youtube' ||
    saved.hostTheme === 'amoled' ||
    saved.hostTheme === 'material-you' ||
    saved.hostTheme === 'catppuccin'
      ? saved.hostTheme
      : base.hostTheme;
  return {
    shelfRows:
      saved.shelfRows === 1 || saved.shelfRows === 2 || saved.shelfRows === 3 || saved.shelfRows === 4
        ? saved.shelfRows
        : base.shelfRows,
    autoRotateHero:
      typeof saved.autoRotateHero === 'boolean' ? saved.autoRotateHero : base.autoRotateHero,
    heroStyle: ((): HeroStylePreset => {
      const s = saved.heroStyle;
      if (
        s === 'centered-peek' ||
        s === 'portrait-fade' ||
        s === 'portrait-rounded' ||
        s === 'fanned-deck'
      ) {
        return s;
      }
      return base.heroStyle ?? 'centered-peek';
    })(),
    heroShowWatch:
      typeof saved.heroShowWatch === 'boolean' ? saved.heroShowWatch : base.heroShowWatch ?? true,
    heroShowSave:
      typeof saved.heroShowSave === 'boolean' ? saved.heroShowSave : base.heroShowSave ?? true,
    heroShowInfo:
      typeof saved.heroShowInfo === 'boolean' ? saved.heroShowInfo : base.heroShowInfo ?? true,
    heroShowDescription:
      typeof saved.heroShowDescription === 'boolean'
        ? saved.heroShowDescription
        : base.heroShowDescription ?? true,
    heroShowDots:
      typeof saved.heroShowDots === 'boolean' ? saved.heroShowDots : base.heroShowDots ?? true,
    hostTheme: validHostTheme,
    posterSize: (() => {
      if (saved.posterWidthPreset === 'compact' || saved.posterWidthPreset === 'dense') {
        return 'compact';
      }
      if (
        saved.posterWidthPreset === 'standard' ||
        saved.posterWidthPreset === 'balanced' ||
        saved.posterWidthPreset === 'comfort' ||
        saved.posterWidthPreset === 'large'
      ) {
        return 'normal';
      }
      return saved.posterSize === 'compact' || saved.posterSize === 'normal'
        ? saved.posterSize
        : base.posterSize;
    })(),
    posterWidthPreset: ((): PosterWidthPreset => {
      const w = saved.posterWidthPreset;
      if (
        w === 'compact' ||
        w === 'dense' ||
        w === 'standard' ||
        w === 'balanced' ||
        w === 'comfort' ||
        w === 'large'
      ) {
        return w;
      }
      if (saved.posterSize === 'compact') return 'compact';
      if (saved.posterSize === 'normal') return 'standard';
      return base.posterWidthPreset ?? 'standard';
    })(),
    posterRadiusPreset: ((): PosterRadiusPreset => {
      const r = saved.posterRadiusPreset;
      if (r === 'sharp' || r === 'subtle' || r === 'classic' || r === 'rounded' || r === 'pill') {
        return r;
      }
      return base.posterRadiusPreset ?? 'classic';
    })(),
    landscapePosters:
      typeof saved.landscapePosters === 'boolean'
        ? saved.landscapePosters
        : base.landscapePosters ?? false,
    hidePosterLabels:
      typeof saved.hidePosterLabels === 'boolean'
        ? saved.hidePosterLabels
        : typeof saved.showPosterTitles === 'boolean'
        ? !saved.showPosterTitles
        : base.hidePosterLabels ?? true,
    alwaysBackdropLogo:
      typeof saved.alwaysBackdropLogo === 'boolean'
        ? saved.alwaysBackdropLogo
        : base.alwaysBackdropLogo ?? false,
    showInLibraryBadge:
      typeof saved.showInLibraryBadge === 'boolean'
        ? saved.showInLibraryBadge
        : base.showInLibraryBadge ?? true,
    customPosterUrl:
      typeof saved.customPosterUrl === 'string' &&
      (saved.customPosterUrl.trim() === '' || /^https?:\/\//i.test(saved.customPosterUrl.trim()))
        ? saved.customPosterUrl.trim()
        : base.customPosterUrl ?? '',
    depthEnabled:
      typeof saved.depthEnabled === 'boolean' ? saved.depthEnabled : base.depthEnabled ?? true,
    depthEdgeGlow:
      saved.depthEdgeGlow === 'subtle' ||
      saved.depthEdgeGlow === 'balanced' ||
      saved.depthEdgeGlow === 'bold'
        ? saved.depthEdgeGlow
        : base.depthEdgeGlow ?? 'subtle',
    depthTopSheen:
      saved.depthTopSheen === 'off' ||
      saved.depthTopSheen === 'soft' ||
      saved.depthTopSheen === 'bright'
        ? saved.depthTopSheen
        : base.depthTopSheen ?? 'soft',
    depthEdgeCoverage:
      saved.depthEdgeCoverage === 'top' ||
      saved.depthEdgeCoverage === 'half' ||
      saved.depthEdgeCoverage === 'full'
        ? saved.depthEdgeCoverage
        : base.depthEdgeCoverage ?? 'half',
    depthApplyPosters:
      typeof saved.depthApplyPosters === 'boolean'
        ? saved.depthApplyPosters
        : base.depthApplyPosters ?? true,
    depthApplyCW:
      typeof saved.depthApplyCW === 'boolean' ? saved.depthApplyCW : base.depthApplyCW ?? true,
    depthApplyEpisodes:
      typeof saved.depthApplyEpisodes === 'boolean'
        ? saved.depthApplyEpisodes
        : base.depthApplyEpisodes ?? true,
    depthApplyCast:
      typeof saved.depthApplyCast === 'boolean'
        ? saved.depthApplyCast
        : base.depthApplyCast ?? true,
    depthApplyTrailers:
      typeof saved.depthApplyTrailers === 'boolean'
        ? saved.depthApplyTrailers
        : base.depthApplyTrailers ?? true,
    hideWatched: typeof saved.hideWatched === 'boolean' ? saved.hideWatched : base.hideWatched,
    autoplayNext: typeof saved.autoplayNext === 'boolean' ? saved.autoplayNext : base.autoplayNext,
    rememberProgress:
      typeof saved.rememberProgress === 'boolean' ? saved.rememberProgress : base.rememberProgress,
    streamSort:
      saved.streamSort === 'quality' || saved.streamSort === 'size' || saved.streamSort === 'addon'
        ? saved.streamSort
        : base.streamSort,
    librarySort,
    doubleTapSeekSec,
    aspectMode:
      saved.aspectMode === 0 || saved.aspectMode === 1 || saved.aspectMode === 2
        ? saved.aspectMode
        : base.aspectMode,
    autoExternalOnError:
      typeof saved.autoExternalOnError === 'boolean'
        ? saved.autoExternalOnError
        : base.autoExternalOnError,
    wifiOnlyDownloads:
      typeof saved.wifiOnlyDownloads === 'boolean'
        ? saved.wifiOnlyDownloads
        : base.wifiOnlyDownloads,
    showPosterTitles:
      typeof saved.showPosterTitles === 'boolean'
        ? saved.showPosterTitles
        : typeof saved.hidePosterLabels === 'boolean'
        ? !saved.hidePosterLabels
        : base.showPosterTitles ?? false,
    showPosterYear:
      typeof saved.showPosterYear === 'boolean'
        ? saved.showPosterYear
        : base.showPosterYear,
    themeMode:
      saved.themeMode === 'auto' ||
      saved.themeMode === 'dark' ||
      saved.themeMode === 'amoled' ||
      saved.themeMode === 'light' ||
      saved.themeMode === 'material' ||
      saved.themeMode === 'custom'
        ? saved.themeMode
        : base.themeMode,
    customAccent:
      typeof saved.customAccent === 'string' && /^#[0-9a-fA-F]{6}$/.test(saved.customAccent.trim())
        ? saved.customAccent.trim().toUpperCase()
        : base.customAccent,
    customBackground:
      typeof saved.customBackground === 'string' &&
      /^#[0-9a-fA-F]{6}$/.test(saved.customBackground.trim())
        ? saved.customBackground.trim().toUpperCase()
        : base.customBackground,
    fontStyle:
      saved.fontStyle === 'embedded' || saved.fontStyle === 'geometric' || saved.fontStyle === 'system'
        ? saved.fontStyle
        : base.fontStyle ?? 'embedded',
    fontScope:
      saved.fontScope === 'app' || saved.fontScope === 'titles'
        ? saved.fontScope
        : base.fontScope ?? 'app',
    fontFamily: ((): AppFontFamily => {
      const f = saved.fontFamily;
      if (
        f === 'system' ||
        f === 'geometric' ||
        f === 'rounded' ||
        f === 'serif' ||
        f === 'netflix' ||
        f === 'custom'
      ) {
        return f;
      }
      return base.fontFamily ?? 'system';
    })(),
    fontName: typeof saved.fontName === 'string' ? saved.fontName.slice(0, 80) : base.fontName ?? '',
    fontSizeScale:
      typeof saved.fontSizeScale === 'number' && Number.isFinite(saved.fontSizeScale)
        ? Math.max(85, Math.min(125, Math.round(saved.fontSizeScale / 5) * 5))
        : base.fontSizeScale ?? 100,
    fontWeight:
      typeof saved.fontWeight === 'number' && Number.isFinite(saved.fontWeight)
        ? Math.max(300, Math.min(700, Math.round(saved.fontWeight / 100) * 100))
        : base.fontWeight ?? 500,
    navPillStyle:
      saved.navPillStyle === 'glass' || saved.navPillStyle === 'accent'
        ? saved.navPillStyle
        : base.navPillStyle,
    navTintMode:
      saved.navTintMode === 'auto' || saved.navTintMode === 'dark'
        ? saved.navTintMode
        : base.navTintMode,
    navOpacity:
      saved.navOpacity === 'subtle' ||
      saved.navOpacity === 'balanced' ||
      saved.navOpacity === 'solid'
        ? saved.navOpacity
        : base.navOpacity,
    navTranslucent:
      typeof saved.navTranslucent === 'boolean' ? saved.navTranslucent : base.navTranslucent,
    navBlur: typeof saved.navBlur === 'boolean' ? saved.navBlur : base.navBlur,
    navBlurStrength: ((): NavBlurStrength => {
      const b = saved.navBlurStrength;
      return b === 'light' || b === 'medium' || b === 'strong'
        ? b
        : base.navBlurStrength ?? 'medium';
    })(),
    navGloss: ((): NavGlossMode => {
      const g = saved.navGloss;
      return g === 'off' || g === 'soft' || g === 'strong' ? g : base.navGloss ?? 'strong';
    })(),
    navGlow: typeof saved.navGlow === 'boolean' ? saved.navGlow : base.navGlow ?? true,
    navMotion: typeof saved.navMotion === 'boolean' ? saved.navMotion : base.navMotion ?? true,
    navLabelMode:
      saved.navLabelMode === 'show' ||
      saved.navLabelMode === 'active' ||
      saved.navLabelMode === 'hide'
        ? saved.navLabelMode
        : base.navLabelMode,
    navNarrow: typeof saved.navNarrow === 'boolean' ? saved.navNarrow : base.navNarrow,
    navAutoHideScroll:
      typeof saved.navAutoHideScroll === 'boolean'
        ? saved.navAutoHideScroll
        : base.navAutoHideScroll,
    navHideTelegram:
      typeof saved.navHideTelegram === 'boolean' ? saved.navHideTelegram : base.navHideTelegram,
    navHideLibrary:
      typeof saved.navHideLibrary === 'boolean' ? saved.navHideLibrary : base.navHideLibrary,
    navHideSearch:
      typeof saved.navHideSearch === 'boolean' ? saved.navHideSearch : base.navHideSearch,
    folderView:
      saved.folderView === 'auto' || saved.folderView === 'tabs' || saved.folderView === 'rows'
        ? saved.folderView
        : base.folderView,
    bufferMode:
      saved.bufferMode === 0 || saved.bufferMode === 1 || saved.bufferMode === 2
        ? saved.bufferMode
        : base.bufferMode,
    skipIntro: typeof saved.skipIntro === 'boolean' ? saved.skipIntro : base.skipIntro,
    audioLang: typeof saved.audioLang === 'string' ? saved.audioLang : base.audioLang,
    subLang: typeof saved.subLang === 'string' ? saved.subLang : base.subLang,
    subSizeIdx:
      saved.subSizeIdx === 0 ||
      saved.subSizeIdx === 1 ||
      saved.subSizeIdx === 2 ||
      saved.subSizeIdx === 3
        ? saved.subSizeIdx
        : base.subSizeIdx,
    subColorIdx:
      saved.subColorIdx === 0 || saved.subColorIdx === 1 || saved.subColorIdx === 2
        ? saved.subColorIdx
        : base.subColorIdx,
    subBold: typeof saved.subBold === 'boolean' ? saved.subBold : base.subBold,
    subBackground:
      typeof saved.subBackground === 'boolean' ? saved.subBackground : base.subBackground,
    instantPlayEnabled:
      typeof saved.instantPlayEnabled === 'boolean'
        ? saved.instantPlayEnabled
        : base.instantPlayEnabled,
    instantPlayScope:
      saved.instantPlayScope === 'continue' ||
      saved.instantPlayScope === 'movies' ||
      saved.instantPlayScope === 'all'
        ? saved.instantPlayScope
        : base.instantPlayScope,
    instantPlayMinQuality:
      saved.instantPlayMinQuality === 'any' ||
      saved.instantPlayMinQuality === '720p' ||
      saved.instantPlayMinQuality === '1080p' ||
      saved.instantPlayMinQuality === '4k'
        ? saved.instantPlayMinQuality
        : base.instantPlayMinQuality,
    instantPlayQualities: (() => {
      const valid = new Set<string>(INSTANT_PLAY_QUALITY_OPTIONS.map((o) => o.id));
      if (Array.isArray(saved.instantPlayQualities)) {
        const out: InstantPlayQualityKey[] = [];
        for (const item of saved.instantPlayQualities) {
          const q = String(item ?? '').trim().toLowerCase();
          if (valid.has(q) && !out.includes(q as InstantPlayQualityKey)) {
            out.push(q as InstantPlayQualityKey);
          }
        }
        return out;
      }
      if (saved.instantPlayMinQuality === '4k') return ['4k'];
      if (saved.instantPlayMinQuality === '1080p') return ['4k', '1080p'];
      if (saved.instantPlayMinQuality === '720p') return ['4k', '1080p', '720p'];
      return [...(base.instantPlayQualities ?? [])];
    })(),
    instantPlayMaxSizeGb: (() => {
      if (saved.instantPlayMaxSizeGb === undefined) return base.instantPlayMaxSizeGb;
      const num = Number(saved.instantPlayMaxSizeGb);
      if (!Number.isFinite(num) || num <= 0) return 0;
      return Math.round(Math.min(200, num) * 100) / 100;
    })(),
    instantPlayAddon:
      Array.isArray(saved.instantPlayAddons) && saved.instantPlayAddons.length > 0
        ? String(saved.instantPlayAddons[0]).trim()
        : typeof saved.instantPlayAddon === 'string'
        ? saved.instantPlayAddon
        : base.instantPlayAddon,
    instantPlayAddons: (() => {
      const seen = new Set<string>();
      const out: string[] = [];
      const source = Array.isArray(saved.instantPlayAddons)
        ? saved.instantPlayAddons
        : typeof saved.instantPlayAddon === 'string' && saved.instantPlayAddon.trim()
        ? [saved.instantPlayAddon]
        : base.instantPlayAddons ?? [];
      for (const item of source) {
        const name = String(item ?? '').trim();
        const lower = name.toLowerCase();
        if (name && !seen.has(lower)) {
          seen.add(lower);
          out.push(name);
        }
      }
      return out;
    })(),
    instantPlayLanguages: (() => {
      const seen = new Set<string>();
      const out: string[] = [];
      const source = Array.isArray(saved.instantPlayLanguages)
        ? saved.instantPlayLanguages
        : base.instantPlayLanguages ?? [];
      for (const item of source) {
        const code = String(item ?? '').trim().toLowerCase();
        if (code && !seen.has(code)) {
          seen.add(code);
          out.push(code);
        }
      }
      return out;
    })(),
    instantPlayRequireLang:
      typeof saved.instantPlayRequireLang === 'boolean'
        ? saved.instantPlayRequireLang
        : base.instantPlayRequireLang,
    instantPlayWifiOnly:
      typeof saved.instantPlayWifiOnly === 'boolean'
        ? saved.instantPlayWifiOnly
        : base.instantPlayWifiOnly,
    trackingAutoSync:
      typeof saved.trackingAutoSync === 'boolean'
        ? saved.trackingAutoSync
        : base.trackingAutoSync,
    trackingAutoSyncFreq:
      saved.trackingAutoSyncFreq === '15m' ||
      saved.trackingAutoSyncFreq === '1h' ||
      saved.trackingAutoSyncFreq === '6h' ||
      saved.trackingAutoSyncFreq === 'daily'
        ? saved.trackingAutoSyncFreq
        : base.trackingAutoSyncFreq,
    trackingAutoSyncWifiOnly:
      typeof saved.trackingAutoSyncWifiOnly === 'boolean'
        ? saved.trackingAutoSyncWifiOnly
        : base.trackingAutoSyncWifiOnly,
    traktScrobbling:
      typeof saved.traktScrobbling === 'boolean' ? saved.traktScrobbling : base.traktScrobbling,
    traktSyncHistory:
      typeof saved.traktSyncHistory === 'boolean' ? saved.traktSyncHistory : base.traktSyncHistory,
    traktSyncRatings:
      typeof saved.traktSyncRatings === 'boolean' ? saved.traktSyncRatings : base.traktSyncRatings,
    simklScrobbling:
      typeof saved.simklScrobbling === 'boolean' ? saved.simklScrobbling : base.simklScrobbling,
    simklSyncHistory:
      typeof saved.simklSyncHistory === 'boolean' ? saved.simklSyncHistory : base.simklSyncHistory,
    simklSyncRatings:
      typeof saved.simklSyncRatings === 'boolean' ? saved.simklSyncRatings : base.simklSyncRatings,
  };
}

export function loadNuvioLayout(): NuvioLayoutPrefs {
  const saved = readJson<Partial<NuvioLayoutPrefs>>(KEYS.layout, {});
  return sanitizeNuvioLayout(saved, DEFAULT_NUVIO_LAYOUT);
}

export function saveNuvioLayout(prefs: NuvioLayoutPrefs): void {
  writeJson(KEYS.layout, prefs);
}

export function loadRecentSearches(): string[] {
  const list = readJson<unknown>(KEYS.recentSearches, []);
  return Array.isArray(list) ? list.filter((x): x is string => typeof x === 'string' && x.trim().length > 0).slice(0, 10) : [];
}

export function saveRecentSearches(items: string[]): void {
  writeJson(KEYS.recentSearches, items.slice(0, 10));
}

export function loadTheme(): 'dark' | 'light' {
  try {
    const val = localStorage.getItem(KEYS.theme);
    return val === 'light' ? 'light' : 'dark';
  } catch {
    return 'dark';
  }
}

export function saveTheme(theme: 'dark' | 'light'): void {
  try {
    localStorage.setItem(KEYS.theme, theme);
  } catch {
    // Ignore
  }
}

export function loadCloudstreamRepos(): CloudstreamRepo[] {
  const list = readJson<unknown>(KEYS.csRepos, []);
  return Array.isArray(list) ? (list as CloudstreamRepo[]) : [];
}

export function saveCloudstreamRepos(repos: CloudstreamRepo[]): void {
  writeJson(KEYS.csRepos, repos);
}

export function loadCloudstreamIdMap(): CloudstreamIdMapping[] {
  const list = readJson<unknown>(KEYS.csIdMap, []);
  return Array.isArray(list) ? (list as CloudstreamIdMapping[]) : [];
}

export function saveCloudstreamIdMap(mappings: CloudstreamIdMapping[]): void {
  writeJson(KEYS.csIdMap, mappings);
}

export function loadCloudstreamConsent(): boolean {
  try {
    return localStorage.getItem(KEYS.csConsent) === '1';
  } catch {
    return false;
  }
}

export function saveCloudstreamConsent(accepted: boolean): void {
  try {
    localStorage.setItem(KEYS.csConsent, accepted ? '1' : '0');
  } catch {
    // Ignore
  }
}

export const DEFAULT_TORRENT_PREFS: TorrentPrefs = {
  enabled: false,
  networkMode: 'auto',
  cacheCapMb: 512,
  warnOnCellular: true,
  keepLastStream: false,
  uploadLimitKbps: -1,
  readaheadMb: 0,
  preloadMb: 0,
  maxPeers: 0,
  timeoutSec: 0,
  pauseOnIdle: true,
};

export function loadTorrentPrefs(): TorrentPrefs {
  const saved = readJson<Partial<TorrentPrefs>>(KEYS.torrentPrefs, {});
  const validCap =
    saved.cacheCapMb === 512 || saved.cacheCapMb === 1536 || saved.cacheCapMb === 3072
      ? saved.cacheCapMb
      : DEFAULT_TORRENT_PREFS.cacheCapMb;
  const validUpload = [-1, 0, 64, 128, 256, 512].includes(Number(saved.uploadLimitKbps))
    ? Number(saved.uploadLimitKbps)
    : DEFAULT_TORRENT_PREFS.uploadLimitKbps;
  const validReadahead = [0, 8, 16, 32, 48].includes(Number(saved.readaheadMb))
    ? Number(saved.readaheadMb)
    : DEFAULT_TORRENT_PREFS.readaheadMb;
  const validPreload = [0, 2, 4, 6].includes(Number(saved.preloadMb))
    ? Number(saved.preloadMb)
    : DEFAULT_TORRENT_PREFS.preloadMb;
  const validPeers = [0, 30, 60, 100].includes(Number(saved.maxPeers))
    ? Number(saved.maxPeers)
    : DEFAULT_TORRENT_PREFS.maxPeers;
  const validTimeout = [0, 30, 60, 90].includes(Number(saved.timeoutSec))
    ? Number(saved.timeoutSec)
    : DEFAULT_TORRENT_PREFS.timeoutSec;
  return {
    enabled: typeof saved.enabled === 'boolean' ? saved.enabled : DEFAULT_TORRENT_PREFS.enabled,
    networkMode: saved.networkMode === 'data_saver' ? 'data_saver' : 'auto',
    cacheCapMb: validCap,
    warnOnCellular:
      typeof saved.warnOnCellular === 'boolean'
        ? saved.warnOnCellular
        : DEFAULT_TORRENT_PREFS.warnOnCellular,
    keepLastStream:
      typeof saved.keepLastStream === 'boolean'
        ? saved.keepLastStream
        : DEFAULT_TORRENT_PREFS.keepLastStream,
    uploadLimitKbps: validUpload,
    readaheadMb: validReadahead,
    preloadMb: validPreload,
    maxPeers: validPeers,
    timeoutSec: validTimeout,
    pauseOnIdle:
      typeof saved.pauseOnIdle === 'boolean'
        ? saved.pauseOnIdle
        : DEFAULT_TORRENT_PREFS.pauseOnIdle,
  };
}

export function saveTorrentPrefs(prefs: TorrentPrefs): void {
  writeJson(KEYS.torrentPrefs, prefs);
}


