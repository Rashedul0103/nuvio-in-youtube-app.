export type ContentType = 'movie' | 'series';

export interface StremioExtraProp {
  name: string;
  isRequired?: boolean;
  options?: string[];
  optionsLimit?: number;
}

export interface StremioCatalogDef {
  type: string;
  id: string;
  name?: string;
  extra?: StremioExtraProp[];
}

export interface StremioResourceObj {
  name: string;
  types?: string[];
  idPrefixes?: string[];
}

export type StremioResource = string | StremioResourceObj;

export interface StremioManifest {
  id: string;
  version: string;
  name: string;
  description?: string;
  logo?: string;
  background?: string;
  types?: string[];
  resources?: StremioResource[];
  catalogs?: StremioCatalogDef[];
  idPrefixes?: string[];
  behaviorHints?: {
    adult?: boolean;
    configurable?: boolean;
    configurationRequired?: boolean;
  };
}

export interface InstalledAddon {
  /** Exact manifest URL kept in private client storage; never logged by the proxy. */
  manifestUrl: string;
  /** Base URL (without trailing /manifest.json). */
  baseUrl: string;
  manifest: StremioManifest;
  installedAt: number;
  enabled?: boolean;
  lastError?: string;
}

export interface StremioMetaPreview {
  id: string;
  type: string;
  name: string;
  poster?: string;
  background?: string;
  logo?: string;
  description?: string;
  releaseInfo?: string;
  year?: number | string;
  imdbRating?: string | number;
  genres?: string[];
  cast?: string[];
  director?: string[];
  runtime?: string;
  addonName?: string;
}

export interface StremioVideoEpisode {
  id: string;
  title?: string;
  name?: string;
  season?: number;
  episode?: number;
  number?: number;
  released?: string;
  overview?: string;
  description?: string;
  thumbnail?: string;
}

export interface StremioMetaDetail extends StremioMetaPreview {
  videos?: StremioVideoEpisode[];
  country?: string;
  awards?: string;
  writer?: string[];
}

export interface StremioStreamItem {
  name?: string;
  title?: string;
  description?: string;
  url?: string;
  infoHash?: string;
  externalUrl?: string;
  ytId?: string;
  behaviorHints?: {
    bingeGroup?: string;
    videoSize?: number;
    filename?: string;
    notWebReady?: boolean;
    proxyHeaders?: {
      request?: Record<string, string>;
    };
  };
}

export interface ResolvedHttpStream {
  addonId: string;
  addonName: string;
  url: string;
  title: string;
  quality: string;
  sizeLabel: string;
  sizeBytes?: number;
  tags?: string[];
  sourceLabel: string;
  filename?: string;
  notWebReady?: boolean;
  languages?: string[];
  raw: StremioStreamItem;
}

export interface StremioSubtitleTrack {
  id: string;
  url: string;
  lang: string;
  addonName: string;
}

export interface LibraryEntry {
  id: string;
  type: string;
  name: string;
  poster?: string;
  year?: string;
  imdbRating?: string;
  savedAt: number;
}

export interface CollectionFolder {
  id: string;
  name: string;
  items: LibraryEntry[];
  createdAt: number;
  showOnHome?: boolean;
}

export interface WatchProgressEntry {
  /** Series or movie ID */
  metaId: string;
  /** Episode videoId for series, or metaId for movie */
  videoId: string;
  type: string;
  name: string;
  poster?: string;
  episodeLabel?: string;
  season?: number;
  episode?: number;
  positionSec: number;
  durationSec: number;
  updatedAt: number;
  lastStreamUrl?: string;
  lastStreamTitle?: string;
}

export type TabPlacementStrategy = 'logo-slot' | 'top-bar' | 'you-menu';

export type HostYouTubeTheme = 'youtube' | 'amoled' | 'material-you' | 'catppuccin';
export type StreamSortOrder = 'quality' | 'size' | 'addon';
export type LibrarySortOrder = 'recent' | 'title' | 'year';

export type InstantPlayScope = 'continue' | 'movies' | 'all';
export type InstantPlayMinQuality = 'any' | '720p' | '1080p' | '4k';
export type InstantPlayQualityKey = '4k' | '1080p' | '720p' | '480p' | 'auto' | 'unknown';
export type InstantPlayMaxSizeGb = number;
export type FolderViewMode = 'auto' | 'tabs' | 'rows';
export type BufferMode = 0 | 1 | 2;
export type AppThemeMode = 'auto' | 'dark' | 'amoled' | 'light' | 'material' | 'custom';
export type NavPillStyle = 'glass' | 'accent';
export type NavTintMode = 'auto' | 'dark';
export type NavOpacityMode = 'subtle' | 'balanced' | 'solid';
export type NavLabelMode = 'show' | 'active' | 'hide';
export type NavBlurStrength = 'light' | 'medium' | 'strong';
export type NavGlossMode = 'off' | 'soft' | 'strong';
export type AppFontStyle = 'embedded' | 'geometric' | 'system';
export type AppFontFamily = 'system' | 'geometric' | 'rounded' | 'serif' | 'netflix' | 'custom';
export type AppFontScope = 'app' | 'titles';
export type TrackingAutoSyncFreq = '15m' | '1h' | '6h' | 'daily';
export type HeroStylePreset =
  | 'centered-peek'
  | 'portrait-fade'
  | 'portrait-rounded'
  | 'fanned-deck';
export type PosterWidthPreset =
  | 'compact'
  | 'dense'
  | 'standard'
  | 'balanced'
  | 'comfort'
  | 'large';
export type PosterRadiusPreset = 'sharp' | 'subtle' | 'classic' | 'rounded' | 'pill';
export type CardEdgeGlow = 'subtle' | 'balanced' | 'bold';
export type CardTopSheen = 'off' | 'soft' | 'bright';
export type CardEdgeCoverage = 'top' | 'half' | 'full';

export interface NuvioLayoutPrefs {
  shelfRows: 1 | 2 | 3 | 4;
  autoRotateHero: boolean;
  heroStyle?: HeroStylePreset;
  heroShowWatch?: boolean;
  heroShowSave?: boolean;
  heroShowInfo?: boolean;
  heroShowDescription?: boolean;
  heroShowDots?: boolean;
  hostTheme: HostYouTubeTheme;
  themeMode?: AppThemeMode;
  customAccent?: string;
  customBackground?: string;
  fontStyle?: AppFontStyle;
  fontScope?: AppFontScope;
  fontFamily?: AppFontFamily;
  fontName?: string;
  fontSizeScale?: number;
  fontWeight?: number;
  posterSize: 'compact' | 'normal';
  posterWidthPreset?: PosterWidthPreset;
  posterRadiusPreset?: PosterRadiusPreset;
  landscapePosters?: boolean;
  hidePosterLabels?: boolean;
  alwaysBackdropLogo?: boolean;
  showInLibraryBadge?: boolean;
  customPosterUrl?: string;
  depthEnabled?: boolean;
  depthEdgeGlow?: CardEdgeGlow;
  depthTopSheen?: CardTopSheen;
  depthEdgeCoverage?: CardEdgeCoverage;
  depthApplyPosters?: boolean;
  depthApplyCW?: boolean;
  depthApplyEpisodes?: boolean;
  depthApplyCast?: boolean;
  depthApplyTrailers?: boolean;
  hideWatched: boolean;
  autoplayNext: boolean;
  rememberProgress: boolean;
  skipIntro?: boolean;
  streamSort: StreamSortOrder;
  librarySort: LibrarySortOrder;
  doubleTapSeekSec: 5 | 10 | 15 | 30;
  aspectMode?: 0 | 1 | 2;
  bufferMode?: BufferMode;
  folderView?: FolderViewMode;
  autoExternalOnError: boolean;
  wifiOnlyDownloads?: boolean;
  showPosterTitles?: boolean;
  showPosterYear?: boolean;
  audioLang?: string;
  subLang?: string;
  subSizeIdx?: 0 | 1 | 2 | 3;
  subColorIdx?: 0 | 1 | 2;
  subBold?: boolean;
  subBackground?: boolean;
  instantPlayEnabled?: boolean;
  instantPlayScope?: InstantPlayScope;
  instantPlayMinQuality?: InstantPlayMinQuality;
  instantPlayQualities?: InstantPlayQualityKey[];
  instantPlayMaxSizeGb?: InstantPlayMaxSizeGb;
  instantPlayAddon?: string;
  instantPlayAddons?: string[];
  instantPlayLanguages?: string[];
  instantPlayRequireLang?: boolean;
  instantPlayWifiOnly?: boolean;
  navPillStyle?: NavPillStyle;
  navTintMode?: NavTintMode;
  navOpacity?: NavOpacityMode;
  navTranslucent?: boolean;
  navBlur?: boolean;
  navBlurStrength?: NavBlurStrength;
  navGloss?: NavGlossMode;
  navGlow?: boolean;
  navMotion?: boolean;
  navLabelMode?: NavLabelMode;
  navNarrow?: boolean;
  navAutoHideScroll?: boolean;
  navHideTelegram?: boolean;
  navHideLibrary?: boolean;
  navHideSearch?: boolean;
  trackingAutoSync?: boolean;
  trackingAutoSyncFreq?: TrackingAutoSyncFreq;
  trackingAutoSyncWifiOnly?: boolean;
  traktScrobbling?: boolean;
  traktSyncHistory?: boolean;
  traktSyncRatings?: boolean;
  simklScrobbling?: boolean;
  simklSyncHistory?: boolean;
  simklSyncRatings?: boolean;
}

export interface PatchConfig {
  patchGroup: string;
  repoOwner: string;
  repoName: string;
  authorName: string;
  placement: TabPlacementStrategy;
  allowCleartextHttp: boolean;
  requestTimeoutSec: number;
  youtubeTargetVersion: string;
  playerMode: 'native-host-reuse' | 'v1-standalone' | 'v2-hook-roadmap';
  reuseHostOverlay: boolean;
  useAndroidOrgJson: boolean;
  skipOfficialVideoIdLookups: boolean;
  syncYouTubeTheme: boolean;
  encryptManifestUrls: boolean;
}

export type TorrentNetworkMode = 'auto' | 'data_saver';
export type TorrentCacheCapMb = 512 | 1536 | 3072;

export interface TorrentPrefs {
  enabled: boolean;
  networkMode: TorrentNetworkMode;
  cacheCapMb: TorrentCacheCapMb;
  warnOnCellular: boolean;
  keepLastStream: boolean;
  uploadLimitKbps: number; // -1 = Auto, 0 = Unlimited, 64 | 128 | 256 | 512
  readaheadMb: number; // 0 = Auto, 8 | 16 | 32 | 48
  preloadMb: number; // 0 = Auto, 2 | 4 | 6
  maxPeers: number; // 0 = Auto, 30 | 60 | 100
  timeoutSec: number; // 0 = Auto, 30 | 60 | 90
  pauseOnIdle: boolean;
}


