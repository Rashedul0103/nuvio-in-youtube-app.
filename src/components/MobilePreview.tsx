import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  ArrowUpCircle,
  ArrowUpDown,
  Bookmark,
  Captions,
  Check,
  CheckCheck,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  Clock,
  Cloud,
  Copy,
  Download,
  Film,
  FileText,
  Folder,
  HardDrive,
  History,
  Home,
  Info,
  KeyRound,
  Library,
  Link2,
  Loader2,
  Lock,
  LogOut,
  Palette,
  Pencil,
  Play,
  PlayCircle,
  Plus,
  Puzzle,
  RefreshCw,
  RotateCcw,
  Search,
  Send,
  Server,
  Settings,
  ShieldCheck,
  Star,
  Trash2,
  Tv,
  Upload,
  User,
  Volume2,
  WifiOff,
  X,
  Zap,
} from 'lucide-react';
import {
  addonSupportsResource,
  catalogSupportsExtra,
  extractYear,
  fetchAddonManifest,
  fetchCatalog,
  fetchCatalogWithCache,
  fetchMetaFromAddons,
  fetchStreamsFromAddons,
  fetchSubtitlesFromAddons,
  formatTimeSec,
  getAddonBaseUrl,
  getCatalogGenreOptions,
  normalizeManifestUrl,
  PUBLIC_SUGGESTED_ADDONS,
  testAddonConnection,
} from '../lib/stremioClient';
import {
  CARD_EDGE_COVERAGE_OPTIONS,
  CARD_EDGE_GLOW_OPTIONS,
  CARD_TOP_SHEEN_OPTIONS,
  DEFAULT_NUVIO_LAYOUT,
  getCardDepthParams,
  getInstantPlayQualityLabel,
  getPosterCardMetrics,
  INSTANT_PLAY_QUALITY_OPTIONS,
  instantPlayQualityBucket,
  instantPlayQualityPriority,
  DEFAULT_TORRENT_PREFS,
  loadNuvioLayout,
  loadRecentSearches,
  loadTorrentPrefs,
  POSTER_RADIUS_OPTIONS,
  POSTER_WIDTH_OPTIONS,
  resolveCustomPosterUrl,
  sanitizeNuvioLayout,
  saveNuvioLayout,
  saveRecentSearches,
  saveTorrentPrefs,
} from '../lib/storage';
import type {
  AppFontFamily,
  AppFontScope,
  AppFontStyle,
  CardEdgeCoverage,
  CardEdgeGlow,
  CardTopSheen,
  CollectionFolder,
  HeroStylePreset,
  InstalledAddon,
  InstantPlayQualityKey,
  LibraryEntry,
  NavBlurStrength,
  NavGlossMode,
  NuvioLayoutPrefs,
  PatchConfig,
  PosterRadiusPreset,
  PosterWidthPreset,
  ResolvedHttpStream,
  StremioCatalogDef,
  StremioMetaDetail,
  StremioMetaPreview,
  StremioSubtitleTrack,
  StremioVideoEpisode,
  TorrentPrefs,
  TrackingAutoSyncFreq,
  WatchProgressEntry,
} from '../types/stremio';
import {
  autoDetectAndImportUrl,
  buildVirtualBridgeAddon,
  getEnabledPlugins,
  sanitizeSafeHttpUrl,
  upsertIdMapping,
} from '../lib/cloudstreamBridge';
import type { CloudstreamIdMapping, CloudstreamRepo } from '../types/cloudstream';
import {
  buildHeroItems,
  computeCenteredPeekCardStyle,
  computeFannedDeckCardStyle,
  HERO_STYLE_OPTIONS,
  normalizeHeroSlides,
  type HeroElementVisibility,
} from '../lib/heroCarousel';
import { CloudstreamBridgePanel } from './CloudstreamBridgePanel';
import { HeroSectionPresets } from './HeroSectionPresets';
import { NuvioPlayerPreviewModal } from './NuvioPlayerPreviewModal';
import { RefineMatchModal } from './RefineMatchModal';
import { YouTubePlayerOverlay } from './YouTubePlayerOverlay';

interface MobilePreviewProps {
  addons: InstalledAddon[];
  onAddonsChange: (next: InstalledAddon[]) => void;
  library: LibraryEntry[];
  onLibraryChange: (next: LibraryEntry[]) => void;
  collections: CollectionFolder[];
  onCollectionsChange: (next: CollectionFolder[]) => void;
  progressList: WatchProgressEntry[];
  onProgressChange: (next: WatchProgressEntry[]) => void;
  watchedIds: Record<string, boolean>;
  onWatchedChange: (next: Record<string, boolean>) => void;
  patchConfig: PatchConfig;
  theme: 'dark' | 'light';
  csRepos: CloudstreamRepo[];
  onCsReposChange: (next: CloudstreamRepo[]) => void;
  csIdMappings: CloudstreamIdMapping[];
  onCsIdMappingsChange: (next: CloudstreamIdMapping[]) => void;
  csConsent: boolean;
  onCsConsentChange: (next: boolean) => void;
}

type HostView = 'youtube-home' | 'youtube-you' | 'stremio';
type StremioTab = 'home' | 'search' | 'telegram' | 'library' | 'settings';

const PREVIEW_SHOWCASE_ITEMS: (StremioMetaPreview & { progressPct?: number; epLabel?: string })[] = [
  {
    id: 'preview-meridian',
    type: 'series',
    name: 'Meridian Nine',
    poster: '/src/assets/images/nuvio_poster_meridian_1797927343761.jpg',
    background: '/src/assets/images/nuvio_poster_meridian_1797927343761.jpg',
    releaseInfo: '2026',
    imdbRating: '8.7',
    genres: ['Sci-Fi', 'Drama'],
    description: 'Aboard an aging orbital station, a five-person crew intercepts an unscheduled descent signal above the Pacific.',
    progressPct: 62,
    epLabel: 'S1E4 · 19 min left',
  },
  {
    id: 'preview-horizon',
    type: 'movie',
    name: 'Tidal Margin',
    poster: '/src/assets/images/nuvio_poster_horizon_1797927344160.jpg',
    background: '/src/assets/images/nuvio_poster_horizon_1797927344160.jpg',
    releaseInfo: '2025',
    imdbRating: '8.3',
    genres: ['Sci-Fi', 'Mystery'],
    description: 'When coastal tides stop retreating on a remote northern island, a marine surveyor uncovers a submerged beacon.',
    progressPct: 38,
    epLabel: '48 min left',
  },
  {
    id: 'preview-nocturne',
    type: 'movie',
    name: 'Nocturne Alley',
    poster: '/src/assets/images/nuvio_poster_nocturne_1797927342494.jpg',
    background: '/src/assets/images/nuvio_poster_nocturne_1797927342494.jpg',
    releaseInfo: '2025',
    imdbRating: '8.1',
    genres: ['Thriller', 'Noir'],
    description: 'An insomniac archivist follows a century-old ledger through rain-soaked streets before dawn.',
    progressPct: 81,
    epLabel: '14 min left',
  },
  {
    id: 'preview-atelier',
    type: 'movie',
    name: 'Ochre Caravan',
    poster: '/src/assets/images/nuvio_poster_atelier_1797927342941.jpg',
    background: '/src/assets/images/nuvio_poster_atelier_1797927342941.jpg',
    releaseInfo: '2024',
    imdbRating: '7.9',
    genres: ['Adventure', 'History'],
    description: 'Three supply trucks cross an uncharted plateau carrying the final film reels of a vanished expedition.',
  },
  {
    id: 'preview-solstice',
    type: 'series',
    name: 'Fjord Solstice',
    poster: '/src/assets/images/nuvio_poster_solstice_1797927343747.jpg',
    background: '/src/assets/images/nuvio_poster_solstice_1797927343747.jpg',
    releaseInfo: '2026',
    imdbRating: '8.5',
    genres: ['Drama', 'Mystery'],
    description: 'During the quietest week of winter, a coastal hydrologist returns to her family cabin above the fjord.',
  },
];

interface CatalogRowState {
  key: string;
  title: string;
  type: string;
  addonName: string;
  items: StremioMetaPreview[];
  loading: boolean;
  error?: string;
}

function formatCatalogHeading(rawName: string | undefined, type: string | undefined): string {
  const name = (rawName || '').trim();
  const t = (type || '').trim().toLowerCase();
  if (!name) {
    if (t === 'movie') return 'Movies';
    if (t === 'series') return 'Series';
    return t ? t.charAt(0).toUpperCase() + t.slice(1) : 'Catalog';
  }
  const lower = name.toLowerCase();
  if (t === 'movie') {
    if (!lower.includes('movie') && !lower.includes('film')) return `${name} Movies`;
    return name;
  }
  if (t === 'series') {
    if (!lower.includes('series') && !lower.includes('show') && !lower.includes('tv')) return `${name} Series`;
    return name;
  }
  if (t && !lower.includes(t)) {
    return `${name} ${t.charAt(0).toUpperCase() + t.slice(1)}`;
  }
  return name;
}

function PosterImage({
  src,
  alt,
  className,
}: {
  src?: string;
  alt: string;
  className?: string;
}) {
  const [failed, setFailed] = useState(false);

  if (!src || failed) {
    return (
      <div
        className={`flex flex-col items-center justify-center p-2 text-center bg-[var(--yt-surface)] text-[var(--yt-muted)] ${
          className ?? ''
        }`}
      >
        <Film className="h-5 w-5 mb-1.5 opacity-60" />
        <span className="text-[10px] font-medium leading-tight line-clamp-3">{alt}</span>
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt}
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
      className={`object-cover bg-[var(--yt-surface)] ${className ?? ''}`}
    />
  );
}

type SettingsPage =
  | 'appearance'
  | 'home'
  | 'addons'
  | 'cloudstream'
  | 'nuvio_plugins'
  | 'pencarimovie'
  | 'telegram'
  | 'torrent'
  | 'playback'
  | 'languages'
  | 'account'
  | 'tracking'
  | 'data'
  | 'updates';

const SETTINGS_LANG_CODES = ['en', 'bn', 'hi', 'ar', 'tr', 'ur', 'ja', 'ko', 'es', 'fr'] as const;
const SETTINGS_LANG_LABELS: Record<string, string> = {
  '': 'Default',
  off: 'Off',
  en: 'English',
  bn: 'Bengali',
  hi: 'Hindi',
  ar: 'Arabic',
  tr: 'Turkish',
  ur: 'Urdu',
  ja: 'Japanese',
  ko: 'Korean',
  es: 'Spanish',
  fr: 'French',
};

function getLanguageLabel(code?: string): string {
  const normalized = code ?? '';
  return SETTINGS_LANG_LABELS[normalized] ?? normalized;
}

const INSTANT_PLAY_LANG_OPTIONS: ReadonlyArray<{ code: string; label: string }> = [
  { code: 'en', label: 'English' },
  { code: 'bn', label: 'Bengali' },
  { code: 'hi', label: 'Hindi' },
  { code: 'multi', label: 'Multi / Dual Audio' },
  { code: 'ta', label: 'Tamil' },
  { code: 'te', label: 'Telugu' },
  { code: 'ml', label: 'Malayalam' },
  { code: 'kn', label: 'Kannada' },
  { code: 'pa', label: 'Punjabi' },
  { code: 'ur', label: 'Urdu' },
  { code: 'ar', label: 'Arabic' },
  { code: 'tr', label: 'Turkish' },
  { code: 'ja', label: 'Japanese' },
  { code: 'ko', label: 'Korean' },
  { code: 'es', label: 'Spanish' },
  { code: 'fr', label: 'French' },
  { code: 'de', label: 'German' },
  { code: 'it', label: 'Italian' },
  { code: 'pt', label: 'Portuguese' },
  { code: 'ru', label: 'Russian' },
  { code: 'zh', label: 'Chinese' },
  { code: 'id', label: 'Indonesian' },
  { code: 'th', label: 'Thai' },
  { code: 'vi', label: 'Vietnamese' },
  { code: 'fa', label: 'Persian' },
];

function getInstantPlayLangLabel(code: string): string {
  const lower = code.trim().toLowerCase();
  return INSTANT_PLAY_LANG_OPTIONS.find((o) => o.code === lower)?.label ?? lower.toUpperCase();
}

function getThemeDisplayName(mode?: NuvioLayoutPrefs['themeMode']): string {
  if (mode === 'dark') return 'Dark';
  if (mode === 'amoled') return 'AMOLED';
  if (mode === 'light') return 'Light';
  if (mode === 'material') return 'Material';
  if (mode === 'custom') return 'Custom';
  return 'Auto';
}

function normalizeHex(raw?: string, fallback = '#7C4DFF'): string {
  const cleaned = (raw ?? '').trim().toUpperCase();
  return /^#[0-9A-F]{6}$/.test(cleaned) ? cleaned : fallback;
}

function parseHexRgb(hex: string): [number, number, number] {
  const clean = normalizeHex(hex, '#101014').slice(1);
  return [
    parseInt(clean.slice(0, 2), 16),
    parseInt(clean.slice(2, 4), 16),
    parseInt(clean.slice(4, 6), 16),
  ];
}

function mixHex(a: string, b: string, t: number): string {
  const [ar, ag, ab] = parseHexRgb(a);
  const [br, bg, bb] = parseHexRgb(b);
  const r = Math.round(ar + (br - ar) * t);
  const g = Math.round(ag + (bg - ag) * t);
  const bl = Math.round(ab + (bb - ab) * t);
  return `rgb(${r}, ${g}, ${bl})`;
}

function isColorDarkHex(hex: string): boolean {
  const [r, g, b] = parseHexRgb(hex);
  return (0.299 * r + 0.587 * g + 0.114 * b) < 128;
}

function rgbToHex(r: number, g: number, b: number): string {
  const toH = (x: number) =>
    Math.max(0, Math.min(255, Math.round(x)))
      .toString(16)
      .padStart(2, '0');
  return `#${toH(r)}${toH(g)}${toH(b)}`.toUpperCase();
}

function shiftHex(hex: string, delta: number): string {
  const [r, g, b] = parseHexRgb(hex);
  return rgbToHex(r + delta, g + delta, b + delta);
}

function contrastTextOnHex(hex: string): string {
  const [r, g, b] = parseHexRgb(hex);
  return 0.299 * r + 0.587 * g + 0.114 * b > 158 ? '#111318' : '#FFFFFF';
}

function hexToHsv(hex: string): { h: number; s: number; v: number } {
  const [rr, gg, bb] = parseHexRgb(hex);
  const r = rr / 255;
  const g = gg / 255;
  const b = bb / 255;
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const d = max - min;
  let h = 0;
  if (d !== 0) {
    if (max === r) h = ((g - b) / d) % 6;
    else if (max === g) h = (b - r) / d + 2;
    else h = (r - g) / d + 4;
    h *= 60;
    if (h < 0) h += 360;
  }
  const s = max === 0 ? 0 : d / max;
  return { h, s, v: max };
}

function hsvToHex(h: number, s: number, v: number): string {
  const c = v * s;
  const x = c * (1 - Math.abs(((h / 60) % 2) - 1));
  const m = v - c;
  let r = 0;
  let g = 0;
  let b = 0;
  if (h < 60) [r, g, b] = [c, x, 0];
  else if (h < 120) [r, g, b] = [x, c, 0];
  else if (h < 180) [r, g, b] = [0, c, x];
  else if (h < 240) [r, g, b] = [0, x, c];
  else if (h < 300) [r, g, b] = [x, 0, c];
  else [r, g, b] = [c, 0, x];
  return rgbToHex((r + m) * 255, (g + m) * 255, (b + m) * 255);
}

const CP_QUICK_SWATCHES = [
  '#7C4DEE',
  '#E60A15',
  '#1E88E5',
  '#00BFA5',
  '#FFB300',
  '#1C1C22',
  '#000000',
  '#FFFFFF',
] as const;

const APPEARANCE_THEME_DESC: Record<NonNullable<NuvioLayoutPrefs['themeMode']>, string> = {
  auto: "Follows your device's system Dark or Light schedule automatically.",
  dark: 'Balanced low-glare charcoal surface with crisp cool-blue accents.',
  amoled: 'True #000000 black background engineered for OLED battery savings.',
  light: 'High-legibility soft sage daylight theme for bright environments.',
  material: 'Material You colours from your wallpaper (Android 12+), following Dark/Light mode.',
  custom: 'Pick your own signature accent colour across controls, pills, and glow.',
};

const APPEARANCE_GLASS_PRESETS: ReadonlyArray<{
  id: 'liquid' | 'frosted' | 'accent' | 'solid';
  label: string;
  patch: Partial<NuvioLayoutPrefs>;
}> = [
  {
    id: 'liquid',
    label: 'Liquid',
    patch: {
      navTranslucent: true,
      navTintMode: 'auto',
      navOpacity: 'balanced',
      navBlur: true,
      navBlurStrength: 'medium',
      navGloss: 'strong',
      navPillStyle: 'glass',
      navGlow: true,
    },
  },
  {
    id: 'frosted',
    label: 'Subtle',
    patch: {
      navTranslucent: true,
      navTintMode: 'auto',
      navOpacity: 'subtle',
      navBlur: true,
      navBlurStrength: 'light',
      navGloss: 'soft',
      navPillStyle: 'glass',
      navGlow: false,
    },
  },
  {
    id: 'accent',
    label: 'Vibrant',
    patch: {
      navTranslucent: true,
      navTintMode: 'dark',
      navOpacity: 'balanced',
      navBlur: true,
      navBlurStrength: 'strong',
      navGloss: 'strong',
      navPillStyle: 'accent',
      navGlow: true,
    },
  },
  {
    id: 'solid',
    label: 'Solid',
    patch: {
      navTranslucent: false,
      navBlur: false,
      navGloss: 'off',
      navPillStyle: 'accent',
      navGlow: false,
    },
  },
];

const FONT_WEIGHT_NAMES: Record<number, string> = {
  300: 'Light',
  400: 'Regular',
  500: 'Medium',
  600: 'Semibold',
  700: 'Bold',
};

function getStreamSortDisplayName(sort?: NuvioLayoutPrefs['streamSort']): string {
  if (sort === 'size') return 'Smallest';
  if (sort === 'addon') return 'Addon';
  return 'Quality';
}

function SettingsSectionHeader({
  title,
  right,
}: {
  title: string;
  right?: React.ReactNode;
}) {
  return (
    <div className="flex items-center justify-between gap-2 pt-3.5 pb-1.5 px-1 first:pt-1">
      <h3 className="text-[12.5px] font-bold tracking-[-0.015em] text-[var(--yt-text)]">{title}</h3>
      {right}
    </div>
  );
}

function SettingsCard({
  children,
  className = '',
}: {
  children: React.ReactNode;
  className?: string;
}) {
  return (
    <div
      className={`m3-card rounded-[14px] border border-[var(--yt-border)] bg-[var(--yt-surface)] ${className}`}
    >
      {children}
    </div>
  );
}

function SettingsToggleSwitch({
  checked,
  onChange,
  label,
}: {
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      onClick={() => onChange(!checked)}
      className={`m3-switch relative h-[24px] w-[42px] shrink-0 rounded-full border transition-[background-color,transform] duration-150 active:scale-95 ${
        checked ? 'bg-[var(--yt-accent)]' : 'bg-white/15'
      }`}
      style={{
        borderColor: checked ? 'rgba(255, 255, 255, 0.22)' : 'var(--yt-border)',
      }}
    >
      <span
        className={`m3-switch-thumb absolute top-[2px] left-[2px] h-[18px] w-[18px] rounded-full transition-transform duration-150 ${
          checked
            ? 'm3-switch-thumb-on translate-x-[18px] bg-white'
            : 'translate-x-0 bg-[#D4D6E4]'
        }`}
      />
    </button>
  );
}

function SettingsToggleRow({
  title,
  subtitle,
  checked,
  onChange,
}: {
  title: string;
  subtitle: string;
  checked: boolean;
  onChange: (next: boolean) => void;
}) {
  return (
    <div
      onClick={() => onChange(!checked)}
      className="flex items-center justify-between gap-3 py-2.5 px-1 cursor-pointer active:opacity-80 transition-opacity duration-150"
    >
      <div className="min-w-0">
        <p className="text-[12.5px] font-semibold tracking-[-0.01em] text-[var(--yt-text)] leading-tight">
          {title}
        </p>
        <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-0.5">{subtitle}</p>
      </div>
      <div onClick={(e) => e.stopPropagation()}>
        <SettingsToggleSwitch checked={checked} onChange={onChange} label={title} />
      </div>
    </div>
  );
}

function SettingsSegmentedRow<T extends string | number>({
  options,
  value,
  onChange,
  wrap = false,
}: {
  options: ReadonlyArray<{ id: T; label: string }>;
  value: T;
  onChange: (next: T) => void;
  wrap?: boolean;
}) {
  return (
    <div className={wrap ? 'flex flex-wrap gap-1.5' : 'flex gap-1.5'}>
      {options.map((opt) => {
        const active = value === opt.id;
        return (
          <button
            key={String(opt.id)}
            type="button"
            onClick={() => onChange(opt.id)}
            className={`m3-seg ${
              wrap ? 'min-w-[68px] flex-1 basis-[calc(33%-4px)]' : 'flex-1'
            } h-8 rounded-[8px] text-[11px] font-semibold px-2 whitespace-nowrap transition-[background-color,color,transform] duration-150 active:scale-[0.97] ${
              active
                ? 'bg-[var(--yt-accent)] text-white'
                : 'm3-seg-inactive bg-[var(--yt-bg)] text-[var(--yt-text)] border border-[var(--yt-border)] hover:bg-[var(--yt-surface-2)]'
            }`}
          >
            {opt.label}
          </button>
        );
      })}
    </div>
  );
}

type SettingsPillTone = '' | 'ok' | 'warn' | 'accent';

function SettingsNavRow({
  icon: Icon,
  title,
  subtitle,
  value,
  valueClassName,
  pillTone,
  isDark,
  onClick,
}: {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  subtitle: string;
  value?: string;
  valueClassName?: string;
  pillTone?: SettingsPillTone;
  isDark: boolean;
  onClick: () => void;
}) {
  const showPill = Boolean(value && pillTone !== undefined);
  const pillStyle: React.CSSProperties | undefined = showPill
    ? pillTone === 'ok'
      ? {
          backgroundColor: isDark ? 'rgba(52, 211, 153, 0.14)' : 'rgba(16, 185, 129, 0.12)',
          borderColor: isDark ? 'rgba(52, 211, 153, 0.28)' : 'rgba(16, 185, 129, 0.28)',
          color: isDark ? '#6EE7B7' : '#047857',
        }
      : pillTone === 'warn'
      ? {
          backgroundColor: isDark ? 'rgba(251, 191, 36, 0.15)' : 'rgba(245, 158, 11, 0.14)',
          borderColor: isDark ? 'rgba(251, 191, 36, 0.34)' : 'rgba(245, 158, 11, 0.34)',
          color: isDark ? '#FDE68A' : '#B45309',
        }
      : pillTone === 'accent'
      ? {
          backgroundColor: 'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
          borderColor: 'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
          color: isDark
            ? 'color-mix(in srgb, var(--yt-accent) 45%, #FFFFFF)'
            : 'var(--yt-accent)',
        }
      : {
          backgroundColor: isDark ? 'rgba(24, 24, 34, 0.5)' : 'rgba(0, 0, 0, 0.05)',
          borderColor: isDark ? 'rgba(255, 255, 255, 0.1)' : 'rgba(0, 0, 0, 0.1)',
          color: isDark ? '#D4D6E4' : '#3F3F46',
        }
    : undefined;

  return (
    <button
      type="button"
      onClick={onClick}
      className="w-full min-h-[56px] px-[9px] py-[10px] rounded-[16px] flex items-center gap-[11px] text-left transition-[background-color,transform,opacity] duration-150 hover:bg-white/[0.06] active:scale-[0.99] active:opacity-85"
    >
      <div
        className="m3-nav-badge h-[36px] w-[36px] rounded-[11px] shrink-0 flex items-center justify-center border text-[var(--yt-accent)]"
        style={{
          backgroundColor: isDark
            ? 'color-mix(in srgb, var(--yt-accent) 16%, transparent)'
            : 'color-mix(in srgb, var(--yt-accent) 10%, transparent)',
          borderColor: isDark
            ? 'color-mix(in srgb, var(--yt-accent) 34%, transparent)'
            : 'color-mix(in srgb, var(--yt-accent) 24%, transparent)',
        }}
      >
        <Icon className="h-[17px] w-[17px]" />
      </div>
      <div className="min-w-0 flex-1">
        <p className="text-[13.8px] font-bold tracking-[-0.01em] text-[var(--yt-text)] leading-tight truncate">
          {title}
        </p>
        <p className="text-[11.2px] text-[var(--yt-muted)] leading-snug truncate mt-[1px]">
          {subtitle}
        </p>
      </div>
      <div className="flex items-center gap-[5px] shrink-0">
        {value &&
          (showPill ? (
            <span
              className={`text-[10.2px] font-bold px-[8px] py-[3px] rounded-full border whitespace-nowrap tabular-nums leading-none ${
                valueClassName ?? ''
              }`}
              style={pillStyle}
            >
              {value}
            </span>
          ) : (
            <span
              className={`text-[11px] max-w-[110px] truncate tabular-nums ${
                valueClassName ?? 'text-[var(--yt-muted)]'
              }`}
            >
              {value}
            </span>
          ))}
        <ChevronRight className="h-[15px] w-[15px] text-[var(--yt-muted)]/60 shrink-0" />
      </div>
    </button>
  );
}

function SettingsActionRow({
  title,
  subtitle,
  danger,
  onClick,
}: {
  title: string;
  subtitle: string;
  danger?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="w-full py-2.5 px-1 flex items-center justify-between gap-2 text-left active:opacity-75 transition-opacity"
    >
      <div className="min-w-0">
        <p
          className={`text-[12.5px] font-semibold leading-tight ${
            danger ? 'text-[#FF4E45]' : 'text-[var(--yt-text)]'
          }`}
        >
          {title}
        </p>
        <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-0.5">{subtitle}</p>
      </div>
      <span className="text-[16px] leading-none text-[var(--yt-muted)] shrink-0">›</span>
    </button>
  );
}

export function MobilePreview({
  addons,
  onAddonsChange,
  library,
  onLibraryChange,
  collections,
  onCollectionsChange,
  progressList,
  onProgressChange,
  watchedIds,
  onWatchedChange,
  patchConfig,
  csRepos,
  onCsReposChange,
  csIdMappings,
  onCsIdMappingsChange,
  csConsent,
  onCsConsentChange,
}: MobilePreviewProps) {
  const [showRefineMatch, setShowRefineMatch] = useState(false);
  const [hostView, setHostView] = useState<HostView>('stremio');
  const [stremioTab, setStremioTab] = useState<StremioTab>('home');
  const [navSearchOpen, setNavSearchOpen] = useState(false);
  const [navHiddenByScroll, setNavHiddenByScroll] = useState(false);
  const [librarySectionTab, setLibrarySectionTab] = useState<'watching' | 'saved' | 'downloads'>('saved');
  const [libraryFilterChip, setLibraryFilterChip] = useState<'suggest' | 'movies' | 'series' | 'plan' | 'finished'>('movies');
  const [detailsSheetOpen, setDetailsSheetOpen] = useState(false);
  const [detailsSynopsisExpanded, setDetailsSynopsisExpanded] = useState(false);
  const [detailsUserRatings, setDetailsUserRatings] = useState<Record<string, number>>({});
  const [showRatingPicker, setShowRatingPicker] = useState(false);
  const [previewTgMode, setPreviewTgMode] = useState<'none' | 'account' | 'bot'>('none');
  const [previewTgQuery, setPreviewTgQuery] = useState('');
  const [previewTgKeysSaved, setPreviewTgKeysSaved] = useState(true);
  const [previewTgEditingKeys, setPreviewTgEditingKeys] = useState(false);
  const [previewTgApiId, setPreviewTgApiId] = useState('28491042');
  const [previewTgApiHash, setPreviewTgApiHash] = useState('8f1c9a0d42e74a1c8b9910e4c3f8a712');
  const [previewTgSyncing, setPreviewTgSyncing] = useState(false);
  const tgSyncTimerRef = useRef<number | null>(null);
  const [previewTgSignInTab, setPreviewTgSignInTab] = useState<'account' | 'bot'>('account');
  const [previewTgPhoneDraft, setPreviewTgPhoneDraft] = useState('');
  const [previewTgBotDraft, setPreviewTgBotDraft] = useState('');
  const [previewTgChannelQuery, setPreviewTgChannelQuery] = useState('');
  const [previewTgChannels, setPreviewTgChannels] = useState([
    { id: 1, letter: 'A', name: 'Android Authority', videos: 0, showTab: false, videoSource: false },
    { id: 2, letter: 'A', name: 'Awesome Morphe', videos: 0, showTab: false, videoSource: false },
    { id: 3, letter: 'B', name: 'Bcs Top Support', videos: 0, showTab: false, videoSource: false },
    { id: 4, letter: 'R', name: 'RBMods (Discussion)', videos: 0, showTab: false, videoSource: false },
    { id: 5, letter: '☆', name: 'MillenniumMods Discussion ReDirect', videos: 0, showTab: false, videoSource: false },
  ]);
  const [previewTgCacheLimit, setPreviewTgCacheLimit] = useState<'512 MB' | '1.5 GB' | '3 GB'>('1.5 GB');
  const [previewTgCacheUsedLabel, setPreviewTgCacheUsedLabel] = useState('0 KB');
  const [previewTgCacheUsedPct, setPreviewTgCacheUsedPct] = useState(0);
  const [previewAddonFilter, setPreviewAddonFilter] = useState<'all' | 'active' | 'paused' | 'issues'>('all');
  const [csActiveRepoView, setCsActiveRepoView] = useState<string | null>(null);
  const [previewPluginConsent, setPreviewPluginConsent] = useState(true);
  const [previewPluginEnabled, setPreviewPluginEnabled] = useState(true);
  const [previewPluginGroupByRepo, setPreviewPluginGroupByRepo] = useState(false);
  const [previewPluginAutoUpdate, setPreviewPluginAutoUpdate] = useState(true);
  const [previewPluginBanner, setPreviewPluginBanner] = useState<string | null>(
    'Installed All-In-One-Nuvio: 63 cached, 1 failed.'
  );
  const [previewPluginDraftUrl, setPreviewPluginDraftUrl] = useState('');
  const [previewPluginActiveRepoId, setPreviewPluginActiveRepoId] = useState<string | null>(null);
  const [previewPluginQuery, setPreviewPluginQuery] = useState('');
  const [previewPluginTestingKey, setPreviewPluginTestingKey] = useState<string | null>(null);
  const pluginPressTimerRef = useRef<number | null>(null);
  const pluginDidLongPressRef = useRef(false);
  const [previewPluginRepos, setPreviewPluginRepos] = useState([
    {
      id: 'nuvio',
      name: 'All-In-One-Nuvio',
      version: 'Version 1.0.0',
      url: 'https://raw.githubusercontent.com/D3adlyRocket/All-In-One-Nuvio/refs/heads/main/manifest.json',
      count: '64 providers',
    },
    {
      id: 'moviebox',
      name: 'MovieBox Fast',
      version: 'Version 1.4.2',
      url: 'https://raw.githubusercontent.com/Boss17536/moviebox-nuvio-plugin/main/manifest.json',
      count: '1 provider',
    },
  ]);
  const [previewPluginProviders, setPreviewPluginProviders] = useState<
    Array<{
      id: string;
      repoId: string;
      repo: string;
      name: string;
      desc: string;
      type: string;
      ver: string;
      enabled: boolean;
      results: Array<{ title: string; sub: string }> | null;
    }>
  >([
    { id: '1shows', repoId: 'nuvio', repo: 'All-In-One-Nuvio', name: '1Shows', desc: '1Shows- Movies · Series in 4k, 1080p, 720p & 480p', type: 'movie | tv', ver: 'v1.0.0', enabled: true, results: null },
    { id: '4khdhub', repoId: 'nuvio', repo: 'All-In-One-Nuvio', name: '4KHDHub', desc: '4KHDHub direct links', type: 'movie | tv', ver: 'v1.0.8', enabled: true, results: null },
    { id: 'allanime', repoId: 'nuvio', repo: 'All-In-One-Nuvio', name: 'AllAnime', desc: 'AllAnime - Anime and Manga content streaming', type: 'movie | tv', ver: 'v1.0.0', enabled: true, results: null },
    { id: 'torrentio', repoId: 'nuvio', repo: 'All-In-One-Nuvio', name: 'Torrentio', desc: 'Torrentio – Torrent streaming. Supports optional debrid services.', type: 'movie | tv', ver: 'v1.0.0', enabled: true, results: null },
    {
      id: 'vidrock',
      repoId: 'nuvio',
      repo: 'All-In-One-Nuvio',
      name: 'VidRock',
      desc: 'VidRock - 1080p 480p and 360p',
      type: 'movie | tv',
      ver: 'v1.0.0',
      enabled: true,
      results: [
        { title: 'The Matrix - (1999)', sub: '1080p | Original Audio | AAC...' },
        { title: 'The Matrix - (1999)', sub: '720p | Original Audio | AAC...' },
      ],
    },
    { id: 'onlykdrama', repoId: 'nuvio', repo: 'All-In-One-Nuvio', name: 'OnlyKDrama', desc: 'Asian Drama', type: 'movie | tv', ver: 'v1.0.0', enabled: true, results: null },
    { id: 'moviebox-fast', repoId: 'moviebox', repo: 'MovieBox Fast', name: 'MovieBox Fast', desc: 'Ultra-fast 2-hop resolution-first plugin (VidRock Astra + Lyra HLS, non-English audio keyword filter).', type: 'movie | tv', ver: 'v1.4.2', enabled: true, results: null },
  ]);
  const [previewPencariEnabled, setPreviewPencariEnabled] = useState(false);
  const [torrentPrefs, setTorrentPrefs] = useState<TorrentPrefs>(() => loadTorrentPrefs());
  useEffect(() => {
    saveTorrentPrefs(torrentPrefs);
  }, [torrentPrefs]);
  const [previewGoogleConnected, setPreviewGoogleConnected] = useState(false);
  const [previewDriveAutoBackup, setPreviewDriveAutoBackup] = useState(true);
  const [previewDriveLastBackup, setPreviewDriveLastBackup] = useState('Jan 2, 00:03');
  const [previewDriveBackingUp, setPreviewDriveBackingUp] = useState(false);
  const driveBackupTimerRef = useRef<number | null>(null);
  const [previewTraktConnected, setPreviewTraktConnected] = useState(false);
  const [previewSimklConnected, setPreviewSimklConnected] = useState(false);
  const [previewTraktSynced, setPreviewTraktSynced] = useState('Not synced');
  const [previewSimklSynced, setPreviewSimklSynced] = useState('Not synced');
  const [previewSyncingService, setPreviewSyncingService] = useState<null | 'trakt' | 'simkl'>(null);
  const [previewSimklError, setPreviewSimklError] = useState(false);
  const trackingSyncTimerRef = useRef<number | null>(null);
  const [previewAutoCheckUpdates, setPreviewAutoCheckUpdates] = useState(true);
  const [previewUpdateStatus, setPreviewUpdateStatus] = useState('');
  const [previewUpdateChecking, setPreviewUpdateChecking] = useState(false);
  const [previewUpdateAvailable, setPreviewUpdateAvailable] = useState(false);
  const [previewUpdateLastChecked, setPreviewUpdateLastChecked] = useState('Never');
  const lastNavScrollTopRef = useRef(0);
  const floatingSearchInputRef = useRef<HTMLInputElement | null>(null);
  const searchInputRef = useRef<HTMLInputElement | null>(null);

  // Nuvio Collections state
  const [activeCollectionId, setActiveCollectionId] = useState<string | null>(null);
  const [creatingCollection, setCreatingCollection] = useState(false);
  const [newCollectionName, setNewCollectionName] = useState('');
  const [renamingCollection, setRenamingCollection] = useState(false);
  const [renameValue, setRenameValue] = useState('');
  const [showCollectionSheet, setShowCollectionSheet] = useState(false);
  const [sheetCollectionName, setSheetCollectionName] = useState('');

  // NuvioMobile-Enhanced home layout & settings preferences
  const [layoutPrefs, setLayoutPrefs] = useState<NuvioLayoutPrefs>(() => loadNuvioLayout());
  const [customAccentDraft, setCustomAccentDraft] = useState(() => layoutPrefs.customAccent ?? '#7C4DFF');
  const [customBgDraft, setCustomBgDraft] = useState(() => layoutPrefs.customBackground ?? '#101014');
  const [customColorError, setCustomColorError] = useState<string | null>(null);
  const [heroIndex, setHeroIndex] = useState(0);
  const [heroScrollY, setHeroScrollY] = useState(0);
  const [settingsNotice, setSettingsNotice] = useState<string | null>(null);
  const [catalogRefreshNonce, setCatalogRefreshNonce] = useState(0);
  const [isStaleCache, setIsStaleCache] = useState(false);
  const bodyScrollRef = useRef<HTMLDivElement | null>(null);
  const ptrStartYRef = useRef<number | null>(null);
  const [ptrPullPx, setPtrPullPx] = useState(0);
  const [ptrRefreshing, setPtrRefreshing] = useState(false);

  // Filtering, enhanced Discover & catalogs
  const [typeFilter, setTypeFilter] = useState<string>('all');
  const [genreFilter, setGenreFilter] = useState<string>('All');
  const [discoverSource, setDiscoverSource] = useState<string>('all');
  const [discoverSort, setDiscoverSort] = useState<'featured' | 'rating' | 'year'>('featured');
  const [catalogRows, setCatalogRows] = useState<CatalogRowState[]>([]);

  // Search
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState<StremioMetaPreview[]>([]);
  const [searchLoading, setSearchLoading] = useState(false);
  const [searchErrors, setSearchErrors] = useState<string[]>([]);
  const [searchSubmitted, setSearchSubmitted] = useState(false);
  const [recentSearches, setRecentSearches] = useState<string[]>(() => loadRecentSearches());
  const searchDebounceRef = useRef<number | null>(null);
  const searchRequestIdRef = useRef(0);
  const detailsRequestIdRef = useRef(0);
  const streamsRequestIdRef = useRef(0);
  const subtitlesRequestIdRef = useRef(0);

  // Addons install state
  const [manifestInput, setManifestInput] = useState('');
  const [installingAddon, setInstallingAddon] = useState(false);
  const [addonInstallError, setAddonInstallError] = useState<string | null>(null);
  const [copiedAddonUrl, setCopiedAddonUrl] = useState<string | null>(null);
  const [addonTestStatus, setAddonTestStatus] = useState<Record<string, { state: 'testing' | 'ok' | 'err'; message: string }>>({});
  const [confirmAction, setConfirmAction] = useState<
    | null
    | 'clear-cache'
    | 'clear-cw'
    | 'clear-watched'
    | 'reset-settings'
    | 'delete-row'
    | 'disconnect-trakt'
    | 'disconnect-simkl'
    | 'restore-drive'
    | 'signout-google'
    | 'tg-signout'
    | 'tg-switch-mode'
    | 'tg-remove-keys'
    | 'tg-clear-videos'
  >(null);
  const [pendingDeleteRow, setPendingDeleteRow] = useState<{ key: string; title: string; isCollection?: boolean; collectionId?: string } | null>(null);

  // Android-matched Settings navigation & subpage states
  const [settingsPage, setSettingsPage] = useState<SettingsPage | null>(null);
  const [appearanceTab, setAppearanceTab] = useState<'theme' | 'type' | 'glass' | 'layout'>('theme');
  const [showAppearancePreview, setShowAppearancePreview] = useState(true);
  const [previewDockTab, setPreviewDockTab] = useState<'home' | 'library' | 'telegram' | 'settings'>('home');
  const [previewScrollSimHidden, setPreviewScrollSimHidden] = useState(false);
  const scrollSimTimerRef = useRef<number | null>(null);
  const [showResetNavModal, setShowResetNavModal] = useState(false);
  const [undoNavSnapshot, setUndoNavSnapshot] = useState<Partial<NuvioLayoutPrefs> | null>(null);
  const [colorPickerTarget, setColorPickerTarget] = useState<null | 'accent' | 'bg'>(null);
  const [cpHsv, setCpHsv] = useState<{ h: number; s: number; v: number }>({ h: 240, s: 0.23, v: 0.29 });
  const [cpHexDraft, setCpHexDraft] = useState('#39394A');
  const cpSvBoxRef = useRef<HTMLDivElement | null>(null);
  const cpHueBarRef = useRef<HTMLDivElement | null>(null);
  const [customFontInputDraft, setCustomFontInputDraft] = useState('');
  const [customFontFileLabel, setCustomFontFileLabel] = useState('');
  const [customFontLoadedFamily, setCustomFontLoadedFamily] = useState('');
  const fontUploadInputRef = useRef<HTMLInputElement | null>(null);
  const [homeLayoutTab, setHomeLayoutTab] = useState<'hero' | 'catalog' | 'cards' | 'rows'>('hero');
  const [showLiveHeroPreview, setShowLiveHeroPreview] = useState(true);
  const [showLiveCardPreview, setShowLiveCardPreview] = useState(true);
  const [languagePicker, setLanguagePicker] = useState<null | 'audio' | 'sub'>(null);
  const [homeRowOrder, setHomeRowOrder] = useState<string[]>([]);
  const [hiddenHomeRows, setHiddenHomeRows] = useState<Record<string, boolean>>({});
  const [removedHomeRows, setRemovedHomeRows] = useState<Record<string, boolean>>({});
  const [rowsOffSource, setRowsOffSource] = useState<Record<string, boolean>>({});
  const [addonsOffHome, setAddonsOffHome] = useState<Record<string, boolean>>({});
  const [addonsOffSource, setAddonsOffSource] = useState<Record<string, boolean>>({});
  const [rowViewMode, setRowViewMode] = useState<'all' | 'source'>('all');
  const [rowSearchQuery, setRowSearchQuery] = useState('');
  const [settingsSearchQuery, setSettingsSearchQuery] = useState('');
  const [rowSelectMode, setRowSelectMode] = useState(false);
  const [selectedRowKeys, setSelectedRowKeys] = useState<Record<string, boolean>>({});
  const [expandedAddonGroups, setExpandedAddonGroups] = useState<Record<string, boolean>>({});
  const [dragRowKey, setDragRowKey] = useState<string | null>(null);
  const [dragOverRowKey, setDragOverRowKey] = useState<string | null>(null);
  const [showResetRowsModal, setShowResetRowsModal] = useState(false);
  const [undoRowsSnapshot, setUndoRowsSnapshot] = useState<{
    order: string[];
    hidden: Record<string, boolean>;
    removed: Record<string, boolean>;
    rowsOffSource: Record<string, boolean>;
    addonsOffHome: Record<string, boolean>;
    addonsOffSource: Record<string, boolean>;
  } | null>(null);
  const [customPosterUrlDraft, setCustomPosterUrlDraft] = useState(layoutPrefs.customPosterUrl ?? '');
  const [editingRowKey, setEditingRowKey] = useState<string | null>(null);
  const [rowPosDraft, setRowPosDraft] = useState('');
  const [cacheClearedAt, setCacheClearedAt] = useState(0);
  const [showCustomMaxSize, setShowCustomMaxSize] = useState(false);
  const [customMaxSizeDraft, setCustomMaxSizeDraft] = useState('');
  const [customMaxSizeError, setCustomMaxSizeError] = useState<string | null>(null);
  const [addingInstantPlayAddon, setAddingInstantPlayAddon] = useState(false);
  const [addingInstantPlayLang, setAddingInstantPlayLang] = useState(false);
  const [embeddedFontMeta, setEmbeddedFontMeta] = useState<{
    available: boolean;
    fileName: string | null;
    format: string | null;
    familyLabel: string | null;
  }>({ available: false, fileName: null, format: null, familyLabel: null });
  const importBackupInputRef = useRef<HTMLInputElement | null>(null);
  const importCollectionsInputRef = useRef<HTMLInputElement | null>(null);

  // Details & Streams
  const [selectedPreview, setSelectedPreview] = useState<StremioMetaPreview | null>(null);
  const [metaDetail, setMetaDetail] = useState<StremioMetaDetail | null>(null);
  const [metaLoading, setMetaLoading] = useState(false);
  const [metaErrors, setMetaErrors] = useState<string[]>([]);
  const [selectedSeason, setSelectedSeason] = useState<number>(1);

  const [streamSheetTarget, setStreamSheetTarget] = useState<{
    videoId: string;
    label: string;
    season?: number;
    episode?: number;
  } | null>(null);
  const [streams, setStreams] = useState<ResolvedHttpStream[]>([]);
  const [streamFilter, setStreamFilter] = useState<string>('all');
  const [skippedTorrents, setSkippedTorrents] = useState(0);
  const [skippedExternal, setSkippedExternal] = useState(0);
  const [streamErrors, setStreamErrors] = useState<{ addonName: string; message: string }[]>([]);
  const [streamsLoading, setStreamsLoading] = useState(false);
  const [streamActionTarget, setStreamActionTarget] = useState<ResolvedHttpStream | null>(null);
  const [streamActionNotice, setStreamActionNotice] = useState<string | null>(null);
  const [previewDownloads, setPreviewDownloads] = useState<
    Array<{ id: string; title: string; quality: string; addonName: string; status: 'queued' | 'downloading' | 'completed'; pct: number; wifiOnly: boolean }>
  >([]);
  const streamLongPressRef = useRef<number | null>(null);
  const streamLongPressedRef = useRef(false);

  // Player overlay
  const [activePlayback, setActivePlayback] = useState<{
    stream: ResolvedHttpStream;
    videoId: string;
    title: string;
    subtitleLabel?: string;
    season?: number;
    episode?: number;
    initialPos: number;
  } | null>(null);
  const [addonSubtitles, setAddonSubtitles] = useState<StremioSubtitleTrack[]>([]);
  const [subtitlesLoading, setSubtitlesLoading] = useState(false);
  const [showPlayerDemo, setShowPlayerDemo] = useState(false);
  const instantPlayReqRef = useRef(0);
  const [instantPlayState, setInstantPlayState] = useState<{
    item: StremioMetaPreview;
    status: string;
  } | null>(null);

  useEffect(() => {
    saveNuvioLayout(layoutPrefs);
  }, [layoutPrefs]);

  useEffect(() => {
    let cancelled = false;
    let addedFace: FontFace | null = null;
    (async () => {
      try {
        const res = await fetch('/api/embedded-font/meta');
        if (!res.ok) return;
        const meta = (await res.json()) as {
          available?: boolean;
          fileName?: string | null;
          format?: string | null;
          familyLabel?: string | null;
        };
        if (cancelled) return;
        setEmbeddedFontMeta({
          available: Boolean(meta.available),
          fileName: meta.fileName ?? null,
          format: meta.format ?? null,
          familyLabel: meta.familyLabel ?? null,
        });
        if (meta.available && meta.fileName && typeof FontFace !== 'undefined') {
          const face = new FontFace(
            'TubeStreamEmbedded',
            `url(/api/embedded-font?v=${encodeURIComponent(meta.fileName)})`
          );
          const loaded = await face.load();
          if (!cancelled) {
            document.fonts.add(loaded);
            addedFace = loaded;
          }
        }
      } catch {
        // Offline or static environment; geometric sans fallback stays active.
      }
    })();
    return () => {
      cancelled = true;
      if (addedFace && typeof document !== 'undefined') {
        try {
          document.fonts.delete(addedFace);
        } catch {
          // Ignore cleanup errors.
        }
      }
    };
  }, []);

  useEffect(() => {
    saveRecentSearches(recentSearches);
  }, [recentSearches]);

  // Derive available catalogs & genre options from enabled installed addons
  const enabledAddons = useMemo(() => addons.filter((a) => a.enabled !== false), [addons]);
  const enabledCsPlugins = useMemo(() => getEnabledPlugins(csRepos), [csRepos]);
  const virtualBridgeAddon = useMemo(() => buildVirtualBridgeAddon(csRepos), [csRepos]);
  const effectiveStreamAddons = useMemo(
    () => (virtualBridgeAddon ? [...addons, virtualBridgeAddon] : addons),
    [addons, virtualBridgeAddon]
  );

  const allCatalogs = useMemo(() => {
    const out: { addon: InstalledAddon; catalog: StremioCatalogDef }[] = [];
    for (const addon of enabledAddons) {
      for (const cat of addon.manifest.catalogs ?? []) {
        if (typeof cat.type === 'string' && cat.type.trim().length > 0) {
          const isSearchOnly = cat.extra?.some((e) => e.name === 'search' && e.isRequired);
          if (!isSearchOnly) out.push({ addon, catalog: cat });
        }
      }
    }
    return out;
  }, [enabledAddons]);

  const availableCatalogTypes = useMemo(() => {
    const types = new Set<string>();
    for (const { catalog } of allCatalogs) {
      if (catalog.type && catalog.type !== 'movie' && catalog.type !== 'series') {
        types.add(catalog.type);
      }
    }
    return [
      { id: 'all', label: 'All' },
      { id: 'movie', label: 'Movies' },
      { id: 'series', label: 'Series' },
      ...Array.from(types).map((t) => ({
        id: t,
        label: t.charAt(0).toUpperCase() + t.slice(1),
      })),
    ];
  }, [allCatalogs]);

  const availableGenres = useMemo(() => {
    const set = new Set<string>();
    for (const { catalog } of allCatalogs) {
      if (typeFilter !== 'all' && catalog.type !== typeFilter) continue;
      for (const opt of getCatalogGenreOptions(catalog)) {
        set.add(opt);
      }
    }
    return ['All', ...Array.from(set).slice(0, 14)];
  }, [allCatalogs, typeFilter]);

  useEffect(() => {
    if (!availableGenres.includes(genreFilter)) {
      setGenreFilter('All');
    }
  }, [availableGenres, genreFilter]);

  // Fetch Home catalog rows with stale-cache fallback (filtering lives inside Search → Discover)
  useEffect(() => {
    let cancelled = false;
    setIsStaleCache(false);

    if (allCatalogs.length === 0) {
      setCatalogRows([]);
      return;
    }

    const capped = allCatalogs.slice(0, 6);
    setCatalogRows(
      capped.map(({ addon, catalog }) => ({
        key: `${addon.manifest.id}:${catalog.type}:${catalog.id}`,
        title: formatCatalogHeading(catalog.name, catalog.type),
        type: catalog.type,
        addonName: addon.manifest.name,
        items: [],
        loading: true,
      }))
    );

    capped.forEach(({ addon, catalog }) => {
      const key = `${addon.manifest.id}:${catalog.type}:${catalog.id}`;
      fetchCatalogWithCache(addon, catalog)
        .then(({ items, fromStaleCache }) => {
          if (cancelled) return;
          if (fromStaleCache) setIsStaleCache(true);
          setCatalogRows((prev) =>
            prev.map((row) =>
              row.key === key ? { ...row, items: items.slice(0, 18), loading: false, error: undefined } : row
            )
          );
        })
        .catch((err) => {
          if (cancelled) return;
          setCatalogRows((prev) =>
            prev.map((row) =>
              row.key === key
                ? {
                    ...row,
                    loading: false,
                    error: err instanceof Error ? err.message : 'Addon catalog unavailable.',
                  }
                : row
            )
          );
        });
    });

    return () => {
      cancelled = true;
    };
  }, [allCatalogs, catalogRefreshNonce]);

  const retryCatalogRow = (rowKey: string) => {
    const match = allCatalogs.find(
      ({ addon, catalog }) => `${addon.manifest.id}:${catalog.type}:${catalog.id}` === rowKey
    );
    if (!match) return;
    setCatalogRows((prev) =>
      prev.map((r) => (r.key === rowKey ? { ...r, loading: true, error: undefined } : r))
    );
    fetchCatalogWithCache(match.addon, match.catalog)
      .then(({ items, fromStaleCache }) => {
        if (fromStaleCache) setIsStaleCache(true);
        setCatalogRows((prev) =>
          prev.map((r) =>
            r.key === rowKey ? { ...r, items: items.slice(0, 18), loading: false, error: undefined } : r
          )
        );
      })
      .catch((err) => {
        setCatalogRows((prev) =>
          prev.map((r) =>
            r.key === rowKey
              ? { ...r, loading: false, error: err instanceof Error ? err.message : 'Catalog unavailable.' }
              : r
          )
        );
      });
  };

  // NuvioMobile-Enhanced behavior: auto-hide empty/still-loading shelves and respect hideWatched
  const visibleCatalogRows = useMemo(
    () =>
      catalogRows
        .filter((r) => !r.loading && (r.items.length > 0 || Boolean(r.error)))
        .map((r) => ({
          ...r,
          items: layoutPrefs.hideWatched ? r.items.filter((it) => !watchedIds[it.id]) : r.items,
        }))
        .filter((r) => r.items.length > 0 || Boolean(r.error)),
    [catalogRows, layoutPrefs.hideWatched, watchedIds]
  );
  const posterMetrics = getPosterCardMetrics(layoutPrefs);
  const posterDepth = getCardDepthParams(layoutPrefs);
  const showPosterLabels = !(layoutPrefs.hidePosterLabels ?? !(layoutPrefs.showPosterTitles ?? false));
  const showInLibBadge = layoutPrefs.showInLibraryBadge !== false;
  const libraryIdSet = useMemo(() => new Set(library.map((e) => e.id)), [library]);
  const getDepthBorderStyle = (applySurface: boolean): React.CSSProperties => {
    if (!applySurface || !posterDepth.enabled) {
      return { border: '1px solid rgba(255,255,255,0.08)' };
    }
    const g = posterDepth.glowAlpha;
    if (posterDepth.coverage === 'top') {
      return {
        border: '1px solid rgba(255,255,255,0.06)',
        borderTop: `1.5px solid rgba(255,255,255,${g})`,
      };
    }
    if (posterDepth.coverage === 'full') {
      return { border: `1.5px solid rgba(255,255,255,${g})` };
    }
    return {
      border: `1px solid rgba(255,255,255,${(g * 0.45).toFixed(2)})`,
      borderTop: `1.5px solid rgba(255,255,255,${g})`,
      borderBottomColor: 'rgba(255,255,255,0.06)',
    };
  };
  const posterDepthBorderStyle = getDepthBorderStyle(layoutPrefs.depthApplyPosters !== false);
  const posterSheenOverlayStyle: React.CSSProperties | null =
    posterDepth.enabled && posterDepth.sheenAlpha > 0 && layoutPrefs.depthApplyPosters !== false
      ? {
          background: `linear-gradient(180deg, rgba(255,255,255,${posterDepth.sheenAlpha}) 0%, transparent 45%)`,
        }
      : null;
  const posterCardWidth = layoutPrefs.posterSize === 'compact' ? 'w-[86px]' : 'w-[98px]';
  const posterAspectClass = posterMetrics.landscape ? 'aspect-[16/9]' : 'aspect-[2/3]';
  const posterRadiusStyle: React.CSSProperties = {
    borderRadius: `${posterMetrics.radiusDp}px`,
    ...posterDepthBorderStyle,
  };
  const posterShelfWidthStyle = { width: `${posterMetrics.webWidthPx}px` };
  const anyCatalogLoading = catalogRows.some((r) => r.loading);
  const ptrEnabled =
    hostView === 'stremio' && (Boolean(selectedPreview) || (stremioTab === 'home' && addons.length > 0));

  useEffect(() => {
    if (ptrRefreshing && !anyCatalogLoading && !selectedPreview) {
      const id = window.setTimeout(() => setPtrRefreshing(false), 260);
      return () => window.clearTimeout(id);
    }
  }, [ptrRefreshing, anyCatalogLoading, selectedPreview]);

  useEffect(() => {
    setCustomPosterUrlDraft(layoutPrefs.customPosterUrl ?? '');
  }, [layoutPrefs.customPosterUrl]);

  useEffect(() => {
    return () => {
      if (trackingSyncTimerRef.current) {
        window.clearTimeout(trackingSyncTimerRef.current);
      }
      if (driveBackupTimerRef.current) {
        window.clearTimeout(driveBackupTimerRef.current);
      }
      if (tgSyncTimerRef.current) {
        window.clearTimeout(tgSyncTimerRef.current);
      }
    };
  }, []);

  const triggerPullRefresh = () => {
    if (!ptrEnabled || ptrRefreshing) return;
    setPtrRefreshing(true);
    setPtrPullPx(0);
    if (selectedPreview) {
      openDetails(selectedPreview, false).finally(() => {
        window.setTimeout(() => setPtrRefreshing(false), 300);
      });
    } else {
      setCatalogRefreshNonce((n) => n + 1);
      window.setTimeout(() => setPtrRefreshing(false), 1800);
    }
  };

  const handlePtrTouchStart = (e: React.TouchEvent<HTMLDivElement>) => {
    if (!ptrEnabled || ptrRefreshing) return;
    const scroller = bodyScrollRef.current;
    if (scroller && scroller.scrollTop <= 0) {
      ptrStartYRef.current = e.touches[0].clientY;
    } else {
      ptrStartYRef.current = null;
    }
  };

  const handlePtrTouchMove = (e: React.TouchEvent<HTMLDivElement>) => {
    if (!ptrEnabled || ptrRefreshing || ptrStartYRef.current === null) return;
    const dy = e.touches[0].clientY - ptrStartYRef.current;
    const scroller = bodyScrollRef.current;
    if (dy <= 0 || (scroller && scroller.scrollTop > 0)) {
      setPtrPullPx(0);
      return;
    }
    setPtrPullPx(Math.min(82, dy * 0.45));
  };

  const handlePtrTouchEnd = () => {
    if (ptrStartYRef.current === null) return;
    ptrStartYRef.current = null;
    if (ptrPullPx >= 52) {
      triggerPullRefresh();
    } else {
      setPtrPullPx(0);
    }
  };

  // Build featured hero slides from loaded addon catalog items (or showcase layout preview when no addons installed)
  const heroItems = useMemo(
    () => buildHeroItems(catalogRows, addons.length, PREVIEW_SHOWCASE_ITEMS, 6),
    [addons.length, catalogRows]
  );

  useEffect(() => {
    if (heroIndex >= heroItems.length) {
      setHeroIndex(0);
    }
  }, [heroItems.length, heroIndex]);

  // Auto-rotate hero carousel when enabled in Settings
  useEffect(() => {
    if (
      hostView !== 'stremio' ||
      stremioTab !== 'home' ||
      selectedPreview ||
      heroItems.length <= 1 ||
      !layoutPrefs.autoRotateHero
    ) {
      return;
    }
    const timer = window.setInterval(() => {
      setHeroIndex((idx) => (idx + 1) % heroItems.length);
    }, 5200);
    return () => window.clearInterval(timer);
  }, [hostView, stremioTab, selectedPreview, heroItems.length, layoutPrefs.autoRotateHero]);

  const activeHero = heroItems[heroIndex] ?? null;

  const upsertInstalledAddon = (installed: InstalledAddon) => {
    const exists = addons.some((a) => a.manifestUrl === installed.manifestUrl);
    const next = exists
      ? addons.map((a) => (a.manifestUrl === installed.manifestUrl ? { ...installed, enabled: true } : a))
      : [...addons, { ...installed, enabled: true }];
    onAddonsChange(next);
  };

  const installAddon = async (urlToInstall: string) => {
    setAddonInstallError(null);
    setInstallingAddon(true);
    try {
      const result = await autoDetectAndImportUrl(urlToInstall, csRepos, fetchAddonManifest);
      if (result.kind === 'stremio-addon') {
        upsertInstalledAddon(result.addon);
        showNotice(`Installed ${result.addon.manifest.name}`);
      } else {
        const synced = result.repo;
        const nextRepos = csRepos.some((r) => r.id === synced.id)
          ? csRepos.map((r) => (r.id === synced.id ? synced : r))
          : [...csRepos, synced];
        onCsReposChange(nextRepos);
        if (!csConsent) onCsConsentChange(true);
        showNotice(`Synced repo ${synced.name} (${synced.plugins.length} plugins)`);
      }
      setManifestInput('');
    } catch (err) {
      setAddonInstallError(err instanceof Error ? err.message : 'Failed to install addon or repository.');
    } finally {
      setInstallingAddon(false);
    }
  };

  const removeAddon = (manifestUrl: string) => {
    onAddonsChange(addons.filter((a) => a.manifestUrl !== manifestUrl));
  };

  const toggleAddonEnabled = (manifestUrl: string) => {
    onAddonsChange(
      addons.map((a) => (a.manifestUrl === manifestUrl ? { ...a, enabled: a.enabled === false } : a))
    );
  };

  const moveAddon = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= addons.length) return;
    const copy = [...addons];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved);
    onAddonsChange(copy);
  };

  const handleTestAddon = async (addon: InstalledAddon) => {
    setAddonTestStatus((prev) => ({
      ...prev,
      [addon.manifestUrl]: { state: 'testing', message: 'Testing...' },
    }));
    const res = await testAddonConnection(addon);
    setAddonTestStatus((prev) => ({
      ...prev,
      [addon.manifestUrl]: { state: res.ok ? 'ok' : 'err', message: res.message },
    }));
  };

  // Enhanced Discover items (filters live here instead of duplicating on Home)
  const discoverItems = useMemo(() => {
    const base: StremioMetaPreview[] =
      addons.length === 0
        ? PREVIEW_SHOWCASE_ITEMS.filter((it) => typeFilter === 'all' || it.type === typeFilter)
        : visibleCatalogRows
            .filter((row) => typeFilter === 'all' || row.type === typeFilter)
            .filter((row) => discoverSource === 'all' || row.key === discoverSource)
            .flatMap((row) => row.items)
            .filter(
              (item, idx, arr) =>
                arr.findIndex((x) => x.id === item.id && x.type === item.type) === idx
            );

    const filtered =
      genreFilter !== 'All'
        ? base.filter((it) => !it.genres || it.genres.includes(genreFilter))
        : base;

    const copy = [...filtered];
    if (discoverSort === 'rating') {
      copy.sort((a, b) => Number(b.imdbRating || 0) - Number(a.imdbRating || 0));
    } else if (discoverSort === 'year') {
      copy.sort((a, b) => {
        const ay = Number(extractYear(a.releaseInfo, a.year).slice(0, 4)) || 0;
        const by = Number(extractYear(b.releaseInfo, b.year).slice(0, 4)) || 0;
        return by - ay;
      });
    }
    return copy.slice(0, 36);
  }, [addons.length, typeFilter, genreFilter, visibleCatalogRows, discoverSource, discoverSort]);

  const navPillStyle = layoutPrefs.navPillStyle ?? 'glass';
  const navTintMode = layoutPrefs.navTintMode ?? 'auto';
  const navOpacity = layoutPrefs.navOpacity ?? 'balanced';
  const navTranslucent = layoutPrefs.navTranslucent ?? true;
  const navBlur = layoutPrefs.navBlur ?? true;
  const navBlurStrength: NavBlurStrength = layoutPrefs.navBlurStrength ?? 'medium';
  const navGloss: NavGlossMode = layoutPrefs.navGloss ?? 'strong';
  const navGlow = layoutPrefs.navGlow ?? true;
  const navMotion = layoutPrefs.navMotion ?? true;
  const navLabelMode = layoutPrefs.navLabelMode ?? 'hide';
  const navNarrow = layoutPrefs.navNarrow ?? false;
  const navAutoHideScroll = layoutPrefs.navAutoHideScroll ?? true;
  const navHideTelegram = layoutPrefs.navHideTelegram ?? true;
  const navHideLibrary = layoutPrefs.navHideLibrary ?? false;
  const navHideSearch = layoutPrefs.navHideSearch ?? false;

  useEffect(() => {
    if (!navSearchOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setNavSearchOpen(false);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [navSearchOpen]);

  useEffect(() => {
    if (
      (stremioTab === 'telegram' && navHideTelegram) ||
      (stremioTab === 'library' && navHideLibrary)
    ) {
      setStremioTab('home');
      setSettingsPage(null);
    }
    if (navHideSearch && navSearchOpen) {
      setNavSearchOpen(false);
    }
  }, [stremioTab, navHideTelegram, navHideLibrary, navHideSearch, navSearchOpen]);

  useEffect(() => {
    if (!navAutoHideScroll || navSearchOpen) {
      setNavHiddenByScroll(false);
    }
  }, [navAutoHideScroll, navSearchOpen]);

  const handleBodyScroll = (e: React.UIEvent<HTMLDivElement>) => {
    const y = e.currentTarget.scrollTop;
    if (hostView === 'stremio' && stremioTab === 'home' && !selectedPreview) {
      const clamped = Math.min(440, Math.max(0, y));
      if (Math.abs(clamped - heroScrollY) > 1 || (clamped === 0 && heroScrollY !== 0)) {
        setHeroScrollY(clamped);
      }
    }
    if (hostView !== 'stremio' || !navAutoHideScroll || navSearchOpen) {
      lastNavScrollTopRef.current = y;
      if (navHiddenByScroll) setNavHiddenByScroll(false);
      return;
    }
    const delta = y - lastNavScrollTopRef.current;
    if (y <= 16) {
      setNavHiddenByScroll(false);
      lastNavScrollTopRef.current = y;
      return;
    }
    if (delta > 10) {
      setNavHiddenByScroll(true);
      lastNavScrollTopRef.current = y;
    } else if (delta < -8) {
      setNavHiddenByScroll(false);
      lastNavScrollTopRef.current = y;
    }
  };

  const openSearchTab = () => {
    setHostView('stremio');
    setStremioTab('search');
    setSettingsPage(null);
    setConfirmAction(null);
    setPendingDeleteRow(null);
    setLanguagePicker(null);
    setSelectedPreview(null);
    setStreamSheetTarget(null);
    window.setTimeout(() => {
      if (navSearchOpen) floatingSearchInputRef.current?.focus();
      else searchInputRef.current?.focus();
    }, 60);
  };

  const executeSearch = async (rawQuery: string, saveRecent = true) => {
    const q = rawQuery.trim();
    if (!q) return;
    const requestId = ++searchRequestIdRef.current;
    if (saveRecent) {
      setRecentSearches((prev) => [q, ...prev.filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 8));
    }
    setSearchLoading(true);
    setSearchSubmitted(true);
    setSearchErrors([]);
    setSearchResults([]);

    const searchable: { addon: InstalledAddon; catalog: StremioCatalogDef }[] = [];
    for (const addon of enabledAddons) {
      for (const cat of addon.manifest.catalogs ?? []) {
        if (
          (cat.type === 'movie' || cat.type === 'series') &&
          catalogSupportsExtra(cat, 'search')
        ) {
          searchable.push({ addon, catalog: cat });
        }
      }
    }

    if (searchable.length === 0) {
      setSearchLoading(false);
      setSearchErrors(['No enabled addon supports search. Add Cinemeta or enable a catalog addon.']);
      return;
    }

    const seen = new Set<string>();
    const combined: StremioMetaPreview[] = [];
    const errs: string[] = [];

    await Promise.all(
      searchable.slice(0, 6).map(async ({ addon, catalog }) => {
        try {
          const items = await fetchCatalog(addon, catalog, { search: q });
          for (const item of items) {
            const key = `${item.type}:${item.id}`;
            if (!seen.has(key)) {
              seen.add(key);
              combined.push(item);
            }
          }
        } catch (err) {
          errs.push(`${addon.manifest.name}: ${err instanceof Error ? err.message : 'Search failed'}`);
        }
      })
    );

    if (requestId !== searchRequestIdRef.current) return;
    setSearchResults(combined);
    setSearchErrors(errs);
    setSearchLoading(false);
  };

  const runSearch = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (searchDebounceRef.current) window.clearTimeout(searchDebounceRef.current);
    await executeSearch(searchQuery, true);
  };

  // Search-as-you-type debounce (450ms) once user types at least 2 characters
  useEffect(() => {
    if (searchDebounceRef.current) window.clearTimeout(searchDebounceRef.current);
    if (stremioTab !== 'search') {
      searchRequestIdRef.current += 1;
      setSearchLoading(false);
      return;
    }
    const trimmed = searchQuery.trim();
    if (trimmed.length < 2) {
      searchRequestIdRef.current += 1;
      setSearchLoading(false);
      return;
    }
    searchDebounceRef.current = window.setTimeout(() => {
      executeSearch(trimmed, false);
    }, 450);
    return () => {
      if (searchDebounceRef.current) window.clearTimeout(searchDebounceRef.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [searchQuery, stremioTab]);

  const qualityRankValue = (q: string) => {
    const s = q.toLowerCase();
    if (s.includes('2160') || s.includes('4k')) return 5;
    if (s.includes('1080')) return 4;
    if (s.includes('720')) return 3;
    if (s.includes('576') || s.includes('480')) return 2;
    if (s.includes('360')) return 1;
    return 0;
  };

  const formatMaxSizeGb = (gb: number) => {
    if (!Number.isFinite(gb) || gb <= 0) return 'Any';
    return Number.isInteger(gb) ? String(gb) : String(Math.round(gb * 100) / 100);
  };

  const getPreferredAddonsList = (): string[] => {
    if (Array.isArray(layoutPrefs.instantPlayAddons)) return layoutPrefs.instantPlayAddons;
    const legacy = (layoutPrefs.instantPlayAddon ?? '').trim();
    return legacy ? [legacy] : [];
  };

  const getApplicableQualitiesList = (): InstantPlayQualityKey[] => {
    if (Array.isArray(layoutPrefs.instantPlayQualities)) return layoutPrefs.instantPlayQualities;
    if (layoutPrefs.instantPlayMinQuality === '4k') return ['4k'];
    if (layoutPrefs.instantPlayMinQuality === '1080p') return ['4k', '1080p'];
    if (layoutPrefs.instantPlayMinQuality === '720p') return ['4k', '1080p', '720p'];
    return [];
  };

  const getPreferredLanguagesList = (): string[] => {
    return Array.isArray(layoutPrefs.instantPlayLanguages) ? layoutPrefs.instantPlayLanguages : [];
  };

  const instantPlayAddonPriority = (addonName: string, prefList: string[]) => {
    if (prefList.length === 0) return 0;
    const target = addonName.trim().toLowerCase();
    const idx = prefList.findIndex((p) => p.trim().toLowerCase() === target);
    return idx >= 0 ? idx : Number.MAX_SAFE_INTEGER;
  };

  const instantPlayLanguagePriority = (streamLangs: string[] | undefined, prefLangs: string[]) => {
    if (prefLangs.length === 0) return 0;
    if (!streamLangs || streamLangs.length === 0) return Number.MAX_SAFE_INTEGER;
    let best = Number.MAX_SAFE_INTEGER;
    for (const code of streamLangs) {
      const idx = prefLangs.indexOf(code.trim().toLowerCase());
      if (idx >= 0 && idx < best) best = idx;
    }
    return best;
  };

  const shouldInstantPlay = (type: string, fromContinueWatching: boolean) => {
    if (!layoutPrefs.instantPlayEnabled) return false;
    const scope = layoutPrefs.instantPlayScope ?? 'continue';
    if (scope === 'all') return true;
    if (scope === 'movies') return fromContinueWatching || type !== 'series';
    return fromContinueWatching;
  };

  const matchesInstantPlay = (stream: ResolvedHttpStream) => {
    const allowedQuals = getApplicableQualitiesList();
    if (allowedQuals.length > 0 && !allowedQuals.includes(instantPlayQualityBucket(stream.quality))) {
      return false;
    }
    const maxGb = layoutPrefs.instantPlayMaxSizeGb ?? 0;
    const sizeBytes = stream.sizeBytes ?? stream.raw.behaviorHints?.videoSize ?? 0;
    if (maxGb > 0) {
      if (sizeBytes <= 0 || sizeBytes > maxGb * 1024 * 1024 * 1024) return false;
    }
    const prefLangs = getPreferredLanguagesList();
    if (layoutPrefs.instantPlayRequireLang && prefLangs.length > 0) {
      if (instantPlayLanguagePriority(stream.languages, prefLangs) === Number.MAX_SAFE_INTEGER) {
        return false;
      }
    }
    return true;
  };

  const describeInstantPlayRules = () => {
    const parts: string[] = [];
    const allowedQuals = getApplicableQualitiesList();
    if (allowedQuals.length > 0) {
      parts.push(allowedQuals.map((q) => getInstantPlayQualityLabel(q)).join(' → '));
    }
    const prefLangs = getPreferredLanguagesList();
    if (prefLangs.length > 0) {
      parts.push(
        prefLangs.map((l) => l.toUpperCase()).join(' → ') +
          (layoutPrefs.instantPlayRequireLang ? ' (req)' : '')
      );
    }
    const maxGb = layoutPrefs.instantPlayMaxSizeGb ?? 0;
    if (maxGb > 0) parts.push(`≤ ${formatMaxSizeGb(maxGb)} GB`);
    const prefAddons = getPreferredAddonsList();
    if (prefAddons.length > 0) parts.push(prefAddons.join(' → '));
    if (layoutPrefs.instantPlayWifiOnly) parts.push('Wi-Fi');
    return parts.length > 0 ? parts.join(' · ') : 'Best available stream';
  };

  const sortStreamList = (list: ResolvedHttpStream[]) => {
    const copy = [...list];
    if (layoutPrefs.streamSort === 'addon') return copy;
    if (layoutPrefs.streamSort === 'size') {
      return copy.sort(
        (a, b) =>
          (a.sizeBytes ?? a.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER) -
          (b.sizeBytes ?? b.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER)
      );
    }
    return copy.sort((a, b) => qualityRankValue(b.quality) - qualityRankValue(a.quality));
  };

  const sortInstantPlayStreams = (list: ResolvedHttpStream[]) => {
    const prefAddons = getPreferredAddonsList();
    const prefLangs = getPreferredLanguagesList();
    const allowedQuals = getApplicableQualitiesList();
    const copy = [...list];
    copy.sort((a, b) => {
      const pa = instantPlayAddonPriority(a.addonName, prefAddons);
      const pb = instantPlayAddonPriority(b.addonName, prefAddons);
      if (pa !== pb) return pa - pb;
      const la = instantPlayLanguagePriority(a.languages, prefLangs);
      const lb = instantPlayLanguagePriority(b.languages, prefLangs);
      if (la !== lb) return la - lb;
      const qa = instantPlayQualityPriority(a.quality, allowedQuals);
      const qb = instantPlayQualityPriority(b.quality, allowedQuals);
      if (qa !== qb) return qa - qb;
      if (layoutPrefs.streamSort === 'size') {
        return (
          (a.sizeBytes ?? a.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER) -
          (b.sizeBytes ?? b.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER)
        );
      }
      if (layoutPrefs.streamSort === 'addon') {
        return a.addonName.toLowerCase().localeCompare(b.addonName.toLowerCase());
      }
      return qualityRankValue(b.quality) - qualityRankValue(a.quality);
    });
    return copy;
  };

  const isPreviewOnUnmetered = () => {
    const nav = navigator as Navigator & {
      connection?: { type?: string; saveData?: boolean };
    };
    const conn = nav.connection;
    if (!conn) return true;
    if (conn.saveData) return false;
    if (conn.type === 'cellular') return false;
    return true;
  };

  const cancelInstantPlay = () => {
    instantPlayReqRef.current += 1;
    setInstantPlayState(null);
  };

  const runInstantPlay = async (
    item: StremioMetaPreview,
    resumeVideoId?: string,
    resumeLabel?: string
  ) => {
    const reqId = ++instantPlayReqRef.current;
    setInstantPlayState({ item, status: `Finding stream · ${describeInstantPlayRules()}` });

    try {
      let videoId = resumeVideoId || '';
      let subtitleLabel = resumeLabel;
      let season: number | undefined;
      let episode: number | undefined;
      let loadedMeta: StremioMetaDetail | null = null;

      if (item.type === 'series' && !videoId) {
        setInstantPlayState({ item, status: 'Picking next episode…' });
        const { meta } = await fetchMetaFromAddons(addons, item.type, item.id);
        if (reqId !== instantPlayReqRef.current) return;
        loadedMeta = meta;
        const eps = [...(meta?.videos ?? [])]
          .filter((v) => Boolean(v.id))
          .sort((a, b) => {
            const sa = a.season ?? 1;
            const sb = b.season ?? 1;
            if (sa !== sb) return sa - sb;
            return (a.episode ?? a.number ?? 0) - (b.episode ?? b.number ?? 0);
          });
        if (eps.length === 0) {
          setInstantPlayState(null);
          showNotice('No episodes found — opening Details');
          openDetails(item, false, { skipInstantPlay: true });
          return;
        }
        const today = new Date().toISOString().slice(0, 10);
        const isAired = (e: (typeof eps)[number]) =>
          !(typeof e.released === 'string' && e.released.length >= 10 && e.released.slice(0, 10) > today);
        const nextEp =
          eps.find((e) => (e.season ?? 1) > 0 && isAired(e) && !watchedIds[e.id]) ??
          eps.find((e) => (e.season ?? 1) > 0 && isAired(e)) ??
          eps.find((e) => isAired(e) && !watchedIds[e.id]) ??
          eps.find((e) => (e.season ?? 1) > 0 && !watchedIds[e.id]) ??
          eps.find((e) => !watchedIds[e.id]) ??
          eps[0];
        videoId = nextEp.id;
        season = nextEp.season ?? 1;
        episode = nextEp.episode ?? nextEp.number ?? 1;
        subtitleLabel = `S${season}E${episode} · ${nextEp.title || nextEp.name || `Episode ${episode}`}`;
      } else if (item.type === 'series' && videoId) {
        const parts = videoId.split(':');
        if (parts.length >= 3) {
          const parsedS = Number(parts[parts.length - 2]);
          const parsedE = Number(parts[parts.length - 1]);
          if (Number.isFinite(parsedS)) season = parsedS;
          if (Number.isFinite(parsedE)) episode = parsedE;
        }
      } else if (!videoId) {
        videoId = item.id;
      }

      setInstantPlayState({
        item,
        status: `${subtitleLabel ? `${subtitleLabel} · ` : ''}Searching addons…`,
      });

      const result = await fetchStreamsFromAddons(addons, item.type, videoId);
      if (reqId !== instantPlayReqRef.current) return;

      const matching = sortInstantPlayStreams(result.streams.filter(matchesInstantPlay));
      if (matching.length === 0) {
        setInstantPlayState(null);
        showNotice(
          result.streams.length > 0
            ? 'No stream matched your Instant Play rules — opening Details'
            : result.addonErrors.length > 0
            ? 'Stream lookup failed — opening Details'
            : 'No direct streams found — opening Details'
        );
        openDetails(item, true, { skipInstantPlay: true });
        return;
      }

      const winner = matching[0];
      setInstantPlayState(null);
      setSelectedPreview(item);
      if (loadedMeta) setMetaDetail(loadedMeta);
      setStreams(result.streams);
      const saved = progressList.find((p) => p.videoId === videoId);
      setActivePlayback({
        stream: winner,
        videoId,
        title: item.name,
        subtitleLabel: subtitleLabel && subtitleLabel !== item.name ? subtitleLabel : undefined,
        season,
        episode,
        initialPos: saved?.positionSec ?? 0,
      });
      const subReqId = ++subtitlesRequestIdRef.current;
      setSubtitlesLoading(true);
      setAddonSubtitles([]);
      const subs = await fetchSubtitlesFromAddons(addons, item.type, videoId);
      if (subReqId !== subtitlesRequestIdRef.current) return;
      setAddonSubtitles(subs.tracks);
      setSubtitlesLoading(false);
    } catch {
      if (reqId !== instantPlayReqRef.current) return;
      setInstantPlayState(null);
      showNotice('Instant Play couldn’t start — opening Details');
      openDetails(item, false, { skipInstantPlay: true });
    }
  };

  const openDetails = async (
    item: StremioMetaPreview,
    autoStreams = false,
    opts?: {
      fromContinueWatching?: boolean;
      resumeVideoId?: string;
      resumeLabel?: string;
      skipInstantPlay?: boolean;
    }
  ) => {
    if (!opts?.skipInstantPlay && shouldInstantPlay(item.type, Boolean(opts?.fromContinueWatching))) {
      if (layoutPrefs.instantPlayWifiOnly && !isPreviewOnUnmetered()) {
        showNotice('Mobile data detected — opening Details (Wi-Fi only)');
      } else {
        await runInstantPlay(item, opts?.resumeVideoId, opts?.resumeLabel);
        return;
      }
    }

    const requestId = ++detailsRequestIdRef.current;
    streamsRequestIdRef.current += 1;
    subtitlesRequestIdRef.current += 1;
    setSelectedPreview(item);
    setMetaDetail(null);
    setMetaErrors([]);
    setStreamSheetTarget(null);
    setMetaLoading(true);

    const { meta, errors } = await fetchMetaFromAddons(addons, item.type, item.id);
    if (requestId !== detailsRequestIdRef.current) return;
    setMetaLoading(false);
    setMetaErrors(errors);
    if (meta) {
      setMetaDetail(meta);
      const seasons = Array.from(
        new Set((meta.videos ?? []).map((v) => v.season ?? 1).filter((s) => s >= 0))
      ).sort((a, b) => a - b);
      setSelectedSeason(seasons.includes(1) ? 1 : seasons[0] ?? 1);
      if (autoStreams && meta.type === 'movie') {
        openStreamPickerFor(item, meta.id, meta.name);
      }
    } else if (autoStreams && item.type === 'movie') {
      openStreamPickerFor(item, item.id, item.name);
    }
  };

  const openStreamPickerFor = async (
    targetItem: StremioMetaPreview,
    videoId: string,
    label: string,
    season?: number,
    episode?: number
  ) => {
    const requestId = ++streamsRequestIdRef.current;
    subtitlesRequestIdRef.current += 1;
    setStreamSheetTarget({ videoId, label, season, episode });
    setStreams([]);
    setStreamFilter('all');
    setSkippedTorrents(0);
    setSkippedExternal(0);
    setStreamErrors([]);
    setStreamsLoading(true);

    const result = await fetchStreamsFromAddons(effectiveStreamAddons, targetItem.type, videoId);
    if (requestId !== streamsRequestIdRef.current) return;
    setStreams(result.streams);
    setSkippedTorrents(result.skippedTorrentsCount);
    setSkippedExternal(result.skippedExternalCount);
    setStreamErrors(result.addonErrors);
    setStreamsLoading(false);
  };

  const openStreamPicker = (
    videoId: string,
    label: string,
    season?: number,
    episode?: number
  ) => {
    if (!selectedPreview) return;
    openStreamPickerFor(selectedPreview, videoId, label, season, episode);
  };

  const startPlayback = async (stream: ResolvedHttpStream) => {
    if (!selectedPreview || !streamSheetTarget) return;
    const saved = progressList.find((p) => p.videoId === streamSheetTarget.videoId);
    setActivePlayback({
      stream,
      videoId: streamSheetTarget.videoId,
      title: selectedPreview.name,
      subtitleLabel: streamSheetTarget.label !== selectedPreview.name ? streamSheetTarget.label : undefined,
      season: streamSheetTarget.season,
      episode: streamSheetTarget.episode,
      initialPos: saved?.positionSec ?? 0,
    });
    const requestId = ++subtitlesRequestIdRef.current;
    setSubtitlesLoading(true);
    setAddonSubtitles([]);
    const subs = await fetchSubtitlesFromAddons(addons, selectedPreview.type, streamSheetTarget.videoId);
    if (requestId !== subtitlesRequestIdRef.current) return;
    setAddonSubtitles(subs.tracks);
    setSubtitlesLoading(false);
  };

  const handleSaveProgress = (pos: number, dur: number) => {
    if (!activePlayback || !selectedPreview || !layoutPrefs.rememberProgress) return;
    const entry: WatchProgressEntry = {
      metaId: selectedPreview.id,
      videoId: activePlayback.videoId,
      type: selectedPreview.type,
      name: selectedPreview.name,
      poster: selectedPreview.poster,
      episodeLabel: activePlayback.subtitleLabel,
      season: activePlayback.season,
      episode: activePlayback.episode,
      positionSec: pos,
      durationSec: dur,
      updatedAt: Date.now(),
      lastStreamUrl: activePlayback.stream.url,
      lastStreamTitle: activePlayback.stream.title,
    };
    const filtered = progressList.filter((p) => p.videoId !== entry.videoId);
    onProgressChange(pos > 2 ? [entry, ...filtered].slice(0, 20) : filtered);
  };

  const toggleWatched = (videoId: string) => {
    onWatchedChange({
      ...watchedIds,
      [videoId]: !watchedIds[videoId],
    });
  };

  const captureRowsSnapshot = () => ({
    order: [...homeRowOrder],
    hidden: { ...hiddenHomeRows },
    removed: { ...removedHomeRows },
    rowsOffSource: { ...rowsOffSource },
    addonsOffHome: { ...addonsOffHome },
    addonsOffSource: { ...addonsOffSource },
  });

  const restoreRowsSnapshot = () => {
    if (!undoRowsSnapshot) return;
    setHomeRowOrder(undoRowsSnapshot.order);
    setHiddenHomeRows(undoRowsSnapshot.hidden);
    setRemovedHomeRows(undoRowsSnapshot.removed);
    setRowsOffSource(undoRowsSnapshot.rowsOffSource);
    setAddonsOffHome(undoRowsSnapshot.addonsOffHome);
    setAddonsOffSource(undoRowsSnapshot.addonsOffSource);
    setUndoRowsSnapshot(null);
    setSettingsNotice(null);
  };

  const captureNavSnapshot = (): Partial<NuvioLayoutPrefs> => ({
    navPillStyle: layoutPrefs.navPillStyle,
    navTintMode: layoutPrefs.navTintMode,
    navOpacity: layoutPrefs.navOpacity,
    navTranslucent: layoutPrefs.navTranslucent,
    navBlur: layoutPrefs.navBlur,
    navBlurStrength: layoutPrefs.navBlurStrength,
    navGloss: layoutPrefs.navGloss,
    navGlow: layoutPrefs.navGlow,
    navMotion: layoutPrefs.navMotion,
    navLabelMode: layoutPrefs.navLabelMode,
    navNarrow: layoutPrefs.navNarrow,
    navAutoHideScroll: layoutPrefs.navAutoHideScroll,
    navHideTelegram: layoutPrefs.navHideTelegram,
    navHideLibrary: layoutPrefs.navHideLibrary,
    navHideSearch: layoutPrefs.navHideSearch,
  });

  const restoreNavSnapshot = () => {
    if (!undoNavSnapshot) return;
    setLayoutPrefs((p) => ({ ...p, ...undoNavSnapshot }));
    setUndoNavSnapshot(null);
    setSettingsNotice(null);
  };

  const showNotice = (msg: string, allowUndo = false) => {
    if (!allowUndo) {
      setUndoRowsSnapshot(null);
      setUndoNavSnapshot(null);
    }
    setSettingsNotice(msg);
    window.setTimeout(
      () =>
        setSettingsNotice((curr) => {
          if (curr === msg) {
            if (allowUndo) {
              setUndoRowsSnapshot(null);
              setUndoNavSnapshot(null);
            }
            return null;
          }
          return curr;
        }),
      allowUndo ? 4500 : 2400
    );
  };

  const exportBackupJson = () => {
    const payload = {
      exportedAt: new Date().toISOString(),
      layoutPrefs,
      addons,
      library,
      collections,
      progressList,
      watchedIds,
      cloudstreamRepos: csRepos,
      cloudstreamIdMappings: csIdMappings,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'tubestream-backup.json';
    a.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    showNotice('Backup downloaded');
  };

  const handleImportBackupFile = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const parsed = JSON.parse(String(reader.result || '{}'));
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
          showNotice('Invalid backup JSON file');
          return;
        }
        const safeNormalize = (rawUrl: unknown): string | null => {
          if (typeof rawUrl !== 'string' || !rawUrl.trim()) return null;
          try {
            return normalizeManifestUrl(rawUrl);
          } catch {
            return null;
          }
        };

        const rawPrefs =
          parsed.layoutPrefs && typeof parsed.layoutPrefs === 'object' && !Array.isArray(parsed.layoutPrefs)
            ? parsed.layoutPrefs
            : parsed.settings && typeof parsed.settings === 'object' && !Array.isArray(parsed.settings)
            ? parsed.settings
            : null;
        if (rawPrefs) {
          const mapped: Record<string, unknown> = { ...rawPrefs };
          if (mapped.posterSize === undefined && typeof mapped.compactPosters === 'boolean') {
            mapped.posterSize = mapped.compactPosters ? 'compact' : 'normal';
          }
          if (mapped.subSizeIdx === undefined && typeof mapped.subSize === 'number') {
            mapped.subSizeIdx = mapped.subSize;
          }
          if (mapped.subColorIdx === undefined && typeof mapped.subColor === 'number') {
            mapped.subColorIdx = mapped.subColor;
          }
          if (mapped.bufferMode === undefined && typeof mapped.buffer === 'number') {
            mapped.bufferMode = mapped.buffer;
          }
          if (mapped.aspectMode === undefined && typeof mapped.aspect === 'number') {
            mapped.aspectMode = mapped.aspect;
          }
          setLayoutPrefs((prev) => sanitizeNuvioLayout(mapped as Partial<NuvioLayoutPrefs>, prev));
        }

        if (Array.isArray(parsed.addons)) {
          const disabledSet = new Set<string>();
          if (Array.isArray(parsed.disabledAddons)) {
            for (const d of parsed.disabledAddons) {
              const norm = safeNormalize(d);
              if (norm) disabledSet.add(norm);
            }
          }
          const seen = new Set<string>();
          const nextAddons: InstalledAddon[] = [];
          for (const entry of parsed.addons) {
            if (typeof entry === 'string') {
              const normUrl = safeNormalize(entry);
              if (!normUrl || seen.has(normUrl)) continue;
              seen.add(normUrl);
              let host = 'Imported Addon';
              try {
                host = new URL(normUrl).hostname || host;
              } catch {
                // ignore
              }
              nextAddons.push({
                manifestUrl: normUrl,
                baseUrl: getAddonBaseUrl(normUrl),
                manifest: { id: normUrl, version: '0.0.0', name: host },
                installedAt: Date.now(),
                enabled: !disabledSet.has(normUrl),
              });
            } else if (entry && typeof entry === 'object') {
              const ao = entry as Partial<InstalledAddon>;
              const normUrl = safeNormalize(ao.manifestUrl);
              if (!normUrl || seen.has(normUrl)) continue;
              if (
                !ao.manifest ||
                typeof ao.manifest.id !== 'string' ||
                !ao.manifest.id.trim() ||
                typeof ao.manifest.name !== 'string' ||
                !ao.manifest.name.trim()
              ) {
                continue;
              }
              seen.add(normUrl);
              nextAddons.push({
                ...ao,
                manifestUrl: normUrl,
                baseUrl: getAddonBaseUrl(normUrl),
                manifest: ao.manifest,
                installedAt: typeof ao.installedAt === 'number' && Number.isFinite(ao.installedAt)
                  ? ao.installedAt
                  : Date.now(),
                enabled: ao.enabled !== false && !disabledSet.has(normUrl),
              });
            }
          }
          if (nextAddons.length > 0 || parsed.addons.length === 0) {
            onAddonsChange(nextAddons);
          }
        }

        if (Array.isArray(parsed.library)) {
          const validLib: LibraryEntry[] = [];
          for (const item of parsed.library) {
            if (!item || typeof item !== 'object') continue;
            const id = typeof item.id === 'string' ? item.id.trim() : '';
            if (!id) continue;
            validLib.push({
              id,
              type: typeof item.type === 'string' && item.type.trim() ? item.type.trim() : 'movie',
              name: typeof item.name === 'string' ? item.name : id,
              poster: typeof item.poster === 'string' ? item.poster : undefined,
              year: typeof item.year === 'string' ? item.year : undefined,
              imdbRating: typeof item.imdbRating === 'string' ? item.imdbRating : undefined,
              savedAt: typeof item.savedAt === 'number' && Number.isFinite(item.savedAt) ? item.savedAt : Date.now(),
            });
          }
          onLibraryChange(validLib);
        } else if (parsed.saved && typeof parsed.saved === 'object' && !Array.isArray(parsed.saved)) {
          const validLib: LibraryEntry[] = [];
          for (const rawItem of Object.values(parsed.saved)) {
            if (!rawItem || typeof rawItem !== 'object') continue;
            const item = rawItem as Record<string, unknown>;
            const id = typeof item.id === 'string' ? item.id.trim() : '';
            if (!id) continue;
            validLib.push({
              id,
              type: typeof item.type === 'string' && item.type.trim() ? item.type.trim() : 'movie',
              name: typeof item.name === 'string' ? item.name : id,
              poster: typeof item.poster === 'string' ? item.poster : undefined,
              year: typeof item.year === 'string' ? item.year : undefined,
              imdbRating:
                typeof item.rating === 'string'
                  ? item.rating
                  : typeof item.imdbRating === 'string'
                  ? item.imdbRating
                  : undefined,
              savedAt: typeof item.savedAt === 'number' && Number.isFinite(item.savedAt) ? item.savedAt : Date.now(),
            });
          }
          onLibraryChange(validLib);
        }

        if (Array.isArray(parsed.collections)) {
          const validCols: CollectionFolder[] = [];
          for (const col of parsed.collections) {
            if (!col || typeof col !== 'object') continue;
            const name = typeof col.name === 'string' ? col.name.trim() : '';
            if (!name) continue;
            const id = typeof col.id === 'string' && col.id.trim() ? col.id.trim() : `col_${Date.now()}_${validCols.length}`;
            validCols.push({
              id,
              name,
              items: Array.isArray(col.items) ? col.items.filter((i: unknown) => i && typeof i === 'object') : [],
              createdAt: typeof col.createdAt === 'number' && Number.isFinite(col.createdAt) ? col.createdAt : Date.now(),
              showOnHome: typeof col.showOnHome === 'boolean' ? col.showOnHome : true,
            });
          }
          onCollectionsChange(validCols);
        }

        if (Array.isArray(parsed.progressList)) {
          const validProgress: WatchProgressEntry[] = [];
          for (const p of parsed.progressList) {
            if (!p || typeof p !== 'object') continue;
            const videoId = typeof p.videoId === 'string' && p.videoId.trim() ? p.videoId.trim() : '';
            const metaId = typeof p.metaId === 'string' && p.metaId.trim() ? p.metaId.trim() : videoId;
            if (!videoId && !metaId) continue;
            validProgress.push({
              metaId,
              videoId: videoId || metaId,
              type: typeof p.type === 'string' && p.type.trim() ? p.type.trim() : 'movie',
              name: typeof p.name === 'string' ? p.name : metaId,
              poster: typeof p.poster === 'string' ? p.poster : undefined,
              episodeLabel: typeof p.episodeLabel === 'string' ? p.episodeLabel : undefined,
              season: typeof p.season === 'number' && Number.isFinite(p.season) ? p.season : undefined,
              episode: typeof p.episode === 'number' && Number.isFinite(p.episode) ? p.episode : undefined,
              positionSec: Number.isFinite(Number(p.positionSec)) ? Math.max(0, Number(p.positionSec)) : 0,
              durationSec: Number.isFinite(Number(p.durationSec)) ? Math.max(0, Number(p.durationSec)) : 0,
              updatedAt: typeof p.updatedAt === 'number' && Number.isFinite(p.updatedAt) ? p.updatedAt : Date.now(),
            });
          }
          onProgressChange(validProgress);
        } else if (parsed.progress && typeof parsed.progress === 'object' && !Array.isArray(parsed.progress)) {
          const validProgress: WatchProgressEntry[] = [];
          for (const [key, rawItem] of Object.entries(parsed.progress)) {
            if (!rawItem || typeof rawItem !== 'object') continue;
            const p = rawItem as Record<string, unknown>;
            const videoId = typeof p.videoId === 'string' && p.videoId.trim() ? p.videoId.trim() : key;
            const metaId = typeof p.metaId === 'string' && p.metaId.trim() ? p.metaId.trim() : videoId;
            if (!videoId) continue;
            const posMs = Number(p.positionMs);
            const durMs = Number(p.durationMs);
            validProgress.push({
              metaId,
              videoId,
              type: typeof p.type === 'string' && p.type.trim() ? p.type.trim() : 'movie',
              name: typeof p.name === 'string' ? p.name : metaId,
              poster: typeof p.poster === 'string' ? p.poster : undefined,
              episodeLabel: typeof p.episodeLabel === 'string' ? p.episodeLabel : undefined,
              positionSec: Number.isFinite(posMs) ? Math.max(0, Math.round(posMs / 1000)) : 0,
              durationSec: Number.isFinite(durMs) ? Math.max(0, Math.round(durMs / 1000)) : 0,
              updatedAt: typeof p.updatedAt === 'number' && Number.isFinite(p.updatedAt) ? p.updatedAt : Date.now(),
            });
          }
          onProgressChange(validProgress);
        }

        if (parsed.watchedIds && typeof parsed.watchedIds === 'object' && !Array.isArray(parsed.watchedIds)) {
          const nextWatched: Record<string, boolean> = {};
          for (const [k, v] of Object.entries(parsed.watchedIds)) {
            if (k && v === true) nextWatched[k] = true;
          }
          onWatchedChange(nextWatched);
        } else if (Array.isArray(parsed.watched)) {
          const nextWatched: Record<string, boolean> = {};
          for (const id of parsed.watched) {
            if (typeof id === 'string' && id.trim()) nextWatched[id.trim()] = true;
          }
          onWatchedChange(nextWatched);
        }

        if (Array.isArray(parsed.cloudstreamRepos)) {
          const validRepos: CloudstreamRepo[] = [];
          const seenRepoIds = new Set<string>();
          for (const rawRepo of parsed.cloudstreamRepos.slice(0, 25)) {
            if (!rawRepo || typeof rawRepo !== 'object') continue;
            const r = rawRepo as Record<string, unknown>;
            const safeRepoUrl = sanitizeSafeHttpUrl(typeof r.repoUrl === 'string' ? r.repoUrl : undefined);
            const repoId = typeof r.id === 'string' ? r.id.trim() : '';
            if (!repoId || !safeRepoUrl || seenRepoIds.has(repoId)) continue;
            seenRepoIds.add(repoId);
            const rawPlugins = Array.isArray(r.plugins) ? r.plugins.slice(0, 400) : [];
            const validPlugins = rawPlugins
              .map((rawP) => {
                if (!rawP || typeof rawP !== 'object') return null;
                const p = rawP as Record<string, unknown>;
                const pluginId = typeof p.pluginId === 'string' ? p.pluginId.trim() : '';
                const internalName = typeof p.internalName === 'string' ? p.internalName.trim() : '';
                const name = typeof p.name === 'string' ? p.name.trim() : internalName;
                if (!pluginId || !internalName || !name) return null;
                const runtimeState: CloudstreamRepo['plugins'][number]['runtimeState'] =
                  p.runtimeState === 'ready' ||
                  p.runtimeState === 'disabled' ||
                  p.runtimeState === 'error' ||
                  p.runtimeState === 'android-only'
                    ? p.runtimeState
                    : 'android-only';
                return {
                  pluginId,
                  repoId,
                  repoName: typeof p.repoName === 'string' && p.repoName.trim() ? p.repoName.trim() : 'Repository',
                  name,
                  internalName,
                  version:
                    typeof p.version === 'number' || typeof p.version === 'string' ? p.version : 1,
                  description: typeof p.description === 'string' ? p.description : undefined,
                  authors: Array.isArray(p.authors)
                    ? p.authors.filter((a): a is string => typeof a === 'string')
                    : [],
                  language: typeof p.language === 'string' ? p.language : undefined,
                  tvTypes: Array.isArray(p.tvTypes)
                    ? p.tvTypes.filter((t): t is string => typeof t === 'string')
                    : [],
                  downloadUrl: sanitizeSafeHttpUrl(
                    typeof p.downloadUrl === 'string' ? p.downloadUrl : undefined
                  ),
                  iconUrl: sanitizeSafeHttpUrl(
                    typeof p.iconUrl === 'string' ? p.iconUrl : undefined
                  ),
                  status: typeof p.status === 'number' && Number.isFinite(p.status) ? p.status : undefined,
                  enabled: p.enabled === true,
                  runtimeState,
                  fileSize:
                    typeof p.fileSize === 'number' && Number.isFinite(p.fileSize) ? p.fileSize : undefined,
                };
              })
              .filter((p): p is NonNullable<typeof p> => p !== null);
            validRepos.push({
              id: repoId,
              repoUrl: safeRepoUrl,
              name: typeof r.name === 'string' && r.name.trim() ? r.name.trim() : 'Repository',
              description: typeof r.description === 'string' ? r.description : undefined,
              iconUrl: sanitizeSafeHttpUrl(typeof r.iconUrl === 'string' ? r.iconUrl : undefined),
              pluginLists: Array.isArray(r.pluginLists)
                ? r.pluginLists
                    .map((u) => sanitizeSafeHttpUrl(typeof u === 'string' ? u : undefined))
                    .filter((u): u is string => Boolean(u))
                    .slice(0, 8)
                : [],
              enabled: r.enabled !== false,
              lastSyncedAt:
                typeof r.lastSyncedAt === 'number' && Number.isFinite(r.lastSyncedAt)
                  ? r.lastSyncedAt
                  : Date.now(),
              lastError: typeof r.lastError === 'string' ? r.lastError : undefined,
              plugins: validPlugins,
            });
          }
          onCsReposChange(validRepos);
        }

        if (Array.isArray(parsed.cloudstreamIdMappings)) {
          const validMaps: CloudstreamIdMapping[] = [];
          const seenKeys = new Set<string>();
          for (const rawM of parsed.cloudstreamIdMappings.slice(0, 300)) {
            if (!rawM || typeof rawM !== 'object') continue;
            const m = rawM as Record<string, unknown>;
            const key = typeof m.key === 'string' ? m.key.trim() : '';
            const stremioId = typeof m.stremioId === 'string' ? m.stremioId.trim() : '';
            const pluginId = typeof m.pluginId === 'string' ? m.pluginId.trim() : '';
            const providerRef = typeof m.providerRef === 'string' ? m.providerRef.trim() : '';
            if (!key || !stremioId || !pluginId || !providerRef || seenKeys.has(key)) continue;
            seenKeys.add(key);
            validMaps.push({
              key,
              stremioId,
              pluginId,
              pluginName: typeof m.pluginName === 'string' ? m.pluginName : pluginId,
              providerRef,
              matchedTitle: typeof m.matchedTitle === 'string' ? m.matchedTitle : stremioId,
              matchedYear: typeof m.matchedYear === 'string' ? m.matchedYear : undefined,
              mediaType: typeof m.mediaType === 'string' ? m.mediaType : 'movie',
              matchScore:
                typeof m.matchScore === 'number' && Number.isFinite(m.matchScore)
                  ? Math.max(0, Math.min(100, Math.round(m.matchScore)))
                  : 0,
              userOverride: m.userOverride === true,
              updatedAt:
                typeof m.updatedAt === 'number' && Number.isFinite(m.updatedAt)
                  ? m.updatedAt
                  : Date.now(),
              queryUsed: typeof m.queryUsed === 'string' ? m.queryUsed : '',
            });
          }
          onCsIdMappingsChange(validMaps);
        }

        showNotice('Backup restored');
      } catch {
        showNotice('Invalid backup JSON file');
      }
    };
    reader.readAsText(file);
  };

  const handleImportCollectionsFile = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const parsed = JSON.parse(String(reader.result || '[]'));
        const list = Array.isArray(parsed)
          ? parsed
          : Array.isArray(parsed.collections)
          ? parsed.collections
          : [];
        if (list.length === 0) {
          showNotice('No collections found in file');
          return;
        }
        const imported: CollectionFolder[] = list
          .filter((c: { name?: string }) => c && typeof c.name === 'string')
          .map((c: Partial<CollectionFolder>, idx: number) => ({
            id: c.id || `imp_${Date.now()}_${idx}`,
            name: c.name!.trim(),
            items: Array.isArray(c.items) ? c.items : [],
            createdAt: typeof c.createdAt === 'number' ? c.createdAt : Date.now(),
            showOnHome: c.showOnHome ?? true,
          }));
        if (imported.length === 0) {
          showNotice('No valid collections found');
          return;
        }
        onCollectionsChange([...imported, ...collections]);
        showNotice(`Imported ${imported.length} collection${imported.length === 1 ? '' : 's'}`);
      } catch {
        showNotice('Could not read collections file');
      }
    };
    reader.readAsText(file);
  };

  const removeProgressEntry = (videoId: string) => {
    onProgressChange(progressList.filter((p) => p.videoId !== videoId));
  };

  const markSeasonWatched = (episodes: StremioVideoEpisode[]) => {
    if (episodes.length === 0) return;
    const allWatched = episodes.every((ep) => watchedIds[ep.id]);
    const next = { ...watchedIds };
    for (const ep of episodes) {
      next[ep.id] = !allWatched;
    }
    onWatchedChange(next);
  };

  const streamFilterOptions = useMemo(() => {
    const qualities = ['4K', '1080p', '720p'].filter((q) => streams.some((s) => s.quality === q));
    const addonNames = Array.from(new Set(streams.map((s) => s.addonName)));
    return [
      { id: 'all', label: 'All' },
      ...qualities.map((q) => ({ id: `q:${q}`, label: q })),
      ...(addonNames.length > 1 ? addonNames.map((n) => ({ id: `a:${n}`, label: n })) : []),
    ];
  }, [streams]);

  const sortedStreams = useMemo(() => {
    const filtered = streams.filter((s) => {
      if (streamFilter === 'all') return true;
      if (streamFilter.startsWith('q:')) return s.quality === streamFilter.slice(2);
      if (streamFilter.startsWith('a:')) return s.addonName === streamFilter.slice(2);
      return true;
    });
    const copy = [...filtered];
    if (layoutPrefs.streamSort === 'addon') return copy;
    if (layoutPrefs.streamSort === 'size') {
      return copy.sort(
        (a, b) =>
          (a.sizeBytes ?? a.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER) -
          (b.sizeBytes ?? b.raw.behaviorHints?.videoSize ?? Number.MAX_SAFE_INTEGER)
      );
    }
    const rank = (q: string) => {
      const s = q.toLowerCase();
      if (s.includes('2160') || s.includes('4k')) return 4;
      if (s.includes('1080')) return 3;
      if (s.includes('720')) return 2;
      if (s.includes('480')) return 1;
      return 0;
    };
    return copy.sort((a, b) => rank(b.quality) - rank(a.quality));
  }, [streams, layoutPrefs.streamSort, streamFilter]);

  const sortedLibrary = useMemo(() => {
    const copy = [...library];
    if (layoutPrefs.librarySort === 'title') {
      copy.sort((a, b) => a.name.localeCompare(b.name));
    } else if (layoutPrefs.librarySort === 'year') {
      copy.sort((a, b) => (Number(b.year?.slice(0, 4)) || 0) - (Number(a.year?.slice(0, 4)) || 0));
    } else {
      copy.sort((a, b) => b.savedAt - a.savedAt);
    }
    return copy;
  }, [library, layoutPrefs.librarySort]);

  const filteredSavedLibrary = useMemo(() => {
    if (libraryFilterChip === 'movies') {
      return sortedLibrary.filter((item) => item.type !== 'series');
    }
    if (libraryFilterChip === 'series') {
      return sortedLibrary.filter((item) => item.type === 'series');
    }
    if (libraryFilterChip === 'plan') {
      return sortedLibrary.filter(
        (item) => !watchedIds[item.id] && !watchedIds[`${item.type}:${item.id}`]
      );
    }
    if (libraryFilterChip === 'finished') {
      return sortedLibrary.filter((item) =>
        Boolean(watchedIds[item.id] || watchedIds[`${item.type}:${item.id}`])
      );
    }
    return sortedLibrary;
  }, [sortedLibrary, libraryFilterChip, watchedIds]);

  const toggleSaved = (meta: StremioMetaPreview) => {
    const exists = library.some((e) => e.id === meta.id && e.type === meta.type);
    if (exists) {
      onLibraryChange(library.filter((e) => !(e.id === meta.id && e.type === meta.type)));
    } else {
      onLibraryChange([
        {
          id: meta.id,
          type: meta.type,
          name: meta.name,
          poster: meta.poster,
          year: extractYear(meta.releaseInfo, meta.year),
          imdbRating: meta.imdbRating ? String(meta.imdbRating) : undefined,
          savedAt: Date.now(),
        },
        ...library,
      ]);
    }
  };

  const activeCollection = useMemo(
    () => (activeCollectionId ? collections.find((c) => c.id === activeCollectionId) ?? null : null),
    [activeCollectionId, collections]
  );

  const toLibraryEntry = (meta: StremioMetaPreview): LibraryEntry => ({
    id: meta.id,
    type: meta.type,
    name: meta.name,
    poster: meta.poster,
    year: extractYear(meta.releaseInfo, meta.year),
    imdbRating: meta.imdbRating ? String(meta.imdbRating) : undefined,
    savedAt: Date.now(),
  });

  const createCollection = (rawName: string, initialItem?: StremioMetaPreview): CollectionFolder | null => {
    const name = rawName.trim();
    if (!name) return null;
    const folder: CollectionFolder = {
      id: `col-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      name,
      items: initialItem ? [toLibraryEntry(initialItem)] : [],
      createdAt: Date.now(),
    };
    onCollectionsChange([folder, ...collections]);
    if (initialItem && !library.some((e) => e.id === initialItem.id && e.type === initialItem.type)) {
      onLibraryChange([toLibraryEntry(initialItem), ...library]);
    }
    return folder;
  };

  const deleteCollection = (colId: string) => {
    onCollectionsChange(collections.filter((c) => c.id !== colId));
    if (activeCollectionId === colId) {
      setActiveCollectionId(null);
      setRenamingCollection(false);
    }
  };

  const renameCollection = (colId: string, rawName: string) => {
    const name = rawName.trim();
    if (!name) return;
    onCollectionsChange(collections.map((c) => (c.id === colId ? { ...c, name } : c)));
    setRenamingCollection(false);
  };

  const toggleCollectionHome = (colId: string) => {
    onCollectionsChange(
      collections.map((c) => (c.id === colId ? { ...c, showOnHome: !c.showOnHome } : c))
    );
  };

  const toggleItemInCollection = (colId: string, item: StremioMetaPreview | LibraryEntry) => {
    const existsInLib = library.some((e) => e.id === item.id && e.type === item.type);
    const entry: LibraryEntry =
      'savedAt' in item ? item : toLibraryEntry(item);
    let added = false;
    onCollectionsChange(
      collections.map((c) => {
        if (c.id !== colId) return c;
        const has = c.items.some((i) => i.id === entry.id && i.type === entry.type);
        if (has) {
          return {
            ...c,
            items: c.items.filter((i) => !(i.id === entry.id && i.type === entry.type)),
          };
        }
        added = true;
        return { ...c, items: [entry, ...c.items] };
      })
    );
    if (added && !existsInLib) {
      onLibraryChange([entry, ...library]);
    }
  };

  useEffect(() => {
    setDetailsSheetOpen(false);
    setDetailsSynopsisExpanded(false);
    setShowRatingPicker(false);
    if (!selectedPreview) {
      detailsRequestIdRef.current += 1;
      streamsRequestIdRef.current += 1;
      subtitlesRequestIdRef.current += 1;
      setMetaLoading(false);
      setStreamsLoading(false);
      setSubtitlesLoading(false);
    }
  }, [selectedPreview]);

  const activeMeta = metaDetail ?? selectedPreview;
  const seasonList = useMemo(() => {
    const eps = metaDetail?.videos ?? [];
    return Array.from(new Set(eps.map((v) => v.season ?? 1).filter((s) => s >= 0))).sort(
      (a, b) => a - b
    );
  }, [metaDetail]);

  const seasonEpisodes = useMemo<StremioVideoEpisode[]>(() => {
    return (metaDetail?.videos ?? [])
      .filter((v) => (v.season ?? 1) === selectedSeason)
      .sort((a, b) => (a.episode ?? a.number ?? 0) - (b.episode ?? b.number ?? 0));
  }, [metaDetail, selectedSeason]);

  const findNextEpisode = (): StremioVideoEpisode | null => {
    if (!activePlayback || !metaDetail?.videos?.length) return null;
    const sorted = [...metaDetail.videos].sort((a, b) => {
      const sa = a.season ?? 1;
      const sb = b.season ?? 1;
      if (sa !== sb) return sa - sb;
      return (a.episode ?? a.number ?? 0) - (b.episode ?? b.number ?? 0);
    });
    const idx = sorted.findIndex((v) => v.id === activePlayback.videoId);
    return idx >= 0 && idx < sorted.length - 1 ? sorted[idx + 1] : null;
  };

  const nextEpisode = findNextEpisode();
  const hasStreamAddon = enabledAddons.some((a) => addonSupportsResource(a.manifest, 'stream'));
  const isSaved = activeMeta ? library.some((l) => l.id === activeMeta.id && l.type === activeMeta.type) : false;
  const heroStyle: HeroStylePreset =
    layoutPrefs.heroStyle === 'portrait-fade' ||
    layoutPrefs.heroStyle === 'portrait-rounded' ||
    layoutPrefs.heroStyle === 'fanned-deck'
      ? layoutPrefs.heroStyle
      : 'centered-peek';
  const heroVisibility: HeroElementVisibility = {
    showWatch: layoutPrefs.heroShowWatch ?? true,
    showSave: layoutPrefs.heroShowSave ?? true,
    showInfo: layoutPrefs.heroShowInfo ?? true,
    showDescription: layoutPrefs.heroShowDescription ?? true,
    showDots: layoutPrefs.heroShowDots ?? true,
  };
  const isItemSaved = (item: StremioMetaPreview) =>
    library.some((l) => l.id === item.id && l.type === item.type);

  const isNuvioFullHero =
    hostView === 'stremio' &&
    stremioTab === 'home' &&
    !selectedPreview &&
    Boolean(activeHero);

  const effectiveTheme: 'light' | 'dark' | 'amoled' | 'material' | 'custom' =
    layoutPrefs.themeMode === 'custom'
      ? 'custom'
      : layoutPrefs.themeMode === 'dark'
      ? 'dark'
      : layoutPrefs.themeMode === 'light'
      ? 'light'
      : layoutPrefs.themeMode === 'amoled'
      ? 'amoled'
      : layoutPrefs.themeMode === 'material'
      ? 'material'
      : (layoutPrefs.hostTheme || 'youtube') as 'light' | 'dark' | 'amoled' | 'material';

  const customBgHex = normalizeHex(layoutPrefs.customBackground, '#39394A');
  const customAccentHex = normalizeHex(layoutPrefs.customAccent, '#7C4DEE');
  const isCustomDark = isColorDarkHex(customBgHex);
  const activeFontStyle: AppFontStyle =
    layoutPrefs.fontStyle === 'geometric' || layoutPrefs.fontStyle === 'system'
      ? layoutPrefs.fontStyle
      : 'embedded';
  const activeFontFamily: AppFontFamily =
    layoutPrefs.fontFamily === 'geometric' ||
    layoutPrefs.fontFamily === 'rounded' ||
    layoutPrefs.fontFamily === 'serif' ||
    layoutPrefs.fontFamily === 'netflix' ||
    layoutPrefs.fontFamily === 'custom'
      ? layoutPrefs.fontFamily
      : 'system';
  const activeFontScale = Math.max(85, Math.min(125, layoutPrefs.fontSizeScale ?? 100));
  const activeFontWeight = Math.max(300, Math.min(700, layoutPrefs.fontWeight ?? 500));
  const activeFontScope: AppFontScope = layoutPrefs.fontScope === 'titles' ? 'titles' : 'app';
  const geometricFontStack = `'Avenir Next', 'Century Gothic', 'Plus Jakarta Sans', 'Trebuchet MS', sans-serif`;
  const roundedFontStack = `ui-rounded, 'SF Pro Rounded', 'Nunito', 'Segoe UI', system-ui, sans-serif`;
  const editorialFontStack = `Georgia, 'Times New Roman', serif`;
  const systemFontStack = `system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif`;
  const embeddedFontStack = embeddedFontMeta.available
    ? `'TubeStreamEmbedded', 'Netflix Sans', ${geometricFontStack}`
    : geometricFontStack;
  const netflixFontStack = embeddedFontMeta.available
    ? `'TubeStreamEmbedded', 'Netflix Sans', 'Helvetica Neue', 'Arial Nova', 'Segoe UI', sans-serif`
    : `'Netflix Sans', 'Helvetica Neue', 'Arial Nova', 'Segoe UI', sans-serif`;
  const resolvedFontStack =
    activeFontFamily === 'custom' && (customFontLoadedFamily || layoutPrefs.fontName)
      ? `"${customFontLoadedFamily || layoutPrefs.fontName}", ${systemFontStack}`
      : activeFontFamily === 'netflix'
      ? netflixFontStack
      : activeFontFamily === 'rounded'
      ? roundedFontStack
      : activeFontFamily === 'serif'
      ? editorialFontStack
      : activeFontFamily === 'geometric'
      ? geometricFontStack
      : activeFontStyle === 'embedded'
      ? embeddedFontStack
      : activeFontStyle === 'geometric'
      ? geometricFontStack
      : systemFontStack;

  const customThemeStyle: React.CSSProperties = {
    ...(effectiveTheme === 'custom'
      ? (() => {
          const toward = isCustomDark ? '#FFFFFF' : '#000000';
          const [tr, tg, tb] = parseHexRgb(toward);
          const [ar, ag, ab] = parseHexRgb(customAccentHex);
          return {
            ['--yt-bg' as string]: customBgHex,
            ['--yt-surface' as string]: shiftHex(customBgHex, isCustomDark ? 12 : -10),
            ['--yt-surface-2' as string]: shiftHex(customBgHex, isCustomDark ? 22 : -18),
            ['--yt-border' as string]: `rgba(${tr}, ${tg}, ${tb}, 0.11)`,
            ['--yt-text' as string]: isCustomDark ? '#F2F3F7' : '#16181C',
            ['--yt-muted' as string]: isCustomDark ? '#A9AEBD' : '#525866',
            ['--yt-accent' as string]: customAccentHex,
            ['--yt-accent-container' as string]: `rgba(${ar}, ${ag}, ${ab}, 0.2)`,
            ['--yt-on-accent-container' as string]: mixHex(customAccentHex, toward, 0.42),
          };
        })()
      : {}),
    ['--font-display' as string]: resolvedFontStack,
    ['--app-font-scale' as string]: String(activeFontScale / 100),
    ['--app-font-weight' as string]: String(activeFontWeight),
    ...(activeFontScope === 'app' ? { fontFamily: resolvedFontStack } : {}),
  };

  const isDarkPreview =
    effectiveTheme === 'custom'
      ? isCustomDark
      : effectiveTheme === 'material'
      ? typeof document !== 'undefined' && document.documentElement.classList.contains('dark')
      : effectiveTheme !== 'light' &&
        !(
          (effectiveTheme as string) === 'youtube' &&
          typeof document !== 'undefined' &&
          !document.documentElement.classList.contains('dark')
        );

  const settingsHeaderTitle = (page: SettingsPage | null): string => {
    switch (page) {
      case 'appearance':
        return 'Appearance';
      case 'home':
        return 'Home & Layout';
      case 'addons':
        return 'Addons & Sources';
      case 'cloudstream':
        return 'CloudStream';
      case 'nuvio_plugins':
        return 'Plugins';
      case 'pencarimovie':
        return 'Built-in PencariMovie';
      case 'telegram':
        return 'Telegram';
      case 'torrent':
        return 'P2P Torrents';
      case 'playback':
        return 'Playback & Player';
      case 'languages':
        return 'Audio & Subtitles';
      case 'account':
        return 'Account & Backup';
      case 'tracking':
        return 'Tracking';
      case 'data':
        return 'Data & Storage';
      case 'updates':
        return 'About & Updates';
      default:
        return 'Settings';
    }
  };

  const editableHomeRows = useMemo(() => {
    const base: Array<{
      key: string;
      title: string;
      subtitle: string;
      addonTag: string;
      addonName: string;
      isContinue?: boolean;
      isCollection?: boolean;
      collectionId?: string;
    }> = [
      {
        key: '__continue__',
        title: 'Continue watching',
        subtitle: `Unfinished and next episodes · ${progressList.length}`,
        addonTag: '__core__',
        addonName: 'Core',
        isContinue: true,
      },
    ];
    for (const col of collections) {
      if (col.showOnHome !== false && !removedHomeRows[`col:${col.id}`]) {
        base.push({
          key: `col:${col.id}`,
          title: col.name,
          subtitle: `Collection · ${col.items.length} title${col.items.length === 1 ? '' : 's'}`,
          addonTag: '__collections__',
          addonName: 'Imported collections',
          isCollection: true,
          collectionId: col.id,
        });
      }
    }
    for (const addon of enabledAddons) {
      for (const cat of addon.manifest.catalogs ?? []) {
        const key = `${addon.manifest.id}:${cat.type}:${cat.id}`;
        if (!removedHomeRows[key]) {
          base.push({
            key,
            title: cat.name || cat.id,
            subtitle: `${addon.manifest.name} · ${cat.type === 'series' ? 'Series' : 'Movies'}`,
            addonTag: addon.manifest.id,
            addonName: addon.manifest.name,
          });
        }
      }
    }
    if (homeRowOrder.length === 0) return base;
    const rank = new Map(homeRowOrder.map((k, idx) => [k, idx]));
    return [...base].sort((a, b) => {
      const ra = rank.has(a.key) ? rank.get(a.key)! : 9999;
      const rb = rank.has(b.key) ? rank.get(b.key)! : 9999;
      return ra - rb;
    });
  }, [progressList.length, collections, enabledAddons, removedHomeRows, homeRowOrder]);

  const moveHomeRow = (fromIdx: number, toIdx: number) => {
    const keys = editableHomeRows.map((r) => r.key);
    if (fromIdx < 0 || fromIdx >= keys.length) return;
    const clampedTo = Math.max(0, Math.min(keys.length - 1, toIdx));
    if (fromIdx === clampedTo) return;
    const [moved] = keys.splice(fromIdx, 1);
    keys.splice(clampedTo, 0, moved);
    setHomeRowOrder(keys);
  };

  const cacheStats = useMemo(() => {
    let catalogBytes = 0;
    let catalogFileCount = 0;
    try {
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i) || '';
        const v = localStorage.getItem(k) || '';
        if (k.includes('tubestream') || k.includes('nuvio') || k.includes('catalog')) {
          catalogBytes += (k.length + v.length) * 2;
          catalogFileCount += 1;
        }
      }
    } catch {
      // Ignore storage access errors in private mode.
    }
    const posterCount = cacheClearedAt > 0
      ? 0
      : catalogRows.reduce((acc, r) => acc + r.items.length, 0);
    const effectiveCatalogFiles = cacheClearedAt > 0 ? 0 : Math.max(catalogRows.length, catalogFileCount);
    const effectiveCatalogBytes = cacheClearedAt > 0 ? 0 : catalogBytes;
    const posterBytes = posterCount * 42 * 1024;
    const totalBytes = posterBytes + effectiveCatalogBytes;
    const totalFiles = posterCount + effectiveCatalogFiles;

    const formatParts = (bytes: number) => {
      if (bytes <= 0) return { num: '0.0', unit: 'MB', label: '0 B' };
      if (bytes < 1024) return { num: String(bytes), unit: 'B', label: `${bytes} B` };
      const kb = bytes / 1024;
      if (kb < 1024) return { num: String(Math.round(kb)), unit: 'KB', label: `${Math.round(kb)} KB` };
      const mb = kb / 1024;
      return { num: mb.toFixed(1), unit: 'MB', label: `${mb.toFixed(1)} MB` };
    };

    const totalFmt = formatParts(totalBytes);
    const posterFmt = formatParts(posterBytes);
    const catalogFmt = formatParts(effectiveCatalogBytes);

    return {
      summary: totalFmt.label,
      totalNum: totalFmt.num,
      totalUnit: totalFmt.unit,
      totalBytes,
      totalFiles,
      posterFiles: posterCount,
      posterBytes,
      posterSize: posterFmt.label,
      catalogFiles: effectiveCatalogFiles,
      catalogBytes: effectiveCatalogBytes,
      catalogSize: catalogFmt.label,
      postersPct: totalBytes > 0 ? (posterBytes / totalBytes) * 100 : 0,
      catalogPct: totalBytes > 0 ? (effectiveCatalogBytes / totalBytes) * 100 : 0,
      posters: `${posterCount} cached posters in session`,
      catalogs: `${effectiveCatalogFiles} catalog${effectiveCatalogFiles === 1 ? '' : 's'} · ${catalogFmt.label} stored`,
    };
  }, [catalogRows, cacheClearedAt]);

  const openSettingsPage = (page: SettingsPage | null) => {
    setCsActiveRepoView(null);
    setPreviewPluginActiveRepoId(null);
    setPreviewPluginQuery('');
    setSettingsPage(page);
    if (page === 'home') {
      setHomeLayoutTab('hero');
    }
    setConfirmAction(null);
    setPendingDeleteRow(null);
    setEditingRowKey(null);
    setLanguagePicker(null);
    if (bodyScrollRef.current) bodyScrollRef.current.scrollTop = 0;
  };

  const selectHeroStyle = (preset: HeroStylePreset) => {
    setLayoutPrefs((p) => ({ ...p, heroStyle: preset }));
    setHostView('stremio');
    setStremioTab('home');
    setSelectedPreview(null);
    setHeroScrollY(0);
    if (bodyScrollRef.current) bodyScrollRef.current.scrollTop = 0;
  };

  return (
    <div className="mx-auto w-full max-w-[390px] space-y-2.5">
      {/* Compact Hero Style Switcher + Element Toggles above Phone Frame */}
      <div className="space-y-1.5">
        <div className="flex items-center justify-between px-0.5">
          <span className="text-[11px] font-medium text-neutral-600 dark:text-neutral-400">
            Hero style preview
          </span>
          <span className="text-[11px] font-semibold text-neutral-900 dark:text-neutral-200">
            {HERO_STYLE_OPTIONS.find((o) => o.id === heroStyle)?.label}
          </span>
        </div>
        <div
          role="group"
          aria-label="Hero style presets"
          className="grid grid-cols-4 gap-1 p-1 rounded-xl bg-neutral-100 dark:bg-white/[0.06] border border-neutral-200 dark:border-white/10"
        >
          {HERO_STYLE_OPTIONS.map((opt) => {
            const active = heroStyle === opt.id;
            return (
              <button
                key={opt.id}
                type="button"
                aria-pressed={active}
                aria-label={`Hero preset: ${opt.label}`}
                onClick={() => selectHeroStyle(opt.id)}
                className={`h-8 px-1.5 rounded-lg text-[11px] font-medium transition-colors whitespace-nowrap truncate ${
                  active
                    ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900 shadow-sm'
                    : 'text-neutral-600 dark:text-neutral-400 hover:text-neutral-900 dark:hover:text-white'
                }`}
              >
                {opt.shortLabel}
              </button>
            );
          })}
        </div>

        {/* Per-Element Visibility Quick Toggles */}
        <div
          role="group"
          aria-label="Hero elements"
          className="flex items-center gap-1 p-1 rounded-xl bg-neutral-100 dark:bg-white/[0.06] border border-neutral-200 dark:border-white/10"
        >
          {(
            [
              { key: 'heroShowWatch', label: 'Watch', enabled: heroVisibility.showWatch, grow: 'flex-1' },
              { key: 'heroShowSave', label: 'Save', enabled: heroVisibility.showSave, grow: 'flex-1' },
              { key: 'heroShowInfo', label: 'Info', enabled: heroVisibility.showInfo, grow: 'flex-1' },
              { key: 'heroShowDescription', label: 'Description', enabled: heroVisibility.showDescription, grow: 'flex-[1.45]' },
              { key: 'heroShowDots', label: 'Dots', enabled: heroVisibility.showDots, grow: 'flex-1' },
            ] as const
          ).map((toggle) => (
            <button
              key={toggle.key}
              type="button"
              aria-pressed={toggle.enabled}
              aria-label={`Toggle hero ${toggle.label}`}
              onClick={() =>
                setLayoutPrefs((p) => ({
                  ...p,
                  [toggle.key]: !(p[toggle.key] ?? true),
                }))
              }
              className={`${toggle.grow} min-w-0 h-7 px-1.5 rounded-lg text-[10.5px] font-medium transition-colors flex items-center justify-center gap-1 whitespace-nowrap ${
                toggle.enabled
                  ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900 shadow-sm'
                  : 'text-neutral-500 dark:text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200 line-through decoration-neutral-400/70'
              }`}
            >
              <span
                aria-hidden="true"
                className={`h-1.5 w-1.5 rounded-full shrink-0 ${
                  toggle.enabled ? 'bg-emerald-400 dark:bg-emerald-600' : 'bg-neutral-400/50'
                }`}
              />
              <span>{toggle.label}</span>
            </button>
          ))}
        </div>
      </div>

      <div
        data-yt-theme={effectiveTheme}
        style={customThemeStyle}
        className="relative mx-auto w-full max-w-[390px] rounded-[36px] border-[8px] border-neutral-900 dark:border-[#242424] bg-[var(--yt-bg)] text-[var(--yt-text)] shadow-2xl overflow-hidden flex flex-col h-[780px] transition-colors"
      >
      {/* Android 12 Status Bar */}
      <div
        className={`h-7 px-5 flex items-center justify-between text-[11px] font-medium shrink-0 tabular-nums z-30 transition-colors duration-200 ${
          isNuvioFullHero && heroScrollY < 180
            ? 'absolute top-0 inset-x-0 bg-gradient-to-b from-black/68 to-transparent text-white'
            : isNuvioFullHero
            ? 'absolute top-0 inset-x-0 bg-[var(--yt-bg)]/95 backdrop-blur-md text-[var(--yt-muted)]'
            : 'bg-[var(--yt-bg)] text-[var(--yt-muted)]'
        }`}
      >
        <span>9:41</span>
        <div
          className="h-3 w-3 rounded-full bg-neutral-900 dark:bg-neutral-700"
          aria-hidden="true"
        />
        <span>5G · 88%</span>
      </div>

      {/* Main Viewport */}
      <div className="relative flex-1 flex flex-col min-h-0 bg-[var(--yt-bg)]">
        {/* TOP HEADER — YouTube Header when on YouTube, Floating Nuvio Bar when on Hero Home */}
        {hostView !== 'stremio' ? (
          <div className="h-12 px-3 flex items-center justify-between gap-2 border-b border-[var(--yt-border)] bg-[var(--yt-bg)] shrink-0">
            <div className="flex items-center gap-2 min-w-0">
              {patchConfig.placement === 'logo-slot' && hostView !== 'youtube-you' ? (
                <button
                  onClick={() => {
                    setHostView('stremio');
                    setStremioTab('home');
                    setSelectedPreview(null);
                  }}
                  aria-label="Open TubeStream"
                  className="flex items-center gap-2 min-w-0 cursor-pointer"
                >
                  <div className="h-5 w-7 rounded-[5px] bg-[var(--yt-accent)] flex items-center justify-center shrink-0">
                    <Play className="h-3 w-3 fill-white text-white ml-0.5" />
                  </div>
                  <span className="font-display text-[15px] font-bold tracking-tight truncate">
                    YouTube
                  </span>
                </button>
              ) : (
                <>
                  <div className="h-5 w-7 rounded-[5px] bg-[var(--yt-accent)] flex items-center justify-center shrink-0">
                    <Play className="h-3 w-3 fill-white text-white ml-0.5" />
                  </div>
                  <span className="font-display text-[15px] font-bold tracking-tight truncate">
                    {hostView === 'youtube-you' ? 'You' : 'YouTube'}
                  </span>
                </>
              )}
            </div>

            <div className="flex items-center gap-1 shrink-0">
              <button
                onClick={openSearchTab}
                aria-label="Search"
                className="h-9 w-9 rounded-full flex items-center justify-center hover:bg-[var(--yt-surface)] transition-[background-color,transform] duration-150 active:scale-95"
              >
                <Search className="h-4.5 w-4.5" />
              </button>
            </div>
          </div>
        ) : selectedPreview ? null : (
          <div
            className={`h-12 px-2.5 flex items-center justify-between gap-2 shrink-0 z-30 transition-colors duration-200 ${
              isNuvioFullHero && heroScrollY < 180
                ? 'absolute top-7 inset-x-0 bg-gradient-to-b from-black/52 via-black/18 to-transparent text-white'
                : isNuvioFullHero
                ? 'absolute top-7 inset-x-0 border-b border-[var(--yt-border)] bg-[var(--yt-bg)]/95 backdrop-blur-md text-[var(--yt-text)]'
                : 'border-b border-[var(--yt-border)] bg-[var(--yt-bg)]'
            }`}
          >
            <div className="flex items-center gap-1.5 min-w-0">
              <button
                onClick={() => {
                  if (stremioTab === 'library' && activeCollection) {
                    setActiveCollectionId(null);
                  } else if (stremioTab === 'search' && searchSubmitted) {
                    setSearchSubmitted(false);
                    setSearchResults([]);
                    setSearchErrors([]);
                  } else if (stremioTab === 'settings' && settingsPage === 'cloudstream' && csActiveRepoView !== null) {
                    setCsActiveRepoView(null);
                  } else if (stremioTab === 'settings' && settingsPage === 'nuvio_plugins' && previewPluginActiveRepoId) {
                    setPreviewPluginActiveRepoId(null);
                    setPreviewPluginQuery('');
                  } else if (stremioTab === 'settings' && settingsPage) {
                    openSettingsPage(null);
                  } else {
                    setHostView('youtube-home');
                  }
                }}
                aria-label={
                  (stremioTab === 'library' && activeCollection) ||
                  (stremioTab === 'search' && searchSubmitted) ||
                  (stremioTab === 'settings' && settingsPage)
                    ? 'Back'
                    : 'Back to YouTube'
                }
                className={`h-9 w-9 rounded-full flex items-center justify-center transition-[background-color,transform] duration-150 active:scale-95 shrink-0 ${
                  isNuvioFullHero
                    ? 'hover:bg-white/15'
                    : 'hover:bg-neutral-100 dark:hover:bg-white/10'
                }`}
              >
                <ArrowLeft className="h-5 w-5" />
              </button>
              <div className="min-w-0 flex flex-col">
                <span
                  className={`font-display font-bold tracking-[-0.02em] truncate leading-tight ${
                    stremioTab === 'settings' && settingsPage ? 'text-[16px]' : 'text-[19px]'
                  }`}
                >
                  {stremioTab === 'home'
                    ? 'TubeStream'
                    : stremioTab === 'search'
                    ? 'Search'
                    : stremioTab === 'telegram'
                    ? 'Telegram'
                    : stremioTab === 'library'
                    ? activeCollection
                      ? activeCollection.name
                      : 'Library'
                    : settingsPage === 'cloudstream' && csActiveRepoView !== null
                    ? csActiveRepoView === ''
                      ? 'Downloaded'
                      : csRepos.find((r) => r.id === csActiveRepoView)?.name ?? 'Repository'
                    : settingsPage === 'nuvio_plugins' && previewPluginActiveRepoId
                    ? previewPluginRepos.find((r) => r.id === previewPluginActiveRepoId)?.name ?? 'Plugins'
                    : settingsHeaderTitle(settingsPage)}
                </span>
                {stremioTab === 'settings' && settingsPage === 'cloudstream' && csActiveRepoView !== null && (
                  <span className="text-[10.5px] text-[var(--yt-muted)] truncate leading-tight mt-0.5">
                    {csActiveRepoView === '' ? 'Installed extensions' : 'CloudStream repository'}
                  </span>
                )}
                {stremioTab === 'settings' && settingsPage === 'nuvio_plugins' && previewPluginActiveRepoId && (
                  <span className="text-[10.5px] text-[var(--yt-muted)] truncate leading-tight mt-0.5">
                    {previewPluginRepos.find((r) => r.id === previewPluginActiveRepoId)?.count ?? ''}
                  </span>
                )}
              </div>
              {stremioTab === 'settings' && settingsPage === 'appearance' && (
                <button
                  type="button"
                  onClick={() => setShowResetNavModal(true)}
                  title="Reset Navigation Bar"
                  className="ml-auto shrink-0 inline-flex items-center gap-1 px-2.5 py-1 rounded-full border border-[var(--yt-border)] bg-[var(--yt-surface)] hover:bg-white/[0.08] text-[11px] font-semibold text-[var(--yt-muted)] hover:text-[var(--yt-text)] transition-colors"
                >
                  <RotateCcw className="h-3 w-3" />
                  Reset
                </button>
              )}
              {stremioTab === 'settings' && settingsPage === 'home' && (() => {
                const onCount = editableHomeRows.filter(
                  (r) => !hiddenHomeRows[r.key] && !addonsOffHome[r.addonTag]
                ).length;
                return (
                  <span className="ml-auto shrink-0 inline-flex items-center px-2.5 py-1 rounded-full border border-[var(--yt-border)] bg-[var(--yt-surface)] text-[10.5px] font-mono font-semibold text-[var(--yt-muted)] tabular-nums">
                    {onCount}/{editableHomeRows.length} ON
                  </span>
                );
              })()}
            </div>
          </div>
        )}

        {/* Pull-to-refresh floating indicator */}
        {ptrEnabled && (ptrPullPx > 4 || ptrRefreshing) && (
          <div
            aria-hidden="true"
            className="pointer-events-none absolute top-14 left-1/2 -translate-x-1/2 z-40 h-9 w-9 rounded-full bg-[var(--yt-surface)] border border-[var(--yt-border)] shadow-lg flex items-center justify-center transition-transform duration-150"
            style={{
              transform: `translate(-50%, ${ptrRefreshing ? 8 : Math.min(44, ptrPullPx - 30)}px)`,
              opacity: ptrRefreshing ? 1 : Math.min(1, ptrPullPx / 32),
            }}
          >
            <RefreshCw
              className={`h-4 w-4 ${
                ptrRefreshing
                  ? 'animate-spin text-[var(--yt-accent)]'
                  : ptrPullPx >= 52
                  ? 'text-[var(--yt-accent)]'
                  : 'text-[var(--yt-muted)]'
              }`}
              style={!ptrRefreshing ? { transform: `rotate(${ptrPullPx * 4}deg)` } : undefined}
            />
          </div>
        )}

        {/* CONTENT BODY */}
        <div
          ref={bodyScrollRef}
          onTouchStart={handlePtrTouchStart}
          onTouchMove={handlePtrTouchMove}
          onTouchEnd={handlePtrTouchEnd}
          onTouchCancel={handlePtrTouchEnd}
          onScroll={handleBodyScroll}
          className={`flex-1 min-h-0 ${
            hostView === 'stremio' && selectedPreview
              ? 'overflow-hidden'
              : `overflow-y-auto thin-scrollbar ${
                  hostView === 'stremio' ? (navNarrow ? 'pb-20' : 'pb-24') : ''
                }`
          }`}
        >
          {/* YOUTUBE HOME (Shows where the Nuvio button lives before tapping it) */}
          {hostView === 'youtube-home' && (
            <div className="p-4 space-y-4">
              <div className="rounded-xl bg-[var(--yt-surface)] p-4 space-y-2.5">
                <p className="text-sm font-semibold">
                  Tap the top-left YouTube logo
                </p>
                <p className="text-xs text-[var(--yt-muted)] leading-relaxed">
                  Zero visual changes — keeps YouTube, Premium, or any custom Morphe logo untouched. Tapping it opens TubeStream directly.
                </p>
                <button
                  onClick={() => {
                    setHostView('stremio');
                    setStremioTab('home');
                  }}
                  className="h-9 px-3.5 rounded-lg bg-[var(--yt-accent)] hover:opacity-90 text-white text-xs font-medium inline-flex items-center gap-1.5 transition-[background-color,opacity]"
                >
                  Open TubeStream Home
                  <ChevronRight className="h-3.5 w-3.5" />
                </button>
              </div>
              <div className="space-y-3 opacity-60">
                {[1, 2, 3].map((i) => (
                  <div key={i} className="space-y-2">
                    <div className="aspect-video rounded-xl bg-[var(--yt-surface)]" />
                    <div className="flex gap-2.5">
                      <div className="h-8 w-8 rounded-full bg-[var(--yt-surface)] shrink-0" />
                      <div className="space-y-1.5 flex-1">
                        <div className="h-3 w-4/5 rounded bg-[var(--yt-surface)]" />
                        <div className="h-2.5 w-1/2 rounded bg-[var(--yt-surface)]" />
                      </div>
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* YOUTUBE "YOU" TAB (Alternative Entry Point) */}
          {hostView === 'youtube-you' && (
            <div className="p-4 space-y-3">
              <p className="text-xs font-medium text-[var(--yt-muted)]">
                Library & Patched Entries
              </p>
              <button
                onClick={() => {
                  setHostView('stremio');
                  setStremioTab('home');
                  setSelectedPreview(null);
                }}
                className="w-full p-3.5 rounded-xl bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] flex items-center justify-between transition-colors text-left"
              >
                <div className="flex items-center gap-3">
                  <div className="h-9 w-9 rounded-lg bg-[var(--yt-accent)] text-white flex items-center justify-center">
                    <Puzzle className="h-4.5 w-4.5" />
                  </div>
                  <div>
                    <p className="text-sm font-semibold">TubeStream</p>
                    <p className="text-[11px] text-[var(--yt-muted)] tabular-nums">
                      {addons.length} addon{addons.length === 1 ? '' : 's'} · {library.length} saved
                    </p>
                  </div>
                </div>
                <ChevronRight className="h-4 w-4 text-neutral-400" />
              </button>
              <p className="text-[11px] text-[var(--yt-muted)] leading-relaxed pt-1">
                In the “You Menu” placement strategy, the patch never modifies YouTube’s bottom navigation bar or top toolbar.
              </p>
            </div>
          )}

          {/* NUVIOMOBILE-ENHANCED HOME / STREMIO SECTION */}
          {hostView === 'stremio' && !selectedPreview && (
            <div className="pb-4">
              {/* HOME TAB — Cinema Contrast streaming homepage */}
              {stremioTab === 'home' && (
                <div>
                  {/* HERO SECTION PRESETS — Switchable across the 4 demos */}
                  {heroItems.length > 0 && (
                    <HeroSectionPresets
                      heroStyle={heroStyle}
                      items={heroItems}
                      heroIndex={heroIndex}
                      onSelectIndex={setHeroIndex}
                      heroScrollY={heroScrollY}
                      isDarkPreview={isDarkPreview}
                      visibility={heroVisibility}
                      isItemSaved={isItemSaved}
                      onWatch={(item) => openDetails(item, true)}
                      onToggleSave={(item) => toggleSaved(item)}
                      onInfo={(item) => openDetails(item, false)}
                      autoRotate={layoutPrefs.autoRotateHero ?? true}
                      slideDurationMs={5200}
                    />
                  )}

                  {/* Downstream rows sit flush inside the fade (or right beneath Portrait Rounded's curved card edge) */}
                  <div
                    data-hero-shelves="true"
                    className={`relative z-20 space-y-2.5 ${
                      heroItems.length > 0
                        ? heroStyle === 'portrait-fade'
                          ? '-mt-5'
                          : heroStyle === 'portrait-rounded'
                          ? 'mt-1'
                          : '-mt-1.5'
                        : ''
                    }`}
                  >
                  {/* Offline / Stale cache notice banner */}
                  {isStaleCache && addons.length > 0 && (
                    <div className="mx-3.5 px-3 py-2 rounded-lg bg-amber-500/10 border border-amber-500/25 text-amber-300 text-[11px] flex items-center justify-between gap-2">
                      <span className="flex items-center gap-1.5 min-w-0">
                        <WifiOff className="h-3.5 w-3.5 shrink-0" />
                        <span className="truncate">Offline — showing cached catalogs</span>
                      </span>
                      <button
                        onClick={() => setCatalogRefreshNonce((n) => n + 1)}
                        className="font-semibold underline underline-offset-2 shrink-0"
                      >
                        Retry
                      </button>
                    </div>
                  )}

                  {/* Android-matched empty onboarding screen (when no addons are connected yet) */}
                  {addons.length === 0 && (
                    <div className="px-3 pt-1 space-y-3">
                      <div
                        className="rounded-[16px] border border-[var(--yt-border)] p-[18px] space-y-3"
                        style={{
                          background: isDarkPreview
                            ? 'linear-gradient(180deg, #241116 0%, var(--yt-surface) 100%)'
                            : 'linear-gradient(180deg, #FFF1F3 0%, var(--yt-surface) 100%)',
                        }}
                      >
                        <p className="text-[11px] font-bold tracking-[0.12em] uppercase text-[var(--yt-accent)]">
                          TubeStream
                        </p>
                        <h2 className="font-display text-[20px] font-bold leading-tight tracking-[-0.02em]">
                          Connect your first addon
                        </h2>
                        <p className="text-[12.5px] text-[var(--yt-muted)] leading-relaxed">
                          Load Cinemeta for instant movie &amp; series catalogs, or paste your own manifest.json link in Settings to browse and stream direct HTTP/debrid links.
                        </p>
                        <div className="flex items-center gap-2 pt-1">
                          <button
                            type="button"
                            onClick={() => installAddon(PUBLIC_SUGGESTED_ADDONS[0].url)}
                            disabled={installingAddon}
                            className="m3-pill flex-[1.15] h-10 rounded-[10px] bg-[var(--yt-accent)] hover:opacity-90 text-white text-[12px] font-semibold inline-flex items-center justify-center gap-1.5 disabled:opacity-70"
                          >
                            {installingAddon ? (
                              <Loader2 className="h-3.5 w-3.5 animate-spin" />
                            ) : (
                              <Play className="h-3.5 w-3.5 fill-current" />
                            )}
                            Load Cinemeta
                          </button>
                          <button
                            type="button"
                            onClick={() => setStremioTab('settings')}
                            className="m3-pill flex-1 h-10 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] hover:bg-[var(--yt-surface-2)] text-[12px] font-semibold"
                          >
                            Open Settings
                          </button>
                        </div>
                        {addonInstallError && (
                          <p className="text-[11px] text-[#FF5B63]">{addonInstallError}</p>
                        )}
                      </div>

                      <SettingsCard className="p-3 space-y-1">
                        <p className="text-[13px] font-bold pb-1.5">Quick setup checklist</p>
                        {[
                          {
                            num: '1',
                            done: addons.length > 0,
                            title: 'Add a source addon',
                            sub: addons.length > 0 ? `${addons.length} installed` : 'Tap to install or paste a manifest.json URL',
                            onClick: () => {
                              setStremioTab('settings');
                              openSettingsPage('addons');
                            },
                          },
                          {
                            num: '2',
                            done: previewGoogleConnected,
                            title: 'Sign in for cloud backup',
                            sub: previewGoogleConnected
                              ? 'Google Drive auto-restore ready'
                              : 'Optional — keeps your setup across reinstalls',
                            onClick: () => {
                              setStremioTab('settings');
                              openSettingsPage('account');
                            },
                          },
                          {
                            num: '3',
                            done: previewTraktConnected || previewSimklConnected,
                            title: 'Connect Trakt or SIMKL',
                            sub:
                              previewTraktConnected || previewSimklConnected
                                ? [previewTraktConnected && 'Trakt', previewSimklConnected && 'SIMKL']
                                    .filter(Boolean)
                                    .join(' · ')
                                : 'Optional — sync watch progress & ratings',
                            onClick: () => {
                              setStremioTab('settings');
                              openSettingsPage('tracking');
                            },
                          },
                        ].map((step, idx) => (
                          <div key={step.num}>
                            {idx > 0 && <div className="h-px ml-8 bg-[var(--yt-border)]" />}
                            <button
                              type="button"
                              onClick={step.onClick}
                              className="w-full py-2.5 flex items-center gap-3 text-left active:opacity-80"
                            >
                              <span
                                className={`h-6 w-6 rounded-full shrink-0 flex items-center justify-center text-[11px] font-bold ${
                                  step.done
                                    ? 'bg-emerald-500 text-white'
                                    : 'bg-[var(--yt-surface-2)] text-[var(--yt-muted)]'
                                }`}
                              >
                                {step.done ? <Check className="h-3.5 w-3.5" /> : step.num}
                              </span>
                              <span className="min-w-0 flex-1">
                                <span className="block text-[12.5px] font-semibold truncate">
                                  {step.title}
                                </span>
                                <span className="block text-[11px] text-[var(--yt-muted)] truncate">
                                  {step.sub}
                                </span>
                              </span>
                              <ChevronRight className="h-4 w-4 text-[var(--yt-muted)]/75 shrink-0" />
                            </button>
                          </div>
                        ))}
                      </SettingsCard>
                    </div>
                  )}

                  {/* Quiet loading state */}
                  {addons.length > 0 && visibleCatalogRows.length === 0 && anyCatalogLoading && (
                    <div className="px-4 py-10 flex items-center justify-center gap-2 text-xs text-[var(--yt-muted)]">
                      <Loader2 className="h-3.5 w-3.5 animate-spin text-[var(--yt-accent)]" />
                      <span>Loading catalogs...</span>
                    </div>
                  )}

                  {/* Uniform minimal live catalog shelves */}
                  {visibleCatalogRows.map((row) => {
                    const useGrid = layoutPrefs.shelfRows >= 2;
                    const visibleItems = useGrid
                      ? row.items.slice(0, layoutPrefs.shelfRows * 3)
                      : row.items;
                    return (
                      <div key={row.key} data-catalog-row="true" className="space-y-1.5">
                        <div className="px-3.5 pt-1 pb-0.5 flex items-center gap-2">
                          <h3 className="flex-1 min-w-0 text-[13.5px] font-bold tracking-[-0.015em] truncate">
                            {row.title}
                          </h3>
                          <span
                            aria-hidden="true"
                            className="h-6 w-6 rounded-full bg-[var(--yt-surface)] text-[var(--yt-muted)] flex items-center justify-center shrink-0"
                          >
                            <ChevronRight className="h-3.5 w-3.5" />
                          </span>
                        </div>

                        {row.error ? (
                          <div className="mx-3.5 p-2.5 rounded-[10px] bg-[var(--yt-surface)] text-[11px] text-[#FF4E45] flex items-center justify-between gap-2">
                            <span className="flex items-start gap-2 min-w-0">
                              <AlertCircle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                              <span className="truncate">{row.error}</span>
                            </span>
                            <button
                              onClick={() => retryCatalogRow(row.key)}
                              className="px-2.5 py-1 rounded-[8px] bg-[var(--yt-surface-2)] text-[var(--yt-text)] font-medium shrink-0 hover:bg-white/15 active:scale-95 transition-transform duration-150"
                            >
                              Retry
                            </button>
                          </div>
                        ) : useGrid ? (
                          <div className="grid grid-cols-3 gap-2 px-3.5">
                            {visibleItems.map((item) => {
                              const resolvedPoster = resolveCustomPosterUrl(layoutPrefs.customPosterUrl, item);
                              const inLib = showInLibBadge && libraryIdSet.has(item.id);
                              const showBackdropLogo = posterMetrics.landscape && Boolean(layoutPrefs.alwaysBackdropLogo) && Boolean(item.background);
                              return (
                                <button
                                  key={`${item.type}:${item.id}`}
                                  onClick={() => openDetails(item)}
                                  className="text-left space-y-1 group active:scale-[0.97] transition-transform duration-150"
                                >
                                  <div
                                    className={`relative m3-poster ${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                    style={posterRadiusStyle}
                                  >
                                    <PosterImage
                                      src={showBackdropLogo ? item.background : resolvedPoster}
                                      alt={item.name}
                                      className="w-full h-full group-hover:scale-[1.03] transition-transform duration-150"
                                    />
                                    {posterSheenOverlayStyle && (
                                      <div aria-hidden="true" className="pointer-events-none absolute inset-0" style={posterSheenOverlayStyle} />
                                    )}
                                    {showBackdropLogo && (
                                      <div className="absolute inset-0 bg-gradient-to-t from-black/75 via-transparent to-transparent flex items-end p-1.5">
                                        <span className="font-display text-[8.5px] font-extrabold uppercase tracking-wide text-white truncate">{item.name}</span>
                                      </div>
                                    )}
                                    {inLib && (
                                      <span className="absolute top-1.5 right-1.5 px-1.5 py-0.5 rounded-full bg-[var(--yt-accent)] text-white text-[7.5px] font-bold shadow">
                                        In library
                                      </span>
                                    )}
                                  </div>
                                  {showPosterLabels && (
                                    <p className="font-display text-[11px] font-medium leading-tight truncate">{item.name}</p>
                                  )}
                                </button>
                              );
                            })}
                          </div>
                        ) : (
                          <div className="flex gap-2.5 overflow-x-auto no-scrollbar px-3.5 snap-x snap-mandatory">
                            {visibleItems.map((item) => {
                              const resolvedPoster = resolveCustomPosterUrl(layoutPrefs.customPosterUrl, item);
                              const inLib = showInLibBadge && libraryIdSet.has(item.id);
                              const showBackdropLogo = posterMetrics.landscape && Boolean(layoutPrefs.alwaysBackdropLogo) && Boolean(item.background);
                              return (
                                <button
                                  key={`${item.type}:${item.id}`}
                                  onClick={() => openDetails(item)}
                                  style={posterShelfWidthStyle}
                                  className={`${posterCardWidth} shrink-0 text-left space-y-1 group snap-start active:scale-[0.97] transition-transform duration-150`}
                                >
                                  <div
                                    className={`relative m3-poster ${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                    style={posterRadiusStyle}
                                  >
                                    <PosterImage
                                      src={showBackdropLogo ? item.background : resolvedPoster}
                                      alt={item.name}
                                      className="w-full h-full group-hover:scale-[1.03] transition-transform duration-150"
                                    />
                                    {posterSheenOverlayStyle && (
                                      <div aria-hidden="true" className="pointer-events-none absolute inset-0" style={posterSheenOverlayStyle} />
                                    )}
                                    {showBackdropLogo && (
                                      <div className="absolute inset-0 bg-gradient-to-t from-black/75 via-transparent to-transparent flex items-end p-1.5">
                                        <span className="font-display text-[8.5px] font-extrabold uppercase tracking-wide text-white truncate">{item.name}</span>
                                      </div>
                                    )}
                                    {inLib && (
                                      <span className="absolute top-1.5 right-1.5 px-1.5 py-0.5 rounded-full bg-[var(--yt-accent)] text-white text-[7.5px] font-bold shadow">
                                        In library
                                      </span>
                                    )}
                                  </div>
                                  {showPosterLabels && (
                                    <p className="font-display text-[11px] font-medium leading-tight truncate">{item.name}</p>
                                  )}
                                </button>
                              );
                            })}
                          </div>
                        )}
                      </div>
                    );
                  })}

                  {/* Pinned Nuvio Collections on Home */}
                  {collections
                    .filter((c) => c.showOnHome && c.items.length > 0)
                    .map((col) => (
                      <div key={`home-col-${col.id}`} data-catalog-row="true" className="space-y-1.5">
                        <h3 className="px-3.5 pt-1 text-[13.5px] font-bold tracking-[-0.015em] truncate">
                          {col.name}
                        </h3>
                        <div className="flex gap-2.5 overflow-x-auto no-scrollbar px-3.5 snap-x snap-mandatory">
                          {col.items.map((item) => (
                            <button
                              key={`hc-${col.id}-${item.type}:${item.id}`}
                              onClick={() =>
                                openDetails({
                                  id: item.id,
                                  type: item.type,
                                  name: item.name,
                                  poster: item.poster,
                                  year: item.year,
                                  imdbRating: item.imdbRating,
                                })
                              }
                              style={posterShelfWidthStyle}
                              className="shrink-0 text-left space-y-1 group snap-start active:scale-[0.97] transition-transform duration-150"
                            >
                              <div
                                className={`m3-poster ${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                style={posterRadiusStyle}
                              >
                                <PosterImage
                                  src={item.poster}
                                  alt={item.name}
                                  className="w-full h-full group-hover:scale-[1.03] transition-transform duration-150"
                                />
                              </div>
                              {showPosterLabels && (
                                <p className="font-display text-[11px] font-medium leading-tight truncate">{item.name}</p>
                              )}
                            </button>
                          ))}
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {/* SEARCH & ENHANCED DISCOVER TAB */}
              {stremioTab === 'search' && (
                <div className="p-3.5 space-y-3.5">
                  {!navSearchOpen && (
                  <form onSubmit={runSearch} className="flex gap-2">
                    <div className="relative flex-1">
                      <Search className="h-3.5 w-3.5 absolute left-2.5 top-1/2 -translate-y-1/2 text-[var(--yt-muted)]" />
                      <input
                        ref={searchInputRef}
                        type="text"
                        value={searchQuery}
                        onChange={(e) => {
                          setSearchQuery(e.target.value);
                          if (!e.target.value.trim()) {
                            searchRequestIdRef.current += 1;
                            setSearchLoading(false);
                            setSearchSubmitted(false);
                            setSearchResults([]);
                            setSearchErrors([]);
                          }
                        }}
                        placeholder="Search or discover below..."
                        className="w-full h-9 pl-8 pr-7 rounded-lg bg-[var(--yt-surface)] text-xs outline-none focus:ring-1 focus:ring-[var(--yt-accent)]"
                      />
                      {searchQuery && (
                        <button
                          type="button"
                          onClick={() => {
                            setSearchQuery('');
                            setSearchSubmitted(false);
                            setSearchResults([]);
                            setSearchErrors([]);
                            searchInputRef.current?.focus();
                          }}
                          aria-label="Clear search"
                          className="absolute right-2 top-1/2 -translate-y-1/2 text-[var(--yt-muted)] hover:text-[var(--yt-text)]"
                        >
                          <X className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                    <button
                      type="submit"
                      disabled={searchLoading}
                      className="h-9 px-3 rounded-lg bg-[var(--yt-accent)] hover:opacity-90 text-white text-xs font-medium shrink-0 disabled:opacity-60"
                    >
                      {searchLoading ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : 'Go'}
                    </button>
                  </form>
                  )}

                  {/* Recent searches chips */}
                  {!searchSubmitted && recentSearches.length > 0 && (
                    <div className="space-y-1.5">
                      <div className="flex items-center justify-between text-[10.5px] text-[var(--yt-muted)]">
                        <span>Recent</span>
                        <button
                          onClick={() => setRecentSearches([])}
                          className="hover:text-[var(--yt-text)]"
                        >
                          Clear
                        </button>
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {recentSearches.map((q) => (
                          <button
                            key={q}
                            onClick={() => {
                              setSearchQuery(q);
                              executeSearch(q, true);
                            }}
                            className="px-2.5 h-6.5 rounded-md bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-[10.5px] font-medium truncate max-w-[140px]"
                          >
                            {q}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {/* Search results mode */}
                  {searchSubmitted ? (
                    <div className="space-y-3">
                      <div className="flex items-center justify-between text-[11px]">
                        <span className="text-[var(--yt-muted)] tabular-nums">
                          {searchLoading
                            ? 'Searching...'
                            : `${searchResults.length} result${
                                searchResults.length === 1 ? '' : 's'
                              }`}
                        </span>
                        <button
                          onClick={() => {
                            setSearchSubmitted(false);
                            setSearchResults([]);
                            setSearchErrors([]);
                            setSearchQuery('');
                          }}
                          className="font-medium text-[var(--yt-accent)] hover:underline"
                        >
                          Back to Discover
                        </button>
                      </div>

                      {searchErrors.map((msg, i) => (
                        <p key={i} className="text-[11px] text-[#FF4E45] flex items-start gap-1.5">
                          <AlertCircle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                          <span>{msg}</span>
                        </p>
                      ))}

                      {!searchLoading && searchResults.length === 0 && (
                        <div className="text-center py-6 space-y-2.5">
                          <p className="text-xs text-[var(--yt-muted)]">
                            {searchErrors.length > 0
                              ? 'Search timed out or addons were unreachable.'
                              : 'No matching titles returned across your addons.'}
                          </p>
                          {searchErrors.length > 0 && (
                            <button
                              type="button"
                              onClick={() => executeSearch(searchQuery, true)}
                              className="h-8 px-3 rounded-lg bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-xs font-medium"
                            >
                              Retry search
                            </button>
                          )}
                        </div>
                      )}

                      <div className="grid grid-cols-3 gap-2.5">
                        {searchResults.map((item) => (
                          <button
                            key={`${item.type}:${item.id}`}
                            onClick={() => openDetails(item)}
                            className="text-left space-y-1"
                          >
                            <div
                              style={posterRadiusStyle}
                              className={`${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                            >
                              <PosterImage
                                src={item.poster}
                                alt={item.name}
                                className="w-full h-full"
                              />
                            </div>
                            {showPosterLabels && (
                              <p className="text-[11px] font-medium truncate">{item.name}</p>
                            )}
                            {(layoutPrefs.showPosterYear ?? true) && (
                              <p className="text-[10px] text-[var(--yt-muted)] truncate tabular-nums">
                                {item.type === 'series' ? 'Series' : 'Movie'}
                                {extractYear(item.releaseInfo, item.year)
                                  ? ` · ${extractYear(item.releaseInfo, item.year)}`
                                  : ''}
                              </p>
                            )}
                          </button>
                        ))}
                      </div>
                    </div>
                  ) : (
                    /* Enhanced Discover options right under the search box */
                    <div className="space-y-3">
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[12px] font-semibold tracking-tight">Discover</span>
                        <span className="text-[10.5px] text-[var(--yt-muted)] truncate tabular-nums">
                          {discoverItems.length} titles
                        </span>
                      </div>

                      {/* Type filter */}
                      <div className="flex items-center gap-1 p-0.5 rounded-lg bg-[var(--yt-surface)] overflow-x-auto no-scrollbar">
                        {availableCatalogTypes.map((opt) => (
                          <button
                            key={opt.id}
                            onClick={() => setTypeFilter(opt.id)}
                            className={`flex-1 min-w-[54px] px-2 h-7 rounded-md text-[11px] font-medium whitespace-nowrap transition-colors ${
                              typeFilter === opt.id
                                ? 'bg-[var(--yt-bg)] text-[var(--yt-text)] shadow-sm'
                                : 'text-[var(--yt-muted)]'
                            }`}
                          >
                            {opt.label}
                          </button>
                        ))}
                      </div>

                      {/* Source & Sort row */}
                      <div className="grid grid-cols-2 gap-1.5">
                        <select
                          aria-label="Filter by catalog source"
                          value={discoverSource}
                          onChange={(e) => setDiscoverSource(e.target.value)}
                          className="h-7.5 px-2 rounded-md bg-[var(--yt-surface)] text-[var(--yt-text)] text-[11px] outline-none border border-[var(--yt-border)]"
                        >
                          <option value="all">All catalogs</option>
                          {visibleCatalogRows.map((row) => (
                            <option key={row.key} value={row.key}>
                              {row.title}
                            </option>
                          ))}
                        </select>
                        <select
                          aria-label="Sort discover results"
                          value={discoverSort}
                          onChange={(e) =>
                            setDiscoverSort(e.target.value as 'featured' | 'rating' | 'year')
                          }
                          className="h-7.5 px-2 rounded-md bg-[var(--yt-surface)] text-[var(--yt-text)] text-[11px] outline-none border border-[var(--yt-border)]"
                        >
                          <option value="featured">Sort: Featured</option>
                          <option value="rating">Sort: Top rated</option>
                          <option value="year">Sort: Newest</option>
                        </select>
                      </div>

                      {/* Genre chips */}
                      {(availableGenres.length > 1 || addons.length === 0) && (
                        <div className="flex gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
                          {(addons.length === 0
                            ? ['All', 'Sci-Fi', 'Drama', 'Thriller', 'Mystery', 'Adventure']
                            : availableGenres
                          ).map((genre) => (
                            <button
                              key={genre}
                              onClick={() => setGenreFilter(genre)}
                              className={`px-2.5 h-6.5 rounded-md text-[10.5px] font-medium whitespace-nowrap shrink-0 transition-colors ${
                                genreFilter === genre
                                  ? 'bg-[var(--yt-accent)] text-white'
                                  : 'bg-[var(--yt-surface)] text-[var(--yt-text)]'
                              }`}
                            >
                              {genre}
                            </button>
                          ))}
                        </div>
                      )}

                      {/* Discover grid */}
                      <div className="grid grid-cols-3 gap-2.5">
                        {discoverItems.map((item) => (
                          <button
                            key={`disc-${item.type}:${item.id}`}
                            onClick={() =>
                              addons.length === 0
                                ? installAddon(PUBLIC_SUGGESTED_ADDONS[0].url)
                                : openDetails(item)
                            }
                            className="text-left space-y-1 group"
                          >
                            <div
                              style={posterRadiusStyle}
                              className={`${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                            >
                              <PosterImage
                                src={item.poster}
                                alt={item.name}
                                className="w-full h-full group-hover:scale-[1.03] transition-transform duration-200"
                              />
                            </div>
                            {showPosterLabels && (
                              <p className="text-[11px] font-medium truncate">{item.name}</p>
                            )}
                            {(layoutPrefs.showPosterYear ?? true) && (
                              <p className="text-[10px] text-[var(--yt-muted)] truncate tabular-nums">
                                {[
                                  extractYear(item.releaseInfo, item.year),
                                  item.imdbRating ? String(item.imdbRating) : '',
                                ]
                                  .filter(Boolean)
                                  .join(' · ')}
                              </p>
                            )}
                          </button>
                        ))}
                      </div>

                      {addons.length === 0 && (
                        <button
                          onClick={() => installAddon(PUBLIC_SUGGESTED_ADDONS[0].url)}
                          disabled={installingAddon}
                          className="w-full h-9 rounded-lg bg-[var(--yt-accent)] hover:opacity-90 text-white text-xs font-semibold inline-flex items-center justify-center gap-1.5 disabled:opacity-60"
                        >
                          {installingAddon ? (
                            <Loader2 className="h-3.5 w-3.5 animate-spin" />
                          ) : (
                            <Plus className="h-3.5 w-3.5" />
                          )}
                          Load live Cinemeta catalog
                        </button>
                      )}
                    </div>
                  )}
                </div>
              )}

              {/* TELEGRAM TAB — matches TelegramModule.renderBrowseTab */}
              {stremioTab === 'telegram' && (
                <div className="p-3.5 space-y-3">
                  {previewTgMode === 'none' ? (
                    <SettingsCard className="p-4 space-y-3">
                      <h3 className="text-[16px] font-bold tracking-[-0.02em]">Connect Telegram</h3>
                      <p className="text-[12px] text-[var(--yt-muted)] leading-relaxed">
                        Sign in with your Telegram account or Bot Token directly inside TubeStream — no external server needed. Browse your indexed channels here and get automatic matching sources inside Details.
                      </p>
                      <button
                        type="button"
                        onClick={() => {
                          setStremioTab('settings');
                          openSettingsPage('telegram');
                        }}
                        className="m3-pill w-full h-10 rounded-[10px] bg-[var(--yt-accent)] text-white text-[12.5px] font-semibold hover:opacity-90 transition-opacity"
                      >
                        Open Telegram Settings
                      </button>
                    </SettingsCard>
                  ) : (
                    <>
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                        }}
                        className="flex gap-1.5"
                      >
                        <input
                          type="text"
                          value={previewTgQuery}
                          onChange={(e) => setPreviewTgQuery(e.target.value)}
                          placeholder="Search Telegram videos…"
                          className="flex-1 h-10 px-3 rounded-[10px] bg-[var(--yt-surface)] border border-[var(--yt-border)] text-[12px] outline-none focus:ring-1 focus:ring-[var(--yt-accent)]"
                        />
                        <button
                          type="submit"
                          className="m3-pill h-10 px-4 rounded-[10px] bg-[var(--yt-accent)] text-white text-[12px] font-semibold shrink-0"
                        >
                          Search
                        </button>
                      </form>

                      {previewTgMode === 'bot' && (
                        <SettingsCard className="p-3">
                          <p className="text-[11px] leading-snug text-[#F5C518]">
                            Bot Mode: showing videos received via live updateNewMessage events while connected (historical messages cannot be fetched by bots).
                          </p>
                        </SettingsCard>
                      )}

                      <div className="flex gap-1.5 overflow-x-auto no-scrollbar">
                        {['All (0)', 'Saved Videos (0)'].map((chip, idx) => (
                          <button
                            key={chip}
                            type="button"
                            className={`h-8 px-3 rounded-full text-[11px] font-semibold whitespace-nowrap shrink-0 ${
                              idx === 0
                                ? 'bg-[var(--yt-accent)] text-white'
                                : 'bg-[var(--yt-surface)] text-[var(--yt-text)] border border-[var(--yt-border)]'
                            }`}
                          >
                            {chip}
                          </button>
                        ))}
                      </div>

                      <SettingsCard className="p-4 text-center space-y-2">
                        <Cloud className="h-6 w-6 mx-auto text-[var(--yt-muted)]" />
                        <p className="text-[13px] font-semibold">
                          {previewTgQuery.trim()
                            ? `No Telegram matches for "${previewTgQuery.trim()}"`
                            : 'No indexed videos yet'}
                        </p>
                        <p className="text-[11.5px] text-[var(--yt-muted)] leading-relaxed">
                          {previewTgMode === 'bot'
                            ? 'Forward or post videos to a channel where your bot is connected to index them live.'
                            : 'Enable channels in Telegram Settings to scan your video history automatically on Android.'}
                        </p>
                        <button
                          type="button"
                          onClick={() => {
                            setStremioTab('settings');
                            openSettingsPage('telegram');
                          }}
                          className="h-8 px-3 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-surface-2)] text-[11.5px] font-semibold"
                        >
                          Manage channels
                        </button>
                      </SettingsCard>
                    </>
                  )}
                </div>
              )}

              {/* LIBRARY TAB */}
              {stremioTab === 'library' && (
                activeCollection ? (
                  <div className="p-3.5 space-y-4">
                    <div className="flex items-center justify-between gap-2">
                      <p className="text-[11px] text-[var(--yt-muted)] tabular-nums">
                        {activeCollection.items.length} title
                        {activeCollection.items.length === 1 ? '' : 's'}
                      </p>
                      <div className="flex items-center gap-3">
                        <button
                          onClick={() => {
                            setRenamingCollection((v) => !v);
                            setRenameValue(activeCollection.name);
                          }}
                          className="text-[11px] font-medium text-[var(--yt-muted)] hover:text-[var(--yt-text)] inline-flex items-center gap-1"
                        >
                          <Pencil className="h-3 w-3" />
                          Rename
                        </button>
                        <button
                          onClick={() => deleteCollection(activeCollection.id)}
                          className="text-[11px] font-medium text-[#FF4E45] hover:underline inline-flex items-center gap-1"
                        >
                          <Trash2 className="h-3 w-3" />
                          Delete
                        </button>
                      </div>
                    </div>

                    {renamingCollection && (
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                          renameCollection(activeCollection.id, renameValue);
                        }}
                        className="flex gap-1.5"
                      >
                        <input
                          type="text"
                          autoFocus
                          value={renameValue}
                          onChange={(e) => setRenameValue(e.target.value)}
                          maxLength={40}
                          className="flex-1 h-8 px-2.5 rounded-lg bg-[var(--yt-surface)] text-[11.5px] outline-none focus:ring-1 focus:ring-[var(--yt-accent)]"
                        />
                        <button
                          type="submit"
                          disabled={!renameValue.trim()}
                          className="h-8 px-3 rounded-lg bg-[var(--yt-accent)] text-white text-[11px] font-medium disabled:opacity-50"
                        >
                          Save
                        </button>
                      </form>
                    )}

                    <label className="flex items-center justify-between gap-2 text-[11.5px] py-1.5 px-2.5 rounded-lg bg-[var(--yt-surface)] cursor-pointer">
                      <span>Show as row on Home</span>
                      <input
                        type="checkbox"
                        checked={Boolean(activeCollection.showOnHome)}
                        onChange={() => toggleCollectionHome(activeCollection.id)}
                        className="accent-[var(--yt-accent)] h-3.5 w-3.5"
                      />
                    </label>

                    {activeCollection.items.length === 0 ? (
                      <div className="py-8 text-center space-y-1">
                        <Folder className="h-5 w-5 mx-auto text-neutral-400" />
                        <p className="text-xs font-medium">Collection is empty</p>
                        <p className="text-[11px] text-[var(--yt-muted)]">
                          Open any title and tap the folder icon to add it here.
                        </p>
                      </div>
                    ) : (
                      <div className="grid grid-cols-3 gap-2.5">
                        {activeCollection.items.map((item) => (
                          <div key={`${item.type}:${item.id}`} className="relative space-y-1 group">
                            <button
                              onClick={() =>
                                openDetails({
                                  id: item.id,
                                  type: item.type,
                                  name: item.name,
                                  poster: item.poster,
                                  year: item.year,
                                  imdbRating: item.imdbRating,
                                })
                              }
                              className="w-full text-left space-y-1"
                            >
                              <div
                                className={`${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                style={posterRadiusStyle}
                              >
                                <PosterImage
                                  src={item.poster}
                                  alt={item.name}
                                  className="w-full h-full group-hover:scale-[1.03] transition-transform duration-200"
                                />
                              </div>
                              {showPosterLabels && (
                                <p className="text-[11px] font-medium truncate">{item.name}</p>
                              )}
                            </button>
                            <button
                              onClick={() => toggleItemInCollection(activeCollection.id, item)}
                              aria-label={`Remove ${item.name} from ${activeCollection.name}`}
                              className="absolute top-1 right-1 h-5 w-5 rounded-full bg-black/65 text-white flex items-center justify-center opacity-90 hover:bg-[var(--yt-accent)] transition-colors"
                            >
                              <X className="h-3 w-3" />
                            </button>
                          </div>
                        ))}
                      </div>
                    )}

                    {/* Quick add from saved library */}
                    {library.some(
                      (li) => !activeCollection.items.some((ci) => ci.id === li.id && ci.type === li.type)
                    ) && (
                      <div className="pt-3 border-t border-[var(--yt-border)] space-y-2">
                        <h4 className="text-[12px] font-semibold">Add from library</h4>
                        <div className="flex gap-2 overflow-x-auto no-scrollbar">
                          {library
                            .filter(
                              (li) =>
                                !activeCollection.items.some((ci) => ci.id === li.id && ci.type === li.type)
                            )
                            .map((li) => (
                              <button
                                key={`add-${li.type}:${li.id}`}
                                onClick={() => toggleItemInCollection(activeCollection.id, li)}
                                className="w-[74px] shrink-0 text-left space-y-1 group"
                              >
                                <div className="relative aspect-[2/3] rounded-md overflow-hidden bg-[var(--yt-surface)]">
                                  <PosterImage src={li.poster} alt={li.name} className="w-full h-full" />
                                  <div className="absolute inset-0 bg-black/30 flex items-center justify-center opacity-0 group-hover:opacity-100 transition-opacity">
                                    <Plus className="h-4 w-4 text-white" />
                                  </div>
                                </div>
                                {showPosterLabels && (
                                  <p className="text-[10px] truncate">{li.name}</p>
                                )}
                              </button>
                            ))}
                        </div>
                      </div>
                    )}
                  </div>
                ) : (
                  <div className="py-3 space-y-4">
                    {/* Android-matched 3-tab Library switcher */}
                    <div className="px-3.5">
                      <SettingsSegmentedRow
                        options={[
                          { id: 'watching', label: `Watching ${progressList.length}` },
                          { id: 'saved', label: `Saved ${library.length}` },
                          {
                            id: 'downloads',
                            label:
                              previewDownloads.length > 0
                                ? `Downloads ${previewDownloads.length}`
                                : 'Downloads',
                          },
                        ] as const}
                        value={librarySectionTab}
                        onChange={(val) => setLibrarySectionTab(val)}
                      />
                    </div>

                    {/* Top Row: Continue watching (shown in Watching tab) */}
                    {librarySectionTab === 'watching' && (
                      <div className="space-y-2">
                        <h3 className="px-3.5 text-[13.5px] font-bold tracking-[-0.015em]">
                          Continue watching
                        </h3>
                        {progressList.length === 0 && addons.length > 0 && (
                          <div className="mx-3.5 rounded-[14px] bg-[var(--yt-surface)] p-4 text-center space-y-1">
                            <PlayCircle className="h-6 w-6 mx-auto text-[var(--yt-muted)]" />
                            <p className="text-[13px] font-semibold">Nothing in progress</p>
                            <p className="text-[11px] text-[var(--yt-muted)]">
                              Titles you start watching appear here with resume timestamps.
                            </p>
                          </div>
                        )}
                        <div className="flex gap-2.5 overflow-x-auto no-scrollbar px-3.5 snap-x snap-mandatory">
                          {progressList.length > 0
                            ? progressList.map((entry) => {
                                const pct =
                                  entry.durationSec > 0
                                    ? Math.min(100, Math.round((entry.positionSec / entry.durationSec) * 100))
                                    : 10;
                                return (
                                  <div
                                    key={entry.videoId}
                                    className="relative w-[154px] shrink-0 space-y-1.5 group snap-start"
                                  >
                                    <button
                                      onClick={() =>
                                        openDetails(
                                          {
                                            id: entry.metaId,
                                            type: entry.type,
                                            name: entry.name,
                                            poster: entry.poster,
                                          },
                                          false,
                                          {
                                            fromContinueWatching: true,
                                            resumeVideoId: entry.videoId,
                                            resumeLabel: entry.episodeLabel,
                                          }
                                        )
                                      }
                                      className="w-full text-left space-y-1.5 active:scale-[0.97] transition-transform duration-150"
                                    >
                                      <div className="m3-poster relative aspect-video rounded-[10px] overflow-hidden bg-[var(--yt-surface)]">
                                        <PosterImage
                                          src={entry.poster}
                                          alt={entry.name}
                                          className="w-full h-full object-center group-hover:scale-[1.03] transition-transform duration-150"
                                        />
                                        <div className="absolute bottom-0 inset-x-0 h-[2.5px] bg-white/22">
                                          <div className="h-full bg-[var(--yt-accent)]" style={{ width: `${pct}%` }} />
                                        </div>
                                      </div>
                                      <p className="text-[11px] font-medium truncate">{entry.name}</p>
                                    </button>
                                    <button
                                      onClick={() => removeProgressEntry(entry.videoId)}
                                      aria-label={`Remove ${entry.name} from Continue Watching`}
                                      className="absolute top-1 right-1 h-5.5 w-5.5 rounded-full bg-black/72 text-white flex items-center justify-center hover:bg-[var(--yt-accent)] transition-[background-color,transform] duration-150 active:scale-90"
                                    >
                                      <X className="h-3 w-3" />
                                    </button>
                                  </div>
                                );
                              })
                            : PREVIEW_SHOWCASE_ITEMS.slice(0, 3).map((item) => (
                                <button
                                  key={`cw-${item.id}`}
                                  onClick={() => installAddon(PUBLIC_SUGGESTED_ADDONS[0].url)}
                                  className="w-[154px] shrink-0 text-left space-y-1.5 group snap-start active:scale-[0.97] transition-transform duration-150"
                                >
                                  <div className="m3-poster relative aspect-video rounded-[10px] overflow-hidden bg-[var(--yt-surface)]">
                                    <PosterImage
                                      src={item.background || item.poster}
                                      alt={item.name}
                                      className="w-full h-full object-center group-hover:scale-[1.03] transition-transform duration-150"
                                    />
                                    <div className="absolute bottom-0 inset-x-0 h-[2.5px] bg-white/22">
                                      <div
                                        className="h-full bg-[var(--yt-accent)]"
                                        style={{ width: `${item.progressPct ?? 45}%` }}
                                      />
                                    </div>
                                  </div>
                                  <p className="text-[11px] font-medium truncate">{item.name}</p>
                                </button>
                              ))}
                        </div>
                      </div>
                    )}

                    {/* Downloads tracker inside Downloads tab */}
                    {librarySectionTab === 'downloads' && (
                    <div className="px-3.5 space-y-2">
                      <div className="flex items-center justify-between gap-2">
                        <h3 className="text-[13px] font-semibold tracking-tight">Downloads</h3>
                        <button
                          type="button"
                          onClick={() =>
                            setLayoutPrefs((p) => ({
                              ...p,
                              wifiOnlyDownloads: !(p.wifiOnlyDownloads ?? true),
                            }))
                          }
                          className={`h-6 px-2.5 rounded-md text-[10.5px] font-medium border transition-colors ${
                            (layoutPrefs.wifiOnlyDownloads ?? true)
                              ? 'border-[var(--yt-accent)]/40 text-[var(--yt-accent)] bg-[var(--yt-accent)]/10'
                              : 'border-[var(--yt-border)] text-[var(--yt-muted)]'
                          }`}
                        >
                          Wi-Fi only: {(layoutPrefs.wifiOnlyDownloads ?? true) ? 'ON' : 'OFF'}
                        </button>
                      </div>
                      {previewDownloads.length === 0 ? (
                        <div className="rounded-xl bg-[var(--yt-surface)] px-3 py-2.5 text-[11px] text-[var(--yt-muted)]">
                          No downloads yet. Long-press (or right-click) any source on a Details page to save it offline.
                        </div>
                      ) : (
                        <div className="space-y-2">
                          {previewDownloads.map((dl) => (
                            <div
                              key={dl.id}
                              className="rounded-xl bg-[var(--yt-surface)] p-2.5 space-y-1.5"
                            >
                              <div className="flex items-center justify-between gap-2">
                                <p className="text-[11.5px] font-medium truncate">{dl.title}</p>
                                <span
                                  className={`text-[10px] font-semibold shrink-0 tabular-nums ${
                                    dl.status === 'completed'
                                      ? 'text-emerald-500'
                                      : 'text-[var(--yt-accent)]'
                                  }`}
                                >
                                  {dl.status === 'completed'
                                    ? 'Completed'
                                    : dl.status === 'queued'
                                    ? dl.wifiOnly
                                      ? 'Queued (Wi-Fi)'
                                      : 'Queued'
                                    : `Downloading ${dl.pct}%`}
                                </span>
                              </div>
                              <p className="text-[10.5px] text-[var(--yt-muted)] truncate">
                                {dl.quality} · {dl.addonName}
                              </p>
                              {dl.status !== 'completed' && (
                                <div className="h-1.5 rounded-full bg-[var(--yt-border)] overflow-hidden">
                                  <div
                                    className="h-full bg-[var(--yt-accent)] transition-[width] duration-150"
                                    style={{ width: `${Math.max(4, dl.pct)}%` }}
                                  />
                                </div>
                              )}
                              <div className="flex justify-end">
                                <button
                                  type="button"
                                  onClick={() =>
                                    setPreviewDownloads((prev) => prev.filter((item) => item.id !== dl.id))
                                  }
                                  className="text-[10.5px] text-[var(--yt-muted)] hover:text-[var(--yt-text)]"
                                >
                                  {dl.status === 'completed' ? 'Remove' : 'Cancel'}
                                </button>
                              </div>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                    )}

                    {/* Saved tab content: Filter chips + Collections + Saved Grid */}
                    {librarySectionTab === 'saved' && (
                    <>
                    <div className="px-3.5 flex gap-1 overflow-x-auto no-scrollbar">
                      {(
                        [
                          { id: 'suggest', label: 'Suggestions' },
                          { id: 'movies', label: 'Movies' },
                          { id: 'series', label: 'Series' },
                          { id: 'plan', label: 'Plan to watch' },
                          { id: 'finished', label: 'Finished' },
                        ] as const
                      ).map((chip) => (
                        <button
                          key={chip.id}
                          type="button"
                          onClick={() => setLibraryFilterChip(chip.id)}
                          className={`h-8 px-2.5 rounded-full text-[10.5px] font-semibold whitespace-nowrap shrink-0 transition-colors ${
                            libraryFilterChip === chip.id
                              ? 'bg-[var(--yt-accent)] text-white'
                              : 'bg-[var(--yt-surface)] text-[var(--yt-muted)] border border-[var(--yt-border)]'
                          }`}
                        >
                          {chip.label}
                        </button>
                      ))}
                    </div>

                    {/* Collections Row */}
                    <div className="space-y-2">
                      <div className="px-3.5 flex items-center justify-between gap-2">
                        <h3 className="text-[13px] font-semibold tracking-tight">Collections</h3>
                        <button
                          onClick={() => {
                            setCreatingCollection((v) => !v);
                            setNewCollectionName('');
                          }}
                          className="text-[11px] font-medium text-[var(--yt-accent)] hover:underline inline-flex items-center gap-0.5"
                        >
                          <Plus className="h-3 w-3" />
                          New
                        </button>
                      </div>

                      {creatingCollection && (
                        <form
                          onSubmit={(e) => {
                            e.preventDefault();
                            if (createCollection(newCollectionName)) {
                              setNewCollectionName('');
                              setCreatingCollection(false);
                            }
                          }}
                          className="px-3.5 flex gap-1.5"
                        >
                          <input
                            type="text"
                            autoFocus
                            value={newCollectionName}
                            onChange={(e) => setNewCollectionName(e.target.value)}
                            placeholder="Collection name"
                            maxLength={40}
                            className="flex-1 h-8 px-2.5 rounded-lg bg-[var(--yt-surface)] text-[11.5px] outline-none focus:ring-1 focus:ring-[var(--yt-accent)]"
                          />
                          <button
                            type="submit"
                            disabled={!newCollectionName.trim()}
                            className="h-8 px-3 rounded-lg bg-[var(--yt-accent)] text-white text-[11px] font-medium disabled:opacity-50"
                          >
                            Add
                          </button>
                        </form>
                      )}

                      {collections.length > 0 ? (
                        <div className="flex gap-2.5 overflow-x-auto no-scrollbar px-3.5 snap-x snap-mandatory">
                          {collections.map((col) => {
                            const cover = col.items[0]?.poster;
                            return (
                              <button
                                key={col.id}
                                onClick={() => setActiveCollectionId(col.id)}
                                className="w-[132px] shrink-0 text-left space-y-1 group snap-start"
                              >
                                <div className="relative h-[74px] rounded-lg overflow-hidden bg-[var(--yt-surface)] border border-[var(--yt-border)] flex items-center justify-center">
                                  {cover ? (
                                    <>
                                      <PosterImage
                                        src={cover}
                                        alt={col.name}
                                        className="w-full h-full object-center group-hover:scale-[1.03] transition-transform duration-200"
                                      />
                                      <div className="absolute inset-0 bg-gradient-to-t from-black/55 to-transparent" />
                                    </>
                                  ) : (
                                    <Folder className="h-5 w-5 text-neutral-400" />
                                  )}
                                  <span
                                    className={`absolute bottom-1.5 right-2 text-[10px] font-medium tabular-nums ${
                                      cover ? 'text-white/90' : 'text-[var(--yt-muted)]'
                                    }`}
                                  >
                                    {col.items.length}
                                  </span>
                                </div>
                                <p className="text-[11px] font-medium truncate">{col.name}</p>
                              </button>
                            );
                          })}
                        </div>
                      ) : addons.length === 0 ? (
                        <div className="flex gap-2.5 overflow-x-auto no-scrollbar px-3.5 snap-x snap-mandatory">
                          {[
                            { id: 'pv-watch', name: 'Watchlist', count: 2, cover: PREVIEW_SHOWCASE_ITEMS[0].poster },
                            { id: 'pv-scifi', name: 'Sci-Fi', count: 2, cover: PREVIEW_SHOWCASE_ITEMS[1].poster },
                            { id: 'pv-night', name: 'Late night', count: 1, cover: PREVIEW_SHOWCASE_ITEMS[2].poster },
                          ].map((pv) => (
                            <button
                              key={pv.id}
                              onClick={() => {
                                setCreatingCollection(true);
                                setNewCollectionName(pv.name);
                              }}
                              className="w-[132px] shrink-0 text-left space-y-1 group snap-start"
                            >
                              <div className="relative h-[74px] rounded-lg overflow-hidden bg-neutral-900 border border-[var(--yt-border)]">
                                <PosterImage
                                  src={pv.cover}
                                  alt={pv.name}
                                  className="w-full h-full object-center group-hover:scale-[1.03] transition-transform duration-200 opacity-85"
                                />
                                <div className="absolute inset-0 bg-gradient-to-t from-black/55 to-transparent" />
                                <span className="absolute bottom-1.5 right-2 text-[10px] font-medium text-white/90 tabular-nums">
                                  {pv.count}
                                </span>
                              </div>
                              <p className="text-[11px] font-medium truncate">{pv.name}</p>
                            </button>
                          ))}
                        </div>
                      ) : (
                        <p className="px-3.5 text-[11px] text-[var(--yt-muted)]">
                          No collections yet. Tap + New to group saved titles.
                        </p>
                      )}
                    </div>

                    <div className="px-3.5 space-y-3">
                      <div className="flex items-center justify-between gap-2">
                        <h3 className="text-[13px] font-semibold tracking-tight">Saved library</h3>
                        {library.length > 1 && (
                          <div className="flex items-center gap-0.5 p-0.5 rounded-md bg-[var(--yt-surface)] text-[10px] font-medium">
                            {(
                              [
                                { id: 'recent', label: 'Recent' },
                                { id: 'title', label: 'A–Z' },
                                { id: 'year', label: 'Year' },
                              ] as const
                            ).map((opt) => (
                              <button
                                key={opt.id}
                                onClick={() => setLayoutPrefs((p) => ({ ...p, librarySort: opt.id }))}
                                className={`px-1.5 py-0.5 rounded transition-colors ${
                                  (layoutPrefs.librarySort || 'recent') === opt.id
                                    ? 'bg-[var(--yt-bg)] text-[var(--yt-text)] shadow-sm'
                                    : 'text-[var(--yt-muted)]'
                                }`}
                              >
                                {opt.label}
                              </button>
                            ))}
                          </div>
                        )}
                      </div>

                      {libraryFilterChip === 'suggest' ? (
                        <div className="grid grid-cols-3 gap-2.5">
                          {(heroItems.length > 0 ? heroItems : PREVIEW_SHOWCASE_ITEMS)
                            .slice(0, 6)
                            .map((item) => (
                              <button
                                key={`sug-${item.type}:${item.id}`}
                                onClick={() =>
                                  addons.length > 0
                                    ? openDetails(item)
                                    : installAddon(PUBLIC_SUGGESTED_ADDONS[0].url)
                                }
                                className="text-left space-y-1 group"
                              >
                                <div
                                  className={`${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                  style={posterRadiusStyle}
                                >
                                  <PosterImage
                                    src={item.poster}
                                    alt={item.name}
                                    className="w-full h-full group-hover:scale-[1.03] transition-transform duration-200"
                                  />
                                </div>
                                {showPosterLabels && (
                                  <p className="text-[11px] font-medium truncate">{item.name}</p>
                                )}
                                {(layoutPrefs.showPosterYear ?? true) && (
                                  <p className="text-[10px] text-[var(--yt-muted)] truncate tabular-nums">
                                    {item.type === 'series' ? 'Series' : 'Movie'}
                                    {extractYear(item.releaseInfo, item.year)
                                      ? ` · ${extractYear(item.releaseInfo, item.year)}`
                                      : ''}
                                  </p>
                                )}
                              </button>
                            ))}
                        </div>
                      ) : filteredSavedLibrary.length === 0 ? (
                        <div className="py-8 text-center space-y-1.5">
                          <Bookmark className="h-5 w-5 mx-auto text-neutral-400" />
                          <p className="text-xs font-medium">
                            {library.length === 0
                              ? 'Your library is empty'
                              : `No ${
                                  libraryFilterChip === 'movies'
                                    ? 'movies'
                                    : libraryFilterChip === 'series'
                                    ? 'series'
                                    : libraryFilterChip === 'plan'
                                    ? 'planned titles'
                                    : 'finished titles'
                                } yet`}
                          </p>
                          <p className="text-[11px] text-[var(--yt-muted)]">
                            {library.length === 0
                              ? 'Tap the bookmark icon on any title to keep it here.'
                              : 'Try another filter chip or bookmark more titles.'}
                          </p>
                        </div>
                      ) : (
                        <div className="grid grid-cols-3 gap-2.5">
                          {filteredSavedLibrary.map((item) => (
                            <button
                              key={`${item.type}:${item.id}`}
                              onClick={() =>
                                openDetails({
                                  id: item.id,
                                  type: item.type,
                                  name: item.name,
                                  poster: item.poster,
                                  year: item.year,
                                  imdbRating: item.imdbRating,
                                })
                              }
                              className="text-left space-y-1 group"
                            >
                              <div
                                className={`${posterAspectClass} overflow-hidden bg-[var(--yt-surface)]`}
                                style={posterRadiusStyle}
                              >
                                <PosterImage
                                  src={item.poster}
                                  alt={item.name}
                                  className="w-full h-full group-hover:scale-[1.03] transition-transform duration-200"
                                />
                              </div>
                              {showPosterLabels && (
                                <p className="text-[11px] font-medium truncate">{item.name}</p>
                              )}
                              {(layoutPrefs.showPosterYear ?? true) && (
                                <p className="text-[10px] text-[var(--yt-muted)] truncate tabular-nums">
                                  {item.type === 'series' ? 'Series' : 'Movie'}
                                  {item.year ? ` · ${item.year}` : ''}
                                </p>
                              )}
                            </button>
                          ))}
                        </div>
                      )}

                      <div className="pt-2 border-t border-[var(--yt-border)] flex items-center justify-between text-[11px] text-[var(--yt-muted)]">
                        <span>Watched episodes & movies</span>
                        <span className="tabular-nums font-medium text-[var(--yt-text)]">
                          {Object.values(watchedIds).filter(Boolean).length}
                        </span>
                      </div>
                    </div>
                    </>
                    )}
                  </div>
                )
              )}

              {/* SETTINGS TAB — Android-matched Overview + 6 sub-pages */}
              {stremioTab === 'settings' && (
                <div className="p-3.5 pb-6 space-y-2.5">
                  <input
                    ref={importBackupInputRef}
                    type="file"
                    accept="application/json"
                    className="hidden"
                    onChange={handleImportBackupFile}
                  />
                  <input
                    ref={importCollectionsInputRef}
                    type="file"
                    accept="application/json"
                    className="hidden"
                    onChange={handleImportCollectionsFile}
                  />

                  {settingsNotice && (
                    <div className="px-3 py-2 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface-2)] text-[11.5px] font-medium text-[var(--yt-text)] flex items-center justify-between gap-2 shadow-lg">
                      <span className="truncate">{settingsNotice}</span>
                      {(undoRowsSnapshot || undoNavSnapshot) && (
                        <button
                          type="button"
                          onClick={undoNavSnapshot ? restoreNavSnapshot : restoreRowsSnapshot}
                          className="shrink-0 px-2.5 py-0.5 rounded-full bg-[var(--yt-accent)]/20 text-[var(--yt-accent)] text-[11px] font-bold"
                        >
                          Undo
                        </button>
                      )}
                    </div>
                  )}

                  {/* ROOT OVERVIEW (Redesigned 5-section searchable hub) */}
                  {settingsPage === null && (() => {
                    const catalogRowsOnly = editableHomeRows.filter((r) => !r.isContinue);
                    const visibleCatalogCount = catalogRowsOnly.filter(
                      (r) => !hiddenHomeRows[r.key]
                    ).length;
                    const totalCatalogCount = catalogRowsOnly.length;

                    const activePluginCount = previewPluginEnabled
                      ? previewPluginProviders.filter((p) => p.enabled).length
                      : 0;
                    const pluginBadge = !previewPluginConsent && previewPluginRepos.length > 0
                      ? 'Consent needed'
                      : activePluginCount > 0
                      ? `${activePluginCount} active`
                      : previewPluginRepos.length > 0
                      ? `${previewPluginRepos.length} ${previewPluginRepos.length === 1 ? 'repo' : 'repos'}`
                      : 'Add plugin';
                    const pluginTone: SettingsPillTone =
                      !previewPluginConsent && previewPluginRepos.length > 0
                        ? 'warn'
                        : activePluginCount > 0
                        ? 'ok'
                        : '';

                    const tgVideoCount = previewTgChannels.reduce((sum, ch) => sum + ch.videos, 0);
                    const tgModeLabel =
                      previewTgMode === 'account'
                        ? 'Account Login'
                        : previewTgMode === 'bot'
                        ? 'Bot Token'
                        : 'Account or Bot streaming';
                    const tgSubtitle =
                      previewTgMode === 'none'
                        ? 'Zero-host MTProto streaming'
                        : `${tgModeLabel} · ${tgVideoCount} ${tgVideoCount === 1 ? 'video' : 'videos'}`;
                    const tgBadge = previewTgMode === 'none' ? 'Not set up' : 'Connected';
                    const tgTone: SettingsPillTone = previewTgMode === 'none' ? '' : 'ok';

                    const trackerHasIssue = previewSimklError && previewSimklConnected;
                    const trackerConnectedAny = previewTraktConnected || previewSimklConnected;
                    const trackerBadge = trackerHasIssue
                      ? 'Check sign-in'
                      : trackerConnectedAny
                      ? [previewTraktConnected && 'Trakt', previewSimklConnected && 'SIMKL']
                          .filter(Boolean)
                          .join(' · ')
                      : 'Not connected';
                    const trackerTone: SettingsPillTone = trackerHasIssue
                      ? 'warn'
                      : trackerConnectedAny
                      ? 'ok'
                      : '';

                    const sections: Array<{
                      label: string;
                      items: Array<{
                        key: string;
                        icon: React.ComponentType<{ className?: string }>;
                        title: string;
                        subtitle: string;
                        badge?: string;
                        tone?: SettingsPillTone;
                        onClick: () => void;
                      }>;
                    }> = [
                      {
                        label: 'General',
                        items: [
                          {
                            key: 'appearance',
                            icon: Palette,
                            title: 'Appearance',
                            subtitle: `Theme, typography · ${getThemeDisplayName(
                              layoutPrefs.themeMode
                            )} · ${posterMetrics.widthLabel}`,
                            onClick: () => openSettingsPage('appearance'),
                          },
                          {
                            key: 'home',
                            icon: Home,
                            title: 'Home & Layout',
                            subtitle: 'Shelf rows, hero and catalog',
                            badge:
                              totalCatalogCount > 0
                                ? `${visibleCatalogCount}/${totalCatalogCount}`
                                : `${layoutPrefs.shelfRows} ${
                                    layoutPrefs.shelfRows === 1 ? 'row' : 'rows'
                                  }`,
                            tone: 'accent',
                            onClick: () => openSettingsPage('home'),
                          },
                        ],
                      },
                      {
                        label: 'Sources',
                        items: [
                          {
                            key: 'addons',
                            icon: Puzzle,
                            title: 'Addons & Sources',
                            subtitle: 'Install, reorder and test manifests',
                            badge: `${enabledAddons.length} active`,
                            tone: enabledAddons.length > 0 ? 'ok' : '',
                            onClick: () => openSettingsPage('addons'),
                          },
                          {
                            key: 'cloudstream',
                            icon: Cloud,
                            title: 'CloudStream',
                            subtitle: 'Repositories and extensions',
                            badge: `${enabledCsPlugins.length} installed`,
                            tone: '',
                            onClick: () => openSettingsPage('cloudstream'),
                          },
                          {
                            key: 'nuvio_plugins',
                            icon: Puzzle,
                            title: 'Plugins',
                            subtitle: 'Find streams with plugin repos',
                            badge: pluginBadge,
                            tone: pluginTone,
                            onClick: () => openSettingsPage('nuvio_plugins'),
                          },
                          {
                            key: 'pencarimovie',
                            icon: Server,
                            title: 'Built-in PencariMovie',
                            subtitle: 'Embedded local server',
                            badge: previewPencariEnabled ? 'Ready' : 'Off',
                            tone: previewPencariEnabled ? 'ok' : '',
                            onClick: () => openSettingsPage('pencarimovie'),
                          },
                          {
                            key: 'telegram',
                            icon: Send,
                            title: 'Telegram',
                            subtitle: tgSubtitle,
                            badge: tgBadge,
                            tone: tgTone,
                            onClick: () => openSettingsPage('telegram'),
                          },
                          {
                            key: 'torrent',
                            icon: Zap,
                            title: 'P2P Torrents',
                            subtitle: 'Opt-in low-buffer torrent engine',
                            badge: torrentPrefs.enabled
                              ? `On · ${torrentPrefs.cacheCapMb >= 1024 ? `${torrentPrefs.cacheCapMb === 1536 ? '1.5' : '3'} GB` : `${torrentPrefs.cacheCapMb} MB`}`
                              : 'Off',
                            tone: torrentPrefs.enabled ? 'accent' : '',
                            onClick: () => openSettingsPage('torrent'),
                          },
                        ],
                      },
                      {
                        label: 'Playback',
                        items: [
                          {
                            key: 'playback',
                            icon: PlayCircle,
                            title: 'Playback & Player',
                            subtitle: `${
                              layoutPrefs.instantPlayEnabled ? 'Instant Play · ' : ''
                            }${getStreamSortDisplayName(layoutPrefs.streamSort)} · ${
                              layoutPrefs.doubleTapSeekSec || 10
                            }s`,
                            onClick: () => openSettingsPage('playback'),
                          },
                          {
                            key: 'languages',
                            icon: Captions,
                            title: 'Audio & Subtitles',
                            subtitle: 'Languages, text size, color & position',
                            badge: getLanguageLabel(layoutPrefs.subLang),
                            tone: '',
                            onClick: () => openSettingsPage('languages'),
                          },
                        ],
                      },
                      {
                        label: 'Account & Tracking',
                        items: [
                          {
                            key: 'account',
                            icon: User,
                            title: 'Account & Backup',
                            subtitle: previewGoogleConnected
                              ? 'Google Drive app folder auto-restore'
                              : 'Sign in for Drive cloud backups',
                            badge: previewGoogleConnected ? 'Synced' : 'Not signed in',
                            tone: previewGoogleConnected ? 'ok' : '',
                            onClick: () => openSettingsPage('account'),
                          },
                          {
                            key: 'tracking',
                            icon: RefreshCw,
                            title: 'Tracking',
                            subtitle: 'Trakt & SIMKL two-way sync',
                            badge: trackerBadge,
                            tone: trackerTone,
                            onClick: () => openSettingsPage('tracking'),
                          },
                        ],
                      },
                      {
                        label: 'Storage & Updates',
                        items: [
                          {
                            key: 'data',
                            icon: HardDrive,
                            title: 'Data & Storage',
                            subtitle: 'Backup, restore & cache cleanup',
                            badge: cacheStats.summary,
                            tone: '',
                            onClick: () => openSettingsPage('data'),
                          },
                          {
                            key: 'updates',
                            icon: ArrowUpCircle,
                            title: 'About & Updates',
                            subtitle: 'GitHub Releases · SHA-256 verified',
                            badge: previewUpdateAvailable ? 'Update ready' : 'v1.0.0',
                            tone: 'accent',
                            onClick: () => openSettingsPage('updates'),
                          },
                        ],
                      },
                    ];

                    const q = settingsSearchQuery.trim().toLowerCase();
                    const filteredSections = sections
                      .map((sec) => ({
                        ...sec,
                        items: sec.items.filter(
                          (it) =>
                            !q ||
                            it.title.toLowerCase().includes(q) ||
                            it.subtitle.toLowerCase().includes(q) ||
                            (it.badge ?? '').toLowerCase().includes(q)
                        ),
                      }))
                      .filter((sec) => sec.items.length > 0);

                    return (
                      <>
                        {/* Quick Search Bar */}
                        <div className="relative mb-1">
                          <Search className="h-[15px] w-[15px] text-[var(--yt-muted)] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                          <input
                            type="search"
                            value={settingsSearchQuery}
                            onChange={(e) => setSettingsSearchQuery(e.target.value)}
                            placeholder="Search settings"
                            aria-label="Search settings"
                            className="w-full h-[40px] rounded-[14px] border border-[var(--yt-border)] pl-[38px] pr-8 text-[13px] text-[var(--yt-text)] placeholder:text-[var(--yt-muted)]/80 outline-none transition-colors focus:border-[var(--yt-accent)]/65"
                            style={{
                              backgroundColor: isDarkPreview
                                ? 'rgba(24, 24, 34, 0.56)'
                                : 'rgba(0, 0, 0, 0.04)',
                            }}
                          />
                          {settingsSearchQuery && (
                            <button
                              type="button"
                              onClick={() => setSettingsSearchQuery('')}
                              aria-label="Clear search"
                              className="absolute right-2.5 top-1/2 -translate-y-1/2 h-5 w-5 rounded-full flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] hover:bg-white/10"
                            >
                              <X className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>

                        {filteredSections.length === 0 ? (
                          <div
                            className="mt-3 rounded-[22px] border border-[var(--yt-border)] px-4 py-6 text-center text-[12.5px] text-[var(--yt-muted)]"
                            style={{
                              backgroundColor: isDarkPreview
                                ? 'rgba(69, 69, 89, 0.42)'
                                : 'var(--yt-surface)',
                            }}
                          >
                            No settings match &ldquo;{settingsSearchQuery.trim()}&rdquo;.
                          </div>
                        ) : (
                          filteredSections.map((sec, sIdx) => (
                            <div key={sec.label}>
                              <h3
                                className={`text-[11.2px] font-bold uppercase tracking-[0.06em] text-[var(--yt-muted)] px-1.5 mb-[7px] ${
                                  sIdx === 0 ? 'mt-2.5' : 'mt-4'
                                }`}
                              >
                                {sec.label}
                              </h3>
                              <div
                                className="rounded-[22px] border border-[var(--yt-border)] p-[5px]"
                                style={{
                                  background: isDarkPreview
                                    ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface-2) 78%, transparent) 0%, color-mix(in srgb, var(--yt-surface) 92%, transparent) 100%)'
                                    : 'var(--yt-surface)',
                                  boxShadow: isDarkPreview
                                    ? '0 1px 0 rgba(255, 255, 255, 0.06) inset, 0 14px 32px -18px rgba(0, 0, 0, 0.55)'
                                    : '0 4px 16px -8px rgba(0, 0, 0, 0.08)',
                                }}
                              >
                                {sec.items.map((it, idx) => (
                                  <div key={it.key}>
                                    {idx > 0 && (
                                      <div
                                        className="h-px ml-[56px] mr-3"
                                        style={{
                                          backgroundColor: isDarkPreview
                                            ? 'rgba(255, 255, 255, 0.065)'
                                            : 'var(--yt-border)',
                                        }}
                                        aria-hidden="true"
                                      />
                                    )}
                                    <SettingsNavRow
                                      icon={it.icon}
                                      title={it.title}
                                      subtitle={it.subtitle}
                                      value={it.badge}
                                      pillTone={it.tone}
                                      isDark={isDarkPreview}
                                      onClick={it.onClick}
                                    />
                                  </div>
                                ))}
                              </div>
                            </div>
                          ))
                        )}

                        <p className="text-center font-mono text-[10.5px] text-[var(--yt-muted)]/75 pt-[18px] pb-1">
                          TubeStream · v1.0.0
                        </p>
                      </>
                    );
                  })()}

                  {/* SUB-PAGE 1: APPEARANCE (Restored 4-Tab Redesign: Theme · Type · Glass · Tabs) */}
                  {settingsPage === 'appearance' && (() => {
                    const activeThemeMode = layoutPrefs.themeMode ?? 'material';
                    const activeThemeLabel =
                      activeThemeMode === 'material' ? 'Material You' : getThemeDisplayName(activeThemeMode);
                    const draftAccentSafe = /^#[0-9A-F]{6}$/.test(customAccentDraft.trim().toUpperCase())
                      ? customAccentDraft.trim().toUpperCase()
                      : customAccentHex;
                    const draftBgSafe = /^#[0-9A-F]{6}$/.test(customBgDraft.trim().toUpperCase())
                      ? customBgDraft.trim().toUpperCase()
                      : customBgHex;
                    const isDraftLightBg = !isColorDarkHex(draftBgSafe);
                    const showLibrary = !navHideLibrary;
                    const showTelegram = !navHideTelegram;
                    const showSearch = !navHideSearch;
                    const activeGlassPresetId =
                      APPEARANCE_GLASS_PRESETS.find((pr) =>
                        Object.entries(pr.patch).every(
                          ([k, v]) => layoutPrefs[k as keyof NuvioLayoutPrefs] === v
                        )
                      )?.id ?? null;

                    const isLightMode = effectiveTheme === 'light';
                    const dockAlphaMap: Record<'subtle' | 'balanced' | 'solid', number> = {
                      subtle: 0.24,
                      balanced: 0.46,
                      solid: 0.78,
                    };
                    const dockBlurMap: Record<NavBlurStrength, number> = {
                      light: 6,
                      medium: 14,
                      strong: 24,
                    };
                    const dockGlossAlpha = !navTranslucent
                      ? 0
                      : navGloss === 'off'
                      ? 0
                      : navGloss === 'soft'
                      ? 0.16
                      : 0.3;
                    const dockBg = !navTranslucent
                      ? isLightMode
                        ? '#ffffff'
                        : '#1f231b'
                      : navTintMode === 'dark'
                      ? `rgba(14, 16, 13, ${dockAlphaMap[navOpacity] + 0.14})`
                      : isLightMode
                      ? `rgba(255, 255, 255, ${Math.min(0.92, dockAlphaMap[navOpacity] + 0.16)})`
                      : `rgba(235, 240, 230, ${dockAlphaMap[navOpacity] * 0.42})`;
                    const dockBorder = !navTranslucent
                      ? isLightMode
                        ? 'rgba(0,0,0,0.12)'
                        : 'rgba(255,255,255,0.1)'
                      : navTintMode === 'dark'
                      ? 'rgba(255,255,255,0.14)'
                      : isLightMode
                      ? 'rgba(25,29,22,0.14)'
                      : 'rgba(255,255,255,0.22)';
                    const dockIconColor = !navTranslucent
                      ? isLightMode
                        ? '#20251b'
                        : '#e8ece3'
                      : navTintMode === 'dark'
                      ? '#f0f3ec'
                      : isLightMode
                      ? '#1b2016'
                      : '#f3f6ef';
                    const dockBlurCss =
                      navTranslucent && navBlur ? `blur(${dockBlurMap[navBlurStrength]}px)` : 'none';
                    const [accentR, accentG, accentB] = parseHexRgb(
                      effectiveTheme === 'custom'
                        ? customAccentHex
                        : effectiveTheme === 'dark'
                        ? '#5E84D6'
                        : effectiveTheme === 'light'
                        ? '#5B7E30'
                        : '#749B42'
                    );
                    const dockShadowCss = navGlow
                      ? `0 10px 26px -6px rgba(${accentR}, ${accentG}, ${accentB}, 0.5), 0 4px 14px rgba(0, 0, 0, 0.3)`
                      : '0 8px 20px -6px rgba(0, 0, 0, 0.38)';
                    const previewFontLabel =
                      activeFontFamily === 'custom'
                        ? customFontFileLabel || layoutPrefs.fontName || 'Custom'
                        : activeFontFamily === 'netflix'
                        ? 'Netflix'
                        : activeFontFamily === 'rounded'
                        ? 'Rounded'
                        : activeFontFamily === 'serif'
                        ? 'Editorial'
                        : activeFontFamily === 'geometric'
                        ? 'Geometric'
                        : activeFontStyle === 'embedded'
                        ? 'Embedded'
                        : 'System';

                    const previewPosters = [
                      {
                        title: 'Solstice Drift',
                        year: '2026',
                        bg: 'linear-gradient(160deg, #e07a5f 0%, #7d382b 58%, #221417 100%)',
                        shape: 'circle' as const,
                      },
                      {
                        title: 'Glass Harbor',
                        year: '2025',
                        bg: 'linear-gradient(160deg, #4b8f8c 0%, #244b57 58%, #101d24 100%)',
                        shape: 'diamond' as const,
                      },
                      {
                        title: 'Amber Station',
                        year: '2026',
                        bg: 'linear-gradient(160deg, #c9a24b 0%, #6b5322 58%, #1f190e 100%)',
                        shape: 'bar' as const,
                      },
                      {
                        title: 'Night Signal',
                        year: '2024',
                        bg: 'linear-gradient(160deg, #6b7fd7 0%, #313b73 58%, #13162b 100%)',
                        shape: 'circle' as const,
                      },
                    ];
                    const isCompactShelf = layoutPrefs.posterSize === 'compact';

                    return (
                      <div className="space-y-3 pb-4" style={{ fontFamily: resolvedFontStack }}>
                        {/* Sticky Live Preview Card */}
                        <div
                          className="sticky top-0 z-20 -mx-3.5 px-3.5 pt-0.5 pb-2 bg-[var(--yt-bg)]/95 backdrop-blur-md"
                        >
                          <div
                            className={`relative rounded-[20px] overflow-hidden border border-white/15 shadow-lg transition-all duration-300 ${
                              showAppearancePreview ? 'h-[196px]' : 'h-[74px]'
                            }`}
                            style={{
                              background: isLightMode
                                ? 'radial-gradient(circle at 18% 22%, rgba(107,148,56,0.28), transparent 55%), radial-gradient(circle at 86% 78%, rgba(88,134,110,0.22), transparent 55%), linear-gradient(155deg, #cfd9c2 0%, #e4ebda 48%, #f2f5ee 100%)'
                                : `radial-gradient(circle at 18% 22%, rgba(${accentR},${accentG},${accentB},0.34), transparent 55%), radial-gradient(circle at 86% 78%, rgba(74,114,96,0.28), transparent 55%), linear-gradient(155deg, color-mix(in srgb, var(--yt-surface-2) 88%, #0f160c) 0%, var(--yt-bg) 100%)`,
                            }}
                          >
                            {/* Preview toolbar */}
                            <div className="relative z-10 flex items-center justify-between px-2.5 pt-2 pb-1">
                              <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-black/50 backdrop-blur-md border border-white/12 text-[9.5px] font-bold tracking-[0.04em] uppercase text-[#eef2e9]">
                                <span
                                  className="h-1.5 w-1.5 rounded-full"
                                  style={{ background: 'var(--yt-accent)' }}
                                />
                                LIVE PREVIEW
                              </span>
                              <div className="flex items-center gap-1">
                                <button
                                  type="button"
                                  onClick={() => {
                                    if (!navAutoHideScroll) {
                                      showNotice('Auto-hide on scroll is OFF');
                                      return;
                                    }
                                    if (scrollSimTimerRef.current) {
                                      window.clearTimeout(scrollSimTimerRef.current);
                                    }
                                    setPreviewScrollSimHidden(true);
                                    showNotice('Scrolling down — dock hidden');
                                    scrollSimTimerRef.current = window.setTimeout(() => {
                                      setPreviewScrollSimHidden(false);
                                      showNotice('Scrolling up — dock restored');
                                    }, 1500);
                                  }}
                                  className="px-2 py-0.5 rounded-full border border-white/15 bg-black/50 hover:bg-black/70 backdrop-blur-md text-[9.5px] font-semibold text-[#eef2e9] transition-colors"
                                >
                                  Simulate scroll
                                </button>
                                <button
                                  type="button"
                                  onClick={() => setShowAppearancePreview((v) => !v)}
                                  className="px-2 py-0.5 rounded-full border border-white/15 bg-black/50 hover:bg-black/70 backdrop-blur-md text-[9.5px] font-semibold text-[#eef2e9] transition-colors"
                                >
                                  {showAppearancePreview ? 'Hide' : 'Show'}
                                </button>
                              </div>
                            </div>

                            {/* Mini Poster Shelf */}
                            <div
                              className={`relative z-[2] grid gap-1.5 px-2.5 pt-1 transition-all duration-200 ${
                                isCompactShelf ? 'grid-cols-4' : 'grid-cols-3'
                              } ${showAppearancePreview ? 'opacity-100' : 'opacity-0 pointer-events-none -translate-y-2'}`}
                            >
                              {previewPosters
                                .slice(0, isCompactShelf ? 4 : 3)
                                .map((p) => (
                                  <div key={p.title} className="flex flex-col gap-1 min-w-0">
                                    <div
                                      className="relative aspect-[2/2.35] rounded-[8px] overflow-hidden border border-white/15 shadow-md"
                                      style={{ background: p.bg }}
                                    >
                                      <div className="absolute inset-0 bg-gradient-to-b from-white/12 via-transparent to-black/45" />
                                      <div className="absolute inset-0 flex items-center justify-center">
                                        {p.shape === 'circle' && (
                                          <div className="h-7 w-7 rounded-full bg-white/22 border-[1.5px] border-white/45" />
                                        )}
                                        {p.shape === 'diamond' && (
                                          <div className="h-5 w-5 rotate-45 bg-white/20 border-[1.5px] border-white/45" />
                                        )}
                                        {p.shape === 'bar' && (
                                          <div className="w-8 h-3 rounded-full bg-white/25 border-[1.5px] border-white/40" />
                                        )}
                                      </div>
                                    </div>
                                    {(showPosterLabels || (layoutPrefs.showPosterYear ?? true)) && (
                                      <div className="px-0.5 leading-tight">
                                        {showPosterLabels && (
                                          <p
                                            className="truncate text-[var(--yt-text)]"
                                            style={{
                                              fontSize: `${9 * (activeFontScale / 100)}px`,
                                              fontWeight: Math.min(800, activeFontWeight + 150),
                                            }}
                                          >
                                            {p.title}
                                          </p>
                                        )}
                                        {(layoutPrefs.showPosterYear ?? true) && (
                                          <p
                                            className="text-[var(--yt-text)] opacity-65"
                                            style={{
                                              fontSize: `${8 * (activeFontScale / 100)}px`,
                                              fontWeight: activeFontWeight,
                                            }}
                                          >
                                            {p.year}
                                          </p>
                                        )}
                                      </div>
                                    )}
                                  </div>
                                ))}
                            </div>

                            {/* Live Floating Navigation Dock */}
                            <div
                              className={`absolute inset-x-0 bottom-2.5 z-10 flex items-center justify-center gap-2 px-2.5 transition-all duration-300 ${
                                previewScrollSimHidden ? 'translate-y-16 opacity-0' : 'translate-y-0 opacity-100'
                              }`}
                            >
                              <div
                                className={`relative inline-flex items-center rounded-full overflow-hidden max-w-full transition-all ${
                                  navNarrow ? 'px-1 py-0.5 gap-0.5' : 'p-1 gap-0.5'
                                }`}
                                style={{
                                  background: dockBg,
                                  border: `1px solid ${dockBorder}`,
                                  backdropFilter: dockBlurCss,
                                  WebkitBackdropFilter: dockBlurCss,
                                  boxShadow: dockShadowCss,
                                }}
                              >
                                {dockGlossAlpha > 0 && (
                                  <div
                                    aria-hidden="true"
                                    className="pointer-events-none absolute inset-0 rounded-full"
                                    style={{
                                      background: `linear-gradient(180deg, rgba(255,255,255,${dockGlossAlpha}) 0%, rgba(255,255,255,0.02) 48%, rgba(255,255,255,0.06) 100%)`,
                                    }}
                                  />
                                )}
                                {(
                                  [
                                    { id: 'home' as const, label: 'Home', show: true },
                                    { id: 'library' as const, label: 'Library', show: showLibrary },
                                    { id: 'telegram' as const, label: 'Telegram', show: showTelegram },
                                    { id: 'settings' as const, label: 'Settings', show: true },
                                  ]
                                )
                                  .filter((t) => t.show)
                                  .map((tab) => {
                                    const isAct = previewDockTab === tab.id;
                                    const showLbl =
                                      navLabelMode === 'show' || (navLabelMode === 'active' && isAct);
                                    return (
                                      <button
                                        key={tab.id}
                                        type="button"
                                        onClick={() => setPreviewDockTab(tab.id)}
                                        className={`relative z-[2] inline-flex items-center gap-1 rounded-full whitespace-nowrap transition-all ${
                                          navMotion ? 'active:scale-[0.88]' : ''
                                        } ${navNarrow ? 'px-2 py-1 text-[9.5px]' : 'px-2.5 py-1.5 text-[10px]'}`}
                                        style={{
                                          color: isAct
                                            ? navPillStyle === 'accent'
                                              ? '#ffffff'
                                              : isLightMode && navTintMode !== 'dark' && navTranslucent
                                              ? '#161a12'
                                              : '#ffffff'
                                            : dockIconColor,
                                          background: isAct
                                            ? navPillStyle === 'accent'
                                              ? 'var(--yt-accent)'
                                              : 'rgba(255,255,255,0.2)'
                                            : 'transparent',
                                          boxShadow: isAct
                                            ? navGlow
                                              ? `inset 0 1px 0 rgba(255,255,255,0.35), 0 0 14px rgba(${accentR},${accentG},${accentB},0.58)`
                                              : navPillStyle === 'glass'
                                              ? 'inset 0 1px 0 rgba(255,255,255,0.35)'
                                              : 'none'
                                            : 'none',
                                          fontWeight: Math.min(800, activeFontWeight + 150),
                                        }}
                                      >
                                        {tab.id === 'home' && <Home className="h-3.5 w-3.5 shrink-0" />}
                                        {tab.id === 'library' && <Bookmark className="h-3.5 w-3.5 shrink-0" />}
                                        {tab.id === 'telegram' && (
                                          <svg
                                            viewBox="0 0 24 24"
                                            fill="none"
                                            stroke="currentColor"
                                            strokeWidth="2"
                                            strokeLinecap="round"
                                            strokeLinejoin="round"
                                            className="h-3.5 w-3.5 shrink-0"
                                          >
                                            <path d="M22 2L11 13" />
                                            <path d="M22 2l-7 20-4-9-9-4 20-7z" />
                                          </svg>
                                        )}
                                        {tab.id === 'settings' && <Settings className="h-3.5 w-3.5 shrink-0" />}
                                        {showLbl && <span>{tab.label}</span>}
                                      </button>
                                    );
                                  })}
                              </div>
                              {showSearch && (
                                <button
                                  type="button"
                                  aria-label="Search preview"
                                  onClick={() => showNotice('Search preview tapped')}
                                  className={`relative rounded-full grid place-items-center shrink-0 overflow-hidden transition-all ${
                                    navMotion ? 'active:scale-[0.88]' : ''
                                  } ${navNarrow ? 'h-8 w-8' : 'h-9 w-9'}`}
                                  style={{
                                    background: dockBg,
                                    border: `1px solid ${dockBorder}`,
                                    backdropFilter: dockBlurCss,
                                    WebkitBackdropFilter: dockBlurCss,
                                    boxShadow: dockShadowCss,
                                    color: dockIconColor,
                                  }}
                                >
                                  {dockGlossAlpha > 0 && (
                                    <div
                                      aria-hidden="true"
                                      className="pointer-events-none absolute inset-0 rounded-full"
                                      style={{
                                        background: `linear-gradient(180deg, rgba(255,255,255,${dockGlossAlpha}) 0%, transparent 55%)`,
                                      }}
                                    />
                                  )}
                                  <Search className="h-3.5 w-3.5 relative z-[2]" />
                                </button>
                              )}
                            </div>
                          </div>
                        </div>

                        {/* 4-Tab Segmented Bar: Theme | Type | Glass | Tabs */}
                        <div
                          role="tablist"
                          aria-label="Appearance categories"
                          className="grid grid-cols-4 gap-1 p-1 rounded-[14px] bg-[var(--yt-surface)] border border-[var(--yt-border)]"
                        >
                          {(
                            [
                              { id: 'theme' as const, label: 'Theme' },
                              { id: 'type' as const, label: 'Type' },
                              { id: 'glass' as const, label: 'Glass' },
                              { id: 'layout' as const, label: 'Tabs' },
                            ]
                          ).map((tab) => {
                            const active = appearanceTab === tab.id;
                            return (
                              <button
                                key={tab.id}
                                type="button"
                                role="tab"
                                aria-selected={active}
                                onClick={() => setAppearanceTab(tab.id)}
                                className={`h-8 rounded-[10px] text-[12px] font-semibold transition-all ${
                                  active
                                    ? 'bg-[var(--yt-accent)] text-white shadow-sm'
                                    : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)]'
                                }`}
                              >
                                {tab.label}
                              </button>
                            );
                          })}
                        </div>

                        {/* TAB 1: THEME */}
                        {appearanceTab === 'theme' && (
                          <div className="space-y-3">
                            <SettingsCard className="p-3.5 space-y-3">
                              <div className="flex items-center justify-between gap-2">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  Colour Theme
                                </span>
                                <span className="px-2 py-0.5 rounded-full bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] text-[10px] font-semibold">
                                  {activeThemeLabel}
                                </span>
                              </div>

                              <div className="grid grid-cols-3 gap-2">
                                {(
                                  [
                                    {
                                      id: 'auto' as const,
                                      name: 'Auto',
                                      bg: 'linear-gradient(135deg, #243832 50%, #dce6e0 50%)',
                                      dot: '#6c9684',
                                      lightBorder: false,
                                    },
                                    {
                                      id: 'dark' as const,
                                      name: 'Dark',
                                      bg: '#1b1b1f',
                                      dot: '#5e84d6',
                                      lightBorder: false,
                                    },
                                    {
                                      id: 'amoled' as const,
                                      name: 'AMOLED',
                                      bg: '#000000',
                                      dot: '#7ca34a',
                                      lightBorder: false,
                                    },
                                    {
                                      id: 'light' as const,
                                      name: 'Light',
                                      bg: '#f4f5f0',
                                      dot: '#5b7e30',
                                      lightBorder: true,
                                    },
                                    {
                                      id: 'material' as const,
                                      name: 'Material',
                                      bg: 'linear-gradient(135deg, #1d211a, #2f3b24)',
                                      dot: '#749b42',
                                      lightBorder: false,
                                    },
                                    {
                                      id: 'custom' as const,
                                      name: 'Custom',
                                      bg: 'conic-gradient(from 45deg, #749b42, #4a90e2, #d96b6b, #d9a441, #749b42)',
                                      dot: '#ffffff',
                                      lightBorder: false,
                                    },
                                  ]
                                ).map((swatch) => {
                                  const active = activeThemeMode === swatch.id;
                                  return (
                                    <button
                                      key={swatch.id}
                                      type="button"
                                      onClick={() =>
                                        setLayoutPrefs((p) => ({
                                          ...p,
                                          themeMode: swatch.id,
                                          ...(swatch.id === 'amoled'
                                            ? { hostTheme: 'amoled' }
                                            : swatch.id === 'auto'
                                            ? {}
                                            : { hostTheme: 'youtube' }),
                                        }))
                                      }
                                      className={`rounded-[14px] border-[1.5px] p-1.5 flex flex-col items-center gap-1.5 transition-all ${
                                        active
                                          ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15'
                                          : 'border-[var(--yt-border)] bg-[var(--yt-bg)]/60 hover:border-white/20'
                                      }`}
                                    >
                                      <span
                                        className={`w-full h-7 rounded-[8px] flex items-end justify-end p-1 border ${
                                          swatch.lightBorder ? 'border-black/15' : 'border-white/15'
                                        }`}
                                        style={{ background: swatch.bg }}
                                      >
                                        <span
                                          className="h-2.5 w-2.5 rounded-full border border-white/50"
                                          style={{ background: swatch.dot }}
                                        />
                                      </span>
                                      <span className="text-[11px] font-semibold">{swatch.name}</span>
                                    </button>
                                  );
                                })}
                              </div>

                              <p className="text-[11.5px] leading-snug text-[var(--yt-muted)]">
                                {APPEARANCE_THEME_DESC[activeThemeMode]}
                              </p>

                              {activeThemeMode === 'custom' && (
                                <div className="pt-2.5 border-t border-[var(--yt-border)] space-y-2.5">
                                  <div className="grid grid-cols-2 gap-2">
                                    {(
                                      [
                                        {
                                          target: 'accent' as const,
                                          label: 'Accent',
                                          role: 'Pills & glow',
                                          value: customAccentDraft,
                                          safe: draftAccentSafe,
                                          setValue: setCustomAccentDraft,
                                        },
                                        {
                                          target: 'bg' as const,
                                          label: 'Background',
                                          role: 'Base surface',
                                          value: customBgDraft,
                                          safe: draftBgSafe,
                                          setValue: setCustomBgDraft,
                                        },
                                      ]
                                    ).map((tile) => (
                                      <div
                                        key={tile.target}
                                        className="rounded-[14px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/70 p-2.5 space-y-2"
                                      >
                                        <div className="flex items-center gap-2">
                                          <button
                                            type="button"
                                            aria-label={`Pick ${tile.label.toLowerCase()} color`}
                                            onClick={() => {
                                              setColorPickerTarget(tile.target);
                                              setCpHsv(hexToHsv(tile.safe));
                                              setCpHexDraft(tile.safe);
                                            }}
                                            className="h-7 w-7 rounded-full border-2 border-white/30 shadow shrink-0 transition-transform hover:scale-105"
                                            style={{ background: tile.safe }}
                                          />
                                          <div className="min-w-0 leading-tight">
                                            <p className="text-[12px] font-bold truncate">{tile.label}</p>
                                            <p className="text-[9.5px] text-[var(--yt-muted)] truncate">
                                              {tile.role}
                                            </p>
                                          </div>
                                        </div>
                                        <input
                                          type="text"
                                          value={tile.value}
                                          maxLength={7}
                                          aria-label={`${tile.label} hex code`}
                                          onChange={(e) => {
                                            tile.setValue(e.target.value.toUpperCase());
                                            setCustomColorError(null);
                                          }}
                                          className="w-full h-7 px-2 rounded-[9px] bg-[var(--yt-surface)] border border-[var(--yt-border)] text-[11px] font-mono font-bold text-center uppercase outline-none focus:border-[var(--yt-accent)]"
                                        />
                                      </div>
                                    ))}
                                  </div>

                                  <div className="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-[11px] bg-[var(--yt-bg)]/70 border border-[var(--yt-border)]">
                                    <span className="text-[10px] font-medium text-[var(--yt-muted)]">
                                      Auto shades (Card • Text)
                                    </span>
                                    <div className="flex items-center gap-1">
                                      {[
                                        draftBgSafe,
                                        shiftHex(draftBgSafe, isDraftLightBg ? -10 : 12),
                                        shiftHex(draftBgSafe, isDraftLightBg ? -18 : 22),
                                        isDraftLightBg ? '#16181C' : '#F2F3F7',
                                      ].map((chip, i) => (
                                        <span
                                          key={`shade-${i}`}
                                          className="h-3.5 w-3.5 rounded-[4px] border border-white/20"
                                          style={{ background: chip }}
                                        />
                                      ))}
                                    </div>
                                  </div>

                                  {customColorError && (
                                    <p className="text-[11px] text-[#FF5B63]">{customColorError}</p>
                                  )}

                                  <button
                                    type="button"
                                    onClick={() => {
                                      const a = customAccentDraft.trim().toUpperCase();
                                      const b = customBgDraft.trim().toUpperCase();
                                      if (!/^#[0-9A-F]{6}$/.test(a) || !/^#[0-9A-F]{6}$/.test(b)) {
                                        setCustomColorError('Enter valid #RRGGBB hex codes');
                                        return;
                                      }
                                      setCustomColorError(null);
                                      setLayoutPrefs((p) => ({
                                        ...p,
                                        themeMode: 'custom',
                                        customAccent: a,
                                        customBackground: b,
                                      }));
                                      showNotice('Custom colors applied');
                                    }}
                                    className="w-full h-9 rounded-[12px] text-[12.5px] font-bold shadow-sm transition-all hover:brightness-110 active:scale-[0.99]"
                                    style={{
                                      background: draftAccentSafe,
                                      color: contrastTextOnHex(draftAccentSafe),
                                    }}
                                  >
                                    Apply colors
                                  </button>
                                </div>
                              )}
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-2.5">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] block">
                                Poster Shelf
                              </span>

                              <div className="space-y-1.5">
                                <div className="flex items-baseline justify-between gap-2">
                                  <p className="text-[13px] font-semibold">Poster size</p>
                                  <span className="text-[11px] text-[var(--yt-muted)]">
                                    {isCompactShelf ? '4 per row' : '3 per row'}
                                  </span>
                                </div>
                                <SettingsSegmentedRow
                                  options={[
                                    { id: 'normal', label: 'Standard' },
                                    { id: 'compact', label: 'Compact' },
                                  ] as const}
                                  value={layoutPrefs.posterSize || 'normal'}
                                  onChange={(val) =>
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      posterSize: val,
                                      posterWidthPreset: val === 'compact' ? 'compact' : 'standard',
                                    }))
                                  }
                                />
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <div>
                                <SettingsToggleRow
                                  title="Show poster titles"
                                  subtitle="Display title text under each poster"
                                  checked={showPosterLabels}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      showPosterTitles: v,
                                      hidePosterLabels: !v,
                                    }))
                                  }
                                />
                                <div className="h-px bg-[var(--yt-border)]" />
                                <SettingsToggleRow
                                  title="Show poster year"
                                  subtitle="Display release year under each poster"
                                  checked={layoutPrefs.showPosterYear ?? true}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, showPosterYear: v }))
                                  }
                                />
                              </div>
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 2: TYPE */}
                        {appearanceTab === 'type' && (
                          <div className="space-y-3">
                            <SettingsCard className="p-3.5 space-y-3">
                              <div className="flex items-center justify-between gap-2">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  Font Family
                                </span>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setCustomFontInputDraft('');
                                    setCustomFontFileLabel('');
                                    setCustomFontLoadedFamily('');
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      fontFamily: 'system',
                                      fontName: '',
                                      fontSizeScale: 100,
                                      fontWeight: 500,
                                    }));
                                    showNotice('Typography reset to defaults');
                                  }}
                                  className="text-[11px] font-semibold text-[var(--yt-accent)] hover:underline"
                                >
                                  Reset
                                </button>
                              </div>

                              <div className="grid grid-cols-3 gap-2">
                                {(
                                  [
                                    { id: 'system' as const, label: 'System', glyph: 'Aa', font: systemFontStack },
                                    { id: 'geometric' as const, label: 'Geometric', glyph: 'Aa', font: geometricFontStack },
                                    { id: 'rounded' as const, label: 'Rounded', glyph: 'Aa', font: roundedFontStack },
                                    { id: 'serif' as const, label: 'Editorial', glyph: 'Aa', font: editorialFontStack },
                                    { id: 'netflix' as const, label: 'Netflix', glyph: 'Aa', font: netflixFontStack },
                                    { id: 'custom' as const, label: 'Custom', glyph: '+', font: systemFontStack },
                                  ]
                                ).map((fc) => {
                                  const active = activeFontFamily === fc.id;
                                  return (
                                    <button
                                      key={fc.id}
                                      type="button"
                                      onClick={() =>
                                        setLayoutPrefs((p) => ({
                                          ...p,
                                          fontFamily: fc.id,
                                          ...(fc.id === 'netflix'
                                            ? { fontStyle: 'embedded' }
                                            : fc.id === 'geometric'
                                            ? { fontStyle: 'geometric' }
                                            : fc.id === 'system'
                                            ? { fontStyle: 'system' }
                                            : {}),
                                        }))
                                      }
                                      className={`rounded-[13px] border-[1.5px] py-2 px-1.5 flex flex-col items-center gap-0.5 transition-all ${
                                        active
                                          ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15'
                                          : 'border-[var(--yt-border)] bg-[var(--yt-bg)]/60 hover:border-white/20'
                                      }`}
                                    >
                                      <span
                                        className="text-[18px] leading-tight font-semibold"
                                        style={{ fontFamily: fc.font }}
                                      >
                                        {fc.glyph}
                                      </span>
                                      <span
                                        className={`text-[10.5px] font-semibold ${
                                          active ? 'text-[var(--yt-text)]' : 'text-[var(--yt-muted)]'
                                        }`}
                                      >
                                        {fc.label}
                                      </span>
                                    </button>
                                  );
                                })}
                              </div>

                              {/* Embedded font support controls preserved */}
                              <div className="pt-2 border-t border-[var(--yt-border)] space-y-2">
                                <div className="space-y-1">
                                  <p className="text-[12px] font-semibold">Font engine</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'embedded', label: 'Embedded' },
                                      { id: 'geometric', label: 'Geometric' },
                                      { id: 'system', label: 'System' },
                                    ] as const}
                                    value={activeFontStyle}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, fontStyle: val }))
                                    }
                                  />
                                </div>
                                <div className="space-y-1">
                                  <p className="text-[12px] font-semibold">Apply to</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'app', label: 'Whole app' },
                                      { id: 'titles', label: 'Titles & cards' },
                                    ] as const}
                                    value={activeFontScope}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, fontScope: val }))
                                    }
                                  />
                                </div>
                                <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug">
                                  {embeddedFontMeta.available && embeddedFontMeta.fileName
                                    ? `Active GitHub font: ${embeddedFontMeta.fileName} · Applied automatically on launch.`
                                    : 'Using geometric sans fallback until you upload a .otf or .ttf into app/src/main/assets/fonts/ on GitHub.'}
                                </p>
                              </div>

                              {activeFontFamily === 'netflix' && !embeddedFontMeta.available && (
                                <div className="px-2.5 py-2 rounded-[10px] border border-dashed border-[var(--yt-border)] bg-[var(--yt-bg)]/60 text-[11px] text-[var(--yt-muted)] leading-snug">
                                  <strong>Netflix Sans</strong> isn&apos;t pre-installed here, so it falls back to system sans. Upload the font file (.ttf/.otf/.woff2) in <strong>Custom</strong> to preview the exact typeface.
                                </div>
                              )}

                              {activeFontFamily === 'custom' && (
                                <div className="pt-2 border-t border-[var(--yt-border)] space-y-2">
                                  <p className="text-[11px] text-[var(--yt-muted)]">
                                    Enter a system font name or upload a font file (.ttf, .otf, .woff2)
                                  </p>
                                  <div className="flex gap-1.5">
                                    <input
                                      type="text"
                                      value={customFontInputDraft}
                                      onChange={(e) => setCustomFontInputDraft(e.target.value)}
                                      placeholder="e.g. Georgia, Verdana, Consolas"
                                      className="flex-1 min-w-0 h-8 px-2.5 rounded-[10px] bg-[var(--yt-bg)] border border-[var(--yt-border)] text-[12px] outline-none focus:border-[var(--yt-accent)]"
                                    />
                                    <button
                                      type="button"
                                      onClick={() => {
                                        const name = customFontInputDraft.trim();
                                        if (!name) return;
                                        setCustomFontLoadedFamily(name);
                                        setCustomFontFileLabel(name);
                                        setLayoutPrefs((p) => ({
                                          ...p,
                                          fontFamily: 'custom',
                                          fontName: name,
                                        }));
                                        showNotice(`Applied custom font "${name}"`);
                                      }}
                                      className="px-3 h-8 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-surface-2)] text-[11.5px] font-semibold"
                                    >
                                      Apply
                                    </button>
                                  </div>
                                  <input
                                    ref={fontUploadInputRef}
                                    type="file"
                                    accept=".ttf,.otf,.woff,.woff2"
                                    className="hidden"
                                    onChange={async (e) => {
                                      const file = e.target.files?.[0];
                                      if (!file) return;
                                      try {
                                        const buf = await file.arrayBuffer();
                                        const fam = `UserCustomFont_${Date.now()}`;
                                        const face = new FontFace(fam, buf);
                                        await face.load();
                                        document.fonts.add(face);
                                        setCustomFontLoadedFamily(fam);
                                        setCustomFontFileLabel(file.name.replace(/\.[^.]+$/, ''));
                                        setLayoutPrefs((p) => ({
                                          ...p,
                                          fontFamily: 'custom',
                                          fontName: file.name,
                                        }));
                                        showNotice(`Loaded "${file.name}"`);
                                      } catch {
                                        showNotice('Could not load font file');
                                      }
                                    }}
                                  />
                                  <button
                                    type="button"
                                    onClick={() => fontUploadInputRef.current?.click()}
                                    className="w-full h-9 rounded-[11px] border border-dashed border-[var(--yt-border)] bg-[var(--yt-bg)]/60 hover:border-[var(--yt-accent)] text-[11.5px] font-semibold flex items-center justify-center gap-1.5 transition-colors"
                                  >
                                    <Upload className="h-3.5 w-3.5" />
                                    Upload font file (.ttf / .otf / .woff2)
                                  </button>
                                  {customFontFileLabel && (
                                    <div className="flex items-center justify-between px-2.5 py-1.5 rounded-[8px] bg-[var(--yt-accent)]/12 text-[11px] text-[var(--yt-accent)] font-medium">
                                      <span className="truncate">{customFontFileLabel}</span>
                                      <button
                                        type="button"
                                        onClick={() => {
                                          setCustomFontFileLabel('');
                                          setCustomFontLoadedFamily('');
                                          setCustomFontInputDraft('');
                                          setLayoutPrefs((p) => ({
                                            ...p,
                                            fontFamily: 'system',
                                            fontName: '',
                                          }));
                                        }}
                                        className="font-bold hover:underline shrink-0 ml-2"
                                      >
                                        Remove
                                      </button>
                                    </div>
                                  )}
                                </div>
                              )}
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-3">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] block">
                                Size &amp; Thickness
                              </span>

                              <div className="space-y-1.5">
                                <div className="flex items-center justify-between">
                                  <span className="text-[13px] font-semibold">Font size</span>
                                  <span className="px-2 py-0.5 rounded-[7px] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-mono text-[11px] font-semibold">
                                    {activeFontScale}%
                                  </span>
                                </div>
                                <div className="flex items-center gap-2.5">
                                  <span className="text-[10px] font-semibold text-[var(--yt-muted)]">A</span>
                                  <input
                                    type="range"
                                    min={85}
                                    max={125}
                                    step={5}
                                    value={activeFontScale}
                                    aria-label="Font size percentage"
                                    onChange={(e) =>
                                      setLayoutPrefs((p) => ({
                                        ...p,
                                        fontSizeScale: Number(e.target.value),
                                      }))
                                    }
                                    className="flex-1 accent-[var(--yt-accent)] h-1.5 cursor-pointer"
                                  />
                                  <span className="text-[15px] font-semibold text-[var(--yt-muted)]">A</span>
                                </div>
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <div className="space-y-2">
                                <div className="flex items-center justify-between">
                                  <span className="text-[13px] font-semibold">Font thickness</span>
                                  <span className="px-2 py-0.5 rounded-[7px] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-mono text-[11px] font-semibold">
                                    {FONT_WEIGHT_NAMES[activeFontWeight] || 'Medium'} ({activeFontWeight})
                                  </span>
                                </div>
                                <div className="flex items-center gap-2.5">
                                  <span className="text-[11px] font-light text-[var(--yt-muted)]">Aa</span>
                                  <input
                                    type="range"
                                    min={300}
                                    max={700}
                                    step={100}
                                    value={activeFontWeight}
                                    aria-label="Font thickness weight"
                                    onChange={(e) =>
                                      setLayoutPrefs((p) => ({
                                        ...p,
                                        fontWeight: Number(e.target.value),
                                      }))
                                    }
                                    className="flex-1 accent-[var(--yt-accent)] h-1.5 cursor-pointer"
                                  />
                                  <span className="text-[11px] font-bold text-[var(--yt-muted)]">Aa</span>
                                </div>
                                <SettingsSegmentedRow
                                  options={[
                                    { id: '400', label: 'Regular' },
                                    { id: '500', label: 'Medium' },
                                    { id: '700', label: 'Bold' },
                                  ] as const}
                                  value={String(activeFontWeight) as '400' | '500' | '700'}
                                  onChange={(val) =>
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      fontWeight: Number(val),
                                    }))
                                  }
                                />
                              </div>
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-2">
                              <div className="flex items-center justify-between gap-2">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  Live Specimen
                                </span>
                                <span className="px-2 py-0.5 rounded-full bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] text-[10px] font-semibold">
                                  {previewFontLabel}
                                </span>
                              </div>
                              <div className="rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/70 p-3 space-y-1">
                                <p
                                  className="text-[var(--yt-text)] leading-snug"
                                  style={{
                                    fontFamily: resolvedFontStack,
                                    fontSize: `${15 * (activeFontScale / 100)}px`,
                                    fontWeight: Math.min(800, activeFontWeight + 150),
                                  }}
                                >
                                  Solstice Drift • 2026
                                </p>
                                <p
                                  className="text-[var(--yt-muted)] leading-relaxed"
                                  style={{
                                    fontFamily: resolvedFontStack,
                                    fontSize: `${11.5 * (activeFontScale / 100)}px`,
                                    fontWeight: activeFontWeight,
                                  }}
                                >
                                  Poster titles, settings labels, and dock text update live as you tweak font family, scale, and weight.
                                </p>
                              </div>
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 3: GLASS */}
                        {appearanceTab === 'glass' && (
                          <div className="space-y-3">
                            <SettingsCard className="p-3.5 space-y-2.5">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] block">
                                Quick Presets
                              </span>
                              <div className="grid grid-cols-4 gap-1.5">
                                {APPEARANCE_GLASS_PRESETS.map((pr) => {
                                  const active = activeGlassPresetId === pr.id;
                                  return (
                                    <button
                                      key={pr.id}
                                      type="button"
                                      onClick={() => {
                                        setLayoutPrefs((p) => ({ ...p, ...pr.patch }));
                                        showNotice(`Applied ${pr.label} preset`);
                                      }}
                                      className={`h-8 rounded-[11px] border text-[11px] font-semibold transition-all ${
                                        active
                                          ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/18 text-[var(--yt-text)]'
                                          : 'border-[var(--yt-border)] bg-[var(--yt-bg)]/60 text-[var(--yt-muted)] hover:text-[var(--yt-text)]'
                                      }`}
                                    >
                                      {pr.label}
                                    </button>
                                  );
                                })}
                              </div>
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-2.5">
                              <div className="flex items-center justify-between gap-2">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  Glass Surface
                                </span>
                                <span className="px-2 py-0.5 rounded-full bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] text-[10px] font-semibold">
                                  Android 12+
                                </span>
                              </div>

                              <SettingsToggleRow
                                title="Translucent navigation bar"
                                subtitle="Floating frosted dock; turn off for a solid bar"
                                checked={navTranslucent}
                                onChange={(v) => setLayoutPrefs((p) => ({ ...p, navTranslucent: v }))}
                              />

                              {!navTranslucent && (
                                <div className="px-2.5 py-2 rounded-[10px] border border-dashed border-[var(--yt-border)] bg-[var(--yt-bg)]/60 text-[11px] text-[var(--yt-muted)] leading-snug">
                                  Glass tint, frost opacity, blur, and gloss are disabled while using a solid opaque bar.
                                </div>
                              )}

                              <div
                                className={`pl-3 ml-0.5 border-l-2 space-y-2.5 transition-opacity ${
                                  navTranslucent
                                    ? 'border-[var(--yt-accent)]/40 opacity-100'
                                    : 'border-[var(--yt-border)] opacity-40 pointer-events-none'
                                }`}
                              >
                                <div className="space-y-1">
                                  <p className="text-[12.5px] font-semibold">Glass tint</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'auto', label: 'Auto' },
                                      { id: 'dark', label: 'Dark' },
                                    ] as const}
                                    value={navTintMode}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, navTintMode: val }))
                                    }
                                  />
                                </div>

                                <div className="space-y-1">
                                  <p className="text-[12.5px] font-semibold">Frost opacity</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'subtle', label: 'Subtle' },
                                      { id: 'balanced', label: 'Balanced' },
                                      { id: 'solid', label: 'Solid' },
                                    ] as const}
                                    value={navOpacity}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, navOpacity: val }))
                                    }
                                  />
                                </div>

                                <SettingsToggleRow
                                  title="Backdrop blur"
                                  subtitle="Real frosted blur behind the floating dock"
                                  checked={navBlur}
                                  onChange={(v) => setLayoutPrefs((p) => ({ ...p, navBlur: v }))}
                                />

                                <div
                                  className={`pl-3 ml-0.5 border-l-2 space-y-1 transition-opacity ${
                                    navTranslucent && navBlur
                                      ? 'border-[var(--yt-accent)]/40 opacity-100'
                                      : 'border-[var(--yt-border)] opacity-40 pointer-events-none'
                                  }`}
                                >
                                  <p className="text-[12.5px] font-semibold">Blur strength</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'light', label: 'Light' },
                                      { id: 'medium', label: 'Medium' },
                                      { id: 'strong', label: 'Strong' },
                                    ] as const}
                                    value={navBlurStrength}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, navBlurStrength: val }))
                                    }
                                  />
                                </div>

                                <div className="space-y-1">
                                  <p className="text-[12.5px] font-semibold">Gloss</p>
                                  <SettingsSegmentedRow
                                    options={[
                                      { id: 'off', label: 'Off' },
                                      { id: 'soft', label: 'Soft' },
                                      { id: 'strong', label: 'Strong' },
                                    ] as const}
                                    value={navGloss}
                                    onChange={(val) =>
                                      setLayoutPrefs((p) => ({ ...p, navGloss: val }))
                                    }
                                  />
                                </div>
                              </div>
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-2.5">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] block">
                                Active Pill &amp; Motion
                              </span>
                              <div className="space-y-1.5">
                                <p className="text-[12.5px] font-semibold">Active pill style</p>
                                <SettingsSegmentedRow
                                  options={[
                                    { id: 'glass', label: 'Glass' },
                                    { id: 'accent', label: 'Accent' },
                                  ] as const}
                                  value={navPillStyle}
                                  onChange={(val) =>
                                    setLayoutPrefs((p) => ({ ...p, navPillStyle: val }))
                                  }
                                />
                              </div>
                              <div className="h-px bg-[var(--yt-border)]" />
                              <div>
                                <SettingsToggleRow
                                  title="Accent glow"
                                  subtitle="Theme colour glow on active tab and shadows"
                                  checked={navGlow}
                                  onChange={(v) => setLayoutPrefs((p) => ({ ...p, navGlow: v }))}
                                />
                                <div className="h-px bg-[var(--yt-border)]" />
                                <SettingsToggleRow
                                  title="Smooth motion"
                                  subtitle="Sliding highlight and tap-shrink feedback"
                                  checked={navMotion}
                                  onChange={(v) => setLayoutPrefs((p) => ({ ...p, navMotion: v }))}
                                />
                              </div>
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 4: TABS */}
                        {appearanceTab === 'layout' && (
                          <div className="space-y-3">
                            <SettingsCard className="p-3.5 space-y-2">
                              <div className="flex items-center justify-between gap-2 pb-0.5">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  Visible Dock Items
                                </span>
                                <span className="px-2 py-0.5 rounded-full bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] text-[10px] font-semibold">
                                  Positive toggles
                                </span>
                              </div>

                              <div className="flex items-center justify-between gap-3 py-1.5">
                                <div className="min-w-0">
                                  <p className="text-[13px] font-semibold">Home &amp; Settings</p>
                                  <p className="text-[11px] text-[var(--yt-muted)] leading-snug">
                                    Core navigation stays visible so you don&apos;t get locked out
                                  </p>
                                </div>
                                <span className="shrink-0 px-2 py-0.5 rounded-full border border-[var(--yt-border)] bg-[var(--yt-bg)]/70 text-[10px] font-semibold text-[var(--yt-muted)]">
                                  Always on
                                </span>
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Show Library button"
                                subtitle="Display Library tab in the dock"
                                checked={showLibrary}
                                onChange={(v) => {
                                  if (!v && previewDockTab === 'library') setPreviewDockTab('home');
                                  setLayoutPrefs((p) => ({ ...p, navHideLibrary: !v }));
                                }}
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Show Telegram button"
                                subtitle="Display Telegram shortcut in the dock"
                                checked={showTelegram}
                                onChange={(v) => {
                                  if (!v && previewDockTab === 'telegram') setPreviewDockTab('home');
                                  setLayoutPrefs((p) => ({ ...p, navHideTelegram: !v }));
                                }}
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Show floating Search button"
                                subtitle="Display the detached Search circle beside the dock"
                                checked={showSearch}
                                onChange={(v) => setLayoutPrefs((p) => ({ ...p, navHideSearch: !v }))}
                              />
                            </SettingsCard>

                            <SettingsCard className="p-3.5 space-y-2.5">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] block">
                                Sizing &amp; Behaviour
                              </span>

                              <div className="space-y-1.5">
                                <p className="text-[12.5px] font-semibold">Navigation bar labels</p>
                                <SettingsSegmentedRow
                                  options={[
                                    { id: 'show', label: 'All' },
                                    { id: 'active', label: 'Active only' },
                                    { id: 'hide', label: 'Hidden' },
                                  ] as const}
                                  value={navLabelMode}
                                  onChange={(val) =>
                                    setLayoutPrefs((p) => ({ ...p, navLabelMode: val }))
                                  }
                                />
                              </div>
                              <div className="h-px bg-[var(--yt-border)]" />
                              <div>
                                <SettingsToggleRow
                                  title="Compact height"
                                  subtitle="Narrow dock height, spacing, and button padding"
                                  checked={navNarrow}
                                  onChange={(v) => setLayoutPrefs((p) => ({ ...p, navNarrow: v }))}
                                />
                                <div className="h-px bg-[var(--yt-border)]" />
                                <SettingsToggleRow
                                  title="Auto-hide on scroll"
                                  subtitle="Slide away when scrolling down, return on scroll up"
                                  checked={navAutoHideScroll}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, navAutoHideScroll: v }))
                                  }
                                />
                              </div>
                            </SettingsCard>

                            <button
                              type="button"
                              onClick={() => setShowResetNavModal(true)}
                              className="w-full rounded-[15px] border border-red-400/30 bg-red-500/[0.08] hover:bg-red-500/[0.14] px-3.5 py-3 flex items-center justify-between gap-3 text-left transition-colors"
                            >
                              <div>
                                <p className="text-[13px] font-semibold text-red-300">
                                  Reset Navigation Bar
                                </p>
                                <p className="text-[11px] text-[var(--yt-muted)] mt-0.5">
                                  Restore default liquid glass style and visible tabs
                                </p>
                              </div>
                              <RotateCcw className="h-4 w-4 text-red-300 shrink-0" />
                            </button>
                          </div>
                        )}
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE 2: HOME & LAYOUT (Restored 4-Tab Redesign: Hero · Catalog · Cards · Rows) */}
                  {settingsPage === 'home' && (() => {
                    const activeHeroMeta =
                      HERO_STYLE_OPTIONS.find((o) => o.id === heroStyle) ?? HERO_STYLE_OPTIONS[0];
                    const previewSourceItems =
                      heroItems.length > 0 ? heroItems : PREVIEW_SHOWCASE_ITEMS;
                    const normalizedPreviewSlides = normalizeHeroSlides(previewSourceItems);
                    const safePreviewIdx =
                      normalizedPreviewSlides.length > 0
                        ? ((heroIndex % normalizedPreviewSlides.length) + normalizedPreviewSlides.length) %
                          normalizedPreviewSlides.length
                        : 0;
                    const activePreviewSlide =
                      normalizedPreviewSlides[safePreviewIdx] ?? normalizedPreviewSlides[0];
                    const cardScale = 0.62;
                    const cardPreviewW = Math.round(posterMetrics.widthDp * cardScale);
                    const cardPreviewH = Math.round(posterMetrics.heightDp * cardScale);
                    const hideLabels = !showPosterLabels;
                    const landscapeOn = Boolean(layoutPrefs.landscapePosters);
                    const backdropLogoOn = landscapeOn && Boolean(layoutPrefs.alwaysBackdropLogo);

                    const renderHeroPreviewActions = () =>
                      heroVisibility.showWatch || heroVisibility.showSave || heroVisibility.showInfo ? (
                        <div className="flex items-center gap-1.5 min-h-[24px]">
                          {heroVisibility.showWatch && (
                            <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-white text-[#0d0e11] text-[9.5px] font-bold">
                              <Play className="h-2.5 w-2.5 fill-current" />
                              Watch
                            </span>
                          )}
                          {heroVisibility.showSave && (
                            <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-white/15 border border-white/15 text-white text-[9.5px] font-semibold backdrop-blur-sm">
                              + Save
                            </span>
                          )}
                          {heroVisibility.showInfo && (
                            <span className="h-5 w-5 rounded-full border border-white/85 text-white text-[10px] font-bold inline-grid place-items-center">
                              i
                            </span>
                          )}
                        </div>
                      ) : null;

                    const renderHeroPreviewDots = (useRing = false) =>
                      heroVisibility.showDots && normalizedPreviewSlides.length > 1 ? (
                        <div className="flex items-center gap-1">
                          {normalizedPreviewSlides.map((s, idx) => {
                            const isAct = idx === safePreviewIdx;
                            if (isAct && useRing) {
                              return (
                                <button
                                  key={`hp-dot-${s.item.id}`}
                                  type="button"
                                  onClick={() => setHeroIndex(idx)}
                                  aria-label={`Slide ${idx + 1}`}
                                  className="h-3 w-3 rounded-full border-[1.8px] border-white/30 border-t-white border-r-white grid place-items-center"
                                >
                                  <span className="h-1 w-1 rounded-full bg-white" />
                                </button>
                              );
                            }
                            return (
                              <button
                                key={`hp-dot-${s.item.id}`}
                                type="button"
                                onClick={() => setHeroIndex(idx)}
                                aria-label={`Slide ${idx + 1}`}
                                className={`h-1 rounded-full transition-all ${
                                  isAct
                                    ? 'w-3.5 bg-white'
                                    : 'w-1 bg-white/35 hover:bg-white/60'
                                }`}
                              />
                            );
                          })}
                        </div>
                      ) : null;

                    const visibleRowsCount = editableHomeRows.filter(
                      (r) => !hiddenHomeRows[r.key] && !addonsOffHome[r.addonTag]
                    ).length;
                    const qLower = rowSearchQuery.trim().toLowerCase();
                    const filteredRows = editableHomeRows.filter(
                      (r) =>
                        !qLower ||
                        r.title.toLowerCase().includes(qLower) ||
                        r.subtitle.toLowerCase().includes(qLower) ||
                        r.addonName.toLowerCase().includes(qLower)
                    );
                    const selectedCount = Object.values(selectedRowKeys).filter(Boolean).length;

                    const byAddonGroups: Array<{
                      tag: string;
                      name: string;
                      items: typeof editableHomeRows;
                    }> = [];
                    const seenTags = new Set<string>();
                    for (const addon of enabledAddons) {
                      const tag = addon.manifest.id;
                      if (seenTags.has(tag)) continue;
                      seenTags.add(tag);
                      const items = editableHomeRows.filter((r) => r.addonTag === tag);
                      if (items.length > 0) {
                        byAddonGroups.push({ tag, name: addon.manifest.name, items });
                      }
                    }
                    const continueRowItem = editableHomeRows.find((r) => r.isContinue);
                    const collectionRowItems = editableHomeRows.filter((r) => r.isCollection);

                    return (
                      <div className="space-y-3 pt-0.5">
                        {/* 4-Tab Segmented Bar: Hero | Catalog | Cards | Rows */}
                        <div
                          role="tablist"
                          aria-label="Home and layout sections"
                          className="grid grid-cols-4 gap-1 p-1 rounded-[14px] bg-[var(--yt-surface)] border border-[var(--yt-border)]"
                        >
                          {(
                            [
                              { id: 'hero', label: 'Hero' },
                              { id: 'catalog', label: 'Catalog' },
                              { id: 'cards', label: 'Cards' },
                              { id: 'rows', label: 'Rows' },
                            ] as const
                          ).map((tab) => {
                            const active = homeLayoutTab === tab.id;
                            return (
                              <button
                                key={tab.id}
                                type="button"
                                role="tab"
                                aria-selected={active}
                                onClick={() => setHomeLayoutTab(tab.id)}
                                className={`h-8 rounded-[10px] text-[12px] transition-colors whitespace-nowrap ${
                                  active
                                    ? 'bg-[var(--yt-accent)] text-white font-bold shadow-sm'
                                    : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)] font-semibold'
                                }`}
                              >
                                {tab.label}
                              </button>
                            );
                          })}
                        </div>

                        {/* TAB 1: HERO */}
                        {homeLayoutTab === 'hero' && (
                          <div className="space-y-3">
                            {/* Sticky Pinned Live Hero Preview ONLY */}
                            <div className="sticky top-0 z-20 -mx-3.5 px-3.5 pt-1 pb-2.5 bg-[var(--yt-bg)]/95 backdrop-blur-md border-b border-[var(--yt-border)]">
                              <div className="flex items-center justify-between mb-1.5">
                                <div className="flex items-center gap-1.5">
                                  <span
                                    aria-hidden="true"
                                    className="h-1.5 w-1.5 rounded-full bg-[var(--yt-accent)]"
                                  />
                                  <span className="text-[10px] font-bold tracking-[0.06em] uppercase text-[var(--yt-accent)]">
                                    LIVE HERO PREVIEW
                                  </span>
                                </div>
                                <button
                                  type="button"
                                  onClick={() => setShowLiveHeroPreview((v) => !v)}
                                  className="text-[11px] font-semibold text-[var(--yt-accent)] hover:opacity-80"
                                >
                                  {showLiveHeroPreview ? 'Hide' : 'Show'}
                                </button>
                              </div>

                              {showLiveHeroPreview && activePreviewSlide && (
                                <div className="relative min-h-[214px] rounded-[16px] border border-white/10 bg-[#0c0e11] text-white overflow-hidden">
                                  {heroStyle === 'centered-peek' && (
                                    <div
                                      className="flex flex-col items-center py-2.5 min-h-[214px]"
                                      style={{
                                        background: `radial-gradient(ellipse 90% 55% at 50% 22%, ${activePreviewSlide.ambientWash}, #0d0f13 78%)`,
                                      }}
                                    >
                                      <div className="relative w-full h-[108px] flex items-center justify-center gap-2 overflow-hidden">
                                        {normalizedPreviewSlides.map((slide, idx) => {
                                          const t = computeCenteredPeekCardStyle(
                                            idx,
                                            safePreviewIdx,
                                            normalizedPreviewSlides.length,
                                            0,
                                            192
                                          );
                                          return (
                                            <button
                                              key={`hero-pv-peek-${slide.item.id}`}
                                              type="button"
                                              onClick={() => setHeroIndex(idx)}
                                              aria-label={`Preview ${slide.item.name}`}
                                              style={{
                                                width: '188px',
                                                height: '102px',
                                                zIndex: t.zIndex,
                                                opacity: t.opacity,
                                                transform: `translate3d(${t.tx}px, 0, 0) scale(${t.scale})`,
                                                filter: `brightness(${t.brightness})`,
                                              }}
                                              className="absolute rounded-[13px] overflow-hidden border border-white/15 bg-[#1a2128] shadow-xl transition-all duration-300"
                                            >
                                              <PosterImage
                                                src={slide.item.background || slide.item.poster}
                                                alt={slide.item.name}
                                                className="w-full h-full"
                                              />
                                              <div className="absolute inset-0 bg-gradient-to-b from-black/35 via-transparent to-black/25" />
                                              {idx === safePreviewIdx && (
                                                <span className="absolute top-2 left-2.5 text-[8.5px] font-bold tracking-[0.04em] uppercase text-white">
                                                  FEATURED
                                                </span>
                                              )}
                                            </button>
                                          );
                                        })}
                                      </div>
                                      <div className="flex flex-col items-center text-center gap-1 px-4 pt-2 w-full">
                                        <p className="font-display text-[13.5px] font-extrabold tracking-tight leading-tight truncate max-w-full">
                                          {activePreviewSlide.item.name}
                                        </p>
                                        <p className="text-[9px] text-white/70 font-medium">
                                          {[activePreviewSlide.year, activePreviewSlide.primaryGenre]
                                            .filter(Boolean)
                                            .join(' · ')}
                                        </p>
                                        {heroVisibility.showDescription &&
                                          activePreviewSlide.item.description && (
                                            <p className="text-[9px] leading-snug text-white/70 line-clamp-1 max-w-[96%]">
                                              {activePreviewSlide.item.description}
                                            </p>
                                          )}
                                        {renderHeroPreviewActions()}
                                        {renderHeroPreviewDots(false)}
                                      </div>
                                    </div>
                                  )}

                                  {(heroStyle === 'portrait-fade' ||
                                    heroStyle === 'portrait-rounded') && (() => {
                                    const isRounded = heroStyle === 'portrait-rounded';
                                    return (
                                      <div
                                        className={`relative min-h-[214px] flex flex-col justify-end p-3 ${
                                          isRounded ? 'mb-2 rounded-b-[22px] shadow-xl overflow-hidden' : ''
                                        }`}
                                      >
                                        <PosterImage
                                          src={
                                            activePreviewSlide.item.background ||
                                            activePreviewSlide.item.poster
                                          }
                                          alt={activePreviewSlide.item.name}
                                          className="absolute inset-0 w-full h-full object-cover"
                                        />
                                        <div className="absolute inset-0 bg-gradient-to-b from-[#0c0d10]/10 via-[#0c0d10]/65 to-[#0c0d10]/95" />
                                        <span className="absolute top-2.5 right-2.5 z-10 px-2 py-0.5 rounded-full bg-black/55 backdrop-blur-sm text-[8.5px] font-bold tracking-[0.04em]">
                                          {activePreviewSlide.kicker || 'Featured'}
                                        </span>
                                        <div className="relative z-10 flex flex-col items-start gap-1.5">
                                          <p className="font-display text-[15px] font-extrabold tracking-tight leading-tight">
                                            {activePreviewSlide.item.name}
                                          </p>
                                          <div className="flex items-center gap-1 flex-wrap">
                                            {[
                                              activePreviewSlide.year,
                                              activePreviewSlide.item.type === 'series'
                                                ? 'Series'
                                                : 'Movie',
                                              activePreviewSlide.primaryGenre,
                                            ]
                                              .filter(Boolean)
                                              .map((pill) => (
                                                <span
                                                  key={pill}
                                                  className="px-2 py-0.5 rounded-full bg-white/15 border border-white/15 text-[8.5px] font-semibold backdrop-blur-sm"
                                                >
                                                  {pill}
                                                </span>
                                              ))}
                                          </div>
                                          {renderHeroPreviewActions()}
                                          <div className="flex items-end justify-between gap-2 w-full">
                                            {heroVisibility.showDescription &&
                                            activePreviewSlide.item.description ? (
                                              <p className="text-[9px] leading-snug text-white/75 line-clamp-2 text-left flex-1">
                                                {activePreviewSlide.item.description}
                                              </p>
                                            ) : (
                                              <span />
                                            )}
                                            {renderHeroPreviewDots(isRounded)}
                                          </div>
                                        </div>
                                      </div>
                                    );
                                  })()}

                                  {heroStyle === 'fanned-deck' && (
                                    <div
                                      className="flex flex-col items-center py-2.5 px-3 min-h-[214px]"
                                      style={{
                                        background: `radial-gradient(ellipse 85% 55% at 50% 24%, ${activePreviewSlide.ambientWash}, #0c0e11 78%)`,
                                      }}
                                    >
                                      <div className="relative w-full h-[112px] flex items-center justify-center mb-1">
                                        {normalizedPreviewSlides.map((slide, idx) => {
                                          const t = computeFannedDeckCardStyle(
                                            idx,
                                            safePreviewIdx,
                                            normalizedPreviewSlides.length,
                                            0,
                                            72
                                          );
                                          return (
                                            <button
                                              key={`hero-pv-deck-${slide.item.id}`}
                                              type="button"
                                              onClick={() => setHeroIndex(idx)}
                                              aria-label={`Preview ${slide.item.name}`}
                                              style={{
                                                width: '72px',
                                                height: '100px',
                                                zIndex: t.zIndex,
                                                opacity: t.opacity,
                                                transform: `translate3d(${t.translateXPercent}%, ${Math.round(
                                                  t.translateY * 0.55
                                                )}px, 0) scale(${t.scale}) rotate(${t.rotateZ}deg)`,
                                                filter: `brightness(${t.brightness})`,
                                              }}
                                              className="absolute rounded-[10px] overflow-hidden border border-white/25 bg-[#192228] shadow-xl transition-all duration-300"
                                            >
                                              <PosterImage
                                                src={slide.item.poster || slide.item.background}
                                                alt={slide.item.name}
                                                className="w-full h-full"
                                              />
                                            </button>
                                          );
                                        })}
                                      </div>
                                      <div className="flex flex-col items-center text-center gap-1 w-full">
                                        {activePreviewSlide.year && (
                                          <span className="text-[9px] text-white/70 font-medium">
                                            {activePreviewSlide.year}
                                          </span>
                                        )}
                                        <p className="font-display text-[13.5px] font-extrabold tracking-tight leading-tight truncate max-w-full">
                                          {activePreviewSlide.item.name}
                                        </p>
                                        <div className="flex items-center justify-center gap-1">
                                          {activePreviewSlide.primaryGenre && (
                                            <span className="px-2 py-0.5 rounded-full bg-white/15 border border-white/15 text-[8.5px] font-semibold">
                                              {activePreviewSlide.primaryGenre}
                                            </span>
                                          )}
                                          {activePreviewSlide.duration && (
                                            <span className="px-2 py-0.5 rounded-full bg-white/15 border border-white/15 text-[8.5px] font-semibold">
                                              {activePreviewSlide.duration}
                                            </span>
                                          )}
                                        </div>
                                        {heroVisibility.showDescription &&
                                          activePreviewSlide.item.description && (
                                            <p className="text-[9px] leading-snug text-white/70 line-clamp-1 max-w-[96%]">
                                              {activePreviewSlide.item.description}
                                            </p>
                                          )}
                                        {renderHeroPreviewActions()}
                                        {renderHeroPreviewDots(false)}
                                      </div>
                                    </div>
                                  )}
                                </div>
                              )}
                            </div>

                            {/* HERO STYLE 2x2 Grid Card */}
                            <SettingsCard className="p-3 space-y-2.5">
                              <div className="flex items-center justify-between gap-2">
                                <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  HERO STYLE
                                </span>
                                <span className="px-2.5 py-0.5 rounded-full bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] text-[10px] font-semibold">
                                  {activeHeroMeta.label}
                                </span>
                              </div>
                              <div
                                className="grid grid-cols-2 gap-1.5"
                                role="radiogroup"
                                aria-label="Hero style"
                              >
                                {HERO_STYLE_OPTIONS.map((opt) => {
                                  const active = heroStyle === opt.id;
                                  return (
                                    <button
                                      key={opt.id}
                                      type="button"
                                      role="radio"
                                      aria-checked={active}
                                      onClick={() =>
                                        setLayoutPrefs((p) => ({ ...p, heroStyle: opt.id }))
                                      }
                                      className={`h-9 px-2.5 rounded-[11px] border text-[11.5px] transition-colors truncate ${
                                        active
                                          ? 'bg-[var(--yt-accent)] border-[var(--yt-accent)] text-white font-bold shadow-sm'
                                          : 'bg-[var(--yt-bg)] border-[var(--yt-border)] text-[var(--yt-text)] hover:bg-[var(--yt-surface-2)] font-semibold'
                                      }`}
                                    >
                                      {opt.label}
                                    </button>
                                  );
                                })}
                              </div>
                              <p className="text-[11px] text-[var(--yt-muted)] leading-snug">
                                {activeHeroMeta.description}.
                              </p>
                            </SettingsCard>

                            {/* HERO ACTION BUTTONS Card */}
                            <SettingsCard className="p-3 space-y-1">
                              <p
                                aria-label="Hero elements"
                                className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] pb-1"
                              >
                                HERO ACTION BUTTONS
                              </p>
                              <SettingsToggleRow
                                title="Watch button"
                                subtitle="Primary play action in hero"
                                checked={heroVisibility.showWatch}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, heroShowWatch: v }))
                                }
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Save button"
                                subtitle="Add or remove from library in hero"
                                checked={heroVisibility.showSave}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, heroShowSave: v }))
                                }
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Info button"
                                subtitle="Open full title details from hero"
                                checked={heroVisibility.showInfo}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, heroShowInfo: v }))
                                }
                              />
                            </SettingsCard>

                            {/* HERO DISPLAY & CAROUSEL Card */}
                            <SettingsCard className="p-3 space-y-1">
                              <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] pb-1">
                                HERO DISPLAY &amp; CAROUSEL
                              </p>
                              <SettingsToggleRow
                                title="Description"
                                subtitle="Short synopsis text inside hero"
                                checked={heroVisibility.showDescription}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, heroShowDescription: v }))
                                }
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Slide dots"
                                subtitle="Carousel slide indicators in hero"
                                checked={heroVisibility.showDots}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, heroShowDots: v }))
                                }
                              />
                              <div className="h-px bg-[var(--yt-border)]" />
                              <SettingsToggleRow
                                title="Auto-rotate hero"
                                subtitle="Cycle featured titles automatically on Home"
                                checked={layoutPrefs.autoRotateHero ?? true}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, autoRotateHero: v }))
                                }
                              />
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 2: CATALOG */}
                        {homeLayoutTab === 'catalog' && (
                          <div className="space-y-3">
                            <SettingsCard className="p-3 space-y-2.5">
                              <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                HOME SHELF GRID
                              </p>
                              <div className="space-y-2">
                                <div>
                                  <p className="text-[13px] font-bold">Shelf rows per catalog</p>
                                  <p className="text-[11px] text-[var(--yt-muted)]">
                                    Choose how many horizontal rows each catalog shows.
                                  </p>
                                </div>
                                <div className="grid grid-cols-4 gap-1 p-1 rounded-full bg-[var(--yt-bg)] border border-[var(--yt-border)]">
                                  {([1, 2, 3, 4] as const).map((n) => {
                                    const active = layoutPrefs.shelfRows === n;
                                    return (
                                      <button
                                        key={n}
                                        type="button"
                                        onClick={() =>
                                          setLayoutPrefs((p) => ({ ...p, shelfRows: n }))
                                        }
                                        className={`h-8 rounded-full text-[12px] tabular-nums transition-colors ${
                                          active
                                            ? 'bg-[var(--yt-accent)] text-white font-bold shadow-sm'
                                            : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)] font-semibold'
                                        }`}
                                      >
                                        {n}
                                      </button>
                                    );
                                  })}
                                </div>
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <SettingsToggleRow
                                title="Hide watched titles"
                                subtitle="Skip completed items on Home"
                                checked={Boolean(layoutPrefs.hideWatched)}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, hideWatched: v }))
                                }
                              />
                            </SettingsCard>

                            <SettingsCard className="p-3 space-y-3">
                              <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                COLLECTIONS &amp; LIBRARY
                              </p>
                              <div className="space-y-1.5">
                                <p className="text-[13px] font-bold">Inside collections</p>
                                <div className="grid grid-cols-3 gap-1 p-1 rounded-full bg-[var(--yt-bg)] border border-[var(--yt-border)]">
                                  {(
                                    [
                                      { id: 'auto', label: 'Auto' },
                                      { id: 'tabs', label: 'Tabs' },
                                      { id: 'rows', label: 'Rows' },
                                    ] as const
                                  ).map((opt) => {
                                    const active = (layoutPrefs.folderView ?? 'auto') === opt.id;
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        onClick={() =>
                                          setLayoutPrefs((p) => ({ ...p, folderView: opt.id }))
                                        }
                                        className={`h-8 rounded-full text-[12px] transition-colors ${
                                          active
                                            ? 'bg-[var(--yt-accent)] text-white font-bold shadow-sm'
                                            : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)] font-semibold'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>
                                <p className="text-[11px] text-[var(--yt-muted)] leading-snug pt-0.5">
                                  Auto uses the view saved in each collection.
                                </p>
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <div className="space-y-1.5">
                                <p className="text-[13px] font-bold">Default library sort</p>
                                <div className="grid grid-cols-3 gap-1 p-1 rounded-full bg-[var(--yt-bg)] border border-[var(--yt-border)]">
                                  {(
                                    [
                                      { id: 'recent', label: 'Recent' },
                                      { id: 'title', label: 'A–Z' },
                                      { id: 'year', label: 'Year' },
                                    ] as const
                                  ).map((opt) => {
                                    const active = (layoutPrefs.librarySort || 'recent') === opt.id;
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        onClick={() =>
                                          setLayoutPrefs((p) => ({ ...p, librarySort: opt.id }))
                                        }
                                        className={`h-8 rounded-full text-[12px] transition-colors ${
                                          active
                                            ? 'bg-[var(--yt-accent)] text-white font-bold shadow-sm'
                                            : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)] font-semibold'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>
                              </div>
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 3: CARDS */}
                        {homeLayoutTab === 'cards' && (
                          <div className="space-y-3">
                            {/* Sticky Pinned Live Card Preview */}
                            <div className="sticky top-0 z-20 -mx-3.5 px-3.5 pt-1 pb-2.5 bg-[var(--yt-bg)]/95 backdrop-blur-md border-b border-[var(--yt-border)]">
                              <div className="flex items-center justify-between mb-1.5">
                                <div className="flex items-center gap-1.5">
                                  <span
                                    aria-hidden="true"
                                    className="h-1.5 w-1.5 rounded-full bg-[var(--yt-accent)]"
                                  />
                                  <span className="text-[10px] font-bold tracking-[0.06em] uppercase text-[var(--yt-accent)]">
                                    LIVE CARD PREVIEW
                                  </span>
                                </div>
                                <button
                                  type="button"
                                  onClick={() => setShowLiveCardPreview((v) => !v)}
                                  className="text-[11px] font-semibold text-[var(--yt-accent)] hover:opacity-80"
                                >
                                  {showLiveCardPreview ? 'Hide' : 'Show'}
                                </button>
                              </div>

                              {showLiveCardPreview && (
                                <div className="flex items-center gap-3.5 bg-[var(--yt-bg)] border border-[var(--yt-border)] rounded-[14px] p-3">
                                  <div className="w-[118px] min-h-[116px] flex flex-col items-center justify-center shrink-0 gap-1.5">
                                    <div
                                      style={{
                                        width: `${cardPreviewW}px`,
                                        height: `${cardPreviewH}px`,
                                        borderRadius: `${posterMetrics.radiusDp}px`,
                                        background: backdropLogoOn
                                          ? 'linear-gradient(180deg, transparent 35%, rgba(0,0,0,0.75) 100%), radial-gradient(circle at 65% 32%, rgba(245,10,63,0.55), #1c131a 70%)'
                                          : 'linear-gradient(155deg, #2b2e38 0%, #14161b 100%)',
                                        ...getDepthBorderStyle(true),
                                      }}
                                      className="relative overflow-hidden transition-all duration-200 flex items-end justify-start p-1.5"
                                    >
                                      {posterDepth.enabled && posterDepth.sheenAlpha > 0 && (
                                        <div
                                          aria-hidden="true"
                                          className="pointer-events-none absolute inset-0"
                                          style={{
                                            background: `linear-gradient(180deg, rgba(255,255,255,${posterDepth.sheenAlpha}) 0%, transparent 45%)`,
                                          }}
                                        />
                                      )}
                                      {showInLibBadge && (
                                        <span className="absolute top-1.5 right-1.5 z-10 px-1.5 py-0.5 rounded-full bg-[var(--yt-accent)] text-white text-[7.5px] font-bold shadow">
                                          In library
                                        </span>
                                      )}
                                      {backdropLogoOn && (
                                        <span className="relative z-10 font-display text-[9px] font-extrabold tracking-wide uppercase text-white">
                                          SOLSTICE
                                        </span>
                                      )}
                                    </div>
                                    {!hideLabels && (
                                      <p className="font-display text-[10px] font-semibold truncate max-w-[112px]">
                                        Solstice Drift
                                      </p>
                                    )}
                                  </div>

                                  <div className="min-w-0 flex-1 space-y-1.5 font-mono text-[11.5px] tabular-nums">
                                    <p className="text-[var(--yt-text)] font-semibold">
                                      Width: {posterMetrics.widthDp}dp
                                    </p>
                                    <p className="text-[var(--yt-text)] font-semibold">
                                      Corner radius: {posterMetrics.radiusDp}dp
                                    </p>
                                    <p className="text-[var(--yt-muted)] font-medium">
                                      Height: {posterMetrics.heightDp}dp
                                    </p>
                                  </div>
                                </div>
                              )}
                            </div>

                            {/* CARD 1: POSTER CARD STYLE */}
                            <SettingsCard className="p-3 space-y-3">
                              <div className="flex items-start justify-between gap-2">
                                <div>
                                  <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                    POSTER CARD STYLE
                                  </p>
                                  <p className="text-[11px] text-[var(--yt-muted)] pt-0.5">
                                    Tune card width and corner radius.
                                  </p>
                                </div>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      posterSize: 'compact',
                                      posterWidthPreset: 'compact',
                                      posterRadiusPreset: 'pill',
                                      landscapePosters: false,
                                      hidePosterLabels: true,
                                      showPosterTitles: false,
                                      alwaysBackdropLogo: false,
                                      showInLibraryBadge: true,
                                    }));
                                    showNotice('Poster Card Style reset');
                                  }}
                                  className="text-[11px] font-semibold text-[var(--yt-accent)] hover:opacity-80 whitespace-nowrap shrink-0"
                                >
                                  Reset to Default
                                </button>
                              </div>

                              <div className="space-y-1.5">
                                <p className="text-[12.5px] font-bold">
                                  Width ({posterMetrics.widthLabel})
                                </p>
                                <div className="grid grid-cols-3 gap-1.5">
                                  {POSTER_WIDTH_OPTIONS.map((opt) => {
                                    const active = posterMetrics.widthPreset === opt.id;
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        onClick={() =>
                                          setLayoutPrefs((p) => ({
                                            ...p,
                                            posterWidthPreset: opt.id as PosterWidthPreset,
                                            posterSize:
                                              opt.id === 'compact' || opt.id === 'dense'
                                                ? 'compact'
                                                : 'normal',
                                          }))
                                        }
                                        className={`h-8 px-2 rounded-[10px] border text-[11.5px] transition-colors truncate ${
                                          active
                                            ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-bold'
                                            : 'border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-text)] hover:bg-[var(--yt-surface-2)] font-semibold'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>
                              </div>

                              <div className="space-y-1.5">
                                <p className="text-[12.5px] font-bold">
                                  Corner Radius ({posterMetrics.radiusLabel})
                                </p>
                                <div className="grid grid-cols-3 gap-1.5">
                                  {POSTER_RADIUS_OPTIONS.map((opt) => {
                                    const active = posterMetrics.radiusPreset === opt.id;
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        onClick={() =>
                                          setLayoutPrefs((p) => ({
                                            ...p,
                                            posterRadiusPreset: opt.id as PosterRadiusPreset,
                                          }))
                                        }
                                        className={`h-8 px-2 rounded-[10px] border text-[11.5px] transition-colors truncate ${
                                          active
                                            ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-bold'
                                            : 'border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-text)] hover:bg-[var(--yt-surface-2)] font-semibold'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <SettingsToggleRow
                                title="Landscape Posters"
                                subtitle=""
                                checked={landscapeOn}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, landscapePosters: v }))
                                }
                              />
                              <SettingsToggleRow
                                title="Hide labels"
                                subtitle=""
                                checked={hideLabels}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({
                                    ...p,
                                    hidePosterLabels: v,
                                    showPosterTitles: !v,
                                  }))
                                }
                              />
                              <div className={landscapeOn ? '' : 'opacity-40 pointer-events-none'}>
                                <SettingsToggleRow
                                  title="Always backdrop with logo for landscape posters"
                                  subtitle=""
                                  checked={Boolean(layoutPrefs.alwaysBackdropLogo)}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, alwaysBackdropLogo: v }))
                                  }
                                />
                              </div>
                              <SettingsToggleRow
                                title='Show "In library" badge'
                                subtitle=""
                                checked={showInLibBadge}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, showInLibraryBadge: v }))
                                }
                              />
                            </SettingsCard>

                            {/* CARD 2: CUSTOM POSTER SOURCE */}
                            <SettingsCard className="p-3 space-y-2.5">
                              <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                CUSTOM POSTER SOURCE
                              </p>
                              <p className="text-[11px] text-[var(--yt-muted)] leading-snug -mt-1">
                                Provide a poster URL pattern from an external service. If a placeholder has no value for a given title, the original poster is used instead.
                              </p>
                              <textarea
                                rows={2}
                                value={customPosterUrlDraft}
                                onChange={(e) => setCustomPosterUrlDraft(e.target.value)}
                                placeholder="https://example.com/poster?id={id}&id_type={id_type}&type={type}"
                                className="w-full rounded-[11px] border border-[var(--yt-border)] bg-[var(--yt-bg)] px-2.5 py-2 text-[11px] font-mono text-[var(--yt-text)] outline-none focus:border-[var(--yt-accent)] resize-none leading-snug"
                              />
                              <div className="flex justify-start">
                                <button
                                  type="button"
                                  onClick={() => {
                                    const val = customPosterUrlDraft.trim();
                                    if (val && !/^https?:\/\//i.test(val)) {
                                      showNotice('URL must start with http:// or https://');
                                      return;
                                    }
                                    setLayoutPrefs((p) => ({ ...p, customPosterUrl: val }));
                                    showNotice(
                                      val
                                        ? 'Custom poster source saved'
                                        : 'Cleared custom poster source'
                                    );
                                  }}
                                  className="px-5 py-2 rounded-[12px] bg-[var(--yt-accent)] hover:opacity-90 text-white text-[12px] font-bold"
                                >
                                  Save
                                </button>
                              </div>
                            </SettingsCard>

                            {/* CARD 3: CARD DEPTH EFFECT */}
                            <SettingsCard className="p-3 space-y-3">
                              <div className="flex items-start justify-between gap-2">
                                <div>
                                  <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                    CARD DEPTH EFFECT
                                  </p>
                                  <p className="text-[11px] text-[var(--yt-muted)] pt-0.5 leading-snug">
                                    Adds a lit top edge and a soft sheen to image cards for a subtle sense of depth.
                                  </p>
                                </div>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setLayoutPrefs((p) => ({
                                      ...p,
                                      depthEnabled: true,
                                      depthEdgeGlow: 'subtle',
                                      depthTopSheen: 'soft',
                                      depthEdgeCoverage: 'half',
                                      depthApplyPosters: true,
                                      depthApplyCW: true,
                                      depthApplyEpisodes: true,
                                      depthApplyCast: true,
                                      depthApplyTrailers: true,
                                    }));
                                    showNotice('Card Depth Effect reset');
                                  }}
                                  className="text-[11px] font-semibold text-[var(--yt-accent)] hover:opacity-80 whitespace-nowrap shrink-0"
                                >
                                  Reset to Default
                                </button>
                              </div>

                              <SettingsToggleRow
                                title="Enable depth effect"
                                subtitle=""
                                checked={posterDepth.enabled}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, depthEnabled: v }))
                                }
                              />

                              <div
                                className={`space-y-3 transition-opacity ${
                                  posterDepth.enabled ? '' : 'opacity-40 pointer-events-none'
                                }`}
                              >
                                <div className="space-y-1.5">
                                  <p className="text-[12.5px] font-bold">
                                    Edge glow ({posterDepth.glowLabel})
                                  </p>
                                  <div className="grid grid-cols-3 gap-1.5">
                                    {CARD_EDGE_GLOW_OPTIONS.map((opt) => {
                                      const active = posterDepth.glow === opt.id;
                                      return (
                                        <button
                                          key={opt.id}
                                          type="button"
                                          onClick={() =>
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              depthEdgeGlow: opt.id as CardEdgeGlow,
                                            }))
                                          }
                                          className={`h-8 rounded-[10px] border text-[11.5px] transition-colors ${
                                            active
                                              ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-bold'
                                              : 'border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-text)] font-semibold'
                                          }`}
                                        >
                                          {opt.label}
                                        </button>
                                      );
                                    })}
                                  </div>
                                </div>

                                <div className="space-y-1.5">
                                  <p className="text-[12.5px] font-bold">
                                    Top sheen ({posterDepth.sheenLabel})
                                  </p>
                                  <div className="grid grid-cols-3 gap-1.5">
                                    {CARD_TOP_SHEEN_OPTIONS.map((opt) => {
                                      const active = posterDepth.sheen === opt.id;
                                      return (
                                        <button
                                          key={opt.id}
                                          type="button"
                                          onClick={() =>
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              depthTopSheen: opt.id as CardTopSheen,
                                            }))
                                          }
                                          className={`h-8 rounded-[10px] border text-[11.5px] transition-colors ${
                                            active
                                              ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-bold'
                                              : 'border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-text)] font-semibold'
                                          }`}
                                        >
                                          {opt.label}
                                        </button>
                                      );
                                    })}
                                  </div>
                                </div>

                                <div className="space-y-1.5">
                                  <p className="text-[12.5px] font-bold">
                                    Edge coverage (
                                    {CARD_EDGE_COVERAGE_OPTIONS.find(
                                      (o) => o.id === posterDepth.coverage
                                    )?.label ?? 'Half'}
                                    )
                                  </p>
                                  <div className="grid grid-cols-3 gap-1.5">
                                    {CARD_EDGE_COVERAGE_OPTIONS.map((opt) => {
                                      const active = posterDepth.coverage === opt.id;
                                      return (
                                        <button
                                          key={opt.id}
                                          type="button"
                                          onClick={() =>
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              depthEdgeCoverage: opt.id as CardEdgeCoverage,
                                            }))
                                          }
                                          className={`h-8 rounded-[10px] border text-[11px] transition-colors ${
                                            active
                                              ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/15 text-[var(--yt-accent)] font-bold'
                                              : 'border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-text)] font-semibold'
                                          }`}
                                        >
                                          {opt.label}
                                        </button>
                                      );
                                    })}
                                  </div>
                                </div>

                                <div className="h-px bg-[var(--yt-border)]" />
                                <p className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                  APPLY TO
                                </p>

                                <SettingsToggleRow
                                  title="Posters"
                                  subtitle=""
                                  checked={layoutPrefs.depthApplyPosters !== false}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, depthApplyPosters: v }))
                                  }
                                />
                                <SettingsToggleRow
                                  title="Continue Watching"
                                  subtitle=""
                                  checked={layoutPrefs.depthApplyCW !== false}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, depthApplyCW: v }))
                                  }
                                />
                                <SettingsToggleRow
                                  title="Episode cards"
                                  subtitle=""
                                  checked={layoutPrefs.depthApplyEpisodes !== false}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, depthApplyEpisodes: v }))
                                  }
                                />
                                <SettingsToggleRow
                                  title="Cast"
                                  subtitle=""
                                  checked={layoutPrefs.depthApplyCast !== false}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, depthApplyCast: v }))
                                  }
                                />
                                <SettingsToggleRow
                                  title="Trailers"
                                  subtitle=""
                                  checked={layoutPrefs.depthApplyTrailers !== false}
                                  onChange={(v) =>
                                    setLayoutPrefs((p) => ({ ...p, depthApplyTrailers: v }))
                                  }
                                />
                              </div>
                            </SettingsCard>
                          </div>
                        )}

                        {/* TAB 4: ROWS */}
                        {homeLayoutTab === 'rows' && (
                          <div className="space-y-2.5 pb-14">
                            {/* All rows | By add-on segmented toggle */}
                            <div className="grid grid-cols-2 gap-1 p-1 rounded-full bg-[var(--yt-bg)] border border-[var(--yt-border)]">
                              {(
                                [
                                  { id: 'all', label: 'All rows' },
                                  { id: 'source', label: 'By add-on' },
                                ] as const
                              ).map((mode) => {
                                const active = rowViewMode === mode.id;
                                return (
                                  <button
                                    key={mode.id}
                                    type="button"
                                    onClick={() => {
                                      setRowViewMode(mode.id);
                                      setRowSelectMode(false);
                                      setSelectedRowKeys({});
                                    }}
                                    className={`h-8 rounded-full text-[12px] transition-colors ${
                                      active
                                        ? 'bg-[var(--yt-accent)] text-white font-bold shadow-sm'
                                        : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)] font-semibold'
                                    }`}
                                  >
                                    {mode.label}
                                  </button>
                                );
                              })}
                            </div>

                            {rowViewMode === 'all' ? (
                              <>
                                {/* Live search bar */}
                                <div className="relative flex items-center">
                                  <Search className="h-3.5 w-3.5 text-[var(--yt-muted)] absolute left-3 pointer-events-none" />
                                  <input
                                    type="text"
                                    value={rowSearchQuery}
                                    onChange={(e) => setRowSearchQuery(e.target.value)}
                                    placeholder="Search rows or add-ons..."
                                    className="w-full h-9 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] pl-8.5 pr-3 text-[12px] text-[var(--yt-text)] outline-none focus:border-[var(--yt-accent)]"
                                  />
                                </div>

                                {/* Toolbar */}
                                <div className="flex items-center justify-between gap-2 px-0.5">
                                  <p className="text-[12px] font-semibold">
                                    {editableHomeRows.length} rows{' '}
                                    <span className="text-[var(--yt-muted)] font-normal">
                                      ({visibleRowsCount} shown)
                                    </span>
                                  </p>
                                  <div className="flex items-center gap-2.5 text-[11.5px] font-semibold">
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setRowSelectMode((v) => !v);
                                        setSelectedRowKeys({});
                                      }}
                                      className="text-[var(--yt-accent)] hover:opacity-80"
                                    >
                                      {rowSelectMode ? 'Done' : 'Select'}
                                    </button>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setHiddenHomeRows({});
                                        setAddonsOffHome({});
                                        showNotice('All rows shown on Home');
                                      }}
                                      className="text-[var(--yt-muted)] hover:text-[var(--yt-text)]"
                                    >
                                      Show all
                                    </button>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setUndoRowsSnapshot(captureRowsSnapshot());
                                        const next: Record<string, boolean> = {};
                                        for (const r of editableHomeRows) next[r.key] = true;
                                        setHiddenHomeRows(next);
                                        showNotice('All rows hidden', true);
                                      }}
                                      className="text-[var(--yt-muted)] hover:text-[var(--yt-text)]"
                                    >
                                      Hide all
                                    </button>
                                  </div>
                                </div>

                                {/* Multi-select bar */}
                                {rowSelectMode && (
                                  <div className="flex items-center justify-between gap-2 rounded-[12px] border border-[var(--yt-accent)]/35 bg-[var(--yt-accent)]/12 px-3 py-2 text-[12px] font-semibold">
                                    <span>{selectedCount} selected</span>
                                    <div className="flex items-center gap-3 text-[11.5px]">
                                      <button
                                        type="button"
                                        onClick={() => {
                                          setHiddenHomeRows((prev) => {
                                            const next = { ...prev };
                                            for (const k of Object.keys(selectedRowKeys)) {
                                              if (selectedRowKeys[k]) delete next[k];
                                            }
                                            return next;
                                          });
                                          setRowSelectMode(false);
                                          setSelectedRowKeys({});
                                        }}
                                        className="text-[var(--yt-accent)] font-bold"
                                      >
                                        Show
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() => {
                                          setHiddenHomeRows((prev) => {
                                            const next = { ...prev };
                                            for (const k of Object.keys(selectedRowKeys)) {
                                              if (selectedRowKeys[k]) next[k] = true;
                                            }
                                            return next;
                                          });
                                          setRowSelectMode(false);
                                          setSelectedRowKeys({});
                                        }}
                                        className="text-[var(--yt-muted)]"
                                      >
                                        Hide
                                      </button>
                                    </div>
                                  </div>
                                )}

                                <p className="text-[11px] text-[var(--yt-muted)] px-0.5">
                                  Drag ≡ to reorder, or tap a row number to jump to a position.
                                </p>

                                {/* Rows list */}
                                <div className="space-y-1.5">
                                  {filteredRows.length === 0 ? (
                                    <p className="py-6 text-center text-[11.5px] text-[var(--yt-muted)]">
                                      {qLower
                                        ? `No rows match "${rowSearchQuery}".`
                                        : 'No rows yet. Add an addon in Addons & Sources first.'}
                                    </p>
                                  ) : (
                                    filteredRows.map((row) => {
                                      const idx = editableHomeRows.findIndex((r) => r.key === row.key);
                                      const visible = !hiddenHomeRows[row.key];
                                      const overruled = Boolean(addonsOffHome[row.addonTag]);
                                      const isEditing = editingRowKey === row.key;
                                      const isPicked = Boolean(selectedRowKeys[row.key]);
                                      const canDrag = !rowSelectMode && !qLower;
                                      return (
                                        <div
                                          key={row.key}
                                          draggable={canDrag}
                                          onDragStart={() => {
                                            if (!canDrag) return;
                                            setDragRowKey(row.key);
                                          }}
                                          onDragEnd={() => {
                                            setDragRowKey(null);
                                            setDragOverRowKey(null);
                                          }}
                                          onDragOver={(e) => {
                                            if (!canDrag || !dragRowKey || dragRowKey === row.key) return;
                                            e.preventDefault();
                                            setDragOverRowKey(row.key);
                                          }}
                                          onDragLeave={() => {
                                            if (dragOverRowKey === row.key) setDragOverRowKey(null);
                                          }}
                                          onDrop={(e) => {
                                            e.preventDefault();
                                            if (!canDrag || !dragRowKey || dragRowKey === row.key) return;
                                            const fromIdx = editableHomeRows.findIndex((r) => r.key === dragRowKey);
                                            if (fromIdx >= 0 && idx >= 0) moveHomeRow(fromIdx, idx);
                                            setDragRowKey(null);
                                            setDragOverRowKey(null);
                                          }}
                                          className={`flex items-center gap-2 rounded-[15px] border px-2.5 py-2 transition-all ${
                                            isPicked
                                              ? 'border-[var(--yt-accent)] bg-[var(--yt-accent)]/10'
                                              : dragOverRowKey === row.key
                                              ? 'border-[var(--yt-accent)] bg-[var(--yt-surface)]'
                                              : 'border-[var(--yt-border)] bg-[var(--yt-surface)]'
                                          } ${dragRowKey === row.key ? 'opacity-50 scale-[0.98]' : ''}`}
                                        >
                                          {rowSelectMode ? (
                                            <button
                                              type="button"
                                              aria-label="Select row"
                                              onClick={() =>
                                                setSelectedRowKeys((prev) => ({
                                                  ...prev,
                                                  [row.key]: !prev[row.key],
                                                }))
                                              }
                                              className={`h-5 w-5 rounded-[6px] border shrink-0 grid place-items-center text-[11px] font-bold ${
                                                isPicked
                                                  ? 'bg-[var(--yt-accent)] border-[var(--yt-accent)] text-white'
                                                  : 'bg-[var(--yt-bg)] border-[var(--yt-border)] text-transparent'
                                              }`}
                                            >
                                              ✓
                                            </button>
                                          ) : (
                                            <>
                                              <span
                                                title={canDrag ? 'Drag to reorder' : 'Clear search to reorder'}
                                                className={`shrink-0 text-[var(--yt-muted)] ${
                                                  canDrag ? 'cursor-grab' : 'opacity-30'
                                                }`}
                                              >
                                                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round">
                                                  <path d="M4 7h16M4 12h16M4 17h16" />
                                                </svg>
                                              </span>
                                              {isEditing ? (
                                                <form
                                                  onSubmit={(e) => {
                                                    e.preventDefault();
                                                    const parsed = Number.parseInt(rowPosDraft, 10);
                                                    if (!Number.isNaN(parsed)) {
                                                      moveHomeRow(idx, parsed - 1);
                                                    }
                                                    setEditingRowKey(null);
                                                  }}
                                                >
                                                  <input
                                                    autoFocus
                                                    type="number"
                                                    min={1}
                                                    max={editableHomeRows.length}
                                                    value={rowPosDraft}
                                                    onChange={(e) => setRowPosDraft(e.target.value)}
                                                    onBlur={() => setEditingRowKey(null)}
                                                    className="h-6 w-7 rounded-full border border-[var(--yt-accent)] bg-[var(--yt-bg)] text-center text-[11px] font-mono font-bold tabular-nums outline-none"
                                                  />
                                                </form>
                                              ) : (
                                                <button
                                                  type="button"
                                                  onClick={() => {
                                                    setEditingRowKey(row.key);
                                                    setRowPosDraft(String(idx + 1));
                                                  }}
                                                  title="Tap to change position"
                                                  className="h-6 min-w-[24px] px-1 rounded-full border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[11px] font-mono font-bold tabular-nums shrink-0"
                                                >
                                                  {idx + 1}
                                                </button>
                                              )}
                                            </>
                                          )}

                                          <div className="min-w-0 flex-1">
                                            <p className={`text-[12.5px] font-semibold truncate leading-tight ${visible && !overruled ? '' : 'opacity-55'}`}>
                                              {row.title}
                                            </p>
                                            <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5">
                                              {row.subtitle}
                                            </p>
                                          </div>

                                          <div className={overruled ? 'opacity-40' : ''}>
                                            <SettingsToggleSwitch
                                              checked={visible}
                                              onChange={(next) => {
                                                setHiddenHomeRows((prev) => ({
                                                  ...prev,
                                                  [row.key]: !next,
                                                }));
                                                if (overruled && next) {
                                                  showNotice('Its add-on is off under By add-on');
                                                }
                                              }}
                                              label={`Show ${row.title}`}
                                            />
                                          </div>

                                          {!row.isContinue && (
                                            <button
                                              type="button"
                                              onClick={() => {
                                                setUndoRowsSnapshot(captureRowsSnapshot());
                                                if (row.isCollection && row.collectionId) {
                                                  onCollectionsChange(
                                                    collections.map((c) =>
                                                      c.id === row.collectionId
                                                        ? { ...c, showOnHome: false }
                                                        : c
                                                    )
                                                  );
                                                } else {
                                                  setRemovedHomeRows((prev) => ({
                                                    ...prev,
                                                    [row.key]: true,
                                                  }));
                                                }
                                                showNotice(`Removed "${row.title}"`, true);
                                              }}
                                              aria-label={`Remove ${row.title}`}
                                              className="h-6 w-6 rounded-[8px] flex items-center justify-center text-[var(--yt-muted)] hover:text-[#FF4E45] hover:bg-[#FF4E45]/15 shrink-0"
                                            >
                                              <X className="h-3.5 w-3.5" />
                                            </button>
                                          )}
                                        </div>
                                      );
                                    })
                                  )}
                                </div>
                              </>
                            ) : (
                              <>
                                {/* By add-on helper */}
                                <p className="text-[11px] text-[var(--yt-muted)] px-0.5">
                                  Home shows a row on the Home screen. Catalog shows it in the add-on&apos;s own catalog.
                                </p>

                                {/* 1. Continue watching standalone card */}
                                {continueRowItem && (
                                  <div className="rounded-[16px] border border-[var(--yt-border)] bg-[var(--yt-surface)] px-3 py-2.5 flex items-center justify-between gap-2.5">
                                    <div className="min-w-0 flex-1">
                                      <p className="text-[13px] font-bold truncate">
                                        {continueRowItem.title}
                                      </p>
                                      <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5">
                                        {continueRowItem.subtitle}
                                      </p>
                                    </div>
                                    <div className="flex flex-col items-center gap-1 shrink-0">
                                      <SettingsToggleSwitch
                                        checked={!hiddenHomeRows[continueRowItem.key]}
                                        onChange={(next) =>
                                          setHiddenHomeRows((prev) => ({
                                            ...prev,
                                            [continueRowItem.key]: !next,
                                          }))
                                        }
                                        label="Continue watching Home"
                                      />
                                      <span className="text-[9.5px] font-semibold text-[var(--yt-muted)]">
                                        Home
                                      </span>
                                    </div>
                                  </div>
                                )}

                                {/* 2. Add-on expandable accordion cards */}
                                {byAddonGroups.map((group) => {
                                  const isExp = Boolean(expandedAddonGroups[group.tag]);
                                  const groupHomeOff = Boolean(addonsOffHome[group.tag]);
                                  const groupCatOff = Boolean(addonsOffSource[group.tag]);
                                  const homeOn = groupHomeOff
                                    ? 0
                                    : group.items.filter((r) => !hiddenHomeRows[r.key]).length;
                                  const catOn = groupCatOff
                                    ? 0
                                    : group.items.filter((r) => !rowsOffSource[r.key]).length;
                                  return (
                                    <div
                                      key={`grp-${group.tag}`}
                                      className={`rounded-[16px] border bg-[var(--yt-surface)] overflow-hidden ${
                                        isExp ? 'border-white/20' : 'border-[var(--yt-border)]'
                                      }`}
                                    >
                                      <div className="px-3 py-2.5 flex items-center justify-between gap-2">
                                        <button
                                          type="button"
                                          aria-expanded={isExp}
                                          onClick={() =>
                                            setExpandedAddonGroups((prev) => ({
                                              ...prev,
                                              [group.tag]: !prev[group.tag],
                                            }))
                                          }
                                          className="flex items-center gap-2 min-w-0 flex-1 text-left"
                                        >
                                          <ChevronRight
                                            className={`h-4 w-4 text-[var(--yt-muted)] shrink-0 transition-transform ${
                                              isExp ? 'rotate-90 text-[var(--yt-text)]' : ''
                                            }`}
                                          />
                                          <div className="min-w-0 flex-1">
                                            <p className="text-[13px] font-bold truncate">
                                              {group.name}
                                            </p>
                                            <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5 tabular-nums">
                                              {homeOn}/{group.items.length} Home · {catOn}/{group.items.length} Catalog
                                            </p>
                                          </div>
                                        </button>

                                        <div className="flex items-center gap-2.5 shrink-0">
                                          <div className="flex flex-col items-center gap-1">
                                            <SettingsToggleSwitch
                                              checked={!groupHomeOff}
                                              onChange={(next) =>
                                                setAddonsOffHome((prev) => ({
                                                  ...prev,
                                                  [group.tag]: !next,
                                                }))
                                              }
                                              label={`${group.name} Home`}
                                            />
                                            <span className="text-[9.5px] font-semibold text-[var(--yt-muted)]">
                                              Home
                                            </span>
                                          </div>
                                          <div className="flex flex-col items-center gap-1">
                                            <SettingsToggleSwitch
                                              checked={!groupCatOff}
                                              onChange={(next) =>
                                                setAddonsOffSource((prev) => ({
                                                  ...prev,
                                                  [group.tag]: !next,
                                                }))
                                              }
                                              label={`${group.name} Catalog`}
                                            />
                                            <span className="text-[9.5px] font-semibold text-[var(--yt-muted)]">
                                              Catalog
                                            </span>
                                          </div>
                                        </div>
                                      </div>

                                      {isExp && (
                                        <div className="border-t border-[var(--yt-border)] bg-black/15 divide-y divide-white/[0.04]">
                                          {group.items.map((row) => (
                                            <div
                                              key={`grp-child-${row.key}`}
                                              className="pl-8 pr-3 py-2 flex items-center justify-between gap-2"
                                            >
                                              <span className="text-[12px] font-medium text-[var(--yt-text)]/90 truncate flex-1 min-w-0">
                                                {row.title}
                                              </span>
                                              <div className="flex items-center gap-3 shrink-0">
                                                <div className={groupHomeOff ? 'opacity-40' : ''}>
                                                  <SettingsToggleSwitch
                                                    checked={!hiddenHomeRows[row.key]}
                                                    onChange={(next) =>
                                                      setHiddenHomeRows((prev) => ({
                                                        ...prev,
                                                        [row.key]: !next,
                                                      }))
                                                    }
                                                    label={`${row.title} Home`}
                                                  />
                                                </div>
                                                <div className={groupCatOff ? 'opacity-40' : ''}>
                                                  <SettingsToggleSwitch
                                                    checked={!rowsOffSource[row.key]}
                                                    onChange={(next) =>
                                                      setRowsOffSource((prev) => ({
                                                        ...prev,
                                                        [row.key]: !next,
                                                      }))
                                                    }
                                                    label={`${row.title} Catalog`}
                                                  />
                                                </div>
                                              </div>
                                            </div>
                                          ))}
                                        </div>
                                      )}
                                    </div>
                                  );
                                })}

                                {/* 3. Imported collections expandable card */}
                                {collectionRowItems.length > 0 && (() => {
                                  const isExp = Boolean(expandedAddonGroups.__collections__);
                                  const homeOn = collectionRowItems.filter(
                                    (r) => !hiddenHomeRows[r.key]
                                  ).length;
                                  return (
                                    <div
                                      className={`rounded-[16px] border bg-[var(--yt-surface)] overflow-hidden ${
                                        isExp ? 'border-white/20' : 'border-[var(--yt-border)]'
                                      }`}
                                    >
                                      <div className="px-3 py-2.5 flex items-center gap-2">
                                        <button
                                          type="button"
                                          aria-expanded={isExp}
                                          onClick={() =>
                                            setExpandedAddonGroups((prev) => ({
                                              ...prev,
                                              __collections__: !prev.__collections__,
                                            }))
                                          }
                                          className="flex items-center gap-2 min-w-0 flex-1 text-left"
                                        >
                                          <ChevronRight
                                            className={`h-4 w-4 text-[var(--yt-muted)] shrink-0 transition-transform ${
                                              isExp ? 'rotate-90 text-[var(--yt-text)]' : ''
                                            }`}
                                          />
                                          <div className="min-w-0 flex-1">
                                            <p className="text-[13px] font-bold truncate">
                                              Imported collections
                                            </p>
                                            <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5 tabular-nums">
                                              {homeOn}/{collectionRowItems.length} Home
                                            </p>
                                          </div>
                                        </button>
                                      </div>
                                      {isExp && (
                                        <div className="border-t border-[var(--yt-border)] bg-black/15 divide-y divide-white/[0.04]">
                                          {collectionRowItems.map((row) => (
                                            <div
                                              key={`grp-col-${row.key}`}
                                              className="pl-8 pr-3 py-2 flex items-center justify-between gap-2"
                                            >
                                              <span className="text-[12px] font-medium text-[var(--yt-text)]/90 truncate flex-1 min-w-0">
                                                {row.title}
                                              </span>
                                              <SettingsToggleSwitch
                                                checked={!hiddenHomeRows[row.key]}
                                                onChange={(next) =>
                                                  setHiddenHomeRows((prev) => ({
                                                    ...prev,
                                                    [row.key]: !next,
                                                  }))
                                                }
                                                label={`${row.title} Home`}
                                              />
                                            </div>
                                          ))}
                                        </div>
                                      )}
                                    </div>
                                  );
                                })()}
                              </>
                            )}

                            {/* Reset confirmation inline modal */}
                            {showResetRowsModal && (
                              <div className="p-3.5 rounded-[16px] border border-[var(--yt-border)] bg-[var(--yt-surface-2)] space-y-2.5 shadow-xl">
                                <p className="text-[13px] font-bold">Reset row order?</p>
                                <p className="text-[11.5px] text-[var(--yt-muted)] leading-snug">
                                  Restores all rows and visibility switches back to their original default order.
                                </p>
                                <div className="flex justify-end gap-2">
                                  <button
                                    type="button"
                                    onClick={() => setShowResetRowsModal(false)}
                                    className="px-3.5 py-1.5 rounded-full border border-[var(--yt-border)] text-[11.5px] font-semibold"
                                  >
                                    Cancel
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => {
                                      setUndoRowsSnapshot(captureRowsSnapshot());
                                      setHomeRowOrder([]);
                                      setHiddenHomeRows({});
                                      setRemovedHomeRows({});
                                      setRowsOffSource({});
                                      setAddonsOffHome({});
                                      setAddonsOffSource({});
                                      setRowSelectMode(false);
                                      setSelectedRowKeys({});
                                      setShowResetRowsModal(false);
                                      showNotice('Row order reset to default', true);
                                    }}
                                    className="px-3.5 py-1.5 rounded-full bg-[var(--yt-accent)] text-white text-[11.5px] font-bold"
                                  >
                                    Reset
                                  </button>
                                </div>
                              </div>
                            )}

                            {/* Restore removed rows pill when any rows were deleted */}
                            {(() => {
                              const removedCount = Object.values(removedHomeRows).filter(Boolean).length;
                              if (removedCount === 0) return null;
                              return (
                                <button
                                  type="button"
                                  onClick={() => {
                                    setUndoRowsSnapshot(captureRowsSnapshot());
                                    setRemovedHomeRows({});
                                    showNotice(`Restored ${removedCount} deleted row${removedCount === 1 ? '' : 's'}`, true);
                                  }}
                                  className="w-full h-9 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] hover:bg-white/[0.08] text-[12px] font-semibold text-[var(--yt-text)]"
                                >
                                  Restore deleted ({removedCount})
                                </button>
                              );
                            })()}

                            {/* Sticky Footer Action Bar (Rows tab only) */}
                            <div className="sticky bottom-0 z-20 -mx-3.5 px-3.5 py-2.5 bg-[var(--yt-bg)]/95 backdrop-blur-md border-t border-[var(--yt-border)] flex items-center gap-1.5">
                              <button
                                type="button"
                                onClick={() => importCollectionsInputRef.current?.click()}
                                className="flex-1 h-9 rounded-[12px] bg-[var(--yt-accent)] hover:opacity-90 text-white text-[11.5px] font-bold whitespace-nowrap px-2"
                              >
                                + Import collections
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  setCatalogRefreshNonce((n) => n + 1);
                                  showNotice('Rows refreshed from add-ons');
                                }}
                                className="h-9 px-3 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-[11.5px] font-semibold whitespace-nowrap"
                              >
                                ↻ Refresh
                              </button>
                              <button
                                type="button"
                                onClick={() => setShowResetRowsModal(true)}
                                className="h-9 px-3 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-[11.5px] font-semibold whitespace-nowrap"
                              >
                                Reset
                              </button>
                            </div>
                          </div>
                        )}
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE 3: ADDONS & SOURCES */}
                  {settingsPage === 'addons' && (() => {
                    const activeAddonCount = addons.filter((a) => {
                      const testInfo = addonTestStatus[a.manifestUrl];
                      return a.enabled !== false && testInfo?.state !== 'err';
                    }).length;
                    const issueAddonCount = addons.filter(
                      (a) => addonTestStatus[a.manifestUrl]?.state === 'err'
                    ).length;
                    const sortByPriority = layoutPrefs.streamSort === 'addon';
                    const canReorder = previewAddonFilter === 'all';
                    const filteredAddons = addons
                      .map((addon, idx) => ({ addon, idx }))
                      .filter(({ addon }) => {
                        const isEnabled = addon.enabled !== false;
                        const hasIssue = addonTestStatus[addon.manifestUrl]?.state === 'err';
                        if (previewAddonFilter === 'active') return isEnabled && !hasIssue;
                        if (previewAddonFilter === 'paused') return !isEnabled && !hasIssue;
                        if (previewAddonFilter === 'issues') return hasIssue;
                        return true;
                      });
                    const accentReadable = isDarkPreview
                      ? 'color-mix(in srgb, var(--yt-accent) 52%, white)'
                      : 'var(--yt-accent)';

                    return (
                      <div className="space-y-3 pt-1 pb-2">
                        {/* Live 3-Stat Summary Card */}
                        <section className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3">
                          <div className="grid grid-cols-3 gap-2">
                            <div className="rounded-[14px] border border-white/5 bg-black/25 px-2 py-2.5 text-center">
                              <div className="text-[20px] font-extrabold tabular-nums leading-none" style={{ color: accentReadable }}>
                                {addons.length}
                              </div>
                              <div className="text-[10.5px] font-semibold text-[var(--yt-muted)] mt-1">
                                Addons
                              </div>
                            </div>
                            <div className="rounded-[14px] border border-white/5 bg-black/25 px-2 py-2.5 text-center">
                              <div className="text-[20px] font-extrabold tabular-nums leading-none text-[#6ee7b7]">
                                {activeAddonCount}
                              </div>
                              <div className="text-[10.5px] font-semibold text-[var(--yt-muted)] mt-1">
                                Active
                              </div>
                            </div>
                            <div className="rounded-[14px] border border-white/5 bg-black/25 px-2 py-2.5 text-center">
                              <div className="text-[20px] font-extrabold tabular-nums leading-none text-[#fca5a5]">
                                {issueAddonCount}
                              </div>
                              <div className="text-[10.5px] font-semibold text-[var(--yt-muted)] mt-1">
                                Issues
                              </div>
                            </div>
                          </div>
                        </section>

                        {/* Add Addon */}
                        <div className="flex items-center justify-between px-1 pt-1">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Add addon
                          </span>
                        </div>
                        <section className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 space-y-2.5">
                          <form
                            onSubmit={(e) => {
                              e.preventDefault();
                              installAddon(manifestInput);
                            }}
                            className="space-y-2"
                          >
                            <input
                              type="url"
                              value={manifestInput}
                              onChange={(e) => setManifestInput(e.target.value)}
                              placeholder="https://.../manifest.json"
                              disabled={installingAddon}
                              className="w-full h-[41px] px-3 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/80 text-[12px] outline-none focus:border-[var(--yt-accent)] font-mono disabled:opacity-60"
                            />
                            <button
                              type="submit"
                              disabled={installingAddon}
                              className="w-full h-[41px] rounded-full bg-[var(--yt-accent)] hover:opacity-95 text-white text-[13px] font-bold flex items-center justify-center gap-2 disabled:opacity-70 transition-opacity"
                            >
                              {installingAddon ? (
                                <>
                                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                  Checking manifest...
                                </>
                              ) : (
                                'Install addon'
                              )}
                            </button>
                          </form>

                          {addonInstallError && (
                            <div className="p-2.5 rounded-[12px] border border-[#F87171]/45 bg-[#F87171]/15 text-[#FCA5A5] text-[11px] flex items-start gap-2">
                              <span className="flex-1">{addonInstallError}</span>
                              <button
                                type="button"
                                onClick={() => setAddonInstallError(null)}
                                aria-label="Dismiss error"
                                className="text-[14px] leading-none shrink-0"
                              >
                                ×
                              </button>
                            </div>
                          )}

                          <p className="text-[10.8px] text-[var(--yt-muted)] leading-snug">
                            Installed addon manifests stay stored privately on your device inside encrypted app storage.
                          </p>
                        </section>

                        {/* Installed Addons Header */}
                        <div className="flex items-center justify-between px-1 pt-1">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Installed addons
                          </span>
                          <span
                            className="text-[10.5px] font-bold px-2 py-0.5 rounded-full border tabular-nums"
                            style={{
                              background: 'color-mix(in srgb, var(--yt-accent) 20%, transparent)',
                              borderColor: 'color-mix(in srgb, var(--yt-accent) 38%, transparent)',
                              color: accentReadable,
                            }}
                          >
                            {addons.length}
                          </span>
                        </div>
                        <p className="text-[11px] text-[var(--yt-muted)] px-1 -mt-1.5 leading-snug">
                          {sortByPriority
                            ? 'Drag to set priority; sources are sorted by priority order.'
                            : `Drag to set priority; sources are currently sorted by ${getStreamSortDisplayName(layoutPrefs.streamSort).toLowerCase()}.`}
                        </p>

                        <button
                          type="button"
                          onClick={() =>
                            setLayoutPrefs((p) => ({
                              ...p,
                              streamSort: sortByPriority ? 'quality' : 'addon',
                            }))
                          }
                          className="w-full h-[38px] rounded-full text-[12px] font-bold flex items-center justify-center gap-1.5 border transition-colors"
                          style={
                            sortByPriority
                              ? {
                                  background: 'var(--yt-accent)',
                                  borderColor: 'rgba(255,255,255,0.2)',
                                  color: '#fff',
                                }
                              : {
                                  background: 'color-mix(in srgb, var(--yt-accent) 16%, transparent)',
                                  borderColor: 'color-mix(in srgb, var(--yt-accent) 40%, transparent)',
                                  color: accentReadable,
                                }
                          }
                        >
                          <ArrowUpDown className="h-3.5 w-3.5" />
                          {sortByPriority ? 'Sorting sources by priority' : 'Sort sources by priority'}
                        </button>

                        {/* Filter Chips */}
                        <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
                          {(['all', 'active', 'paused', 'issues'] as const).map((fid) => {
                            const active = previewAddonFilter === fid;
                            const label = fid[0].toUpperCase() + fid.slice(1);
                            return (
                              <button
                                key={fid}
                                type="button"
                                onClick={() => setPreviewAddonFilter(fid)}
                                className="px-3 py-1 rounded-full text-[11px] font-bold whitespace-nowrap border transition-colors"
                                style={
                                  active
                                    ? {
                                        background: 'color-mix(in srgb, var(--yt-accent) 30%, transparent)',
                                        borderColor: 'color-mix(in srgb, var(--yt-accent) 58%, transparent)',
                                        color: '#fff',
                                      }
                                    : {
                                        background: 'color-mix(in srgb, var(--yt-bg) 75%, transparent)',
                                        borderColor: 'var(--yt-border)',
                                        color: 'var(--yt-muted)',
                                      }
                                }
                              >
                                {label}
                              </button>
                            );
                          })}
                        </div>

                        {filteredAddons.length === 0 ? (
                          <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 text-center text-[12px] text-[var(--yt-muted)]">
                            {addons.length === 0
                              ? 'No addons installed yet.'
                              : 'No addons match this filter.'}
                          </div>
                        ) : (
                          <div className="space-y-2.5">
                            {filteredAddons.map(({ addon, idx }) => {
                              const isEnabled = addon.enabled !== false;
                              const isCopied = copiedAddonUrl === addon.manifestUrl;
                              const testInfo = addonTestStatus[addon.manifestUrl];
                              const hasIssue = testInfo?.state === 'err';
                              const resNames = (addon.manifest.resources ?? [])
                                .map((r) => (typeof r === 'string' ? r : r.name))
                                .slice(0, 4)
                                .join(' · ');
                              return (
                                <section
                                  key={addon.manifestUrl}
                                  className="rounded-[20px] border bg-[var(--yt-surface)] p-3 space-y-2"
                                  style={{
                                    borderColor: hasIssue
                                      ? 'rgba(248, 113, 113, 0.38)'
                                      : 'var(--yt-border)',
                                  }}
                                >
                                  <div className="flex items-start justify-between gap-2.5">
                                    <div className="flex items-center gap-2.5 min-w-0">
                                      <div
                                        className="w-[38px] h-[38px] rounded-[11px] shrink-0 flex items-center justify-center text-[15px] font-extrabold text-white border border-white/15"
                                        style={{
                                          background:
                                            'linear-gradient(145deg, color-mix(in srgb, var(--yt-accent) 48%, #1e293b), color-mix(in srgb, var(--yt-accent) 20%, #0f172a))',
                                          opacity: isEnabled ? 1 : 0.6,
                                        }}
                                      >
                                        {addon.manifest.name.slice(0, 1).toUpperCase()}
                                      </div>
                                      <div className="min-w-0">
                                        <p className="text-[13.5px] font-bold truncate leading-tight">
                                          {addon.manifest.name}
                                        </p>
                                        <div className="flex items-center gap-1.5 mt-1 flex-wrap">
                                          <span className="text-[9.8px] font-extrabold px-1.5 py-0.5 rounded-full bg-black/30 border border-white/10 tabular-nums">
                                            #{idx + 1}
                                          </span>
                                          <span
                                            className="text-[10.5px] font-semibold"
                                            style={{
                                              color: hasIssue
                                                ? '#fca5a5'
                                                : isEnabled
                                                ? '#6ee7b7'
                                                : 'var(--yt-muted)',
                                            }}
                                          >
                                            {hasIssue
                                              ? 'Unreachable'
                                              : `${isEnabled ? 'Active' : 'Paused'} · v${addon.manifest.version}`}
                                          </span>
                                        </div>
                                      </div>
                                    </div>
                                    <button
                                      type="button"
                                      role="switch"
                                      aria-checked={isEnabled}
                                      aria-label={`Enable ${addon.manifest.name}`}
                                      onClick={() => toggleAddonEnabled(addon.manifestUrl)}
                                      className="w-[42px] h-[24px] rounded-full relative transition-colors border shrink-0"
                                      style={
                                        isEnabled
                                          ? {
                                              background: 'var(--yt-accent)',
                                              borderColor: 'rgba(255,255,255,0.22)',
                                            }
                                          : {
                                              background: 'rgba(255,255,255,0.14)',
                                              borderColor: 'rgba(255,255,255,0.16)',
                                            }
                                      }
                                    >
                                      <span
                                        className={`block w-[18px] h-[18px] rounded-full shadow absolute top-[2px] transition-transform ${
                                          isEnabled
                                            ? 'translate-x-[20px] bg-white'
                                            : 'translate-x-[2px] bg-neutral-300'
                                        }`}
                                      />
                                    </button>
                                  </div>

                                  {addon.manifest.description && (
                                    <p className="text-[11px] text-[var(--yt-muted)] line-clamp-2 leading-snug">
                                      {addon.manifest.description}
                                    </p>
                                  )}

                                  {resNames && (
                                    <p className="text-[10px] font-bold truncate" style={{ color: accentReadable }}>
                                      {resNames}
                                    </p>
                                  )}

                                  {testInfo && (
                                    <p
                                      className="text-[10.5px] font-semibold"
                                      style={{
                                        color:
                                          testInfo.state === 'ok'
                                            ? '#6ee7b7'
                                            : testInfo.state === 'err'
                                            ? '#fca5a5'
                                            : accentReadable,
                                      }}
                                    >
                                      {testInfo.message}
                                    </p>
                                  )}

                                  <div className="flex items-center justify-between gap-2 pt-2 border-t border-white/10">
                                    <div className="flex items-center gap-1">
                                      <span
                                        className={`w-7 h-7 rounded-[8px] border border-white/10 bg-black/25 flex items-center justify-center text-[15px] leading-none ${
                                          canReorder ? 'opacity-100' : 'opacity-40'
                                        }`}
                                        title={canReorder ? 'Priority handle' : 'Switch to All to reorder'}
                                      >
                                        ≡
                                      </span>
                                      <button
                                        type="button"
                                        onClick={() => moveAddon(idx, -1)}
                                        disabled={!canReorder || idx === 0}
                                        aria-label="Move addon up"
                                        className="w-7 h-7 rounded-[8px] border border-white/10 bg-black/25 flex items-center justify-center disabled:opacity-35"
                                      >
                                        <ChevronUp className="h-3.5 w-3.5" />
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() => moveAddon(idx, 1)}
                                        disabled={!canReorder || idx === addons.length - 1}
                                        aria-label="Move addon down"
                                        className="w-7 h-7 rounded-[8px] border border-white/10 bg-black/25 flex items-center justify-center disabled:opacity-35"
                                      >
                                        <ChevronDown className="h-3.5 w-3.5" />
                                      </button>
                                    </div>
                                    <div className="flex items-center gap-1.5">
                                      <button
                                        type="button"
                                        onClick={() => handleTestAddon(addon)}
                                        disabled={testInfo?.state === 'testing'}
                                        aria-label={`Test ${addon.manifest.name}`}
                                        className="w-7 h-7 rounded-[8px] border border-white/10 bg-black/25 flex items-center justify-center hover:bg-white/10"
                                      >
                                        <RefreshCw
                                          className={`h-3.5 w-3.5 ${testInfo?.state === 'testing' ? 'animate-spin' : ''}`}
                                        />
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() => {
                                          navigator.clipboard?.writeText(addon.manifestUrl).catch(() => {});
                                          setCopiedAddonUrl(addon.manifestUrl);
                                          showNotice('Copied manifest URL');
                                          window.setTimeout(() => {
                                            setCopiedAddonUrl((cur) =>
                                              cur === addon.manifestUrl ? null : cur
                                            );
                                          }, 1600);
                                        }}
                                        aria-label={`Copy ${addon.manifest.name} manifest link`}
                                        className="w-7 h-7 rounded-[8px] border border-white/10 bg-black/25 flex items-center justify-center hover:bg-white/10"
                                      >
                                        {isCopied ? (
                                          <Check className="h-3.5 w-3.5 text-[#6ee7b7]" />
                                        ) : (
                                          <Link2 className="h-3.5 w-3.5" />
                                        )}
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() => removeAddon(addon.manifestUrl)}
                                        aria-label={`Delete ${addon.manifest.name}`}
                                        className="w-7 h-7 rounded-[8px] border border-[#f87171]/30 bg-[#f87171]/10 text-[#fca5a5] flex items-center justify-center hover:bg-[#f87171]/20"
                                      >
                                        <Trash2 className="h-3.5 w-3.5" />
                                      </button>
                                    </div>
                                  </div>
                                </section>
                              );
                            })}
                          </div>
                        )}

                        {virtualBridgeAddon && (
                          <section className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 space-y-1.5">
                            <div className="flex items-start justify-between gap-2.5">
                              <div className="min-w-0">
                                <p className="text-[12.5px] font-bold truncate">
                                  {virtualBridgeAddon.manifest.name}
                                </p>
                                <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5 tabular-nums">
                                  Auto-registered · {enabledCsPlugins.length} extension
                                  {enabledCsPlugins.length === 1 ? '' : 's'} ·{' '}
                                  {virtualBridgeAddon.manifest.catalogs?.length ?? 0} catalogs
                                </p>
                              </div>
                              <span className="text-[10.5px] font-semibold text-[#6ee7b7] shrink-0">
                                Built-in
                              </span>
                            </div>
                          </section>
                        )}
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE: CLOUDSTREAM */}
                  {settingsPage === 'cloudstream' && (
                    <CloudstreamBridgePanel
                      repos={csRepos}
                      onReposChange={onCsReposChange}
                      idMappings={csIdMappings}
                      onClearIdMappings={() => {
                        onCsIdMappingsChange([]);
                        showNotice('Cleared Cloudstream ID mapping cache');
                      }}
                      consentAccepted={csConsent}
                      onAcceptConsent={() => onCsConsentChange(true)}
                      onNotify={showNotice}
                      onInstallStremioAddon={upsertInstalledAddon}
                      activeRepoView={csActiveRepoView}
                      onActiveRepoViewChange={setCsActiveRepoView}
                    />
                  )}

                  {/* SUB-PAGE: PLUGINS (Nuvio) */}
                  {settingsPage === 'nuvio_plugins' && (() => {
                    const accentReadable = isDarkPreview
                      ? 'color-mix(in srgb, var(--yt-accent) 52%, white)'
                      : 'var(--yt-accent)';
                    const activePluginRepo = previewPluginActiveRepoId
                      ? previewPluginRepos.find((r) => r.id === previewPluginActiveRepoId) ?? null
                      : null;

                    const copyPluginUrl = (url: string, name: string) => {
                      navigator.clipboard?.writeText(url).catch(() => {});
                      showNotice(`Copied ${name} manifest URL`);
                    };

                    if (!previewPluginConsent) {
                      return (
                        <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 space-y-3 mt-1">
                          <p className="text-[15px] font-bold">Before you enable plugins</p>
                          <p className="text-[12px] text-[var(--yt-muted)] leading-relaxed">
                            Plugins are third-party JavaScript scrapers that run inside an isolated on-demand sandbox within TubeStream. Only HTTPS requests to public servers are allowed. Only add manifest.json links you trust.
                          </p>
                          <button
                            type="button"
                            onClick={() => setPreviewPluginConsent(true)}
                            className="w-full h-11 rounded-full bg-[var(--yt-accent)] text-white text-[13px] font-bold"
                          >
                            I understand, continue
                          </button>
                        </div>
                      );
                    }

                    // Level 2: Scoped repository providers view
                    if (activePluginRepo) {
                      const q = previewPluginQuery.trim().toLowerCase();
                      const scopedProviders = previewPluginProviders.filter(
                        (p) =>
                          p.repoId === activePluginRepo.id &&
                          (!q ||
                            p.name.toLowerCase().includes(q) ||
                            p.desc.toLowerCase().includes(q))
                      );
                      return (
                        <div className="space-y-3 pt-1 pb-2">
                          <div
                            className="rounded-[16px] border px-3.5 py-2.5 flex items-center justify-between gap-2.5"
                            style={{
                              background: 'color-mix(in srgb, var(--yt-accent) 16%, transparent)',
                              borderColor: 'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
                            }}
                          >
                            <div className="min-w-0">
                              <p className="text-[14px] font-bold truncate">{activePluginRepo.name}</p>
                              <p className="text-[11px] mt-0.5" style={{ color: accentReadable }}>
                                {activePluginRepo.version} · {activePluginRepo.count}
                              </p>
                            </div>
                            <button
                              type="button"
                              onClick={() => copyPluginUrl(activePluginRepo.url, activePluginRepo.name)}
                              className="h-8 px-3 rounded-full text-[11.5px] font-bold border shrink-0"
                              style={{
                                background: 'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                borderColor: 'color-mix(in srgb, var(--yt-accent) 44%, transparent)',
                                color: accentReadable,
                              }}
                            >
                              Copy URL
                            </button>
                          </div>

                          <div className="relative">
                            <Search className="h-4 w-4 text-[var(--yt-muted)] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                            <input
                              type="search"
                              value={previewPluginQuery}
                              onChange={(e) => setPreviewPluginQuery(e.target.value)}
                              placeholder="Search providers in this repo"
                              className="w-full h-[40px] pl-9 pr-3 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/80 text-[12.5px] outline-none focus:border-[var(--yt-accent)]"
                            />
                          </div>

                          {scopedProviders.length === 0 ? (
                            <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 text-center text-[12px] text-[var(--yt-muted)]">
                              No matching providers.
                            </div>
                          ) : (
                            <div className="space-y-2.5">
                              {scopedProviders.map((p) => {
                                const isTesting = previewPluginTestingKey === p.id;
                                return (
                                  <section
                                    key={p.id}
                                    className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 space-y-2"
                                  >
                                    <div className="flex items-start justify-between gap-2.5">
                                      <div className="min-w-0">
                                        <span
                                          className="inline-block text-[9.8px] font-bold px-2 py-0.5 rounded-full border mb-1.5"
                                          style={{
                                            background: 'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                            borderColor: 'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
                                            color: accentReadable,
                                          }}
                                        >
                                          {p.repo}
                                        </span>
                                        <p className="text-[14.5px] font-bold leading-tight">{p.name}</p>
                                      </div>
                                      <button
                                        type="button"
                                        role="switch"
                                        aria-checked={p.enabled}
                                        aria-label={`Toggle ${p.name}`}
                                        onClick={() => {
                                          setPreviewPluginProviders((prev) =>
                                            prev.map((x) =>
                                              x.id === p.id ? { ...x, enabled: !x.enabled } : x
                                            )
                                          );
                                          showNotice(`${p.name}: ${p.enabled ? 'Off' : 'On'}`);
                                        }}
                                        className="w-[42px] h-[24px] rounded-full relative transition-colors border shrink-0"
                                        style={
                                          p.enabled
                                            ? {
                                                background: 'var(--yt-accent)',
                                                borderColor: 'rgba(255,255,255,0.22)',
                                              }
                                            : {
                                                background: 'rgba(255,255,255,0.14)',
                                                borderColor: 'rgba(255,255,255,0.16)',
                                              }
                                        }
                                      >
                                        <span
                                          className={`block w-[18px] h-[18px] rounded-full shadow absolute top-[2px] transition-transform ${
                                            p.enabled
                                              ? 'translate-x-[20px] bg-white'
                                              : 'translate-x-[2px] bg-neutral-300'
                                          }`}
                                        />
                                      </button>
                                    </div>
                                    <p className="text-[11.2px] text-[var(--yt-muted)] line-clamp-2 leading-snug">
                                      {p.desc}
                                    </p>
                                    <div className="flex items-center gap-1.5 flex-wrap">
                                      <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-black/30 border border-white/10">
                                        {p.type}
                                      </span>
                                      <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-black/30 border border-white/10">
                                        {p.ver}
                                      </span>
                                    </div>
                                    <button
                                      type="button"
                                      disabled={isTesting}
                                      onClick={() => {
                                        setPreviewPluginTestingKey(p.id);
                                        window.setTimeout(() => {
                                          setPreviewPluginProviders((prev) =>
                                            prev.map((x) =>
                                              x.id === p.id
                                                ? {
                                                    ...x,
                                                    results: [
                                                      { title: 'The Matrix - (1999)', sub: '1080p | Original Audio | AAC...' },
                                                      { title: 'The Matrix - (1999)', sub: '720p | Original Audio | AAC...' },
                                                    ],
                                                  }
                                                : x
                                            )
                                          );
                                          setPreviewPluginTestingKey(null);
                                          showNotice(`${p.name} returned 2 test streams`);
                                        }, 750);
                                      }}
                                      className="w-full h-9 rounded-full text-[12px] font-bold flex items-center justify-center gap-1.5 border disabled:opacity-65"
                                      style={{
                                        background: 'color-mix(in srgb, var(--yt-accent) 22%, transparent)',
                                        borderColor: 'color-mix(in srgb, var(--yt-accent) 44%, transparent)',
                                        color: '#f3efff',
                                      }}
                                    >
                                      {isTesting && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                                      {isTesting ? 'Testing…' : 'Test Provider'}
                                    </button>
                                    {p.results && (
                                      <div className="rounded-[13px] border border-[#34d399]/25 bg-black/30 px-2.5 py-2 space-y-1.5">
                                        <div className="flex items-center justify-between text-[11px] font-bold text-[#6ee7b7]">
                                          <span>Test results ({p.results.length})</span>
                                          <span>OK</span>
                                        </div>
                                        {p.results.map((res, rIdx) => (
                                          <div
                                            key={rIdx}
                                            className={`text-[11px] ${rIdx > 0 ? 'pt-1.5 border-t border-white/10' : ''}`}
                                          >
                                            <p className="font-semibold">{res.title}</p>
                                            <p className="text-[10.2px] text-[var(--yt-muted)]">{res.sub}</p>
                                          </div>
                                        ))}
                                      </div>
                                    )}
                                  </section>
                                );
                              })}
                            </div>
                          )}
                        </div>
                      );
                    }

                    // Level 1: Main Plugins screen
                    return (
                      <div className="space-y-3 pt-1 pb-2">
                        {previewPluginBanner && (
                          <div className="rounded-[15px] border border-[#fbbf24]/30 bg-[#fbbf24]/12 px-3 py-2.5 flex items-center justify-between gap-2 text-[11.5px] text-[#fde68a]">
                            <div className="flex items-center gap-2 min-w-0">
                              <AlertCircle className="h-4 w-4 shrink-0" />
                              <span className="leading-snug">{previewPluginBanner}</span>
                            </div>
                            <button
                              type="button"
                              onClick={() => setPreviewPluginBanner(null)}
                              aria-label="Dismiss banner"
                              className="w-6 h-6 rounded-[8px] bg-white/10 flex items-center justify-center shrink-0"
                            >
                              <X className="h-3.5 w-3.5" />
                            </button>
                          </div>
                        )}

                        {/* Overview Card */}
                        <div className="flex items-center justify-between px-1">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Overview
                          </span>
                        </div>
                        <section className="rounded-[22px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 space-y-3">
                          <div className="flex flex-wrap gap-1.5">
                            <span className="inline-flex items-center px-2.5 py-1 rounded-full text-[10.5px] font-bold bg-black/25 border border-white/10">
                              {previewPluginRepos.length} repos
                            </span>
                            <span className="inline-flex items-center px-2.5 py-1 rounded-full text-[10.5px] font-bold bg-black/25 border border-white/10">
                              65 providers
                            </span>
                            <span
                              className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border"
                              style={
                                previewPluginEnabled
                                  ? {
                                      background: 'rgba(52,211,153,0.14)',
                                      borderColor: 'rgba(52,211,153,0.28)',
                                      color: '#6ee7b7',
                                    }
                                  : {
                                      background: 'rgba(0,0,0,0.25)',
                                      borderColor: 'rgba(255,255,255,0.1)',
                                      color: 'var(--yt-muted)',
                                    }
                              }
                            >
                              <span className="w-1.5 h-1.5 rounded-full bg-current" />
                              {previewPluginEnabled ? 'Plugins enabled' : 'Plugins disabled'}
                            </span>
                          </div>

                          <div className="rounded-[15px] border border-white/5 bg-black/25 px-3 divide-y divide-white/10">
                            {[
                              {
                                title: 'Enable plugin providers',
                                sub: 'Use them when searching for streams.',
                                checked: previewPluginEnabled,
                                onToggle: () => {
                                  const next = !previewPluginEnabled;
                                  setPreviewPluginEnabled(next);
                                  showNotice(next ? 'Plugin providers enabled' : 'Plugin providers disabled');
                                },
                              },
                              {
                                title: 'Group providers by repository',
                                sub: 'In streams, show the repository name instead of each source.',
                                checked: previewPluginGroupByRepo,
                                onToggle: () => {
                                  const next = !previewPluginGroupByRepo;
                                  setPreviewPluginGroupByRepo(next);
                                  showNotice(`Group by repository: ${next ? 'On' : 'Off'}`);
                                },
                              },
                              {
                                title: 'Update plugins daily',
                                sub: 'Runs new code from the author without asking. New providers stay off.',
                                checked: previewPluginAutoUpdate,
                                onToggle: () => {
                                  const next = !previewPluginAutoUpdate;
                                  setPreviewPluginAutoUpdate(next);
                                  showNotice(`Daily updates: ${next ? 'On' : 'Off'}`);
                                },
                              },
                            ].map((row) => (
                              <div key={row.title} className="py-2.5 flex items-center justify-between gap-2.5">
                                <div className="min-w-0">
                                  <p className="text-[12.5px] font-semibold">{row.title}</p>
                                  <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-0.5">
                                    {row.sub}
                                  </p>
                                </div>
                                <button
                                  type="button"
                                  role="switch"
                                  aria-checked={row.checked}
                                  aria-label={row.title}
                                  onClick={row.onToggle}
                                  className="w-[42px] h-[24px] rounded-full relative transition-colors border shrink-0"
                                  style={
                                    row.checked
                                      ? {
                                          background: 'var(--yt-accent)',
                                          borderColor: 'rgba(255,255,255,0.22)',
                                        }
                                      : {
                                          background: 'rgba(255,255,255,0.14)',
                                          borderColor: 'rgba(255,255,255,0.16)',
                                        }
                                  }
                                >
                                  <span
                                    className={`block w-[18px] h-[18px] rounded-full shadow absolute top-[2px] transition-transform ${
                                      row.checked
                                        ? 'translate-x-[20px] bg-white'
                                        : 'translate-x-[2px] bg-neutral-300'
                                    }`}
                                  />
                                </button>
                              </div>
                            ))}
                          </div>

                          <button
                            type="button"
                            onClick={() => {
                              setPreviewPluginProviders((prev) =>
                                prev.map((x) => ({ ...x, results: null }))
                              );
                              showNotice('Saved test results cleared');
                            }}
                            className="w-full h-[38px] rounded-full border border-white/15 bg-white/5 hover:bg-white/10 text-[12.5px] font-semibold transition-colors"
                          >
                            Clear saved results
                          </button>
                        </section>

                        {/* Add repository */}
                        <div className="flex items-center justify-between px-1 pt-1">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Add repository
                          </span>
                        </div>
                        <section className="rounded-[22px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 space-y-2.5">
                          <input
                            type="url"
                            value={previewPluginDraftUrl}
                            onChange={(e) => setPreviewPluginDraftUrl(e.target.value)}
                            placeholder="Plugin manifest URL"
                            className="w-full h-[41px] px-3 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/80 text-[12.5px] outline-none focus:border-[var(--yt-accent)]"
                          />
                          <button
                            type="button"
                            onClick={() => {
                              if (!previewPluginDraftUrl.trim()) {
                                showNotice('Enter a plugin manifest URL first');
                                return;
                              }
                              setPreviewPluginDraftUrl('');
                              showNotice('Fetching plugin manifest…');
                            }}
                            className="w-full h-[42px] rounded-full bg-[var(--yt-accent)] hover:opacity-95 text-white text-[13px] font-bold transition-opacity"
                          >
                            Install Plugin Repository
                          </button>
                        </section>

                        {/* Installed repositories (manifest URL hidden; tap to open, long-press to copy) */}
                        <div className="flex items-center justify-between px-1 pt-1">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Installed repositories
                          </span>
                          <span
                            className="text-[10.5px] font-bold px-2 py-0.5 rounded-full border tabular-nums"
                            style={{
                              background: 'color-mix(in srgb, var(--yt-accent) 20%, transparent)',
                              borderColor: 'color-mix(in srgb, var(--yt-accent) 38%, transparent)',
                              color: accentReadable,
                            }}
                          >
                            {previewPluginRepos.length}
                          </span>
                        </div>
                        <p className="text-[10.8px] text-[var(--yt-muted)] px-1 -mt-1.5">
                          Tap a repository to open its providers · Long-press to copy manifest URL
                        </p>

                        <div className="space-y-2.5">
                          {previewPluginRepos.map((repo) => (
                            <section
                              key={repo.id}
                              role="button"
                              tabIndex={0}
                              onPointerDown={() => {
                                pluginDidLongPressRef.current = false;
                                if (pluginPressTimerRef.current) {
                                  window.clearTimeout(pluginPressTimerRef.current);
                                }
                                pluginPressTimerRef.current = window.setTimeout(() => {
                                  pluginDidLongPressRef.current = true;
                                  copyPluginUrl(repo.url, repo.name);
                                }, 480);
                              }}
                              onPointerUp={() => {
                                if (pluginPressTimerRef.current) {
                                  window.clearTimeout(pluginPressTimerRef.current);
                                }
                              }}
                              onPointerLeave={() => {
                                if (pluginPressTimerRef.current) {
                                  window.clearTimeout(pluginPressTimerRef.current);
                                }
                              }}
                              onClick={() => {
                                if (pluginDidLongPressRef.current) {
                                  pluginDidLongPressRef.current = false;
                                  return;
                                }
                                setPreviewPluginQuery('');
                                setPreviewPluginActiveRepoId(repo.id);
                              }}
                              onKeyDown={(e) => {
                                if (e.key === 'Enter' || e.key === ' ') {
                                  e.preventDefault();
                                  setPreviewPluginQuery('');
                                  setPreviewPluginActiveRepoId(repo.id);
                                }
                              }}
                              className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 space-y-2.5 cursor-pointer select-none hover:border-[var(--yt-accent)]/40 transition-colors"
                            >
                              <div className="flex items-start justify-between gap-2">
                                <div className="min-w-0">
                                  <p className="text-[14.5px] font-bold truncate">{repo.name}</p>
                                  <p className="text-[11px] text-[var(--yt-muted)] mt-0.5">
                                    {repo.version} · {repo.count}
                                  </p>
                                </div>
                                <ChevronRight className="h-4 w-4 text-[var(--yt-muted)] shrink-0 mt-0.5" />
                              </div>
                              <div
                                className="flex items-center justify-end gap-2"
                                onPointerDown={(e) => e.stopPropagation()}
                                onClick={(e) => e.stopPropagation()}
                              >
                                <button
                                  type="button"
                                  onClick={() => showNotice(`Refreshing ${repo.name}…`)}
                                  className="h-8 px-3 rounded-full text-[11.5px] font-bold border"
                                  style={{
                                    background: 'color-mix(in srgb, var(--yt-accent) 16%, transparent)',
                                    borderColor: 'color-mix(in srgb, var(--yt-accent) 44%, transparent)',
                                    color: accentReadable,
                                  }}
                                >
                                  Refresh
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setPreviewPluginRepos((prev) =>
                                      prev.filter((r) => r.id !== repo.id)
                                    );
                                    showNotice(`Deleted ${repo.name}`);
                                  }}
                                  className="h-8 px-3 rounded-full text-[11.5px] font-bold border border-[#f87171]/35 bg-[#f87171]/10 text-[#fca5a5]"
                                >
                                  Delete
                                </button>
                              </div>
                            </section>
                          ))}
                        </div>
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE: BUILT-IN PENCARIMOVIE */}
                  {settingsPage === 'pencarimovie' && (
                    <>
                      <SettingsSectionHeader title="Embedded local server" />
                      <SettingsCard className="p-3.5 space-y-2">
                        <p className="text-[14px] font-bold">Built-in PencariMovie</p>
                        <p className="text-[12px] text-[var(--yt-muted)] leading-relaxed">
                          Runs locally inside the Android app when you request streams and stops automatically when idle.
                        </p>
                        <SettingsToggleRow
                          title="Enable Built-in PencariMovie"
                          subtitle="Registers PencariMovie as a local source inside TubeStream"
                          checked={previewPencariEnabled}
                          onChange={(v) => setPreviewPencariEnabled(v)}
                        />
                      </SettingsCard>
                    </>
                  )}

                  {/* SUB-PAGE: P2P TORRENTS */}
                  {settingsPage === 'torrent' && (
                    <div className="space-y-3 pt-1 pb-2">
                      <SettingsCard className="p-3.5">
                        <div className="flex items-start gap-2.5">
                          <div className="h-8 w-8 rounded-[10px] bg-[var(--yt-surface-2)] border border-[var(--yt-border)] flex items-center justify-center shrink-0">
                            <Zap className="h-4 w-4 text-[var(--yt-accent)]" />
                          </div>
                          <div className="min-w-0">
                            <p className="text-[12.5px] font-bold text-[var(--yt-text)] leading-tight">
                              Android P2P Engine Preview
                            </p>
                            <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-1">
                              Live torrent streaming runs inside the Android app using libtorrent4j (Android 9+, arm64-v8a). Direct HTTP/Debrid links always rank first.
                            </p>
                          </div>
                        </div>
                      </SettingsCard>

                      <SettingsSectionHeader title="General" />
                      <SettingsCard className="px-3 py-1 divide-y divide-[var(--yt-border)]">
                        <SettingsToggleRow
                          title="Enable P2P Torrents"
                          subtitle="Opt-in only. Shares your IP with swarm peers and uses upload bandwidth."
                          checked={torrentPrefs.enabled}
                          onChange={(v) => setTorrentPrefs((p) => ({ ...p, enabled: v }))}
                        />
                        <SettingsToggleRow
                          title="Warn Before Cellular P2P"
                          subtitle="Confirm before streaming torrents on metered mobile data."
                          checked={torrentPrefs.warnOnCellular}
                          onChange={(v) => setTorrentPrefs((p) => ({ ...p, warnOnCellular: v }))}
                        />
                        <SettingsToggleRow
                          title="Keep Last Stream"
                          subtitle="Defer cache cleanup until the next torrent session starts."
                          checked={torrentPrefs.keepLastStream}
                          onChange={(v) => setTorrentPrefs((p) => ({ ...p, keepLastStream: v }))}
                        />
                      </SettingsCard>

                      <SettingsSectionHeader title="Network Profile" />
                      <SettingsCard className="p-3">
                        <SettingsSegmentedRow
                          options={[
                            { id: 'auto', label: 'Auto (Wi-Fi / Cell)' },
                            { id: 'data_saver', label: 'Data Saver' },
                          ]}
                          value={torrentPrefs.networkMode}
                          onChange={(v) =>
                            setTorrentPrefs((p) => ({
                              ...p,
                              networkMode: v === 'data_saver' ? 'data_saver' : 'auto',
                            }))
                          }
                        />
                      </SettingsCard>

                      <SettingsSectionHeader title="Post-session Cache Cleanup Cap" />
                      <SettingsCard className="p-3 space-y-2.5">
                        <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug">
                          Cleanup target after playback exits (active sessions may grow toward file size). 3 GB requires verified storage and 4 GB+ free on Android.
                        </p>
                        <SettingsSegmentedRow
                          options={[
                            { id: 512, label: '512 MB' },
                            { id: 1536, label: '1.5 GB' },
                            { id: 3072, label: '3 GB' },
                          ]}
                          value={torrentPrefs.cacheCapMb}
                          onChange={(v) =>
                            setTorrentPrefs((p) => ({
                              ...p,
                              cacheCapMb: v === 1536 || v === 3072 ? v : 512,
                            }))
                          }
                        />
                        <button
                          type="button"
                          onClick={() =>
                            showNotice('Cache clearing runs on Android (no local torrent files in browser preview).')
                          }
                          className="w-full h-9 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[11.5px] font-semibold text-[var(--yt-text)] hover:bg-[var(--yt-surface-2)] active:scale-[0.99] transition"
                        >
                          Clear Torrent Cache
                        </button>
                      </SettingsCard>

                      <SettingsSectionHeader title="Advanced Tuning" />
                      <SettingsCard className="p-3 space-y-3">
                        <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug">
                          Leave on Auto unless troubleshooting. High values are automatically clamped on low-memory Android devices to prevent crashes.
                        </p>
                        <div className="border-y border-[var(--yt-border)] py-0.5">
                          <SettingsToggleRow
                            title="Pause on Idle"
                            subtitle="Pause swarm traffic while paused with 20s+ buffered to save battery and data."
                            checked={torrentPrefs.pauseOnIdle}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, pauseOnIdle: v }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <div>
                            <p className="text-[12px] font-semibold text-[var(--yt-text)]">Upload Rate Limit</p>
                            <p className="text-[10px] text-[var(--yt-muted)]">Cap outgoing P2P bandwidth while streaming.</p>
                          </div>
                          <SettingsSegmentedRow
                            wrap
                            options={[
                              { id: -1, label: 'Auto' },
                              { id: 64, label: '64 KB/s' },
                              { id: 128, label: '128 KB/s' },
                              { id: 256, label: '256 KB/s' },
                              { id: 512, label: '512 KB/s' },
                              { id: 0, label: 'Unlimited' },
                            ]}
                            value={torrentPrefs.uploadLimitKbps}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, uploadLimitKbps: Number(v) }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <div>
                            <p className="text-[12px] font-semibold text-[var(--yt-text)]">Readahead Window</p>
                            <p className="text-[10px] text-[var(--yt-muted)]">How far ahead of playback pieces are prioritized.</p>
                          </div>
                          <SettingsSegmentedRow
                            wrap
                            options={[
                              { id: 0, label: 'Auto' },
                              { id: 8, label: '8 MB' },
                              { id: 16, label: '16 MB' },
                              { id: 32, label: '32 MB' },
                              { id: 48, label: '48 MB' },
                            ]}
                            value={torrentPrefs.readaheadMb}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, readaheadMb: Number(v) }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <div>
                            <p className="text-[12px] font-semibold text-[var(--yt-text)]">Startup Preload Target</p>
                            <p className="text-[10px] text-[var(--yt-muted)]">Data buffered before the first frame starts playing.</p>
                          </div>
                          <SettingsSegmentedRow
                            options={[
                              { id: 0, label: 'Auto' },
                              { id: 2, label: '2 MB' },
                              { id: 4, label: '4 MB' },
                              { id: 6, label: '6 MB' },
                            ]}
                            value={torrentPrefs.preloadMb}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, preloadMb: Number(v) }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <div>
                            <p className="text-[12px] font-semibold text-[var(--yt-text)]">Max Peer Connections</p>
                            <p className="text-[10px] text-[var(--yt-muted)]">Higher caps can boost speed at higher RAM and battery cost.</p>
                          </div>
                          <SettingsSegmentedRow
                            options={[
                              { id: 0, label: 'Auto' },
                              { id: 30, label: '30' },
                              { id: 60, label: '60' },
                              { id: 100, label: '100' },
                            ]}
                            value={torrentPrefs.maxPeers}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, maxPeers: Number(v) }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <div>
                            <p className="text-[12px] font-semibold text-[var(--yt-text)]">Startup Timeout</p>
                            <p className="text-[10px] text-[var(--yt-muted)]">Max wait before falling back to the next source.</p>
                          </div>
                          <SettingsSegmentedRow
                            options={[
                              { id: 0, label: 'Auto' },
                              { id: 30, label: '30s' },
                              { id: 60, label: '60s' },
                              { id: 90, label: '90s' },
                            ]}
                            value={torrentPrefs.timeoutSec}
                            onChange={(v) => setTorrentPrefs((p) => ({ ...p, timeoutSec: Number(v) }))}
                          />
                        </div>

                        <button
                          type="button"
                          onClick={() => {
                            setTorrentPrefs((p) => ({
                              ...p,
                              uploadLimitKbps: DEFAULT_TORRENT_PREFS.uploadLimitKbps,
                              readaheadMb: DEFAULT_TORRENT_PREFS.readaheadMb,
                              preloadMb: DEFAULT_TORRENT_PREFS.preloadMb,
                              maxPeers: DEFAULT_TORRENT_PREFS.maxPeers,
                              timeoutSec: DEFAULT_TORRENT_PREFS.timeoutSec,
                              pauseOnIdle: DEFAULT_TORRENT_PREFS.pauseOnIdle,
                            }));
                            showNotice('Advanced tuning reset to Auto defaults');
                          }}
                          className="w-full h-9 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[11.5px] font-semibold text-[var(--yt-text)] hover:bg-[var(--yt-surface-2)] active:scale-[0.99] transition"
                        >
                          Reset Tuning to Auto
                        </button>
                      </SettingsCard>
                    </div>
                  )}

                  {/* SUB-PAGE: TELEGRAM */}
                  {settingsPage === 'telegram' && (() => {
                    const enabledChannelCount = previewTgChannels.filter(
                      (c) => c.showTab || c.videoSource
                    ).length;
                    const normalizedChannelQuery = previewTgChannelQuery.trim().toLowerCase();
                    const filteredChannels = previewTgChannels.filter((c) =>
                      c.name.toLowerCase().includes(normalizedChannelQuery)
                    );
                    const triggerTgSync = () => {
                      if (previewTgSyncing) return;
                      if (tgSyncTimerRef.current) {
                        window.clearTimeout(tgSyncTimerRef.current);
                      }
                      setPreviewTgSyncing(true);
                      tgSyncTimerRef.current = window.setTimeout(() => {
                        setPreviewTgSyncing(false);
                        showNotice(`${previewTgChannels.length} channels synced`);
                      }, 850);
                    };

                    return (
                      <div className="space-y-3.5 pt-1 pb-2">
                        {/* Telegram Account / Sign-in Hero Card */}
                        <section
                          className="relative overflow-hidden rounded-[22px] border border-[var(--yt-border)] p-4"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 90%, white 10%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                            boxShadow:
                              '0 1px 0 rgba(255, 255, 255, 0.08) inset, 0 14px 32px -18px rgba(0, 0, 0, 0.55)',
                          }}
                        >
                          <div
                            aria-hidden="true"
                            className="pointer-events-none absolute inset-0"
                            style={{
                              background:
                                'radial-gradient(ellipse 80% 50% at 88% 0%, rgba(42, 171, 238, 0.18), transparent 65%)',
                            }}
                          />

                          <div className="relative flex items-center justify-between gap-2.5 mb-3.5">
                            <div className="flex items-center gap-3 min-w-0">
                              <div
                                aria-hidden="true"
                                className="relative h-11.5 w-11.5 rounded-[15px] border border-white/25 text-white font-extrabold text-[18px] flex items-center justify-center shrink-0"
                                style={{
                                  background: 'linear-gradient(145deg, #2AABEE 0%, #1D7FB8 100%)',
                                  boxShadow: '0 10px 22px -10px rgba(42, 171, 238, 0.65)',
                                }}
                              >
                                {previewTgMode !== 'none' ? (
                                  previewTgMode === 'account' ? 'R' : 'B'
                                ) : (
                                  <Cloud className="h-5 w-5" />
                                )}
                                {previewTgMode !== 'none' && (
                                  <span
                                    className="absolute -right-0.5 -bottom-0.5 h-3.5 w-3.5 rounded-full bg-[#34D399] border-[2.5px]"
                                    style={{ borderColor: 'var(--yt-surface)' }}
                                  />
                                )}
                              </div>
                              <div className="min-w-0">
                                <h3 className="text-[16px] font-bold tracking-[-0.015em] leading-tight truncate">
                                  {previewTgMode === 'account'
                                    ? 'R Ahmed'
                                    : previewTgMode === 'bot'
                                    ? 'TubeStream Bot'
                                    : 'Telegram'}
                                </h3>
                                <div
                                  className={`text-[11.5px] font-semibold mt-0.5 truncate ${
                                    previewTgMode !== 'none'
                                      ? isDarkPreview
                                        ? 'text-[#6EE7B7]'
                                        : 'text-emerald-700'
                                      : 'text-[var(--yt-muted)]'
                                  }`}
                                >
                                  {previewTgMode === 'account'
                                    ? 'Connected · Account Login'
                                    : previewTgMode === 'bot'
                                    ? 'Connected · Bot Token'
                                    : previewTgKeysSaved
                                    ? 'Ready to connect'
                                    : 'Not connected'}
                                </div>
                              </div>
                            </div>

                            {previewTgMode !== 'none' ? (
                              <span
                                className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border shrink-0 whitespace-nowrap ${
                                  isDarkPreview
                                    ? 'bg-[#34D399]/14 text-[#6EE7B7] border-[#34D399]/28'
                                    : 'bg-emerald-500/12 text-emerald-700 border-emerald-600/25'
                                }`}
                              >
                                <span className="h-1.5 w-1.5 rounded-full bg-current" />
                                Live
                              </span>
                            ) : (
                              <span className="inline-flex items-center px-2.5 py-1 rounded-full text-[10.5px] font-bold border border-[var(--yt-border)] bg-black/15 text-[var(--yt-muted)] shrink-0">
                                Offline
                              </span>
                            )}
                          </div>

                          {previewTgMode !== 'none' ? (
                            <div className="relative space-y-2">
                              <div
                                className={`grid gap-2 ${
                                  previewTgMode === 'account' ? 'grid-cols-[1fr_1.2fr]' : 'grid-cols-1'
                                }`}
                              >
                                {previewTgMode === 'account' && (
                                  <button
                                    type="button"
                                    disabled={previewTgSyncing}
                                    onClick={triggerTgSync}
                                    className="min-h-[42px] h-10.5 rounded-full text-white text-[12.5px] font-bold inline-flex items-center justify-center gap-1.5 transition-all active:scale-[0.98] disabled:opacity-65 whitespace-nowrap"
                                    style={{
                                      background:
                                        'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                      boxShadow:
                                        '0 8px 20px -10px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                    }}
                                  >
                                    {previewTgSyncing ? (
                                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                    ) : (
                                      <RefreshCw className="h-3.5 w-3.5" />
                                    )}
                                    <span>{previewTgSyncing ? 'Syncing…' : 'Sync now'}</span>
                                  </button>
                                )}
                                <button
                                  type="button"
                                  onClick={() => setConfirmAction('tg-switch-mode')}
                                  className="min-h-[42px] h-10.5 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[12.5px] font-semibold inline-flex items-center justify-center transition-colors whitespace-nowrap"
                                >
                                  {previewTgMode === 'account' ? 'Use Bot Token' : 'Use Account Login'}
                                </button>
                              </div>

                              <button
                                type="button"
                                onClick={() => setConfirmAction('tg-signout')}
                                className={`w-full min-h-[40px] h-10 rounded-full border text-[12.5px] font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                                  isDarkPreview
                                    ? 'border-[#F87171]/28 bg-[#F87171]/10 hover:bg-[#F87171]/16 text-[#FCA5A5]'
                                    : 'border-red-600/25 bg-red-500/10 hover:bg-red-500/15 text-red-700'
                                }`}
                              >
                                <LogOut className="h-3.5 w-3.5" />
                                <span>Sign out</span>
                              </button>
                            </div>
                          ) : !previewTgKeysSaved ? (
                            <p className="relative text-[12px] leading-relaxed text-[var(--yt-muted)]">
                              Save your Telegram API ID and API hash below to sign in over encrypted
                              MTProto with no external server.
                            </p>
                          ) : (
                            <div className="relative space-y-2.5">
                              <div className="grid grid-cols-2 gap-2">
                                {([
                                  { id: 'account', label: 'Account Login' },
                                  { id: 'bot', label: 'Bot Token' },
                                ] as const).map((opt) => {
                                  const active = previewTgSignInTab === opt.id;
                                  return (
                                    <button
                                      key={opt.id}
                                      type="button"
                                      onClick={() => setPreviewTgSignInTab(opt.id)}
                                      className={`h-9.5 rounded-full text-[12px] font-bold border transition-all whitespace-nowrap ${
                                        active
                                          ? 'text-white border-white/20'
                                          : 'text-[var(--yt-muted)] border-[var(--yt-border)] bg-black/20 hover:bg-white/[0.06]'
                                      }`}
                                      style={
                                        active
                                          ? {
                                              background:
                                                'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                            }
                                          : undefined
                                      }
                                    >
                                      {opt.label}
                                    </button>
                                  );
                                })}
                              </div>

                              <p className="text-[11.5px] leading-relaxed text-[#F5C518]">
                                {previewTgSignInTab === 'bot'
                                  ? 'A bot only sees videos that arrive while it is connected, not older ones.'
                                  : 'Gives this app your whole account. CloudStream extensions run in the same app, so use a spare account.'}
                              </p>

                              {previewTgSignInTab === 'account' ? (
                                <input
                                  type="tel"
                                  value={previewTgPhoneDraft}
                                  onChange={(e) => setPreviewTgPhoneDraft(e.target.value)}
                                  placeholder="Phone number with country code"
                                  className="w-full h-10.5 rounded-[14px] border border-[var(--yt-border)] bg-black/25 px-3.5 text-[13px] outline-none focus:border-[var(--yt-accent)]"
                                />
                              ) : (
                                <input
                                  type="password"
                                  value={previewTgBotDraft}
                                  onChange={(e) => setPreviewTgBotDraft(e.target.value)}
                                  placeholder="Bot token from @BotFather"
                                  className="w-full h-10.5 rounded-[14px] border border-[var(--yt-border)] bg-black/25 px-3.5 text-[13px] outline-none focus:border-[var(--yt-accent)]"
                                />
                              )}

                              <button
                                type="button"
                                onClick={() => {
                                  const nextMode = previewTgSignInTab;
                                  setPreviewTgMode(nextMode);
                                  showNotice(
                                    nextMode === 'account'
                                      ? 'Signed in as R Ahmed'
                                      : 'Connected via Bot Token'
                                  );
                                }}
                                className="w-full min-h-[42px] h-10.5 rounded-full text-white text-[12.5px] font-bold inline-flex items-center justify-center transition-all active:scale-[0.98] whitespace-nowrap"
                                style={{
                                  background:
                                    'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                  boxShadow:
                                    '0 8px 20px -10px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                }}
                              >
                                {previewTgSignInTab === 'account' ? 'Send code' : 'Connect bot'}
                              </button>
                            </div>
                          )}
                        </section>

                        {/* API Keys Section */}
                        <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 pt-1">
                          API keys
                        </div>
                        <section
                          className="rounded-[22px] border border-[var(--yt-border)] p-3.5"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                          }}
                        >
                          {previewTgKeysSaved && !previewTgEditingKeys ? (
                            <div className="flex items-center justify-between gap-2.5">
                              <div className="flex items-center gap-2.5 min-w-0">
                                <div
                                  aria-hidden="true"
                                  className={`h-9 w-9 rounded-[12px] border grid place-items-center shrink-0 ${
                                    isDarkPreview
                                      ? 'bg-[#2AABEE]/16 border-[#2AABEE]/32 text-[#7DD3FC]'
                                      : 'bg-sky-500/12 border-sky-600/25 text-sky-700'
                                  }`}
                                >
                                  <KeyRound className="h-4 w-4" />
                                </div>
                                <div className="min-w-0">
                                  <div className="text-[13px] font-semibold leading-tight truncate">
                                    Saved on this phone
                                  </div>
                                  <div className="text-[10.8px] text-[var(--yt-muted)] mt-0.5 truncate">
                                    Encrypted locally
                                  </div>
                                </div>
                              </div>
                              <div className="flex items-center gap-1.5 shrink-0">
                                <button
                                  type="button"
                                  onClick={() => setPreviewTgEditingKeys(true)}
                                  className="h-8 px-3 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.12] text-[11.5px] font-semibold transition-colors whitespace-nowrap"
                                >
                                  Change
                                </button>
                                <button
                                  type="button"
                                  onClick={() => setConfirmAction('tg-remove-keys')}
                                  className={`h-8 px-3 rounded-full border text-[11.5px] font-semibold transition-colors whitespace-nowrap ${
                                    isDarkPreview
                                      ? 'border-[#F87171]/28 bg-[#F87171]/10 hover:bg-[#F87171]/16 text-[#FCA5A5]'
                                      : 'border-red-600/25 bg-red-500/10 hover:bg-red-500/15 text-red-700'
                                  }`}
                                >
                                  Remove
                                </button>
                              </div>
                            </div>
                          ) : (
                            <div className="space-y-2.5">
                              <div className="flex items-center gap-2.5">
                                <div
                                  aria-hidden="true"
                                  className={`h-9 w-9 rounded-[12px] border grid place-items-center shrink-0 ${
                                    isDarkPreview
                                      ? 'bg-[#2AABEE]/16 border-[#2AABEE]/32 text-[#7DD3FC]'
                                      : 'bg-sky-500/12 border-sky-600/25 text-sky-700'
                                  }`}
                                >
                                  <KeyRound className="h-4 w-4" />
                                </div>
                                <div className="min-w-0">
                                  <div className="text-[13px] font-bold leading-tight">
                                    Telegram API credentials
                                  </div>
                                  <div className="text-[11px] text-[var(--yt-muted)] mt-0.5 leading-snug">
                                    Create them at my.telegram.org. Stored encrypted and never backed up.
                                  </div>
                                </div>
                              </div>
                              <input
                                type="number"
                                value={previewTgApiId}
                                onChange={(e) => setPreviewTgApiId(e.target.value)}
                                placeholder="API ID"
                                className="w-full h-10 rounded-[14px] border border-[var(--yt-border)] bg-black/25 px-3.5 text-[13px] outline-none focus:border-[var(--yt-accent)]"
                              />
                              <input
                                type="password"
                                value={previewTgApiHash}
                                onChange={(e) => setPreviewTgApiHash(e.target.value)}
                                placeholder="API hash"
                                className="w-full h-10 rounded-[14px] border border-[var(--yt-border)] bg-black/25 px-3.5 text-[13px] outline-none focus:border-[var(--yt-accent)]"
                              />
                              <div className="flex items-center gap-2">
                                <button
                                  type="button"
                                  onClick={() => {
                                    if (!previewTgApiId.trim() || !previewTgApiHash.trim()) {
                                      showNotice('Enter both API ID and API hash');
                                      return;
                                    }
                                    setPreviewTgKeysSaved(true);
                                    setPreviewTgEditingKeys(false);
                                    showNotice('API credentials saved encrypted on device');
                                  }}
                                  className="flex-1 h-10 rounded-full text-white text-[12.5px] font-bold"
                                  style={{
                                    background:
                                      'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                  }}
                                >
                                  Save
                                </button>
                                <button
                                  type="button"
                                  onClick={() => showNotice('Opens my.telegram.org in browser')}
                                  className="flex-1 h-10 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[12px] font-semibold"
                                >
                                  Get keys
                                </button>
                                {previewTgKeysSaved && (
                                  <button
                                    type="button"
                                    onClick={() => setPreviewTgEditingKeys(false)}
                                    className="px-4 h-10 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[12px] font-semibold"
                                  >
                                    Cancel
                                  </button>
                                )}
                              </div>
                            </div>
                          )}
                        </section>

                        {/* Channels Section */}
                        {previewTgMode !== 'none' && (
                          <>
                            <div className="flex items-center justify-between gap-2 px-1 pt-1">
                              <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                                Channels ({previewTgChannels.length})
                              </span>
                              <span
                                className="text-[10.5px] font-bold px-2.5 py-0.5 rounded-full border tabular-nums"
                                style={{
                                  backgroundColor:
                                    'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                  borderColor:
                                    'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
                                  color: isDarkPreview
                                    ? 'color-mix(in srgb, var(--yt-accent) 45%, white)'
                                    : 'var(--yt-accent)',
                                }}
                              >
                                {enabledChannelCount} enabled
                              </span>
                            </div>

                            <div className="relative">
                              <Search className="h-4 w-4 text-[var(--yt-muted)] absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                              <input
                                type="search"
                                value={previewTgChannelQuery}
                                onChange={(e) => setPreviewTgChannelQuery(e.target.value)}
                                placeholder="Search channels"
                                aria-label="Search channels"
                                className="w-full h-10.5 rounded-[14px] border border-[var(--yt-border)] bg-black/25 pl-9.5 pr-3.5 text-[13px] outline-none focus:border-[var(--yt-accent)]"
                              />
                            </div>

                            <div className="flex items-center gap-2">
                              <button
                                type="button"
                                onClick={() => {
                                  setPreviewTgChannels((prev) =>
                                    prev.map((c) =>
                                      c.name.toLowerCase().includes(normalizedChannelQuery)
                                        ? { ...c, showTab: true, videoSource: true }
                                        : c
                                    )
                                  );
                                  showNotice('All channels turned on');
                                }}
                                className="h-8.5 px-3.5 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.12] text-[11.8px] font-semibold transition-colors whitespace-nowrap"
                              >
                                Turn all on
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  setPreviewTgChannels((prev) =>
                                    prev.map((c) =>
                                      c.name.toLowerCase().includes(normalizedChannelQuery)
                                        ? { ...c, showTab: false, videoSource: false }
                                        : c
                                    )
                                  );
                                  showNotice('All channels turned off');
                                }}
                                className="h-8.5 px-3.5 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.12] text-[11.8px] font-semibold transition-colors whitespace-nowrap"
                              >
                                Turn all off
                              </button>
                            </div>

                            <div className="space-y-2.5">
                              {filteredChannels.length === 0 ? (
                                <div className="rounded-[19px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-5 text-center text-[12.5px] text-[var(--yt-muted)]">
                                  No channels match &ldquo;{previewTgChannelQuery.trim()}&rdquo;.
                                </div>
                              ) : (
                                filteredChannels.map((ch) => (
                                  <div
                                    key={ch.id}
                                    className="rounded-[19px] border border-[var(--yt-border)] p-3.5"
                                    style={{
                                      background: isDarkPreview
                                        ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 90%, white 10%) 0%, var(--yt-surface) 100%)'
                                        : 'var(--yt-surface)',
                                    }}
                                  >
                                    <div className="flex items-center gap-2.5 mb-2.5 min-w-0">
                                      <div
                                        aria-hidden="true"
                                        className="h-9.5 w-9.5 rounded-[12px] border border-white/14 bg-white/10 text-[15px] font-extrabold flex items-center justify-center shrink-0"
                                      >
                                        {ch.letter}
                                      </div>
                                      <div className="min-w-0">
                                        <div className="text-[14px] font-bold tracking-[-0.01em] truncate">
                                          {ch.name}
                                        </div>
                                        <div className="text-[11px] text-[var(--yt-muted)] tabular-nums mt-0.5">
                                          {ch.videos} videos
                                        </div>
                                      </div>
                                    </div>

                                    <div
                                      className="rounded-[14px] border border-[var(--yt-border)] px-3 py-0.5"
                                      style={{
                                        background: isDarkPreview
                                          ? 'rgba(0, 0, 0, 0.22)'
                                          : 'var(--yt-surface-2)',
                                      }}
                                    >
                                      <div className="flex items-center justify-between gap-2.5 py-2">
                                        <span className="text-[12.2px] font-medium">
                                          Show in Telegram tab
                                        </span>
                                        <SettingsToggleSwitch
                                          checked={ch.showTab}
                                          label={`Show ${ch.name} in Telegram tab`}
                                          onChange={(next) => {
                                            setPreviewTgChannels((prev) =>
                                              prev.map((item) =>
                                                item.id === ch.id
                                                  ? { ...item, showTab: next }
                                                  : item
                                              )
                                            );
                                            showNotice(
                                              `${ch.name} · Telegram tab: ${next ? 'On' : 'Off'}`
                                            );
                                          }}
                                        />
                                      </div>
                                      <div className="h-px bg-[var(--yt-border)]" />
                                      <div className="flex items-center justify-between gap-2.5 py-2">
                                        <span className="text-[12.2px] font-medium">
                                          Use as a video source
                                        </span>
                                        <SettingsToggleSwitch
                                          checked={ch.videoSource}
                                          label={`Use ${ch.name} as a video source`}
                                          onChange={(next) => {
                                            setPreviewTgChannels((prev) =>
                                              prev.map((item) =>
                                                item.id === ch.id
                                                  ? { ...item, videoSource: next }
                                                  : item
                                              )
                                            );
                                            showNotice(
                                              `${ch.name} · Video source: ${next ? 'On' : 'Off'}`
                                            );
                                          }}
                                        />
                                      </div>
                                    </div>
                                  </div>
                                ))
                              )}
                            </div>
                          </>
                        )}

                        {/* Storage Section */}
                        <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 pt-1">
                          Storage
                        </div>
                        <section
                          className="rounded-[22px] border border-[var(--yt-border)] p-4"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                          }}
                        >
                          <div className="flex items-baseline justify-between gap-2 mb-2.5">
                            <div className="flex items-baseline gap-1.5">
                              <span className="text-[24px] font-extrabold tracking-[-0.03em] tabular-nums">
                                {previewTgCacheUsedLabel}
                              </span>
                              <span className="text-[12.5px] font-bold text-[var(--yt-muted)]">
                                used
                              </span>
                            </div>
                            <span
                              className={`text-[11px] font-bold px-2.5 py-1 rounded-full border tabular-nums ${
                                isDarkPreview
                                  ? 'bg-[#2AABEE]/14 border-[#2AABEE]/28 text-[#BAE6FD]'
                                  : 'bg-sky-500/12 border-sky-600/25 text-sky-700'
                              }`}
                            >
                              limit {previewTgCacheLimit}
                            </span>
                          </div>

                          <div
                            role="progressbar"
                            aria-label="Telegram cache usage"
                            className="h-2 rounded-full border border-[var(--yt-border)] bg-black/30 overflow-hidden mb-3"
                          >
                            <div
                              className="h-full rounded-full transition-[width] duration-300"
                              style={{
                                width: `${previewTgCacheUsedPct}%`,
                                background:
                                  'linear-gradient(90deg, var(--yt-accent) 0%, #2AABEE 100%)',
                              }}
                            />
                          </div>

                          <div className="grid grid-cols-3 gap-1.5 mb-3">
                            {(['512 MB', '1.5 GB', '3 GB'] as const).map((limit) => {
                              const active = previewTgCacheLimit === limit;
                              return (
                                <button
                                  key={limit}
                                  type="button"
                                  onClick={() => {
                                    setPreviewTgCacheLimit(limit);
                                    showNotice(`Video cache limit set to ${limit}`);
                                  }}
                                  className={`h-9 rounded-full text-[12px] font-bold border transition-all whitespace-nowrap ${
                                    active
                                      ? 'text-white border-white/20'
                                      : 'border-[var(--yt-border)] bg-black/20 text-[var(--yt-muted)] hover:bg-white/[0.06]'
                                  }`}
                                  style={
                                    active
                                      ? {
                                          background:
                                            'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                          boxShadow:
                                            '0 6px 16px -6px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                        }
                                      : undefined
                                  }
                                >
                                  {limit}
                                </button>
                              );
                            })}
                          </div>

                          <p className="text-[11.2px] leading-snug text-[var(--yt-muted)] mb-3">
                            The limit is applied after playback, so one large video can exceed it
                            while playing.
                          </p>

                          <button
                            type="button"
                            onClick={() => setConfirmAction('tg-clear-videos')}
                            className="w-full min-h-[42px] h-10.5 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[12.5px] font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                            <span>Clear cached videos</span>
                          </button>
                        </section>
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE 4: PLAYBACK & PLAYER */}
                  {settingsPage === 'playback' && (
                    <>
                      <SettingsSectionHeader
                        title="Streams & Controls"
                        right={
                          <button
                            type="button"
                            onClick={() => setShowPlayerDemo(true)}
                            className="h-7 px-2.5 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-[10.5px] font-semibold inline-flex items-center gap-1 whitespace-nowrap"
                          >
                            <Play className="h-2.5 w-2.5 fill-current" />
                            Preview ExoPlayer
                          </button>
                        }
                      />
                      <SettingsCard className="p-3 space-y-2.5">
                        <div className="space-y-1.5">
                          <p className="text-[13px] font-bold">Stream sorting</p>
                          <SettingsSegmentedRow
                            options={[
                              { id: 'quality', label: 'Quality' },
                              { id: 'size', label: 'Smallest' },
                              { id: 'addon', label: 'Addon' },
                            ] as const}
                            value={layoutPrefs.streamSort || 'quality'}
                            onChange={(val) => setLayoutPrefs((p) => ({ ...p, streamSort: val }))}
                          />
                        </div>

                        <div className="space-y-1.5">
                          <p className="text-[13px] font-bold">Double-tap seek step</p>
                          <SettingsSegmentedRow
                            options={[
                              { id: 5, label: '5s' },
                              { id: 10, label: '10s' },
                              { id: 15, label: '15s' },
                              { id: 30, label: '30s' },
                            ] as const}
                            value={layoutPrefs.doubleTapSeekSec || 10}
                            onChange={(val) =>
                              setLayoutPrefs((p) => ({ ...p, doubleTapSeekSec: val }))
                            }
                          />
                        </div>

                        <div className="space-y-1.5">
                          <p className="text-[13px] font-bold">Buffer preset</p>
                          <SettingsSegmentedRow
                            options={[
                              { id: 0, label: 'Less data' },
                              { id: 1, label: 'Balanced' },
                              { id: 2, label: 'Fewer pauses' },
                            ] as const}
                            value={layoutPrefs.bufferMode ?? 1}
                            onChange={(val) => setLayoutPrefs((p) => ({ ...p, bufferMode: val }))}
                          />
                          <p className="text-[11px] text-[var(--yt-muted)] leading-snug pt-0.5">
                            Less data saves mobile data. Fewer pauses buffers further ahead for smoother playback. Applies to the next video.
                          </p>
                        </div>

                        <div className="h-px bg-[var(--yt-border)]" />

                        <div className="space-y-1.5">
                          <p className="text-[13px] font-bold">Default aspect ratio</p>
                          <SettingsSegmentedRow
                            options={[
                              { id: 0, label: 'Fit' },
                              { id: 1, label: 'Fill' },
                              { id: 2, label: 'Stretch' },
                            ] as const}
                            value={layoutPrefs.aspectMode ?? 0}
                            onChange={(val) => setLayoutPrefs((p) => ({ ...p, aspectMode: val }))}
                          />
                          <p className="text-[11px] text-[var(--yt-muted)] leading-snug pt-0.5">
                            Applies when opening a video. Can also be changed inside the player.
                          </p>
                        </div>
                      </SettingsCard>

                      <SettingsSectionHeader title="Behavior" />
                      <SettingsCard className="px-3 py-1">
                        <SettingsToggleRow
                          title="Auto-play next episode"
                          subtitle="Show countdown banner before episode ends"
                          checked={layoutPrefs.autoplayNext ?? true}
                          onChange={(v) => setLayoutPrefs((p) => ({ ...p, autoplayNext: v }))}
                        />
                        <div className="h-px bg-[var(--yt-border)]" />
                        <SettingsToggleRow
                          title="Remember watch progress"
                          subtitle="Sync Continue Watching resume times"
                          checked={layoutPrefs.rememberProgress ?? true}
                          onChange={(v) => setLayoutPrefs((p) => ({ ...p, rememberProgress: v }))}
                        />
                        <div className="h-px bg-[var(--yt-border)]" />
                        <SettingsToggleRow
                          title="Skip intro & outro button"
                          subtitle="Asks IntroDB or AniSkip for times, sending the title's ID"
                          checked={layoutPrefs.skipIntro ?? true}
                          onChange={(v) => setLayoutPrefs((p) => ({ ...p, skipIntro: v }))}
                        />
                        <div className="h-px bg-[var(--yt-border)]" />
                        <SettingsToggleRow
                          title="Auto-open external player on error"
                          subtitle="Launch VLC / MX / mpv if ExoPlayer fails"
                          checked={Boolean(layoutPrefs.autoExternalOnError)}
                          onChange={(v) =>
                            setLayoutPrefs((p) => ({ ...p, autoExternalOnError: v }))
                          }
                        />
                        <div className="h-px bg-[var(--yt-border)]" />
                        <SettingsToggleRow
                          title="Wi-Fi only downloads"
                          subtitle="Wait for Wi-Fi before downloading direct streams"
                          checked={layoutPrefs.wifiOnlyDownloads ?? true}
                          onChange={(v) => setLayoutPrefs((p) => ({ ...p, wifiOnlyDownloads: v }))}
                        />
                      </SettingsCard>

                      <SettingsSectionHeader title="Instant Play (Skip Details)" />
                      <SettingsCard className="p-3 space-y-2.5">
                        <SettingsToggleRow
                          title="Tap to play instantly"
                          subtitle="Skip details & source list and launch the first matching stream"
                          checked={Boolean(layoutPrefs.instantPlayEnabled)}
                          onChange={(v) =>
                            setLayoutPrefs((p) => ({ ...p, instantPlayEnabled: v }))
                          }
                        />

                        <div className="h-px bg-[var(--yt-border)]" />

                        <div className="space-y-1.5">
                          <p className="text-[13px] font-bold">When to apply</p>
                          <SettingsSegmentedRow
                            options={[
                              { id: 'continue', label: 'Continue' },
                              { id: 'movies', label: 'Movies + CW' },
                              { id: 'all', label: 'Everything' },
                            ] as const}
                            value={layoutPrefs.instantPlayScope ?? 'continue'}
                            onChange={(val) =>
                              setLayoutPrefs((p) => ({ ...p, instantPlayScope: val }))
                            }
                          />
                        </div>

                        {(() => {
                          const selectedQuals = getApplicableQualitiesList();
                          const curMaxGb = layoutPrefs.instantPlayMaxSizeGb ?? 0;
                          const isPresetSize =
                            curMaxGb === 0 || curMaxGb === 2 || curMaxGb === 5 || curMaxGb === 15;
                          const activeSizeKey = isPresetSize ? String(curMaxGb) : 'custom';
                          const prefAddons = getPreferredAddonsList();
                          const prefLower = new Set(prefAddons.map((a) => a.trim().toLowerCase()));
                          const availableStreamAddons = enabledAddons
                            .filter(
                              (a) =>
                                addonSupportsResource(a.manifest, 'stream', 'movie') ||
                                addonSupportsResource(a.manifest, 'stream', 'series')
                            )
                            .map((a) => a.manifest.name.trim())
                            .filter((name, idx, arr) => name && !prefLower.has(name.toLowerCase()) && arr.indexOf(name) === idx);

                          const applyCustomSize = () => {
                            const parsed = Number.parseFloat(customMaxSizeDraft.trim().replace(',', '.'));
                            if (!Number.isFinite(parsed) || parsed <= 0) {
                              setCustomMaxSizeError('Enter a value greater than 0 GB (e.g. 1.5).');
                              return;
                            }
                            const rounded = Math.round(Math.min(200, parsed) * 100) / 100;
                            setCustomMaxSizeError(null);
                            setLayoutPrefs((p) => ({ ...p, instantPlayMaxSizeGb: rounded }));
                            if (rounded === 2 || rounded === 5 || rounded === 15) {
                              setShowCustomMaxSize(false);
                            }
                          };

                          return (
                            <>
                              <div className="space-y-1.5">
                                <p className="text-[13px] font-bold">Applicable qualities</p>
                                <div className="grid grid-cols-3 gap-1.5">
                                  {INSTANT_PLAY_QUALITY_OPTIONS.map((opt) => {
                                    const active = selectedQuals.includes(opt.id);
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        aria-pressed={active}
                                        onClick={() => {
                                          const next = active
                                            ? selectedQuals.filter((k) => k !== opt.id)
                                            : [...selectedQuals, opt.id];
                                          setLayoutPrefs((p) => ({ ...p, instantPlayQualities: next }));
                                        }}
                                        className={`h-8 rounded-[8px] text-[10.5px] font-semibold transition-colors px-1 whitespace-nowrap ${
                                          active
                                            ? 'bg-[var(--yt-accent)] text-white'
                                            : 'bg-[var(--yt-bg)] text-[var(--yt-text)] border border-[var(--yt-border)] hover:bg-[var(--yt-surface-2)]'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>
                                <p className="text-[10.5px] text-[var(--yt-muted)]">
                                  {selectedQuals.length === 0
                                    ? 'Tap one or more qualities. All off = any quality.'
                                    : selectedQuals.length === 1
                                    ? 'Tap 2+ qualities to prioritize order (1st wins).'
                                    : 'Quality priority (1st wins):'}
                                </p>
                                {selectedQuals.length >= 2 && (
                                  <div className="space-y-1">
                                    {selectedQuals.map((qKey, idx) => (
                                      <div
                                        key={`${qKey}:${idx}`}
                                        className="flex items-center gap-2 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] px-2 py-1.5"
                                      >
                                        <span className="h-5 w-5 rounded-[6px] bg-[var(--yt-accent)] text-white text-[10.5px] font-bold flex items-center justify-center shrink-0 tabular-nums">
                                          {idx + 1}
                                        </span>
                                        <span className="flex-1 min-w-0 truncate text-[11.5px] font-semibold">
                                          {getInstantPlayQualityLabel(qKey)}
                                        </span>
                                        <button
                                          type="button"
                                          disabled={idx === 0}
                                          aria-label={`Move ${qKey} up`}
                                          onClick={() => {
                                            if (idx === 0) return;
                                            const next = [...selectedQuals];
                                            [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                                            setLayoutPrefs((p) => ({ ...p, instantPlayQualities: next }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                        >
                                          <ChevronUp className="h-3.5 w-3.5" />
                                        </button>
                                        <button
                                          type="button"
                                          disabled={idx === selectedQuals.length - 1}
                                          aria-label={`Move ${qKey} down`}
                                          onClick={() => {
                                            if (idx === selectedQuals.length - 1) return;
                                            const next = [...selectedQuals];
                                            [next[idx], next[idx + 1]] = [next[idx + 1], next[idx]];
                                            setLayoutPrefs((p) => ({ ...p, instantPlayQualities: next }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                        >
                                          <ChevronDown className="h-3.5 w-3.5" />
                                        </button>
                                        <button
                                          type="button"
                                          aria-label={`Remove ${qKey}`}
                                          onClick={() => {
                                            const next = selectedQuals.filter((_, i) => i !== idx);
                                            setLayoutPrefs((p) => ({ ...p, instantPlayQualities: next }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[#FF4E45] hover:bg-[#FF4E45]/10"
                                        >
                                          <X className="h-3.5 w-3.5" />
                                        </button>
                                      </div>
                                    ))}
                                  </div>
                                )}
                              </div>

                              <div className="space-y-1.5">
                                <p className="text-[13px] font-bold">Max file size</p>
                                <div className="flex gap-1">
                                  {(
                                    [
                                      { id: '0', label: 'Any', val: 0 },
                                      { id: '2', label: '≤ 2 GB', val: 2 },
                                      { id: '5', label: '≤ 5 GB', val: 5 },
                                      { id: '15', label: '≤ 15 GB', val: 15 },
                                      { id: 'custom', label: 'Custom', val: -1 },
                                    ] as const
                                  ).map((opt) => {
                                    const active =
                                      opt.id === 'custom'
                                        ? activeSizeKey === 'custom' || showCustomMaxSize
                                        : !showCustomMaxSize && activeSizeKey === opt.id;
                                    return (
                                      <button
                                        key={opt.id}
                                        type="button"
                                        onClick={() => {
                                          if (opt.id === 'custom') {
                                            setShowCustomMaxSize(true);
                                            setCustomMaxSizeError(null);
                                            setCustomMaxSizeDraft(curMaxGb > 0 ? formatMaxSizeGb(curMaxGb) : '');
                                          } else {
                                            setShowCustomMaxSize(false);
                                            setCustomMaxSizeError(null);
                                            setLayoutPrefs((p) => ({ ...p, instantPlayMaxSizeGb: opt.val }));
                                          }
                                        }}
                                        className={`flex-1 h-8 rounded-[8px] text-[10px] font-semibold transition-colors px-0.5 whitespace-nowrap ${
                                          active
                                            ? 'bg-[var(--yt-accent)] text-white'
                                            : 'bg-[var(--yt-bg)] text-[var(--yt-text)] border border-[var(--yt-border)] hover:bg-[var(--yt-surface-2)]'
                                        }`}
                                      >
                                        {opt.label}
                                      </button>
                                    );
                                  })}
                                </div>

                                <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug">
                                  When a size cap is set, streams with unknown size are skipped.
                                </p>

                                {(showCustomMaxSize || !isPresetSize) && (
                                  <div className="space-y-1 pt-0.5">
                                    <div className="flex items-center gap-1.5">
                                      <input
                                        type="number"
                                        inputMode="decimal"
                                        step="0.1"
                                        min="0.1"
                                        max="200"
                                        value={showCustomMaxSize ? customMaxSizeDraft : formatMaxSizeGb(curMaxGb)}
                                        onFocus={() => {
                                          if (!showCustomMaxSize) {
                                            setShowCustomMaxSize(true);
                                            setCustomMaxSizeDraft(curMaxGb > 0 ? formatMaxSizeGb(curMaxGb) : '');
                                          }
                                        }}
                                        onChange={(e) => {
                                          setCustomMaxSizeDraft(e.target.value);
                                          setCustomMaxSizeError(null);
                                        }}
                                        onKeyDown={(e) => {
                                          if (e.key === 'Enter') {
                                            e.preventDefault();
                                            applyCustomSize();
                                          }
                                        }}
                                        placeholder="e.g. 1.5"
                                        className="flex-1 h-8 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] px-2.5 text-[11.5px] tabular-nums outline-none focus:border-[var(--yt-accent)]"
                                      />
                                      <span className="text-[11px] font-semibold text-[var(--yt-muted)]">GB</span>
                                      <button
                                        type="button"
                                        onClick={applyCustomSize}
                                        className="h-8 px-2.5 rounded-[8px] bg-[var(--yt-accent)] text-white text-[11px] font-semibold"
                                      >
                                        Set
                                      </button>
                                    </div>
                                    {customMaxSizeError ? (
                                      <p className="text-[10.5px] text-[#FF4E45]">{customMaxSizeError}</p>
                                    ) : (
                                      !isPresetSize && (
                                        <p className="text-[10.5px] font-semibold text-[var(--yt-accent)]">
                                          Custom limit: ≤ {formatMaxSizeGb(curMaxGb)} GB
                                        </p>
                                      )
                                    )}
                                  </div>
                                )}
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              {(() => {
                                const prefLangs = getPreferredLanguagesList();
                                const availableLangs = INSTANT_PLAY_LANG_OPTIONS.filter(
                                  (opt) => !prefLangs.includes(opt.code)
                                );
                                return (
                                  <div className="space-y-2">
                                    <div className="flex items-center justify-between gap-2">
                                      <div className="min-w-0">
                                        <p className="text-[13px] font-bold leading-tight">Instant Play stream language</p>
                                        <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-0.5">
                                          Prioritized in order; falls back to others
                                        </p>
                                      </div>
                                      <button
                                        type="button"
                                        disabled={availableLangs.length === 0}
                                        onClick={() => setAddingInstantPlayLang((v) => !v)}
                                        className="h-7.5 px-2.5 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] hover:bg-[var(--yt-surface-2)] text-[10.5px] font-semibold whitespace-nowrap disabled:opacity-40"
                                      >
                                        {addingInstantPlayLang ? 'Close' : '+ Add lang'}
                                      </button>
                                    </div>

                                    {addingInstantPlayLang && availableLangs.length > 0 && (
                                      <div className="max-h-44 overflow-y-auto rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] divide-y divide-[var(--yt-border)]">
                                        {availableLangs.map((opt) => (
                                          <button
                                            key={opt.code}
                                            type="button"
                                            onClick={() => {
                                              const next = [...prefLangs, opt.code];
                                              setLayoutPrefs((p) => ({
                                                ...p,
                                                instantPlayLanguages: next,
                                              }));
                                              if (availableLangs.length === 1) {
                                                setAddingInstantPlayLang(false);
                                              }
                                            }}
                                            className="w-full px-2.5 py-2 text-left text-[11.5px] font-medium hover:bg-[var(--yt-surface-2)] flex items-center justify-between"
                                          >
                                            <span className="truncate">{opt.label}</span>
                                            <span className="text-[var(--yt-accent)] text-[12px] font-bold">+</span>
                                          </button>
                                        ))}
                                      </div>
                                    )}

                                    {prefLangs.length === 0 ? (
                                      <p className="text-[10.5px] text-[var(--yt-muted)]">
                                        Any language (no language priority).
                                      </p>
                                    ) : (
                                      <div className="space-y-1.5">
                                        {prefLangs.map((code, idx) => (
                                          <div
                                            key={`${code}:${idx}`}
                                            className="flex items-center gap-2 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] px-2 py-1.5"
                                          >
                                            <span className="h-5 w-5 rounded-[6px] bg-[var(--yt-accent)] text-white text-[10.5px] font-bold flex items-center justify-center shrink-0 tabular-nums">
                                              {idx + 1}
                                            </span>
                                            <span className="flex-1 min-w-0 truncate text-[11.5px] font-semibold">
                                              {getInstantPlayLangLabel(code)}
                                            </span>
                                            <button
                                              type="button"
                                              disabled={idx === 0}
                                              aria-label={`Move ${code} up`}
                                              onClick={() => {
                                                if (idx === 0) return;
                                                const next = [...prefLangs];
                                                [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                                                setLayoutPrefs((p) => ({ ...p, instantPlayLanguages: next }));
                                              }}
                                              className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                            >
                                              <ChevronUp className="h-3.5 w-3.5" />
                                            </button>
                                            <button
                                              type="button"
                                              disabled={idx === prefLangs.length - 1}
                                              aria-label={`Move ${code} down`}
                                              onClick={() => {
                                                if (idx === prefLangs.length - 1) return;
                                                const next = [...prefLangs];
                                                [next[idx], next[idx + 1]] = [next[idx + 1], next[idx]];
                                                setLayoutPrefs((p) => ({ ...p, instantPlayLanguages: next }));
                                              }}
                                              className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                            >
                                              <ChevronDown className="h-3.5 w-3.5" />
                                            </button>
                                            <button
                                              type="button"
                                              aria-label={`Remove ${code}`}
                                              onClick={() => {
                                                const next = prefLangs.filter((_, i) => i !== idx);
                                                setLayoutPrefs((p) => ({ ...p, instantPlayLanguages: next }));
                                              }}
                                              className="h-6 w-6 rounded flex items-center justify-center text-[#FF4E45] hover:bg-[#FF4E45]/10"
                                            >
                                              <X className="h-3.5 w-3.5" />
                                            </button>
                                          </div>
                                        ))}
                                      </div>
                                    )}
                                    <div className={prefLangs.length === 0 ? 'opacity-60' : ''}>
                                      <SettingsToggleRow
                                        title="Require preferred language"
                                        subtitle={
                                          prefLangs.length === 0
                                            ? 'Add at least 1 language above for this rule to take effect'
                                            : 'Open Details if no stream matches a listed language'
                                        }
                                        checked={Boolean(layoutPrefs.instantPlayRequireLang)}
                                        onChange={(v) =>
                                          setLayoutPrefs((p) => ({ ...p, instantPlayRequireLang: v }))
                                        }
                                      />
                                    </div>
                                  </div>
                                );
                              })()}

                              <div className="h-px bg-[var(--yt-border)]" />

                              <div className="space-y-2">
                                <div className="flex items-center justify-between gap-2">
                                  <div className="min-w-0">
                                    <p className="text-[13px] font-bold leading-tight">Preferred addons</p>
                                    <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug mt-0.5">
                                      Prioritized in order; falls back to others
                                    </p>
                                  </div>
                                  <button
                                    type="button"
                                    disabled={availableStreamAddons.length === 0}
                                    onClick={() => setAddingInstantPlayAddon((v) => !v)}
                                    className="h-7.5 px-2.5 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] hover:bg-[var(--yt-surface-2)] text-[10.5px] font-semibold whitespace-nowrap disabled:opacity-40"
                                  >
                                    {addingInstantPlayAddon ? 'Close' : '+ Add addon'}
                                  </button>
                                </div>

                                {addingInstantPlayAddon && availableStreamAddons.length > 0 && (
                                  <div className="rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] divide-y divide-[var(--yt-border)] overflow-hidden">
                                    {availableStreamAddons.map((name) => (
                                      <button
                                        key={name}
                                        type="button"
                                        onClick={() => {
                                          const next = [...prefAddons, name];
                                          setLayoutPrefs((p) => ({
                                            ...p,
                                            instantPlayAddons: next,
                                            instantPlayAddon: next[0] ?? '',
                                          }));
                                          if (availableStreamAddons.length === 1) {
                                            setAddingInstantPlayAddon(false);
                                          }
                                        }}
                                        className="w-full px-2.5 py-2 text-left text-[11.5px] font-medium hover:bg-[var(--yt-surface-2)] flex items-center justify-between"
                                      >
                                        <span className="truncate">{name}</span>
                                        <span className="text-[var(--yt-accent)] text-[12px] font-bold">+</span>
                                      </button>
                                    ))}
                                  </div>
                                )}

                                {prefAddons.length === 0 ? (
                                  <p className="text-[10.5px] text-[var(--yt-muted)]">
                                    Any enabled addon (uses Stream sorting).
                                  </p>
                                ) : (
                                  <div className="space-y-1.5">
                                    {prefAddons.map((name, idx) => (
                                      <div
                                        key={`${name}:${idx}`}
                                        className="flex items-center gap-2 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-bg)] px-2 py-1.5"
                                      >
                                        <span className="h-5 w-5 rounded-[6px] bg-[var(--yt-accent)] text-white text-[10.5px] font-bold flex items-center justify-center shrink-0 tabular-nums">
                                          {idx + 1}
                                        </span>
                                        <span className="flex-1 min-w-0 truncate text-[11.5px] font-semibold">
                                          {name}
                                        </span>
                                        <button
                                          type="button"
                                          disabled={idx === 0}
                                          aria-label={`Move ${name} up`}
                                          onClick={() => {
                                            if (idx === 0) return;
                                            const next = [...prefAddons];
                                            [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              instantPlayAddons: next,
                                              instantPlayAddon: next[0] ?? '',
                                            }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                        >
                                          <ChevronUp className="h-3.5 w-3.5" />
                                        </button>
                                        <button
                                          type="button"
                                          disabled={idx === prefAddons.length - 1}
                                          aria-label={`Move ${name} down`}
                                          onClick={() => {
                                            if (idx === prefAddons.length - 1) return;
                                            const next = [...prefAddons];
                                            [next[idx], next[idx + 1]] = [next[idx + 1], next[idx]];
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              instantPlayAddons: next,
                                              instantPlayAddon: next[0] ?? '',
                                            }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[var(--yt-muted)] hover:text-[var(--yt-text)] disabled:opacity-25"
                                        >
                                          <ChevronDown className="h-3.5 w-3.5" />
                                        </button>
                                        <button
                                          type="button"
                                          aria-label={`Remove ${name}`}
                                          onClick={() => {
                                            const next = prefAddons.filter((_, i) => i !== idx);
                                            setLayoutPrefs((p) => ({
                                              ...p,
                                              instantPlayAddons: next,
                                              instantPlayAddon: next[0] ?? '',
                                            }));
                                          }}
                                          className="h-6 w-6 rounded flex items-center justify-center text-[#FF4E45] hover:bg-[#FF4E45]/10"
                                        >
                                          <X className="h-3.5 w-3.5" />
                                        </button>
                                      </div>
                                    ))}
                                  </div>
                                )}
                              </div>

                              <div className="h-px bg-[var(--yt-border)]" />

                              <SettingsToggleRow
                                title="Wi-Fi only"
                                subtitle="On mobile data, open Details so you can pick a stream size"
                                checked={Boolean(layoutPrefs.instantPlayWifiOnly)}
                                onChange={(v) =>
                                  setLayoutPrefs((p) => ({ ...p, instantPlayWifiOnly: v }))
                                }
                              />

                              <p className="text-[10.5px] text-[var(--yt-muted)] leading-snug">
                                Priority order: Preferred addons → Stream language → Quality priority → Stream sorting. If no stream meets your rules, or if Wi-Fi only blocks it, the details page opens automatically.
                              </p>
                            </>
                          );
                        })()}
                      </SettingsCard>
                    </>
                  )}

                  {/* SUB-PAGE 5: AUDIO & SUBTITLES */}
                  {settingsPage === 'languages' && (() => {
                    const sizeIdx = Math.max(0, Math.min(3, layoutPrefs.subSizeIdx ?? 1));
                    const colorIdx = Math.max(0, Math.min(2, layoutPrefs.subColorIdx ?? 0));
                    const boldSub = layoutPrefs.subBold ?? false;
                    const bgSub = layoutPrefs.subBackground ?? true;
                    const fontSizePx = [12, 15, 19, 22][sizeIdx];
                    const fontColor = ['#FFFFFF', '#FFE066', '#66E5FF'][colorIdx];

                    return (
                      <>
                        <SettingsSectionHeader title="Default track languages" />
                        <SettingsCard className="px-3 py-1">
                          <SettingsNavRow
                            icon={Volume2}
                            title="Audio language"
                            subtitle="Default audio track"
                            value={getLanguageLabel(layoutPrefs.audioLang)}
                            isDark={isDarkPreview}
                            onClick={() => setLanguagePicker('audio')}
                          />
                          <div className="h-px bg-[var(--yt-border)]" />
                          <SettingsNavRow
                            icon={Captions}
                            title="Subtitle language"
                            subtitle="Default subtitle track"
                            value={getLanguageLabel(layoutPrefs.subLang)}
                            isDark={isDarkPreview}
                            onClick={() => setLanguagePicker('sub')}
                          />
                        </SettingsCard>

                        <SettingsSectionHeader title="Subtitle style & preview" />
                        <SettingsCard className="p-3 space-y-2.5">
                          <div className="rounded-[10px] border border-[var(--yt-border)] bg-[#111318] px-3 py-4 flex items-center justify-center min-h-[68px]">
                            <span
                              className="text-center leading-tight px-2.5 py-1 rounded-[6px]"
                              style={{
                                fontSize: `${fontSizePx}px`,
                                color: fontColor,
                                fontWeight: boldSub ? 700 : 400,
                                backgroundColor: bgSub ? 'rgba(0,0,0,0.75)' : 'transparent',
                              }}
                            >
                              Sample subtitle line
                            </span>
                          </div>

                          <div className="space-y-1.5">
                            <p className="text-[13px] font-bold">Size</p>
                            <SettingsSegmentedRow
                              options={[
                                { id: 0, label: 'Small' },
                                { id: 1, label: 'Normal' },
                                { id: 2, label: 'Large' },
                                { id: 3, label: 'XL' },
                              ] as const}
                              value={sizeIdx as 0 | 1 | 2 | 3}
                              onChange={(val) =>
                                setLayoutPrefs((p) => ({ ...p, subSizeIdx: val }))
                              }
                            />
                          </div>

                          <div className="space-y-1.5">
                            <p className="text-[13px] font-bold">Color</p>
                            <SettingsSegmentedRow
                              options={[
                                { id: 0, label: 'White' },
                                { id: 1, label: 'Yellow' },
                                { id: 2, label: 'Cyan' },
                              ] as const}
                              value={colorIdx as 0 | 1 | 2}
                              onChange={(val) =>
                                setLayoutPrefs((p) => ({ ...p, subColorIdx: val }))
                              }
                            />
                          </div>

                          <div>
                            <SettingsToggleRow
                              title="Bold text"
                              subtitle="Heavier subtitle font"
                              checked={boldSub}
                              onChange={(v) => setLayoutPrefs((p) => ({ ...p, subBold: v }))}
                            />
                            <div className="h-px bg-[var(--yt-border)]" />
                            <SettingsToggleRow
                              title="Background box"
                              subtitle="Dark translucent backdrop behind text"
                              checked={bgSub}
                              onChange={(v) =>
                                setLayoutPrefs((p) => ({ ...p, subBackground: v }))
                              }
                            />
                          </div>
                        </SettingsCard>
                      </>
                    );
                  })()}

                  {/* SUB-PAGE 6: DATA & STORAGE */}
                  {settingsPage === 'data' && (() => {
                    const watchedCount = Object.values(watchedIds).filter(Boolean).length;
                    const hasCache = cacheStats.totalBytes > 0;
                    const backupTags = ['Addons', 'Library', 'Home rows', 'Progress', 'Settings & theme'];
                    return (
                      <div className="space-y-4 pt-1 pb-3">
                        {/* SECTION 1: CACHE USAGE */}
                        <div>
                          <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 mb-2">
                            Cache usage
                          </div>
                          <section
                            className="relative overflow-hidden rounded-[22px] border border-[var(--yt-border)] p-4 shadow-[0_14px_32px_-18px_rgba(0,0,0,0.5)]"
                            style={{
                              background:
                                'radial-gradient(ellipse 80% 55% at 88% 0%, color-mix(in srgb, var(--yt-accent) 20%, transparent), transparent 65%), var(--yt-surface)',
                            }}
                          >
                            <div className="flex items-start justify-between gap-3">
                              <div>
                                <div className="text-[11px] font-semibold text-[var(--yt-muted)] mb-1">
                                  Total cached data
                                </div>
                                <div className="flex items-baseline gap-1 leading-none">
                                  <span className="text-[30px] font-extrabold tracking-[-0.04em] tabular-nums">
                                    {cacheStats.totalNum}
                                  </span>
                                  <span className="text-[13px] font-bold text-[var(--yt-muted)]">
                                    {cacheStats.totalUnit}
                                  </span>
                                </div>
                              </div>
                              <span
                                className="inline-flex items-center px-2.5 py-1 rounded-full text-[10.5px] font-bold tabular-nums whitespace-nowrap border"
                                style={{
                                  backgroundColor: 'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                  borderColor: 'color-mix(in srgb, var(--yt-accent) 36%, transparent)',
                                  color: 'color-mix(in srgb, var(--yt-accent) 55%, var(--yt-text))',
                                }}
                              >
                                {cacheStats.totalFiles} {cacheStats.totalFiles === 1 ? 'file' : 'files'}
                              </span>
                            </div>

                            {/* Segmented Storage Bar */}
                            <div className="mt-3.5 mb-3 h-2.5 rounded-full bg-black/40 border border-white/[0.06] p-[1px] flex gap-0.5 overflow-hidden">
                              <div
                                className="h-full rounded-full transition-all duration-500"
                                style={{
                                  width: `${cacheStats.postersPct.toFixed(1)}%`,
                                  background:
                                    'linear-gradient(90deg, var(--yt-accent) 0%, color-mix(in srgb, var(--yt-accent) 82%, white) 100%)',
                                }}
                              />
                              <div
                                className="h-full rounded-full transition-all duration-500"
                                style={{
                                  width: `${cacheStats.catalogPct.toFixed(1)}%`,
                                  background: 'linear-gradient(90deg, #0EA5E9 0%, #38BDF8 100%)',
                                }}
                              />
                            </div>

                            {/* Breakdown Rows */}
                            <div className="space-y-2 mb-3.5">
                              <div className="flex items-center justify-between gap-2.5 px-2.5 py-2 rounded-[13px] bg-black/20 border border-white/[0.06]">
                                <div className="flex items-center gap-2 min-w-0">
                                  <span
                                    className="h-2.5 w-2.5 rounded-full shrink-0"
                                    style={{ backgroundColor: 'var(--yt-accent)' }}
                                  />
                                  <div className="min-w-0">
                                    <div className="text-[12.5px] font-semibold leading-tight truncate">
                                      Posters cache
                                    </div>
                                    <div className="text-[10.5px] text-[var(--yt-muted)] tabular-nums mt-0.5">
                                      {cacheStats.posterFiles} {cacheStats.posterFiles === 1 ? 'file' : 'files'}
                                    </div>
                                  </div>
                                </div>
                                <span className="text-[12.5px] font-bold tabular-nums shrink-0">
                                  {cacheStats.posterSize}
                                </span>
                              </div>

                              <div className="flex items-center justify-between gap-2.5 px-2.5 py-2 rounded-[13px] bg-black/20 border border-white/[0.06]">
                                <div className="flex items-center gap-2 min-w-0">
                                  <span className="h-2.5 w-2.5 rounded-full shrink-0 bg-[#38BDF8]" />
                                  <div className="min-w-0">
                                    <div className="text-[12.5px] font-semibold leading-tight truncate">
                                      Catalog &amp; metadata cache
                                    </div>
                                    <div className="text-[10.5px] text-[var(--yt-muted)] tabular-nums mt-0.5">
                                      {cacheStats.catalogFiles} {cacheStats.catalogFiles === 1 ? 'file' : 'files'}
                                    </div>
                                  </div>
                                </div>
                                <span className="text-[12.5px] font-bold tabular-nums shrink-0">
                                  {cacheStats.catalogSize}
                                </span>
                              </div>
                            </div>

                            <button
                              type="button"
                              disabled={!hasCache}
                              onClick={() => setConfirmAction('clear-cache')}
                              className="w-full h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[13px] font-semibold inline-flex items-center justify-center gap-2 transition-colors disabled:opacity-45 disabled:cursor-not-allowed"
                            >
                              <Trash2 className="h-4 w-4" />
                              Clear image &amp; catalog cache
                            </button>
                          </section>
                        </div>

                        {/* SECTION 2: BACKUP & RESTORE */}
                        <div>
                          <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 mb-2">
                            Backup &amp; Restore
                          </div>
                          <section className="rounded-[22px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 space-y-3">
                            <div className="flex items-center gap-3">
                              <div
                                className="h-9.5 w-9.5 rounded-[13px] border grid place-items-center shrink-0"
                                style={{
                                  backgroundColor: 'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                  borderColor: 'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
                                  color: 'color-mix(in srgb, var(--yt-accent) 55%, var(--yt-text))',
                                }}
                              >
                                <Download className="h-4.5 w-4.5" />
                              </div>
                              <div className="min-w-0">
                                <div className="text-[14px] font-bold leading-tight">
                                  Portable JSON backup
                                </div>
                                <div className="text-[11px] text-[var(--yt-muted)] leading-snug mt-0.5">
                                  Uses Android&apos;s built-in file picker to save or restore everything below.
                                </div>
                              </div>
                            </div>

                            <div className="grid grid-cols-2 gap-2">
                              <button
                                type="button"
                                onClick={exportBackupJson}
                                className="h-11 rounded-full text-white text-[12.5px] font-bold inline-flex items-center justify-center gap-1.5 transition-all active:scale-[0.98]"
                                style={{
                                  background:
                                    'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                  boxShadow:
                                    '0 8px 20px -10px color-mix(in srgb, var(--yt-accent) 70%, transparent)',
                                }}
                              >
                                <Upload className="h-3.5 w-3.5" />
                                Export backup
                              </button>
                              <button
                                type="button"
                                onClick={() => importBackupInputRef.current?.click()}
                                className="h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[12.5px] font-semibold inline-flex items-center justify-center gap-1.5 transition-colors"
                              >
                                <Download className="h-3.5 w-3.5" />
                                Import backup
                              </button>
                            </div>

                            <div className="flex flex-wrap gap-1.5 pt-0.5">
                              {backupTags.map((tag) => (
                                <span
                                  key={tag}
                                  className="px-2 py-1 rounded-full text-[10px] font-semibold bg-black/20 border border-white/[0.08] text-[var(--yt-muted)]"
                                >
                                  {tag}
                                </span>
                              ))}
                            </div>
                          </section>
                        </div>

                        {/* SECTION 3: CLEANUP */}
                        <div>
                          <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 mb-2">
                            Cleanup
                          </div>
                          <section className="rounded-[22px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-1.5">
                            <button
                              type="button"
                              onClick={() => setConfirmAction('clear-cw')}
                              className="w-full flex items-center justify-between gap-2.5 px-2.5 py-2.5 rounded-[16px] hover:bg-white/[0.06] text-left transition-colors"
                            >
                              <div className="flex items-center gap-2.5 min-w-0">
                                <div className="h-9.5 w-9.5 rounded-[13px] border border-[#FBBF24]/30 bg-[#FBBF24]/15 text-[#FBBF24] grid place-items-center shrink-0">
                                  <Clock className="h-4.5 w-4.5" />
                                </div>
                                <div className="min-w-0">
                                  <div className="text-[13px] font-semibold leading-tight">
                                    Clear continue watching
                                  </div>
                                  <div className="text-[11px] text-[var(--yt-muted)] mt-0.5 truncate">
                                    {progressList.length > 0
                                      ? 'Removes saved resume timestamps'
                                      : 'No saved resume timestamps'}
                                  </div>
                                </div>
                              </div>
                              <ChevronRight className="h-4 w-4 text-[var(--yt-muted)] shrink-0" />
                            </button>

                            <div className="h-px mx-3 bg-[var(--yt-border)]" />

                            <button
                              type="button"
                              onClick={() => setConfirmAction('clear-watched')}
                              className="w-full flex items-center justify-between gap-2.5 px-2.5 py-2.5 rounded-[16px] hover:bg-white/[0.06] text-left transition-colors"
                            >
                              <div className="flex items-center gap-2.5 min-w-0">
                                <div className="h-9.5 w-9.5 rounded-[13px] border border-[#38BDF8]/30 bg-[#38BDF8]/15 text-[#38BDF8] grid place-items-center shrink-0">
                                  <History className="h-4.5 w-4.5" />
                                </div>
                                <div className="min-w-0">
                                  <div className="text-[13px] font-semibold leading-tight">
                                    Clear watched history
                                  </div>
                                  <div className="text-[11px] text-[var(--yt-muted)] tabular-nums mt-0.5 truncate">
                                    Watched items: {watchedCount}
                                  </div>
                                </div>
                              </div>
                              <div className="flex items-center gap-1.5 shrink-0">
                                <span
                                  className={`px-2 py-0.5 rounded-full text-[10.5px] font-bold tabular-nums border ${
                                    watchedCount > 0
                                      ? 'bg-[#38BDF8]/15 text-[#BAE6FD] border-[#38BDF8]/25'
                                      : 'bg-white/[0.06] text-[var(--yt-muted)] border-white/10'
                                  }`}
                                >
                                  {watchedCount}
                                </span>
                                <ChevronRight className="h-4 w-4 text-[var(--yt-muted)]" />
                              </div>
                            </button>

                            <div className="h-px mx-3 bg-[var(--yt-border)]" />

                            <button
                              type="button"
                              onClick={() => setConfirmAction('reset-settings')}
                              className="w-full flex items-center justify-between gap-2.5 px-2.5 py-2.5 rounded-[16px] hover:bg-white/[0.06] text-left transition-colors"
                            >
                              <div className="flex items-center gap-2.5 min-w-0">
                                <div className="h-9.5 w-9.5 rounded-[13px] border border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171] grid place-items-center shrink-0">
                                  <RotateCcw className="h-4.5 w-4.5" />
                                </div>
                                <div className="min-w-0">
                                  <div className="text-[13px] font-semibold leading-tight text-[#FCA5A5]">
                                    Reset settings to defaults
                                  </div>
                                  <div className="text-[11px] text-[var(--yt-muted)] mt-0.5 truncate">
                                    Keeps addons &amp; saved library intact
                                  </div>
                                </div>
                              </div>
                              <ChevronRight className="h-4 w-4 text-[var(--yt-muted)] shrink-0" />
                            </button>
                          </section>
                        </div>
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE: ACCOUNT & BACKUP */}
                  {settingsPage === 'account' && (() => {
                    const triggerPreviewBackup = () => {
                      if (previewDriveBackingUp) return;
                      if (driveBackupTimerRef.current) {
                        window.clearTimeout(driveBackupTimerRef.current);
                      }
                      setPreviewDriveBackingUp(true);
                      driveBackupTimerRef.current = window.setTimeout(() => {
                        setPreviewDriveLastBackup('Just now');
                        setPreviewDriveBackingUp(false);
                        showNotice('Backup saved to Google Drive');
                      }, 850);
                    };

                    return (
                      <div className="space-y-3.5 pt-1 pb-2">
                        <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1">
                          Google Drive app folder
                        </div>

                        <section
                          aria-label="Google Drive app folder backup"
                          className="relative overflow-hidden rounded-[22px] border border-[var(--yt-border)] p-4 shadow-[0_14px_30px_-18px_rgba(0,0,0,0.45)]"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                          }}
                        >
                          <div
                            aria-hidden="true"
                            className="pointer-events-none absolute inset-0"
                            style={{
                              background:
                                'radial-gradient(ellipse 80% 50% at 88% 0%, color-mix(in srgb, var(--yt-accent) 22%, transparent), transparent 65%)',
                            }}
                          />

                          {!previewGoogleConnected ? (
                            <div className="relative text-center pt-1 pb-0.5">
                              <div
                                aria-hidden="true"
                                className="h-12 w-12 rounded-[16px] border mx-auto mb-3 grid place-items-center"
                                style={{
                                  backgroundColor:
                                    'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                  borderColor:
                                    'color-mix(in srgb, var(--yt-accent) 36%, transparent)',
                                  color: isDarkPreview
                                    ? 'color-mix(in srgb, var(--yt-accent) 45%, white)'
                                    : 'var(--yt-accent)',
                                }}
                              >
                                <Cloud className="h-5.5 w-5.5" />
                              </div>
                              <h3 className="text-[15.5px] font-bold tracking-[-0.015em] mb-1">
                                Connect Google Drive
                              </h3>
                              <p className="text-[12px] leading-relaxed text-[var(--yt-muted)] mb-4">
                                Back up your addons, library, Home rows, watch progress, and theme
                                privately to your hidden app folder.
                              </p>
                              <button
                                type="button"
                                onClick={() => {
                                  setPreviewGoogleConnected(true);
                                  showNotice('Signed in as Md. Rashedul Islam');
                                }}
                                className="w-full min-h-[44px] h-11 rounded-full text-white text-[13px] font-bold inline-flex items-center justify-center transition-all active:scale-[0.98] whitespace-nowrap"
                                style={{
                                  background:
                                    'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                  boxShadow:
                                    '0 10px 22px -10px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                }}
                              >
                                Sign in with Google
                              </button>
                            </div>
                          ) : (
                            <div className="relative space-y-3">
                              {/* Identity Header */}
                              <div className="flex items-center justify-between gap-2.5">
                                <div className="flex items-center gap-3 min-w-0">
                                  <div
                                    aria-hidden="true"
                                    className="relative h-11.5 w-11.5 rounded-[15px] border border-white/25 text-white font-extrabold text-[15px] tracking-[-0.02em] flex items-center justify-center shrink-0"
                                    style={{
                                      background:
                                        'linear-gradient(145deg, color-mix(in srgb, var(--yt-accent) 80%, white) 0%, color-mix(in srgb, var(--yt-accent) 75%, black) 100%)',
                                      boxShadow:
                                        '0 10px 22px -10px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                    }}
                                  >
                                    MR
                                    <span
                                      className="absolute -right-0.5 -bottom-0.5 h-3.5 w-3.5 rounded-full bg-[#34D399] border-[2.5px]"
                                      style={{ borderColor: 'var(--yt-surface)' }}
                                    />
                                  </div>
                                  <div className="min-w-0">
                                    <div className="text-[15px] font-bold tracking-[-0.015em] leading-tight truncate">
                                      Md. Rashedul Islam
                                    </div>
                                    <div className="text-[11.5px] text-[var(--yt-muted)] mt-0.5 truncate">
                                      rashedulislam0103@gmail.com
                                    </div>
                                  </div>
                                </div>

                                <span
                                  className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border shrink-0 whitespace-nowrap ${
                                    isDarkPreview
                                      ? 'bg-[#34D399]/14 text-[#6EE7B7] border-[#34D399]/28'
                                      : 'bg-emerald-500/12 text-emerald-700 border-emerald-600/25'
                                  }`}
                                >
                                  <span className="h-1.5 w-1.5 rounded-full bg-current" />
                                  Synced
                                </span>
                              </div>

                              {/* 2-Cell Backup Metadata Grid */}
                              <div className="grid grid-cols-2 gap-2">
                                <div
                                  className="rounded-[13px] border border-[var(--yt-border)] px-2.5 py-2"
                                  style={{
                                    background: isDarkPreview
                                      ? 'rgba(0, 0, 0, 0.20)'
                                      : 'var(--yt-surface-2)',
                                  }}
                                >
                                  <div className="text-[10.5px] font-semibold text-[var(--yt-muted)]">
                                    Last backup
                                  </div>
                                  <div className="text-[12.5px] font-bold tabular-nums mt-0.5 truncate">
                                    {previewDriveLastBackup}
                                  </div>
                                </div>
                                <div
                                  className="rounded-[13px] border border-[var(--yt-border)] px-2.5 py-2"
                                  style={{
                                    background: isDarkPreview
                                      ? 'rgba(0, 0, 0, 0.20)'
                                      : 'var(--yt-surface-2)',
                                  }}
                                >
                                  <div className="text-[10.5px] font-semibold text-[var(--yt-muted)]">
                                    Device
                                  </div>
                                  <div className="text-[12.5px] font-bold mt-0.5 truncate">
                                    vivo V2204
                                  </div>
                                </div>
                              </div>

                              {/* Auto-Backup Toggle */}
                              <div
                                onClick={() => {
                                  const next = !previewDriveAutoBackup;
                                  setPreviewDriveAutoBackup(next);
                                  showNotice(
                                    next
                                      ? 'Auto-backup changes enabled'
                                      : 'Auto-backup paused'
                                  );
                                }}
                                className="flex items-center justify-between gap-2.5 rounded-[15px] border border-[var(--yt-border)] px-3 py-2.5 cursor-pointer active:opacity-80"
                                style={{
                                  background: isDarkPreview
                                    ? 'rgba(0, 0, 0, 0.20)'
                                    : 'var(--yt-surface-2)',
                                }}
                              >
                                <div className="min-w-0">
                                  <div className="text-[13px] font-semibold tracking-[-0.01em] leading-tight">
                                    Auto-backup changes
                                  </div>
                                  <div className="text-[11px] text-[var(--yt-muted)] mt-0.5">
                                    Syncs quietly in the background after edits
                                  </div>
                                </div>
                                <div onClick={(e) => e.stopPropagation()}>
                                  <SettingsToggleSwitch
                                    checked={previewDriveAutoBackup}
                                    label="Auto-backup changes"
                                    onChange={(next) => {
                                      setPreviewDriveAutoBackup(next);
                                      showNotice(
                                        next
                                          ? 'Auto-backup changes enabled'
                                          : 'Auto-backup paused'
                                      );
                                    }}
                                  />
                                </div>
                              </div>

                              {/* Primary Action Pair */}
                              <div className="grid grid-cols-2 gap-2">
                                <button
                                  type="button"
                                  disabled={previewDriveBackingUp}
                                  onClick={triggerPreviewBackup}
                                  className="min-h-[44px] h-11 rounded-full text-white text-[12.5px] font-bold inline-flex items-center justify-center gap-1.5 transition-all active:scale-[0.98] disabled:opacity-65 whitespace-nowrap"
                                  style={{
                                    background:
                                      'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                    boxShadow:
                                      '0 10px 22px -10px color-mix(in srgb, var(--yt-accent) 72%, transparent)',
                                  }}
                                >
                                  {previewDriveBackingUp ? (
                                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                  ) : (
                                    <Cloud className="h-3.5 w-3.5" />
                                  )}
                                  <span>
                                    {previewDriveBackingUp ? 'Backing up…' : 'Back up now'}
                                  </span>
                                </button>
                                <button
                                  type="button"
                                  onClick={() => setConfirmAction('restore-drive')}
                                  className="min-h-[44px] h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.055] hover:bg-white/[0.11] text-[12.5px] font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
                                >
                                  <Download className="h-3.5 w-3.5" />
                                  <span>Restore now</span>
                                </button>
                              </div>

                              {/* Sign out Pill */}
                              <button
                                type="button"
                                onClick={() => setConfirmAction('signout-google')}
                                className={`w-full min-h-[42px] h-10.5 rounded-full border text-[12.5px] font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                                  isDarkPreview
                                    ? 'border-[#F87171]/28 bg-[#F87171]/10 hover:bg-[#F87171]/16 text-[#FCA5A5]'
                                    : 'border-red-600/25 bg-red-500/10 hover:bg-red-500/15 text-red-700'
                                }`}
                              >
                                <LogOut className="h-3.5 w-3.5" />
                                <span>Sign out</span>
                              </button>
                            </div>
                          )}
                        </section>

                        <div className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)] px-1 pt-1">
                          No Google account?
                        </div>

                        <button
                          type="button"
                          onClick={() => openSettingsPage('data')}
                          className="w-full text-left rounded-[22px] border border-[var(--yt-border)] p-4 flex items-center justify-between gap-3 transition-colors hover:bg-white/[0.04] active:scale-[0.99]"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                          }}
                        >
                          <div className="flex items-center gap-3 min-w-0">
                            <div
                              aria-hidden="true"
                              className={`h-10 w-10 rounded-[13px] border grid place-items-center shrink-0 ${
                                isDarkPreview
                                  ? 'bg-[#38BDF8]/14 border-[#38BDF8]/28 text-[#38BDF8]'
                                  : 'bg-sky-500/12 border-sky-600/25 text-sky-700'
                              }`}
                            >
                              <FileText className="h-4.5 w-4.5" />
                            </div>
                            <div className="min-w-0">
                              <div className="text-[13.5px] font-bold tracking-[-0.01em] leading-tight">
                                Use local JSON backup
                              </div>
                              <div className="text-[11.5px] text-[var(--yt-muted)] mt-0.5 leading-snug">
                                Export or import your full setup from device storage
                              </div>
                            </div>
                          </div>
                          <ChevronRight className="h-4.5 w-4.5 text-[var(--yt-muted)] shrink-0" />
                        </button>

                        <div className="flex items-start gap-2 px-1 pt-0.5 text-[11px] leading-relaxed text-[var(--yt-muted)]">
                          <Lock className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                          <span>
                            Stored privately inside your Drive app folder. Third-party tracking
                            tokens remain encrypted on-device and are never uploaded.
                          </span>
                        </div>
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE: TRACKING (Trakt & SIMKL) */}
                  {settingsPage === 'tracking' && (() => {
                    const autoSyncEnabled = layoutPrefs.trackingAutoSync !== false;
                    const autoSyncFreq: TrackingAutoSyncFreq = layoutPrefs.trackingAutoSyncFreq ?? '1h';
                    const autoSyncWifiOnly = Boolean(layoutPrefs.trackingAutoSyncWifiOnly);
                    const freqOptions: ReadonlyArray<{
                      id: TrackingAutoSyncFreq;
                      short: string;
                      long: string;
                    }> = [
                      { id: '15m', short: '15m', long: 'Every 15 min' },
                      { id: '1h', short: '1h', long: 'Every 1 hour' },
                      { id: '6h', short: '6h', long: 'Every 6 hours' },
                      { id: 'daily', short: 'Daily', long: 'Once daily' },
                    ];
                    const activeFreqLabel =
                      freqOptions.find((f) => f.id === autoSyncFreq)?.long ?? 'Every 1 hour';
                    const connectedCount =
                      (previewTraktConnected ? 1 : 0) + (previewSimklConnected ? 1 : 0);
                    const issueCount = previewSimklConnected && previewSimklError ? 1 : 0;

                    const syncPreviewService = (id: 'trakt' | 'simkl') => {
                      const isConnected =
                        id === 'trakt' ? previewTraktConnected : previewSimklConnected;
                      if (!isConnected || previewSyncingService !== null) return;
                      if (trackingSyncTimerRef.current) {
                        window.clearTimeout(trackingSyncTimerRef.current);
                      }
                      setPreviewSyncingService(id);
                      trackingSyncTimerRef.current = window.setTimeout(() => {
                        if (id === 'trakt') {
                          setPreviewTraktSynced('Synced just now');
                        } else {
                          setPreviewSimklSynced('Synced just now');
                          setPreviewSimklError(false);
                        }
                        setPreviewSyncingService(null);
                        showNotice(`${id === 'trakt' ? 'Trakt' : 'SIMKL'} synced successfully`);
                      }, 850);
                    };

                    const connectPreviewService = (id: 'trakt' | 'simkl') => {
                      if (id === 'trakt') {
                        setPreviewTraktConnected(true);
                        setPreviewTraktSynced('Synced just now');
                        showNotice('Trakt connected');
                      } else {
                        setPreviewSimklConnected(true);
                        setPreviewSimklSynced('Synced just now');
                        setPreviewSimklError(false);
                        showNotice('SIMKL connected');
                      }
                    };

                    const services = [
                      {
                        id: 'trakt' as const,
                        name: 'Trakt',
                        mark: 'T',
                        connected: previewTraktConnected,
                        handle: previewTraktConnected
                          ? '@tubestream_user'
                          : 'Sign in to enable sync',
                        synced: previewTraktConnected ? previewTraktSynced : 'Not synced',
                        hasError: false,
                        desc: 'Movies & TV standard · real-time scrobbling, history, watchlist & 1–10 ratings.',
                        note: 'Free accounts have stricter list/app caps (HTTP 420) and 7-day tokens.',
                        toggles: [
                          {
                            key: 'traktScrobbling' as const,
                            title: 'Scrobbling',
                            sub: 'Auto-send start, pause & stop progress',
                            checked: layoutPrefs.traktScrobbling !== false,
                          },
                          {
                            key: 'traktSyncHistory' as const,
                            title: 'Two-way history & watchlist',
                            sub: 'Sync watched items and saved list',
                            checked: layoutPrefs.traktSyncHistory !== false,
                          },
                          {
                            key: 'traktSyncRatings' as const,
                            title: 'Sync 1–10 ratings',
                            sub: 'Share ratings both ways',
                            checked: layoutPrefs.traktSyncRatings !== false,
                          },
                        ],
                      },
                      {
                        id: 'simkl' as const,
                        name: 'SIMKL',
                        mark: 'S',
                        connected: previewSimklConnected,
                        handle: previewSimklConnected ? 'Connected' : 'Sign in to enable sync',
                        synced: previewSimklConnected ? previewSimklSynced : 'Not synced',
                        hasError: previewSimklConnected && previewSimklError,
                        desc: 'Movies, TV & Anime · cross-IDs (IMDb, TMDB, MAL, AniList), 500 API req/day free tier, scrobbling & ratings.',
                        note: null,
                        toggles: [
                          {
                            key: 'simklScrobbling' as const,
                            title: 'Scrobbling',
                            sub: 'Auto-send start, pause & stop progress',
                            checked: layoutPrefs.simklScrobbling !== false,
                          },
                          {
                            key: 'simklSyncHistory' as const,
                            title: 'Two-way history & watchlist',
                            sub: 'Sync watched items and saved list',
                            checked: layoutPrefs.simklSyncHistory !== false,
                          },
                          {
                            key: 'simklSyncRatings' as const,
                            title: 'Sync 1–10 ratings',
                            sub: 'Share ratings both ways',
                            checked: layoutPrefs.simklSyncRatings !== false,
                          },
                        ],
                      },
                    ];

                    return (
                      <div className="space-y-3.5 pt-1 pb-2">
                        {/* Summary Header Row */}
                        <div className="flex items-center justify-between gap-2 px-0.5">
                          <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                            Media tracking
                          </span>
                          <div className="flex items-center gap-1.5 flex-wrap justify-end">
                            <span
                              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border whitespace-nowrap ${
                                connectedCount > 0
                                  ? isDarkPreview
                                    ? 'bg-[#34D399]/14 text-[#6EE7B7] border-[#34D399]/30'
                                    : 'bg-emerald-500/12 text-emerald-700 border-emerald-600/25'
                                  : 'bg-[var(--yt-surface-2)] text-[var(--yt-muted)] border-[var(--yt-border)]'
                              }`}
                            >
                              <span className="h-1.5 w-1.5 rounded-full bg-current" />
                              {connectedCount} connected
                            </span>
                            {issueCount > 0 && (
                              <span
                                className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border whitespace-nowrap ${
                                  isDarkPreview
                                    ? 'bg-[#F87171]/14 text-[#FCA5A5] border-[#F87171]/30'
                                    : 'bg-red-500/12 text-red-700 border-red-600/25'
                                }`}
                              >
                                <span className="h-1.5 w-1.5 rounded-full bg-current" />
                                {issueCount} issue
                              </span>
                            )}
                          </div>
                        </div>

                        {/* Auto Sync Card */}
                        <section
                          aria-label="Auto sync settings"
                          className="rounded-[22px] border border-[var(--yt-border)] p-3.5 shadow-[0_14px_30px_-18px_rgba(0,0,0,0.4)]"
                          style={{
                            background: isDarkPreview
                              ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                              : 'var(--yt-surface)',
                          }}
                        >
                          <div className="flex items-center justify-between gap-3">
                            <div className="flex items-center gap-2.5 min-w-0">
                              <div
                                className="h-9 w-9 rounded-[12px] border grid place-items-center shrink-0"
                                style={{
                                  backgroundColor:
                                    'color-mix(in srgb, var(--yt-accent) 18%, transparent)',
                                  borderColor:
                                    'color-mix(in srgb, var(--yt-accent) 34%, transparent)',
                                  color: isDarkPreview
                                    ? 'color-mix(in srgb, var(--yt-accent) 45%, white)'
                                    : 'var(--yt-accent)',
                                }}
                              >
                                <RefreshCw className="h-4 w-4" />
                              </div>
                              <div className="min-w-0">
                                <div className="text-[13.5px] font-bold tracking-[-0.01em] leading-tight">
                                  Auto sync
                                </div>
                                <div className="text-[11px] text-[var(--yt-muted)] mt-0.5 tabular-nums truncate">
                                  {autoSyncEnabled
                                    ? `${activeFreqLabel} · ${autoSyncWifiOnly ? 'Wi-Fi only' : 'Any network'}`
                                    : 'Off · Manual sync only'}
                                </div>
                              </div>
                            </div>
                            <SettingsToggleSwitch
                              checked={autoSyncEnabled}
                              label="Auto sync"
                              onChange={(next) => {
                                setLayoutPrefs((p) => ({ ...p, trackingAutoSync: next }));
                                showNotice(
                                  next
                                    ? `Auto sync on (${activeFreqLabel})`
                                    : 'Auto sync turned off'
                                );
                              }}
                            />
                          </div>

                          <div
                            className={`mt-3 pt-3 border-t border-[var(--yt-border)] space-y-2.5 transition-opacity ${
                              autoSyncEnabled ? '' : 'opacity-45 pointer-events-none'
                            }`}
                          >
                            <div className="flex items-center justify-between gap-2">
                              <span className="text-[11.5px] font-semibold text-[var(--yt-muted)]">
                                Frequency
                              </span>
                              <div
                                role="group"
                                aria-label="Auto sync frequency"
                                className="inline-flex items-center gap-0.5 rounded-full border border-[var(--yt-border)] p-[3px]"
                                style={{
                                  background: isDarkPreview
                                    ? 'rgba(0, 0, 0, 0.24)'
                                    : 'var(--yt-surface-2)',
                                }}
                              >
                                {freqOptions.map((opt) => {
                                  const active = autoSyncFreq === opt.id;
                                  return (
                                    <button
                                      key={opt.id}
                                      type="button"
                                      onClick={() => {
                                        setLayoutPrefs((p) => ({
                                          ...p,
                                          trackingAutoSyncFreq: opt.id,
                                        }));
                                        showNotice(`Auto sync set to ${opt.long}`);
                                      }}
                                      className={`min-h-[28px] px-2.5 rounded-full text-[11px] font-bold tabular-nums whitespace-nowrap transition-all ${
                                        active
                                          ? 'text-white shadow-sm'
                                          : 'text-[var(--yt-muted)] hover:text-[var(--yt-text)]'
                                      }`}
                                      style={
                                        active
                                          ? {
                                              background:
                                                'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                            }
                                          : undefined
                                      }
                                    >
                                      {opt.short}
                                    </button>
                                  );
                                })}
                              </div>
                            </div>

                            <div
                              className="flex items-center justify-between gap-2.5 px-2.5 py-2 rounded-[13px] border border-[var(--yt-border)]"
                              style={{
                                background: isDarkPreview
                                  ? 'rgba(0, 0, 0, 0.18)'
                                  : 'var(--yt-surface-2)',
                              }}
                            >
                              <div className="min-w-0">
                                <div className="text-[12px] font-semibold leading-tight">
                                  Wi-Fi only
                                </div>
                                <div className="text-[10.5px] text-[var(--yt-muted)] mt-0.5">
                                  Pause background sync on mobile data
                                </div>
                              </div>
                              <SettingsToggleSwitch
                                checked={autoSyncWifiOnly}
                                label="Auto sync on Wi-Fi only"
                                onChange={(next) => {
                                  setLayoutPrefs((p) => ({
                                    ...p,
                                    trackingAutoSyncWifiOnly: next,
                                  }));
                                  showNotice(
                                    next
                                      ? 'Auto sync restricted to Wi-Fi'
                                      : 'Auto sync allowed on any network'
                                  );
                                }}
                              />
                            </div>
                          </div>
                        </section>

                        {/* Trakt & SIMKL Service Cards */}
                        {services.map((svc) => {
                          const isTrakt = svc.id === 'trakt';
                          const isSyncing = previewSyncingService === svc.id;
                          return (
                            <section
                              key={svc.id}
                              aria-label={`${svc.name} tracking`}
                              className={`relative overflow-hidden rounded-[22px] border p-3.5 shadow-[0_14px_30px_-18px_rgba(0,0,0,0.4)] transition-colors ${
                                svc.hasError
                                  ? 'border-[#F87171]/40'
                                  : 'border-[var(--yt-border)]'
                              }`}
                              style={{
                                background: isDarkPreview
                                  ? 'linear-gradient(180deg, color-mix(in srgb, var(--yt-surface) 92%, white 8%) 0%, var(--yt-surface) 100%)'
                                  : 'var(--yt-surface)',
                              }}
                            >
                              <div
                                aria-hidden="true"
                                className="pointer-events-none absolute inset-0"
                                style={{
                                  background: isTrakt
                                    ? 'radial-gradient(ellipse 75% 42% at 92% 0%, rgba(237, 28, 36, 0.14), transparent 68%)'
                                    : 'radial-gradient(ellipse 75% 42% at 92% 0%, rgba(34, 211, 238, 0.13), transparent 68%)',
                                }}
                              />

                              {/* Card Header */}
                              <div className="relative flex items-start justify-between gap-2.5 mb-2.5">
                                <div className="flex items-center gap-2.5 min-w-0">
                                  <div
                                    aria-hidden="true"
                                    className={`h-10 w-10 rounded-[13px] border flex items-center justify-center font-extrabold text-[15px] tracking-[-0.04em] shrink-0 ${
                                      isTrakt
                                        ? isDarkPreview
                                          ? 'border-[#ED1C24]/40 text-[#FF6B72]'
                                          : 'border-red-600/30 text-red-600'
                                        : isDarkPreview
                                        ? 'border-[#22D3EE]/35 text-[#67E8F9]'
                                        : 'border-cyan-600/30 text-cyan-700'
                                    }`}
                                    style={{
                                      background: isTrakt
                                        ? 'linear-gradient(145deg, rgba(237, 28, 36, 0.22), rgba(237, 28, 36, 0.08))'
                                        : 'linear-gradient(145deg, rgba(34, 211, 238, 0.20), rgba(34, 211, 238, 0.07))',
                                    }}
                                  >
                                    {svc.mark}
                                  </div>
                                  <div className="min-w-0">
                                    <h3 className="text-[15.5px] font-bold tracking-[-0.02em] leading-tight">
                                      {svc.name}
                                    </h3>
                                    <div
                                      className={`text-[11px] font-semibold mt-0.5 truncate ${
                                        svc.connected
                                          ? isDarkPreview
                                            ? 'text-[#C4B5FD]'
                                            : 'text-[var(--yt-accent)]'
                                          : 'text-[var(--yt-muted)]'
                                      }`}
                                    >
                                      {svc.handle}
                                    </div>
                                    <div className="text-[10.5px] text-[var(--yt-muted)] tabular-nums mt-0.5">
                                      {svc.synced}
                                    </div>
                                  </div>
                                </div>

                                <span
                                  className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10.5px] font-bold border shrink-0 whitespace-nowrap ${
                                    !svc.connected
                                      ? 'bg-[var(--yt-surface-2)] text-[var(--yt-muted)] border-[var(--yt-border)]'
                                      : svc.hasError
                                      ? isDarkPreview
                                        ? 'bg-[#F87171]/14 text-[#FCA5A5] border-[#F87171]/30'
                                        : 'bg-red-500/12 text-red-700 border-red-600/25'
                                      : isDarkPreview
                                      ? 'bg-[#34D399]/14 text-[#6EE7B7] border-[#34D399]/30'
                                      : 'bg-emerald-500/12 text-emerald-700 border-emerald-600/25'
                                  }`}
                                >
                                  <span className="h-1.5 w-1.5 rounded-full bg-current" />
                                  {!svc.connected
                                    ? 'Not connected'
                                    : svc.hasError
                                    ? 'HTTP 403'
                                    : 'Connected'}
                                </span>
                              </div>

                              {/* Description */}
                              <p className="relative text-[11.5px] leading-relaxed text-[var(--yt-muted)] mb-2.5">
                                {svc.desc}
                              </p>

                              {/* Subtle Amber Cap Note (Trakt) */}
                              {svc.note && (
                                <div
                                  className={`relative flex items-start gap-2 px-2.5 py-2 rounded-[12px] text-[10.8px] leading-snug mb-3 border ${
                                    isDarkPreview
                                      ? 'bg-[#FBBF24]/12 border-[#FBBF24]/25 text-[#FDE68A]'
                                      : 'bg-amber-500/10 border-amber-600/25 text-amber-900'
                                  }`}
                                >
                                  <Info className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                                  <span>{svc.note}</span>
                                </div>
                              )}

                              {/* Inline Error Banner (SIMKL HTTP 403) */}
                              {svc.hasError && (
                                <div
                                  role="alert"
                                  className={`relative flex items-center justify-between gap-2 px-2.5 py-2 rounded-[12px] text-[11px] mb-3 border ${
                                    isDarkPreview
                                      ? 'bg-[#F87171]/14 border-[#F87171]/35 text-[#FECACA]'
                                      : 'bg-red-500/10 border-red-600/30 text-red-800'
                                  }`}
                                >
                                  <div className="flex items-center gap-1.5 font-semibold min-w-0">
                                    <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
                                    <span className="truncate">SIMKL returned HTTP 403.</span>
                                  </div>
                                  <button
                                    type="button"
                                    onClick={() => syncPreviewService('simkl')}
                                    className="px-2.5 py-1 rounded-full text-[10.5px] font-bold border border-current/35 bg-current/10 shrink-0 whitespace-nowrap"
                                  >
                                    Retry
                                  </button>
                                </div>
                              )}

                              {/* Grouped Toggles (when connected) */}
                              {svc.connected && (
                                <div
                                  className="relative rounded-[16px] border border-[var(--yt-border)] px-3 py-0.5 mb-3"
                                  style={{
                                    background: isDarkPreview
                                      ? 'rgba(0, 0, 0, 0.18)'
                                      : 'var(--yt-surface-2)',
                                  }}
                                >
                                  {svc.toggles.map((tog, idx) => (
                                    <div key={tog.key}>
                                      {idx > 0 && <div className="h-px bg-[var(--yt-border)]" />}
                                      <div
                                        onClick={() => {
                                          const next = !tog.checked;
                                          setLayoutPrefs((p) => ({ ...p, [tog.key]: next }));
                                          showNotice(
                                            `${svc.name} ${tog.title}: ${next ? 'On' : 'Off'}`
                                          );
                                        }}
                                        className="flex items-center justify-between gap-2.5 py-2.5 cursor-pointer active:opacity-80"
                                      >
                                        <div className="min-w-0">
                                          <div className="text-[12.5px] font-semibold tracking-[-0.01em] leading-tight">
                                            {tog.title}
                                          </div>
                                          <div className="text-[10.5px] text-[var(--yt-muted)] mt-0.5">
                                            {tog.sub}
                                          </div>
                                        </div>
                                        <div onClick={(e) => e.stopPropagation()}>
                                          <SettingsToggleSwitch
                                            checked={tog.checked}
                                            label={`${svc.name} ${tog.title}`}
                                            onChange={(next) => {
                                              setLayoutPrefs((p) => ({ ...p, [tog.key]: next }));
                                              showNotice(
                                                `${svc.name} ${tog.title}: ${next ? 'On' : 'Off'}`
                                              );
                                            }}
                                          />
                                        </div>
                                      </div>
                                    </div>
                                  ))}
                                </div>
                              )}

                              {/* Card Action Buttons */}
                              {svc.connected ? (
                                <div className="relative grid grid-cols-2 gap-2">
                                  <button
                                    type="button"
                                    disabled={previewSyncingService !== null}
                                    onClick={() => syncPreviewService(svc.id)}
                                    className="min-h-[44px] h-11 rounded-full text-white text-[12.5px] font-bold inline-flex items-center justify-center gap-1.5 transition-all active:scale-[0.98] disabled:opacity-65 whitespace-nowrap"
                                    style={{
                                      background:
                                        'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                      boxShadow:
                                        '0 10px 22px -10px color-mix(in srgb, var(--yt-accent) 70%, transparent)',
                                    }}
                                  >
                                    <RefreshCw
                                      className={`h-3.5 w-3.5 ${isSyncing ? 'animate-spin' : ''}`}
                                    />
                                    <span>{isSyncing ? 'Syncing…' : 'Sync now'}</span>
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() =>
                                      setConfirmAction(
                                        isTrakt ? 'disconnect-trakt' : 'disconnect-simkl'
                                      )
                                    }
                                    className="min-h-[44px] h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.055] hover:bg-white/[0.11] text-[12.5px] font-semibold inline-flex items-center justify-center transition-colors whitespace-nowrap"
                                  >
                                    Disconnect
                                  </button>
                                </div>
                              ) : (
                                <button
                                  type="button"
                                  onClick={() => connectPreviewService(svc.id)}
                                  className="relative w-full min-h-[44px] h-11 rounded-full text-white text-[13px] font-bold inline-flex items-center justify-center transition-all active:scale-[0.98] whitespace-nowrap"
                                  style={{
                                    background:
                                      'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                                    boxShadow:
                                      '0 10px 22px -10px color-mix(in srgb, var(--yt-accent) 70%, transparent)',
                                  }}
                                >
                                  Connect {svc.name}
                                </button>
                              )}
                            </section>
                          );
                        })}

                        {/* Trust & Privacy Footer Card */}
                        <section
                          aria-label="Sign-in and privacy"
                          className="flex items-start gap-2.5 rounded-[18px] border border-[var(--yt-border)] p-3.5"
                          style={{
                            background: isDarkPreview
                              ? 'rgba(0, 0, 0, 0.16)'
                              : 'var(--yt-surface-2)',
                          }}
                        >
                          <div
                            aria-hidden="true"
                            className={`h-8.5 w-8.5 rounded-[11px] border grid place-items-center shrink-0 ${
                              isDarkPreview
                                ? 'bg-[#34D399]/14 border-[#34D399]/30 text-[#34D399]'
                                : 'bg-emerald-500/12 border-emerald-600/25 text-emerald-700'
                            }`}
                          >
                            <Lock className="h-4 w-4" />
                          </div>
                          <div className="min-w-0">
                            <div className="text-[12.5px] font-bold leading-tight mb-1">
                              Encrypted on-device sign-in
                            </div>
                            <p className="text-[11px] leading-relaxed text-[var(--yt-muted)]">
                              Tap Connect to sign in directly in your browser and return
                              automatically—no codes to type. Tokens stay encrypted on this device
                              and are never uploaded to Google Drive.
                            </p>
                          </div>
                        </section>
                      </div>
                    );
                  })()}

                  {/* SUB-PAGE: ABOUT & UPDATES */}
                  {settingsPage === 'updates' && (() => {
                    const buildInfoStr = 'TubeStream v1.0.100-debug · Build #100 · 949750b';
                    const isUpToDate = !previewUpdateChecking && !previewUpdateAvailable && Boolean(previewUpdateStatus);
                    const copyPreview = (val: string, label: string) => {
                      navigator.clipboard?.writeText(val).catch(() => {});
                      showNotice(label);
                    };
                    return (
                      <div className="space-y-3.5 pt-1 pb-2">
                        {/* Hero App Identity Card */}
                        <section
                          className="relative rounded-[24px] p-4 border space-y-3.5 shadow-[0_12px_28px_-16px_rgba(0,0,0,0.45)]"
                          style={{
                            background: 'linear-gradient(155deg, color-mix(in srgb, var(--yt-accent) 20%, transparent) 0%, var(--yt-surface) 58%)',
                            borderColor: 'color-mix(in srgb, var(--yt-text) 16%, transparent)',
                          }}
                        >
                          <div className="flex items-center gap-3.5">
                            <div
                              className="h-14 w-14 rounded-[17px] grid place-items-center shrink-0 border border-white/25"
                              style={{
                                background: 'linear-gradient(145deg, color-mix(in srgb, var(--yt-accent) 85%, white) 0%, color-mix(in srgb, var(--yt-accent) 76%, black) 100%)',
                                boxShadow: '0 8px 22px -4px color-mix(in srgb, var(--yt-accent) 55%, transparent)',
                              }}
                              aria-hidden="true"
                            >
                              <Play className="h-6 w-6 text-white fill-white ml-0.5" />
                            </div>
                            <div className="min-w-0 flex-1">
                              <h2 className="text-[19px] font-bold tracking-[-0.025em] leading-tight">
                                TubeStream
                              </h2>
                              <div className="flex items-center gap-1.5 mt-1 flex-wrap">
                                <span className="font-mono text-[12px] font-semibold text-[var(--yt-muted)] tabular-nums">
                                  v1.0.100
                                </span>
                                <span className="text-[9px] font-bold tracking-[0.06em] uppercase text-[#FBBF24] bg-[#FBBF24]/15 border border-[#FBBF24]/30 px-1.5 py-0.5 rounded-full">
                                  Debug
                                </span>
                              </div>
                            </div>
                            <button
                              type="button"
                              onClick={() => copyPreview(buildInfoStr, 'Build info copied')}
                              title="Copy full build info"
                              aria-label="Copy build info"
                              className="h-8.5 w-8.5 rounded-[11px] border border-[var(--yt-border)] bg-black/20 text-[var(--yt-muted)] hover:text-[var(--yt-text)] grid place-items-center shrink-0 transition-colors"
                            >
                              <Copy className="h-4 w-4" />
                            </button>
                          </div>

                          {/* 3-Cell Build Metadata Grid */}
                          <div className="grid grid-cols-3 gap-2">
                            <div className="rounded-[13px] border border-[var(--yt-border)] bg-black/20 px-2.5 py-2">
                              <div className="text-[9px] font-semibold tracking-[0.05em] uppercase text-[var(--yt-muted)]">
                                Build
                              </div>
                              <div className="font-mono text-[11.5px] font-bold tabular-nums mt-0.5 truncate">
                                #100
                              </div>
                            </div>
                            <button
                              type="button"
                              onClick={() => copyPreview('949750b', 'Commit 949750b copied')}
                              title="Tap to copy commit hash"
                              className="rounded-[13px] border border-[var(--yt-border)] bg-black/20 hover:border-[var(--yt-accent)]/50 hover:bg-[var(--yt-accent)]/10 px-2.5 py-2 text-left transition-colors"
                            >
                              <div className="text-[9px] font-semibold tracking-[0.05em] uppercase text-[var(--yt-muted)]">
                                Commit
                              </div>
                              <div className="font-mono text-[11.5px] font-bold tabular-nums mt-0.5 truncate">
                                949750b
                              </div>
                            </button>
                            <div className="rounded-[13px] border border-[var(--yt-border)] bg-black/20 px-2.5 py-2">
                              <div className="text-[9px] font-semibold tracking-[0.05em] uppercase text-[var(--yt-muted)]">
                                Checked
                              </div>
                              <div className="font-mono text-[11.5px] font-bold tabular-nums mt-0.5 truncate">
                                {previewUpdateLastChecked}
                              </div>
                            </div>
                          </div>
                        </section>

                        {/* Update Checker & Auto-Check Card */}
                        <section className="rounded-[22px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 space-y-3.5">
                          <div
                            className={`flex items-center gap-2.5 rounded-[14px] border px-3 py-2.5 transition-colors ${
                              isUpToDate
                                ? 'bg-[#34D399]/14 border-[#34D399]/30'
                                : 'bg-[var(--yt-surface-2)] border-[var(--yt-border)]'
                            }`}
                          >
                            <div
                              className={`h-7 w-7 rounded-full grid place-items-center shrink-0 ${
                                isUpToDate
                                  ? 'bg-[#34D399]/20 text-[#34D399]'
                                  : 'bg-white/10 text-[var(--yt-accent)]'
                              }`}
                            >
                              {previewUpdateChecking ? (
                                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                              ) : isUpToDate ? (
                                <Check className="h-3.5 w-3.5 stroke-[2.5]" />
                              ) : (
                                <RefreshCw className="h-3.5 w-3.5" />
                              )}
                            </div>
                            <div className="min-w-0 flex-1">
                              <div className="text-[12.5px] font-semibold leading-tight">
                                {previewUpdateChecking
                                  ? 'Checking for updates…'
                                  : isUpToDate
                                  ? "You're up to date"
                                  : 'Ready to check'}
                              </div>
                              <div className="text-[11px] text-[var(--yt-muted)] mt-0.5 truncate">
                                {previewUpdateChecking
                                  ? 'Contacting official GitHub Releases'
                                  : isUpToDate
                                  ? 'v1.0.100-debug is the latest build'
                                  : 'Official GitHub Releases channel'}
                              </div>
                            </div>
                          </div>

                          <button
                            type="button"
                            disabled={previewUpdateChecking}
                            onClick={() => {
                              setPreviewUpdateChecking(true);
                              setPreviewUpdateAvailable(false);
                              window.setTimeout(() => {
                                setPreviewUpdateChecking(false);
                                setPreviewUpdateStatus('v1.0.100-debug is the latest build');
                                setPreviewUpdateLastChecked('Just now');
                                showNotice('No newer release found');
                              }, 950);
                            }}
                            className="w-full h-11 rounded-full text-white text-[13px] font-bold inline-flex items-center justify-center gap-2 transition-all active:scale-[0.985] disabled:opacity-75"
                            style={{
                              background: 'linear-gradient(135deg, color-mix(in srgb, var(--yt-accent) 85%, white) 0%, var(--yt-accent) 100%)',
                              boxShadow: '0 8px 20px -6px color-mix(in srgb, var(--yt-accent) 60%, transparent)',
                            }}
                          >
                            {previewUpdateChecking ? (
                              <>
                                <Loader2 className="h-4 w-4 animate-spin" />
                                Checking GitHub Releases…
                              </>
                            ) : (
                              <>
                                <Download className="h-4 w-4" />
                                Check for updates
                              </>
                            )}
                          </button>

                          <div className="h-px bg-[var(--yt-border)]" />

                          <SettingsToggleRow
                            title="Auto-check daily"
                            subtitle="Silently checks GitHub Releases once every 24 hours"
                            checked={previewAutoCheckUpdates}
                            onChange={(next) => {
                              setPreviewAutoCheckUpdates(next);
                              showNotice(next ? 'Daily auto-check enabled' : 'Daily auto-check paused');
                            }}
                          />
                        </section>

                        {/* Verified Downloads Integrity Card */}
                        <section className="rounded-[22px] border border-[#34D399]/25 bg-[#34D399]/[0.06] p-4 space-y-2.5">
                          <div className="flex items-center gap-2.5">
                            <div className="h-8 w-8 rounded-[11px] border border-[#34D399]/30 bg-[#34D399]/15 text-[#34D399] grid place-items-center shrink-0">
                              <ShieldCheck className="h-4 w-4" />
                            </div>
                            <div className="text-[13px] font-semibold">Verified downloads</div>
                          </div>
                          <p className="text-[11px] leading-[1.42] text-[var(--yt-muted)]">
                            Updates download only from official GitHub Releases over HTTPS and are checked against the release SHA-256 file before Android opens the installer.
                          </p>
                          <div className="flex flex-wrap gap-1.5">
                            <span className="inline-flex items-center gap-1 text-[10px] font-semibold text-[#34D399] bg-[#34D399]/12 border border-[#34D399]/25 px-2.5 py-0.5 rounded-full">
                              <Lock className="h-2.5 w-2.5" />
                              HTTPS only
                            </span>
                            <span className="inline-flex items-center gap-1 text-[10px] font-semibold text-[#34D399] bg-[#34D399]/12 border border-[#34D399]/25 px-2.5 py-0.5 rounded-full">
                              <Check className="h-2.5 w-2.5 stroke-[2.6]" />
                              SHA-256 verified
                            </span>
                          </div>
                        </section>

                        <p className="text-center text-[10.5px] text-[var(--yt-muted)] opacity-75 pt-1 pb-1">
                          Official GitHub Releases • Secure Update Channel
                        </p>
                      </div>
                    );
                  })()}

                  {/* Inline Confirmation dialog (Home row deletion) */}
                  {confirmAction === 'delete-row' && (
                    <div
                      className="p-3 rounded-[12px] border border-[#FF4E45]/45 bg-[#FF4E45]/10 space-y-2 mt-2"
                    >
                      <p className="text-[11.5px] font-semibold leading-snug">
                        {`Delete “${pendingDeleteRow?.title ?? 'row'}”?`}
                      </p>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => {
                            if (pendingDeleteRow) {
                              if (pendingDeleteRow.isCollection && pendingDeleteRow.collectionId) {
                                onCollectionsChange(
                                  collections.map((c) =>
                                    c.id === pendingDeleteRow.collectionId
                                      ? { ...c, showOnHome: false }
                                      : c
                                  )
                                );
                              } else {
                                setRemovedHomeRows((prev) => ({
                                  ...prev,
                                  [pendingDeleteRow.key]: true,
                                }));
                              }
                              showNotice(`Removed ${pendingDeleteRow.title}`);
                            }
                            setConfirmAction(null);
                            setPendingDeleteRow(null);
                          }}
                          className="h-7.5 px-3 rounded-[8px] bg-[var(--yt-accent)] text-white text-[11px] font-semibold"
                        >
                          Delete
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            setConfirmAction(null);
                            setPendingDeleteRow(null);
                          }}
                          className="h-7.5 px-3 rounded-[8px] border border-[var(--yt-border)] bg-[var(--yt-surface)] text-[11px] font-semibold"
                        >
                          Cancel
                        </button>
                      </div>
                    </div>
                  )}
                </div>
              )}
            </div>
          )}

          {/* DETAILS VIEW — Exact match to latest Android DetailsSheet */}
          {hostView === 'stremio' && selectedPreview && activeMeta && (() => {
            const currentRating = detailsUserRatings[activeMeta.id] ?? 0;
            const isWatched = Boolean(watchedIds[activeMeta.id]);
            return (
              <div className="relative h-full w-full overflow-hidden bg-[var(--yt-bg)]">
                {/* Full-bleed top artwork (35% height + 34px card radius overlap) */}
                <div className="relative h-[calc(35%+34px)] w-full overflow-hidden bg-[var(--yt-surface)]">
                  <div
                    className="w-full h-full transition-transform duration-300 ease-out"
                    style={{
                      transform: detailsSheetOpen ? 'scale(1.07)' : 'scale(1)',
                    }}
                  >
                    <PosterImage
                      src={activeMeta.background || activeMeta.poster}
                      alt={activeMeta.name}
                      className="w-full h-full object-center"
                    />
                  </div>
                  <div
                    className="absolute inset-0 pointer-events-none"
                    style={{
                      background:
                        'linear-gradient(to bottom, rgba(0,0,0,0.42) 0%, rgba(0,0,0,0.08) 34%, color-mix(in srgb, var(--yt-bg) 52%, transparent) 68%, var(--yt-bg) 100%)',
                    }}
                  />

                  <p className="absolute top-3 left-1/2 -translate-x-1/2 h-11 flex items-center text-[13px] font-bold text-white drop-shadow-[0_0_6px_rgba(0,0,0,0.65)] pointer-events-none whitespace-nowrap z-20">
                    {activeMeta.type === 'series' ? 'Series Details' : 'Movie Details'}
                  </p>

                  <button
                    type="button"
                    onClick={() => {
                      setSelectedPreview(null);
                      setStreamSheetTarget(null);
                    }}
                    aria-label="Back"
                    className="absolute top-3 left-3 h-11 w-11 rounded-full bg-[#0C0C10]/[0.47] hover:bg-[#0C0C10]/65 backdrop-blur-sm text-white flex items-center justify-center transition-[background-color,transform] duration-150 active:scale-95 z-20"
                  >
                    <ArrowLeft className="h-5 w-5" />
                  </button>

                  <div className="absolute bottom-[46px] inset-x-7 z-10">
                    <h2
                      className="font-display text-[32px] font-bold leading-[1.04] tracking-[-0.03em] line-clamp-2 text-[var(--yt-text)]"
                      style={{
                        textShadow: '0 4px 14px color-mix(in srgb, var(--yt-bg) 68%, transparent)',
                      }}
                    >
                      {activeMeta.name}
                    </h2>
                    <p className="pt-[10px] text-[12px] text-[var(--yt-muted)] tabular-nums truncate">
                      {[
                        activeMeta.type === 'series' ? 'Series' : 'Movie',
                        extractYear(activeMeta.releaseInfo, activeMeta.year),
                        activeMeta.imdbRating ? `IMDb ${activeMeta.imdbRating}` : '',
                      ]
                        .filter(Boolean)
                        .join('  ·  ')}
                    </p>
                  </div>
                </div>

                {/* Revealable info panel sitting behind the rounded sheet card */}
                <div
                  className="absolute top-[35%] inset-x-0 px-7 pt-5 pb-[18px] overflow-hidden transition-[clip-path,opacity] duration-300 ease-out"
                  style={{
                    clipPath: detailsSheetOpen ? 'inset(0 0 0 0)' : 'inset(0 0 100% 0)',
                    opacity: detailsSheetOpen ? 1 : 0,
                  }}
                >
                  {(activeMeta.imdbRating || currentRating > 0) && (
                    <div className="flex items-center gap-2 pb-2 text-[12px] tabular-nums">
                      {activeMeta.imdbRating && (
                        <span className="inline-flex items-center gap-1 font-semibold text-[var(--yt-text)]">
                          <Star className="h-3.5 w-3.5 text-[#FBBF24] fill-[#FBBF24]" />
                          {activeMeta.imdbRating}
                        </span>
                      )}
                      {currentRating > 0 && (
                        <span className="text-[var(--yt-accent)] font-semibold">
                          Your rating: {currentRating}/10
                        </span>
                      )}
                    </div>
                  )}
                  <p
                    onClick={() => setDetailsSynopsisExpanded((prev) => !prev)}
                    className={`text-[13.5px] leading-[1.45] text-[var(--yt-text)]/80 cursor-pointer ${
                      detailsSynopsisExpanded ? 'line-clamp-[16]' : 'line-clamp-5'
                    }`}
                  >
                    {activeMeta.description ||
                      (metaLoading ? 'Loading details…' : 'No description available.')}
                  </p>
                  {activeMeta.genres && activeMeta.genres.length > 0 && (
                    <p className="pt-[10px] text-[12px] text-[var(--yt-accent)]">
                      {activeMeta.genres.join('  ·  ')}
                    </p>
                  )}
                </div>

                {/* Draggable/tappable rounded-top DetailsSheet card */}
                <div
                  className="absolute top-[35%] inset-x-0 bottom-0 rounded-t-[34px] border-t border-x border-[var(--yt-text)]/[0.16] flex flex-col overflow-hidden transition-transform duration-300 ease-out"
                  style={{
                    background:
                      'linear-gradient(to bottom, color-mix(in srgb, var(--yt-bg) 89%, var(--yt-text) 11%) 0%, color-mix(in srgb, var(--yt-bg) 95.5%, var(--yt-text) 4.5%) 18%, color-mix(in srgb, var(--yt-bg) 95.5%, var(--yt-text) 4.5%) 100%)',
                    transform: detailsSheetOpen ? 'translate3d(0, 178px, 0)' : 'translate3d(0, 0, 0)',
                  }}
                >
                  <button
                    type="button"
                    onClick={() => setDetailsSheetOpen((open) => !open)}
                    aria-label="Show or hide details"
                    className="h-[34px] w-full flex items-center justify-center shrink-0"
                  >
                    <span className="h-[4px] w-[38px] rounded-[2px] bg-[var(--yt-text)]/40" />
                  </button>

                  <div
                    className={`flex-1 overflow-y-auto thin-scrollbar px-4 ${
                      navNarrow ? 'pb-20' : 'pb-24'
                    }`}
                  >
                    {/* Play pill + circular action tiles */}
                    <div className="flex items-center px-1 pb-5">
                      <button
                        type="button"
                        onClick={() => {
                          if (activeMeta.type === 'movie') {
                            openStreamPicker(activeMeta.id, activeMeta.name);
                          } else if (seasonEpisodes.length > 0) {
                            const first = seasonEpisodes[0];
                            const epNum = first.episode ?? first.number ?? 1;
                            openStreamPicker(
                              first.id,
                              `S${selectedSeason}E${epNum} · ${first.title || first.name || `Episode ${epNum}`}`,
                              selectedSeason,
                              epNum
                            );
                          } else {
                            openStreamPicker(activeMeta.id, activeMeta.name);
                          }
                        }}
                        className="flex-1 min-w-0 h-[46px] pl-[5px] pr-[6px] rounded-full bg-[#342621]/[0.91] hover:bg-[#3e2e28] border border-[#E8C98E]/[0.28] flex items-center transition-[background-color,transform] duration-150 active:scale-[0.98]"
                      >
                        <span
                          className="h-[36px] w-[36px] rounded-full flex items-center justify-center shrink-0"
                          style={{
                            background: 'linear-gradient(135deg, #F8E7C0 0%, #D2AE72 100%)',
                          }}
                        >
                          <Play className="h-[18px] w-[18px] fill-[#241812] text-[#241812] ml-0.5" />
                        </span>
                        <span className="flex-1 text-center text-[15px] font-bold text-white truncate px-1">
                          Play
                        </span>
                      </button>

                      <button
                        type="button"
                        onClick={() => toggleSaved(activeMeta)}
                        aria-label={isSaved ? 'Saved' : 'Save'}
                        className={`ml-2 h-[46px] w-[46px] rounded-full flex items-center justify-center shrink-0 border transition-[background-color,color,transform] duration-150 active:scale-95 ${
                          isSaved
                            ? 'bg-[var(--yt-accent)] border-[var(--yt-text)]/25 text-white'
                            : 'bg-[var(--yt-text)]/[0.12] border-[var(--yt-accent)]/35 text-[var(--yt-text)]'
                        }`}
                      >
                        <Bookmark className={`h-[19px] w-[19px] ${isSaved ? 'fill-current' : ''}`} />
                      </button>

                      <button
                        type="button"
                        onClick={() => toggleWatched(activeMeta.id)}
                        aria-label={isWatched ? 'Watched' : 'Mark watched'}
                        className={`ml-2 h-[46px] w-[46px] rounded-full flex items-center justify-center shrink-0 border transition-[background-color,color,transform] duration-150 active:scale-95 ${
                          isWatched
                            ? 'bg-[var(--yt-accent)] border-[var(--yt-text)]/25 text-white'
                            : 'bg-[var(--yt-text)]/[0.12] border-[var(--yt-accent)]/35 text-[var(--yt-text)]'
                        }`}
                      >
                        <Check className="h-[19px] w-[19px]" />
                      </button>

                      <button
                        type="button"
                        onClick={() => setShowRatingPicker((prev) => !prev)}
                        aria-label={currentRating > 0 ? `${currentRating}/10` : 'Rate'}
                        className={`ml-2 h-[46px] w-[46px] rounded-full flex items-center justify-center shrink-0 border text-[14px] font-bold tabular-nums transition-[background-color,color,transform] duration-150 active:scale-95 ${
                          currentRating > 0
                            ? 'bg-[var(--yt-accent)] border-[var(--yt-text)]/25 text-white'
                            : 'bg-[var(--yt-text)]/[0.12] border-[var(--yt-accent)]/35 text-[var(--yt-text)]'
                        }`}
                      >
                        {currentRating > 0 ? (
                          currentRating
                        ) : (
                          <Star className="h-[19px] w-[19px]" />
                        )}
                      </button>

                      {enabledCsPlugins.length > 0 && (
                        <button
                          type="button"
                          onClick={() => setShowRefineMatch(true)}
                          aria-label="Fix match"
                          className="ml-2 h-[46px] w-[46px] rounded-full bg-[var(--yt-text)]/[0.12] border border-[var(--yt-accent)]/35 text-[var(--yt-text)] flex items-center justify-center shrink-0 transition-[background-color,transform] duration-150 active:scale-95"
                        >
                          <Search className="h-[19px] w-[19px]" />
                        </button>
                      )}
                    </div>

                    {showRatingPicker && (
                      <div className="mb-4 p-3 rounded-2xl bg-[var(--yt-surface)] border border-[var(--yt-border)] space-y-2">
                        <div className="flex items-center justify-between">
                          <p className="text-[12px] font-semibold">Rate {activeMeta.name}</p>
                          {currentRating > 0 && (
                            <button
                              type="button"
                              onClick={() => {
                                setDetailsUserRatings((prev) => {
                                  const next = { ...prev };
                                  delete next[activeMeta.id];
                                  return next;
                                });
                                setShowRatingPicker(false);
                              }}
                              className="text-[11px] text-[var(--yt-muted)] hover:text-[var(--yt-text)]"
                            >
                              Remove
                            </button>
                          )}
                        </div>
                        <div className="grid grid-cols-5 gap-1.5">
                          {[1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map((score) => (
                            <button
                              key={score}
                              type="button"
                              onClick={() => {
                                setDetailsUserRatings((prev) => ({
                                  ...prev,
                                  [activeMeta.id]: score,
                                }));
                                setShowRatingPicker(false);
                              }}
                              className={`h-8 rounded-lg text-[12px] font-semibold tabular-nums ${
                                currentRating === score
                                  ? 'bg-[var(--yt-accent)] text-white'
                                  : 'bg-[var(--yt-surface-2)] text-[var(--yt-text)] hover:opacity-85'
                              }`}
                            >
                              {score}
                            </button>
                          ))}
                        </div>
                      </div>
                    )}

                    {metaLoading && (
                      <div className="flex items-center gap-2 text-xs text-[var(--yt-muted)] px-1 pb-3">
                        <Loader2 className="h-3.5 w-3.5 animate-spin text-[var(--yt-accent)]" />
                        <span>Loading full details...</span>
                      </div>
                    )}

                    {metaErrors.length > 0 && (
                      <p className="text-[11px] text-[#FF4E45] px-1 pb-3">{metaErrors[0]}</p>
                    )}

                    {/* Series Episodes first, Sources header below — exact Android order */}
                    {activeMeta.type === 'series' && seasonList.length > 0 && (
                      <div className="space-y-2.5 pb-4">
                        <div className="flex items-center justify-between gap-2">
                          <div className="flex gap-1.5 overflow-x-auto no-scrollbar">
                            {seasonList.map((s) => (
                              <button
                                key={s}
                                onClick={() => setSelectedSeason(s)}
                                className={`m3-pill h-8 px-3 rounded-[8px] text-[11px] font-semibold whitespace-nowrap shrink-0 transition-[background-color,color,transform] duration-150 active:scale-[0.96] ${
                                  selectedSeason === s
                                    ? 'bg-neutral-900 text-white dark:bg-white dark:text-[#0F0F12]'
                                    : 'bg-[var(--yt-surface)] text-[var(--yt-muted)] hover:bg-[var(--yt-surface-2)]'
                                }`}
                              >
                                {s === 0 ? 'Specials' : `Season ${s}`}
                              </button>
                            ))}
                          </div>
                          {seasonEpisodes.length > 0 && (
                            <button
                              onClick={() => markSeasonWatched(seasonEpisodes)}
                              className="h-8 px-2.5 rounded-[8px] bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] text-[10.5px] font-medium inline-flex items-center gap-1 shrink-0 whitespace-nowrap"
                              title="Toggle all episodes in this season watched"
                            >
                              <CheckCheck className="h-3.5 w-3.5 text-[var(--yt-accent)]" />
                          {seasonEpisodes.every((ep) => watchedIds[ep.id]) ? 'Unmark all' : 'Mark season'}
                        </button>
                      )}
                    </div>
                    <div className="divide-y divide-[var(--yt-border)]">
                      {seasonEpisodes.map((ep) => {
                        const epNum = ep.episode ?? ep.number ?? 0;
                        const epTitle = ep.title || ep.name || `Episode ${epNum}`;
                        const isWatched = Boolean(watchedIds[ep.id]);
                        const prog = progressList.find((p) => p.videoId === ep.id);
                        return (
                          <div key={ep.id} className="min-h-[48px] py-2 flex items-center justify-between gap-2">
                            <button
                              onClick={() =>
                                openStreamPicker(
                                  ep.id,
                                  `S${selectedSeason}E${epNum} · ${epTitle}`,
                                  selectedSeason,
                                  epNum
                                )
                              }
                              className="flex-1 min-w-0 py-1 text-left space-y-0.5 active:opacity-75 transition-opacity duration-150"
                            >
                              <p className="text-[12.5px] font-medium truncate">
                                <span className="text-[var(--yt-muted)] tabular-nums mr-1.5">
                                  {epNum}.
                                </span>
                                {epTitle}
                              </p>
                              {prog && (
                                <p className="text-[10.5px] text-[var(--yt-accent)] tabular-nums">
                                  Resume at {formatTimeSec(prog.positionSec)}
                                </p>
                              )}
                            </button>
                            <button
                              onClick={() => toggleWatched(ep.id)}
                              aria-label="Toggle episode watched"
                              className={`h-8 w-8 rounded-[8px] flex items-center justify-center shrink-0 ${
                                isWatched
                                  ? 'bg-[var(--yt-accent)]/14 text-[var(--yt-accent)]'
                                  : 'bg-[var(--yt-surface)] text-[var(--yt-muted)] hover:bg-[var(--yt-surface-2)]'
                              }`}
                            >
                              <Check className="h-3.5 w-3.5" />
                            </button>
                          </div>
                        );
                      })}
                    </div>
                      </div>
                    )}

                    {/* Sources section header matching Android renderDetailsPage */}
                    <div className="pt-1 space-y-2.5">
                      <div className="flex items-center justify-between px-1">
                        <h3 className="text-[19px] font-bold tracking-[-0.02em] text-[var(--yt-text)]">
                          Sources
                        </h3>
                        <span className="text-[12px] text-[var(--yt-muted)]">
                          {activeMeta.type === 'series' ? 'Tap an episode' : 'Tap Play'}
                        </span>
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          if (activeMeta.type === 'movie') {
                            openStreamPicker(activeMeta.id, activeMeta.name);
                          } else if (seasonEpisodes.length > 0) {
                            const first = seasonEpisodes[0];
                            const epNum = first.episode ?? first.number ?? 1;
                            openStreamPicker(
                              first.id,
                              `S${selectedSeason}E${epNum} · ${first.title || first.name || `Episode ${epNum}`}`,
                              selectedSeason,
                              epNum
                            );
                          }
                        }}
                        className="w-full p-3 rounded-2xl bg-[var(--yt-surface)] hover:bg-[var(--yt-surface-2)] border border-[var(--yt-border)] text-left transition-colors"
                      >
                        <p className="text-[12.5px] font-semibold">Load available streams</p>
                        <p className="text-[11px] text-[var(--yt-muted)] pt-0.5">
                          Fetch HTTP, CloudStream, and Telegram sources for this title.
                        </p>
                      </button>
                    </div>
                  </div>
                </div>
              </div>
            );
          })()}
        </div>

        {/* Add to Collection Bottom Sheet */}
        {showCollectionSheet && activeMeta && (
          <div className="absolute inset-0 z-40 flex flex-col justify-end bg-black/55">
            <div className="rounded-t-2xl bg-[var(--yt-surface)] text-[var(--yt-text)] border-t border-[var(--yt-border)] p-4 space-y-3 animate-sheet-up">
              <div className="flex items-center justify-between">
                <p className="text-sm font-semibold">Add to collection</p>
                <button
                  onClick={() => setShowCollectionSheet(false)}
                  aria-label="Close collection picker"
                  className="h-8 w-8 rounded-full flex items-center justify-center hover:bg-neutral-100 dark:hover:bg-white/10"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              {collections.length > 0 && (
                <div className="space-y-1 max-h-44 overflow-y-auto thin-scrollbar">
                  {collections.map((col) => {
                    const included = col.items.some(
                      (i) => i.id === activeMeta.id && i.type === activeMeta.type
                    );
                    return (
                      <button
                        key={col.id}
                        onClick={() => toggleItemInCollection(col.id, activeMeta)}
                        className="w-full h-10 px-2.5 rounded-lg hover:bg-neutral-100 dark:hover:bg-white/5 flex items-center justify-between gap-2 text-left transition-colors"
                      >
                        <span className="flex items-center gap-2 min-w-0">
                          <Folder className="h-4 w-4 text-neutral-400 shrink-0" />
                          <span className="text-xs font-medium truncate">{col.name}</span>
                        </span>
                        <span className="flex items-center gap-2 shrink-0">
                          <span className="text-[10px] text-neutral-500 tabular-nums">
                            {col.items.length}
                          </span>
                          <span
                            className={`h-4 w-4 rounded flex items-center justify-center border ${
                              included
                                ? 'bg-[var(--yt-accent)] border-[var(--yt-accent)] text-white'
                                : 'border-neutral-300 dark:border-white/20'
                            }`}
                          >
                            {included && <Check className="h-3 w-3" />}
                          </span>
                        </span>
                      </button>
                    );
                  })}
                </div>
              )}

              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  if (createCollection(sheetCollectionName, activeMeta)) {
                    setSheetCollectionName('');
                  }
                }}
                className="flex gap-1.5 pt-1 border-t border-[var(--yt-border)]"
              >
                <input
                  type="text"
                  value={sheetCollectionName}
                  onChange={(e) => setSheetCollectionName(e.target.value)}
                  placeholder="New collection name"
                  maxLength={40}
                  className="flex-1 h-9 px-3 rounded-lg bg-[var(--yt-surface-2)] text-xs outline-none focus:ring-1 focus:ring-[var(--yt-accent)]"
                />
                <button
                  type="submit"
                  disabled={!sheetCollectionName.trim()}
                  className="h-9 px-3 rounded-lg bg-[var(--yt-accent)] text-white text-xs font-medium disabled:opacity-50"
                >
                  Create
                </button>
              </form>
            </div>
          </div>
        )}

        {/* Stream Picker Bottom Sheet */}
        {streamSheetTarget && (
          <div className="absolute inset-0 z-40 flex flex-col justify-end bg-black/58">
            <div className="m3-sheet max-h-[72%] rounded-t-[16px] bg-[var(--yt-surface)] text-[var(--yt-text)] border-t border-[var(--yt-border)] flex flex-col animate-sheet-up">
              <div className="px-4 py-3 border-b border-[var(--yt-border)] flex items-center justify-between gap-2">
                <div className="min-w-0">
                  <p className="text-[13px] font-bold tracking-[-0.01em] truncate">Select HTTP stream</p>
                  <p className="text-[11px] text-[var(--yt-muted)] truncate">
                    {streamSheetTarget.label}
                  </p>
                </div>
                <button
                  onClick={() => setStreamSheetTarget(null)}
                  aria-label="Close streams"
                  className="h-8 w-8 rounded-full flex items-center justify-center hover:bg-[var(--yt-surface-2)] active:scale-95 transition-[background-color,transform] duration-150"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <div className="px-3.5 py-2 overflow-y-auto thin-scrollbar">
                {streamsLoading && (
                  <div className="py-6 flex items-center justify-center gap-2 text-xs text-[var(--yt-muted)]">
                    <Loader2 className="h-4 w-4 animate-spin text-[var(--yt-accent)]" />
                    <span>Querying addons for direct HTTP streams...</span>
                  </div>
                )}

                {!streamsLoading && !hasStreamAddon && (
                  <div className="my-2 p-3 rounded-[10px] bg-[var(--yt-surface-2)] text-xs space-y-1.5">
                    <p className="font-semibold">No stream addon installed yet</p>
                    <p className="text-[11px] text-[var(--yt-muted)] leading-relaxed">
                      Cinemeta provides catalogs and metadata only. Install your own Stremio HTTP or debrid addon manifest URL in the Addons tab to list playable direct links.
                    </p>
                  </div>
                )}

                {!streamsLoading && streamErrors.map((err, i) => (
                  <p key={i} className="py-1 text-[11px] text-[#FF4E45] flex items-start gap-1.5">
                    <AlertCircle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                    <span>
                      {err.addonName}: {err.message}
                    </span>
                  </p>
                ))}

                {!streamsLoading && hasStreamAddon && streams.length === 0 && (
                  <div className="py-5 text-center space-y-1">
                    <p className="text-xs font-medium">No direct HTTP streams available</p>
                    {(skippedTorrents > 0 || skippedExternal > 0) && (
                      <p className="text-[11px] text-[var(--yt-muted)] tabular-nums">
                        Filtered out{' '}
                        {[
                          skippedTorrents > 0 ? `${skippedTorrents} P2P` : '',
                          skippedExternal > 0 ? `${skippedExternal} external` : '',
                        ]
                          .filter(Boolean)
                          .join(' · ')}
                        .
                      </p>
                    )}
                  </div>
                )}

                {!streamsLoading && (skippedTorrents > 0 || skippedExternal > 0) && streams.length > 0 && (
                  <p className="py-1.5 text-[10.5px] text-[var(--yt-muted)] tabular-nums">
                    Showing direct HTTP/debrid only ·{' '}
                    {[
                      skippedTorrents > 0 ? `${skippedTorrents} P2P` : '',
                      skippedExternal > 0 ? `${skippedExternal} external` : '',
                    ]
                      .filter(Boolean)
                      .join(' · ')}{' '}
                    skipped
                  </p>
                )}

                {!streamsLoading && streamFilterOptions.length > 1 && (
                  <div className="flex gap-1.5 overflow-x-auto no-scrollbar py-2">
                    {streamFilterOptions.map((opt) => (
                      <button
                        key={opt.id}
                        onClick={() => setStreamFilter(opt.id)}
                        className={`m3-pill px-2.5 h-7 rounded-[8px] text-[10.5px] font-semibold whitespace-nowrap shrink-0 transition-[background-color,color,transform] duration-150 active:scale-[0.96] ${
                          streamFilter === opt.id
                            ? 'bg-[var(--yt-accent)] text-white'
                            : 'bg-[var(--yt-surface-2)] text-[var(--yt-text)]'
                        }`}
                      >
                        {opt.label}
                      </button>
                    ))}
                  </div>
                )}

                {streamActionNotice && (
                  <p className="py-1 text-[11px] text-emerald-400">{streamActionNotice}</p>
                )}

                <div className="divide-y divide-[var(--yt-border)]">
                  {sortedStreams.map((st, idx) => {
                    const metaLine = [
                      st.sizeLabel || '',
                      ...(st.tags || []),
                    ]
                      .filter(Boolean)
                      .join(' · ');
                    return (
                      <button
                        key={`${st.addonId}:${idx}`}
                        onClick={() => {
                          if (streamLongPressedRef.current) {
                            streamLongPressedRef.current = false;
                            return;
                          }
                          startPlayback(st);
                        }}
                        onContextMenu={(e) => {
                          e.preventDefault();
                          setStreamActionTarget(st);
                        }}
                        onPointerDown={() => {
                          streamLongPressedRef.current = false;
                          if (streamLongPressRef.current) window.clearTimeout(streamLongPressRef.current);
                          streamLongPressRef.current = window.setTimeout(() => {
                            streamLongPressedRef.current = true;
                            setStreamActionTarget(st);
                          }, 500);
                        }}
                        onPointerUp={() => {
                          if (streamLongPressRef.current) window.clearTimeout(streamLongPressRef.current);
                        }}
                        onPointerCancel={() => {
                          if (streamLongPressRef.current) window.clearTimeout(streamLongPressRef.current);
                        }}
                        onPointerLeave={() => {
                          if (streamLongPressRef.current) window.clearTimeout(streamLongPressRef.current);
                        }}
                        className="w-full py-3 px-1.5 -mx-1.5 rounded-[8px] hover:bg-[var(--yt-surface-2)]/70 active:bg-[var(--yt-surface-2)] text-left space-y-1 transition-[background-color,transform] duration-150 active:scale-[0.99] select-none"
                      >
                        <div className="flex items-baseline justify-between gap-2">
                          <span className="text-[12.5px] font-bold text-[var(--yt-text)] truncate">
                            <span className="text-[var(--yt-accent)] mr-1.5 tabular-nums">{st.quality}</span>
                            {st.addonName}
                          </span>
                          {metaLine && (
                            <span className="text-[10.5px] text-[var(--yt-muted)] tabular-nums whitespace-nowrap shrink-0">
                              {metaLine}
                            </span>
                          )}
                        </div>
                        <p className="text-[11.5px] text-[var(--yt-muted)] line-clamp-2 leading-snug">
                          {st.title}
                        </p>
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
            {streamActionTarget && (
              <div
                className="absolute inset-0 z-50 flex items-center justify-center bg-black/60 p-4"
                onClick={() => setStreamActionTarget(null)}
              >
                <div
                  className="w-full max-w-[270px] rounded-xl bg-[var(--yt-surface)] border border-[var(--yt-border)] p-3 space-y-2"
                  onClick={(e) => e.stopPropagation()}
                >
                  <p className="text-xs font-semibold truncate">
                    {streamActionTarget.quality} · {streamActionTarget.addonName}
                  </p>
                  <button
                    type="button"
                    onClick={() => {
                      const target = streamActionTarget;
                      const cleanUrl = target.url.split('?')[0].split('#')[0].toLowerCase();
                      setStreamActionTarget(null);
                      if (cleanUrl.endsWith('.m3u8') || cleanUrl.endsWith('.mpd')) {
                        setStreamActionNotice('HLS/DASH playlists (.m3u8/.mpd) cannot be saved as a single file with DownloadManager.');
                      } else {
                        const wifiOnly = layoutPrefs.wifiOnlyDownloads ?? true;
                        const dlId = `dl-${Date.now()}`;
                        setPreviewDownloads((prev) => [
                          {
                            id: dlId,
                            title: streamSheetTarget.label || 'Video',
                            quality: target.quality,
                            addonName: target.addonName,
                            status: wifiOnly ? 'queued' : 'downloading',
                            pct: 12,
                            wifiOnly,
                          },
                          ...prev.slice(0, 14),
                        ]);
                        const a = document.createElement('a');
                        a.href = target.url;
                        a.target = '_blank';
                        a.rel = 'noopener noreferrer';
                        a.download = `${streamSheetTarget.label || 'video'}.mp4`;
                        document.body.appendChild(a);
                        a.click();
                        a.remove();
                        setStreamActionNotice(
                          wifiOnly
                            ? 'Queued (Wi-Fi only) · Track in Library → Downloads.'
                            : 'Downloading · Track in Library → Downloads.'
                        );
                      }
                      window.setTimeout(() => setStreamActionNotice(null), 3500);
                    }}
                    className="w-full h-9 px-3 rounded-lg bg-[var(--yt-accent)] text-white text-xs font-medium inline-flex items-center justify-center gap-1.5"
                  >
                    <Download className="h-3.5 w-3.5" />
                    {(layoutPrefs.wifiOnlyDownloads ?? true)
                      ? 'Download (Wi-Fi only)'
                      : 'Download (Wi-Fi + mobile)'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      navigator.clipboard?.writeText(streamActionTarget.url).catch(() => {});
                      setStreamActionTarget(null);
                      setStreamActionNotice('Copied stream link');
                      window.setTimeout(() => setStreamActionNotice(null), 2200);
                    }}
                    className="w-full h-9 px-3 rounded-lg bg-[var(--yt-surface-2)] text-xs font-medium inline-flex items-center justify-center gap-1.5"
                  >
                    <Copy className="h-3.5 w-3.5" />
                    Copy stream link
                  </button>
                  <button
                    type="button"
                    onClick={() => setStreamActionTarget(null)}
                    className="w-full h-8 rounded-lg text-[11px] text-[var(--yt-muted)] hover:bg-[var(--yt-surface-2)]"
                  >
                    Cancel
                  </button>
                </div>
              </div>
            )}
          </div>
        )}

        {/* Instant Play Resolving Overlay */}
        {instantPlayState && (
          <div className="absolute inset-0 z-50 bg-black/78 flex items-center justify-center p-5">
            <div className="m3-card w-full max-w-[290px] rounded-[16px] bg-[var(--yt-surface)] border border-[var(--yt-border)] p-4 flex flex-col items-center text-center gap-2.5">
              <Loader2 className="h-7 w-7 animate-spin text-[var(--yt-accent)]" />
              <p className="text-[13px] font-bold tracking-[-0.01em] truncate w-full">
                Instant Play · {instantPlayState.item.name}
              </p>
              <p className="text-[11px] text-[var(--yt-muted)]">{instantPlayState.status}</p>
              <div className="flex items-center gap-2 pt-1 w-full">
                <button
                  onClick={() => {
                    const target = instantPlayState.item;
                    cancelInstantPlay();
                    openDetails(target, false, { skipInstantPlay: true });
                  }}
                  className="m3-pill flex-1 h-9 rounded-[8px] bg-[var(--yt-surface-2)] text-[11px] font-semibold hover:bg-white/15 active:scale-[0.97] transition-[background-color,transform] duration-150"
                >
                  Open details
                </button>
                <button
                  onClick={cancelInstantPlay}
                  className="m3-pill flex-1 h-9 rounded-[8px] border border-[var(--yt-border)] text-[11px] font-medium text-[var(--yt-muted)] hover:bg-[var(--yt-surface-2)] active:scale-[0.97] transition-[background-color,transform] duration-150"
                >
                  Cancel
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Active YouTube-Styled Video Player Overlay */}
        {activePlayback && (
          <YouTubePlayerOverlay
            stream={activePlayback.stream}
            title={activePlayback.title}
            subtitleLabel={activePlayback.subtitleLabel}
            videoId={activePlayback.videoId}
            initialPositionSec={activePlayback.initialPos}
            addonSubtitles={addonSubtitles}
            subtitlesLoading={subtitlesLoading}
            hasNextEpisode={Boolean(nextEpisode)}
            nextEpisodeTitle={nextEpisode?.title || nextEpisode?.name}
            reuseHostOverlay={patchConfig.reuseHostOverlay}
            hostPlayerReuse={patchConfig.playerMode === 'native-host-reuse'}
            doubleTapSeekSec={layoutPrefs.doubleTapSeekSec || 10}
            defaultAspectMode={
              layoutPrefs.aspectMode === 1
                ? 'fill'
                : layoutPrefs.aspectMode === 2
                ? 'stretch'
                : 'fit'
            }
            onAspectModeChange={(mode) =>
              setLayoutPrefs((p) => ({
                ...p,
                aspectMode: mode === 'fill' ? 1 : mode === 'stretch' ? 2 : 0,
              }))
            }
            autoplayNext={layoutPrefs.autoplayNext ?? true}
            autoExternalOnError={Boolean(layoutPrefs.autoExternalOnError)}
            availableStreams={sortedStreams}
            episodes={(metaDetail?.videos ?? []).slice(0, 30).map((ep) => {
              const epNum = ep.episode ?? ep.number ?? 0;
              const sNum = ep.season ?? selectedSeason;
              return {
                id: ep.id,
                label: `S${sNum}E${epNum} · ${ep.title || ep.name || `Episode ${epNum}`}`,
              };
            })}
            onSelectStream={(nextStream) => {
              setActivePlayback((curr) => (curr ? { ...curr, stream: nextStream } : curr));
            }}
            onSelectEpisode={(ep) => {
              const found = (metaDetail?.videos ?? []).find((v) => v.id === ep.id);
              if (!found) return;
              const epNum = found.episode ?? found.number ?? 0;
              const sNum = found.season ?? selectedSeason;
              setActivePlayback(null);
              openStreamPicker(found.id, ep.label, sNum, epNum);
            }}
            onProgress={handleSaveProgress}
            onEnded={() => toggleWatched(activePlayback.videoId)}
            onNextEpisode={() => {
              if (!nextEpisode) return;
              const epNum = nextEpisode.episode ?? nextEpisode.number ?? 0;
              const sNum = nextEpisode.season ?? selectedSeason;
              setActivePlayback(null);
              openStreamPicker(
                nextEpisode.id,
                `S${sNum}E${epNum} · ${nextEpisode.title || nextEpisode.name || `Episode ${epNum}`}`,
                sNum,
                epNum
              );
            }}
            onClose={() => setActivePlayback(null)}
          />
        )}

        {/* BOTTOM NAVIGATION BAR (YouTube bar when on YouTube, Nuvio bar inside Nuvio) */}
        {hostView !== 'stremio' ? (
          <div className="h-14 border-t border-[var(--yt-border)] bg-[var(--yt-bg)] px-2 flex items-center justify-around shrink-0">
            <button
              onClick={() => {
                setHostView('youtube-home');
                setSelectedPreview(null);
              }}
              className={`flex flex-col items-center justify-center gap-0.5 min-w-[54px] text-[10px] font-medium ${
                hostView === 'youtube-home'
                  ? 'text-[var(--yt-text)]'
                  : 'text-[var(--yt-muted)]'
              }`}
            >
              <Home className="h-4.5 w-4.5" />
              <span>Home</span>
            </button>

            <button
              onClick={() => {
                setHostView('youtube-home');
                setSelectedPreview(null);
              }}
              className="flex flex-col items-center justify-center gap-0.5 min-w-[54px] text-[10px] font-medium text-[var(--yt-muted)]"
            >
              <Tv className="h-4.5 w-4.5" />
              <span>Subs</span>
            </button>

            <button
              onClick={() => {
                setHostView('youtube-you');
                setSelectedPreview(null);
              }}
              className={`flex flex-col items-center justify-center gap-0.5 min-w-[54px] text-[10px] font-medium ${
                hostView === 'youtube-you'
                  ? 'text-[var(--yt-text)]'
                  : 'text-[var(--yt-muted)]'
              }`}
            >
              <User className="h-4.5 w-4.5" />
              <span>You</span>
            </button>
          </div>
        ) : (() => {
          const useDarkGlass = navTintMode === 'dark' || isDarkPreview;
          const opacityMap = useDarkGlass
            ? navOpacity === 'subtle'
              ? [0.42, 0.28]
              : navOpacity === 'solid'
              ? [0.88, 0.78]
              : [0.68, 0.56]
            : navOpacity === 'subtle'
            ? [0.58, 0.42]
            : navOpacity === 'solid'
            ? [0.92, 0.84]
            : [0.78, 0.66];

          const glassFill = !navTranslucent
            ? useDarkGlass
              ? '#181a22'
              : 'var(--yt-surface)'
            : useDarkGlass
            ? `linear-gradient(180deg, rgba(32, 35, 46, ${opacityMap[0]}) 0%, rgba(16, 18, 26, ${opacityMap[1]}) 100%)`
            : `linear-gradient(180deg, rgba(255, 255, 255, ${opacityMap[0]}) 0%, rgba(236, 240, 248, ${opacityMap[1]}) 100%)`;

          const activePillFill =
            navPillStyle === 'accent'
              ? 'var(--yt-accent)'
              : useDarkGlass
              ? navTranslucent
                ? 'linear-gradient(180deg, rgba(255, 255, 255, 0.28) 0%, rgba(255, 255, 255, 0.12) 100%)'
                : 'rgba(255, 255, 255, 0.16)'
              : navTranslucent
              ? 'linear-gradient(180deg, rgba(255, 255, 255, 0.92) 0%, rgba(240, 243, 250, 0.76) 100%)'
              : '#ffffff';

          const blurPx =
            navBlurStrength === 'light' ? 8 : navBlurStrength === 'strong' ? 28 : 18;
          const glassBackdrop =
            navTranslucent && navBlur ? `blur(${blurPx}px) saturate(165%)` : 'none';
          const glossTopAlpha = !navTranslucent
            ? 0
            : navGloss === 'off'
            ? 0
            : navGloss === 'soft'
            ? 0.16
            : 0.4;
          const glassShadow = navTranslucent
            ? useDarkGlass
              ? `0 18px 36px rgba(0, 0, 0, 0.48), 0 4px 12px rgba(0, 0, 0, 0.3), inset 0 1px 0 rgba(255, 255, 255, ${glossTopAlpha}), inset 0 -1px 0 rgba(255, 255, 255, 0.08)${
                  navGlow ? ', 0 6px 24px color-mix(in srgb, var(--yt-accent) 28%, transparent)' : ''
                }`
              : `0 14px 32px rgba(15, 23, 42, 0.18), 0 3px 10px rgba(15, 23, 42, 0.1), inset 0 1px 0 rgba(255, 255, 255, ${Math.min(
                  0.95,
                  glossTopAlpha * 2.2
                )}), inset 0 -1px 0 rgba(15, 23, 42, 0.05)${
                  navGlow ? ', 0 6px 20px color-mix(in srgb, var(--yt-accent) 22%, transparent)' : ''
                }`
            : '0 10px 24px rgba(0, 0, 0, 0.28)';
          const glassBorder = navTranslucent
            ? useDarkGlass
              ? '1px solid rgba(255, 255, 255, 0.26)'
              : '1px solid rgba(255, 255, 255, 0.78)'
            : useDarkGlass
            ? '1px solid rgba(255, 255, 255, 0.12)'
            : '1px solid var(--yt-border)';

          const dockTabs = [
            { id: 'home' as const, label: 'Home', icon: Home },
            ...(!navHideTelegram ? [{ id: 'telegram' as const, label: 'Telegram', icon: Cloud }] : []),
            ...(!navHideLibrary ? [{ id: 'library' as const, label: 'Library', icon: Bookmark }] : []),
            { id: 'settings' as const, label: 'Settings', icon: Settings },
          ];

          const dockH = navNarrow ? 50 : 60;
          const innerH = navNarrow ? 40 : 48;
          const fgPrimary = useDarkGlass ? '#ffffff' : '#11131a';
          const fgMuted = useDarkGlass ? 'rgba(226, 230, 242, 0.72)' : 'rgba(30, 36, 52, 0.66)';
          const fgActive = navPillStyle === 'accent' ? '#ffffff' : fgPrimary;

          return (
            <>
              <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-x-0 bottom-0 h-[102px] z-20 motion-safe:transition-opacity motion-safe:duration-300"
                style={{
                  opacity: navHiddenByScroll ? 0 : 1,
                  background:
                    'linear-gradient(180deg, transparent 0%, color-mix(in srgb, var(--yt-bg) 82%, transparent) 52%, var(--yt-bg) 100%)',
                }}
              />
              <div
                className="pointer-events-none absolute inset-x-2.5 bottom-2 z-30 flex flex-col items-center gap-2.5 motion-safe:transition-[transform,opacity] motion-safe:duration-300"
                style={{
                  transform: navHiddenByScroll ? 'translateY(112%)' : 'translateY(0)',
                  opacity: navHiddenByScroll ? 0 : 1,
                  transitionTimingFunction: 'cubic-bezier(0.22, 1, 0.36, 1)',
                }}
              >
              {/* Floating liquid-glass Search pill directly above the dock */}
              <div
                role="search"
                aria-hidden={!navSearchOpen}
                className={`w-full rounded-full flex items-center gap-2.5 px-3.5 py-2 motion-safe:transition-[opacity,transform] motion-safe:duration-250 ${
                  navSearchOpen
                    ? 'pointer-events-auto opacity-100 translate-y-0 scale-100'
                    : 'pointer-events-none opacity-0 translate-y-2.5 scale-[0.97]'
                }`}
                style={{
                  background: glassFill,
                  backdropFilter: glassBackdrop,
                  WebkitBackdropFilter: glassBackdrop,
                  border: glassBorder,
                  boxShadow: glassShadow,
                  color: fgPrimary,
                  transitionTimingFunction: 'cubic-bezier(0.22, 1, 0.36, 1)',
                }}
              >
                <Search className="h-[17px] w-[17px] shrink-0 opacity-85" />
                <input
                  ref={floatingSearchInputRef}
                  type="text"
                  value={searchQuery}
                  onChange={(e) => {
                    const val = e.target.value;
                    setSearchQuery(val);
                    if (stremioTab !== 'search') {
                      setStremioTab('search');
                      setSelectedPreview(null);
                      setSettingsPage(null);
                    }
                    if (searchDebounceRef.current) window.clearTimeout(searchDebounceRef.current);
                    if (!val.trim()) {
                      searchRequestIdRef.current += 1;
                      setSearchLoading(false);
                      setSearchSubmitted(false);
                      setSearchResults([]);
                      setSearchErrors([]);
                      return;
                    }
                    if (val.trim().length >= 2) {
                      searchDebounceRef.current = window.setTimeout(() => {
                        executeSearch(val, false);
                      }, 380);
                    }
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      if (searchDebounceRef.current) window.clearTimeout(searchDebounceRef.current);
                      if (stremioTab !== 'search') {
                        setStremioTab('search');
                        setSelectedPreview(null);
                        setSettingsPage(null);
                      }
                      if (searchQuery.trim()) executeSearch(searchQuery, true);
                    }
                  }}
                  placeholder="Search movies, series..."
                  className="flex-1 min-w-0 bg-transparent border-none outline-none text-[13.5px]"
                  style={{ color: fgPrimary }}
                />
                <button
                  type="button"
                  onClick={() => setNavSearchOpen(false)}
                  aria-label="Close search"
                  className="h-7 w-7 rounded-full grid place-items-center shrink-0 transition-opacity hover:opacity-80"
                  style={{
                    background: useDarkGlass ? 'rgba(255,255,255,0.16)' : 'rgba(15,23,42,0.1)',
                    color: fgPrimary,
                  }}
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>

              {/* Dock Row: Main Pill + Detached Search FAB */}
              <nav
                aria-label="TubeStream navigation"
                className="w-full flex items-center"
                style={{ gap: navNarrow ? 7 : 10 }}
              >
                <div
                  role="tablist"
                  className="pointer-events-auto flex-1 min-w-0 rounded-full flex items-center justify-between"
                  style={{
                    height: dockH,
                    padding: navNarrow ? 5 : 6,
                    gap: navNarrow ? 2 : 3,
                    background: glassFill,
                    backdropFilter: glassBackdrop,
                    WebkitBackdropFilter: glassBackdrop,
                    border: glassBorder,
                    boxShadow: glassShadow,
                  }}
                >
                  {dockTabs.map((tab) => {
                    const Icon = tab.icon;
                    const active = stremioTab === tab.id && !selectedPreview;
                    const showLabel =
                      navLabelMode === 'show' || (navLabelMode === 'active' && active);
                    return (
                      <button
                        key={tab.id}
                        type="button"
                        role="tab"
                        aria-selected={active}
                        onClick={() => {
                          if (
                            active &&
                            !settingsPage &&
                            !activeCollectionId &&
                            bodyScrollRef.current
                          ) {
                            bodyScrollRef.current.scrollTo({ top: 0, behavior: 'smooth' });
                            setNavHiddenByScroll(false);
                            return;
                          }
                          setNavSearchOpen(false);
                          setNavHiddenByScroll(false);
                          setStremioTab(tab.id);
                          setSettingsPage(null);
                          setConfirmAction(null);
                          setPendingDeleteRow(null);
                          setLanguagePicker(null);
                          setActiveCollectionId(null);
                          setSelectedPreview(null);
                          setStreamSheetTarget(null);
                        }}
                        className={`relative min-w-0 rounded-full flex items-center justify-center overflow-hidden whitespace-nowrap ${
                          navMotion
                            ? 'active:scale-95 motion-safe:transition-[flex,background,color,transform,box-shadow] motion-safe:duration-300'
                            : ''
                        } ${
                          active && showLabel ? 'flex-row gap-1.5 px-3' : 'flex-col gap-0.5 px-1.5'
                        }`}
                        style={{
                          height: innerH,
                          flex: active && showLabel ? (dockTabs.length >= 4 ? 1.52 : 1.38) : 1,
                          color: active ? fgActive : fgMuted,
                          background: active ? activePillFill : 'transparent',
                          boxShadow: active
                            ? navPillStyle === 'accent'
                              ? '0 6px 16px rgba(0, 0, 0, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.35)'
                              : useDarkGlass
                              ? '0 6px 16px rgba(0, 0, 0, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.52), inset 0 0 14px rgba(255, 255, 255, 0.08)'
                              : '0 4px 12px rgba(15, 23, 42, 0.14), inset 0 1px 0 rgba(255, 255, 255, 0.95)'
                            : 'none',
                          transitionTimingFunction: 'cubic-bezier(0.22, 1, 0.36, 1)',
                        }}
                      >
                        <span className="relative inline-flex items-center justify-center shrink-0">
                          <Icon
                            className="shrink-0"
                            style={{ width: navNarrow ? 18 : 20, height: navNarrow ? 18 : 20 }}
                            fill={active ? 'currentColor' : 'none'}
                            strokeWidth={active ? 1.8 : 1.9}
                          />
                          {tab.id === 'settings' && previewUpdateAvailable && (
                            <span
                              aria-label="Update available"
                              className="absolute -top-0.5 -right-0.5 h-2 w-2 rounded-full bg-[var(--yt-accent)] ring-1 ring-white/80"
                            />
                          )}
                        </span>
                        {showLabel && (
                          <span
                            className="leading-none truncate"
                            style={{
                              fontSize: active
                                ? navNarrow
                                  ? 11
                                  : 12.5
                                : navNarrow
                                ? 8.5
                                : 9.5,
                              fontWeight: active ? 650 : 500,
                              letterSpacing: active ? '-0.01em' : '0.01em',
                            }}
                          >
                            {tab.label}
                          </span>
                        )}
                      </button>
                    );
                  })}
                </div>

                {!navHideSearch && (
                  <button
                    type="button"
                    aria-label="Search"
                    aria-expanded={navSearchOpen}
                    onClick={() => {
                      const next = !navSearchOpen;
                      setNavSearchOpen(next);
                      if (next) {
                        setNavHiddenByScroll(false);
                        window.setTimeout(() => floatingSearchInputRef.current?.focus(), 140);
                      }
                    }}
                    className={`pointer-events-auto shrink-0 rounded-full grid place-items-center ${
                      navMotion
                        ? 'active:scale-92 motion-safe:transition-[transform,background,box-shadow] motion-safe:duration-200'
                        : ''
                    }`}
                    style={{
                      width: dockH,
                      height: dockH,
                      background: navSearchOpen
                        ? useDarkGlass
                          ? 'linear-gradient(180deg, rgba(255, 255, 255, 0.28) 0%, rgba(255, 255, 255, 0.14) 100%)'
                          : 'linear-gradient(180deg, rgba(255, 255, 255, 0.94) 0%, rgba(240, 243, 250, 0.8) 100%)'
                        : glassFill,
                      backdropFilter: glassBackdrop,
                      WebkitBackdropFilter: glassBackdrop,
                      border: glassBorder,
                      boxShadow: navSearchOpen
                        ? `0 0 22px rgba(255, 255, 255, 0.22), ${glassShadow}`
                        : glassShadow,
                      color: fgPrimary,
                    }}
                  >
                    <Search
                      style={{ width: navNarrow ? 20 : 22, height: navNarrow ? 20 : 22 }}
                      strokeWidth={2.2}
                    />
                  </button>
                )}
              </nav>
              </div>
            </>
          );
        })()}
      </div>

      {/* Android 12 Gesture Pill */}
      <div className="h-4 bg-[var(--yt-bg)] flex items-center justify-center shrink-0">
        <div className="h-1 w-24 rounded-full bg-neutral-400/50" />
      </div>

      {/* Language Picker overlay scoped inside the phone preview */}
      {languagePicker && (
        <div
          className="absolute inset-0 z-50 bg-black/55 flex items-center justify-center p-4"
          onClick={() => setLanguagePicker(null)}
        >
          <div
            className="w-full max-w-[290px] max-h-[420px] rounded-[16px] border border-[var(--yt-border)] bg-[var(--yt-surface)] text-[var(--yt-text)] overflow-hidden flex flex-col shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="px-4 py-3 border-b border-[var(--yt-border)] flex items-center justify-between">
              <h4 className="text-[14px] font-bold">
                {languagePicker === 'sub' ? 'Subtitle language' : 'Audio language'}
              </h4>
              <button
                type="button"
                onClick={() => setLanguagePicker(null)}
                aria-label="Close language picker"
                className="text-[var(--yt-muted)] text-[18px] leading-none"
              >
                ×
              </button>
            </div>
            <div className="overflow-y-auto py-1 thin-scrollbar">
              {(languagePicker === 'sub'
                ? ['', 'off', ...SETTINGS_LANG_CODES]
                : ['', ...SETTINGS_LANG_CODES]
              ).map((code) => {
                const current =
                  languagePicker === 'sub'
                    ? layoutPrefs.subLang ?? ''
                    : layoutPrefs.audioLang ?? '';
                const selected = current === code;
                return (
                  <button
                    key={code || 'default'}
                    type="button"
                    onClick={() => {
                      if (languagePicker === 'sub') {
                        setLayoutPrefs((p) => ({ ...p, subLang: code }));
                      } else {
                        setLayoutPrefs((p) => ({ ...p, audioLang: code }));
                      }
                      setLanguagePicker(null);
                    }}
                    className={`w-full px-4 py-2.5 text-left text-[13px] flex items-center justify-between hover:bg-[var(--yt-surface-2)] ${
                      selected ? 'text-[var(--yt-accent)] font-semibold' : ''
                    }`}
                  >
                    <span>{getLanguageLabel(code)}</span>
                    {selected && <Check className="h-4 w-4 text-[var(--yt-accent)]" />}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}

      {/* HSV Color Picker Modal for Custom Theme (scoped to phone frame) */}
      {colorPickerTarget && (() => {
        const currentHex = hsvToHex(cpHsv.h, cpHsv.s, cpHsv.v);
        const updateSvFromEvent = (clientX: number, clientY: number) => {
          const el = cpSvBoxRef.current;
          if (!el) return;
          const rect = el.getBoundingClientRect();
          const s = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
          const v = 1 - Math.max(0, Math.min(1, (clientY - rect.top) / rect.height));
          const next = { ...cpHsv, s, v };
          setCpHsv(next);
          setCpHexDraft(hsvToHex(next.h, next.s, next.v));
        };
        const updateHueFromEvent = (clientX: number) => {
          const el = cpHueBarRef.current;
          if (!el) return;
          const rect = el.getBoundingClientRect();
          const h = Math.max(0, Math.min(359.9, ((clientX - rect.left) / rect.width) * 360));
          const next = { ...cpHsv, h };
          setCpHsv(next);
          setCpHexDraft(hsvToHex(next.h, next.s, next.v));
        };
        return (
          <div
            role="dialog"
            aria-modal="true"
            aria-label={colorPickerTarget === 'accent' ? 'Accent color picker' : 'Background color picker'}
            className="absolute inset-0 z-50 bg-black/60 backdrop-blur-[4px] flex items-center justify-center p-5"
            onClick={() => setColorPickerTarget(null)}
          >
            <div
              className="w-full rounded-[24px] border border-white/15 bg-[var(--yt-surface-2)] p-4 shadow-2xl space-y-3"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-center justify-between">
                <h4 className="text-[15.5px] font-bold">
                  {colorPickerTarget === 'accent' ? 'Accent color' : 'Background color'}
                </h4>
                <button
                  type="button"
                  aria-label="Close picker"
                  onClick={() => setColorPickerTarget(null)}
                  className="h-7 w-7 rounded-full border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[var(--yt-muted)] grid place-items-center"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>

              <div className="flex items-center gap-2.5 px-2.5 py-1.5 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]">
                <span
                  className="h-6 w-6 rounded-full border border-white/30 shrink-0"
                  style={{ background: currentHex }}
                />
                <input
                  type="text"
                  value={cpHexDraft}
                  maxLength={7}
                  aria-label="Hex color code"
                  onChange={(e) => {
                    const v = e.target.value.toUpperCase();
                    setCpHexDraft(v);
                    if (/^#[0-9A-F]{6}$/.test(v)) {
                      setCpHsv(hexToHsv(v));
                    }
                  }}
                  className="flex-1 bg-transparent border-none outline-none font-mono text-[13.5px] font-bold uppercase tracking-wider"
                />
              </div>

              <div
                ref={cpSvBoxRef}
                onPointerDown={(e) => {
                  e.currentTarget.setPointerCapture(e.pointerId);
                  updateSvFromEvent(e.clientX, e.clientY);
                }}
                onPointerMove={(e) => {
                  if (e.buttons === 1) updateSvFromEvent(e.clientX, e.clientY);
                }}
                className="relative w-full h-[148px] rounded-[14px] border border-white/15 overflow-hidden cursor-crosshair touch-none"
                style={{
                  background: `linear-gradient(0deg, #000, transparent), linear-gradient(90deg, #fff, hsl(${cpHsv.h}, 100%, 50%))`,
                }}
              >
                <div
                  className="pointer-events-none absolute h-[18px] w-[18px] rounded-full border-[2.5px] border-white shadow-md -translate-x-1/2 -translate-y-1/2"
                  style={{
                    left: `${cpHsv.s * 100}%`,
                    top: `${(1 - cpHsv.v) * 100}%`,
                  }}
                />
              </div>

              <div
                ref={cpHueBarRef}
                onPointerDown={(e) => {
                  e.currentTarget.setPointerCapture(e.pointerId);
                  updateHueFromEvent(e.clientX);
                }}
                onPointerMove={(e) => {
                  if (e.buttons === 1) updateHueFromEvent(e.clientX);
                }}
                className="relative w-full h-3.5 rounded-full border border-white/15 cursor-pointer touch-none"
                style={{
                  background:
                    'linear-gradient(90deg, #ff2a2a 0%, #ffd60a 17%, #30d158 33%, #32ade6 50%, #3b5bdb 67%, #bf5af2 83%, #ff2a2a 100%)',
                }}
              >
                <div
                  className="pointer-events-none absolute top-1/2 h-5 w-5 rounded-full border-[2.5px] border-white shadow -translate-x-1/2 -translate-y-1/2"
                  style={{
                    left: `${(cpHsv.h / 360) * 100}%`,
                    background: `hsl(${cpHsv.h}, 100%, 50%)`,
                  }}
                />
              </div>

              <div className="space-y-1.5">
                <p className="text-[10px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
                  Quick Swatches
                </p>
                <div className="grid grid-cols-8 gap-1">
                  {CP_QUICK_SWATCHES.map((hex) => (
                    <button
                      key={hex}
                      type="button"
                      aria-label={`Use ${hex}`}
                      onClick={() => {
                        setCpHsv(hexToHsv(hex));
                        setCpHexDraft(hex);
                      }}
                      className={`h-7 w-7 rounded-full border justify-self-center transition-transform hover:scale-110 ${
                        currentHex === hex
                          ? 'border-white ring-2 ring-[var(--yt-accent)]'
                          : 'border-white/30'
                      }`}
                      style={{ background: hex }}
                    />
                  ))}
                </div>
              </div>

              <div className="grid grid-cols-2 gap-2 pt-1">
                <button
                  type="button"
                  onClick={() => setColorPickerTarget(null)}
                  className="h-9 rounded-full border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[12.5px] font-semibold"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={() => {
                    if (colorPickerTarget === 'accent') setCustomAccentDraft(currentHex);
                    else setCustomBgDraft(currentHex);
                    setColorPickerTarget(null);
                  }}
                  className="h-9 rounded-full bg-[var(--yt-accent)] text-white text-[12.5px] font-semibold"
                >
                  Use color
                </button>
              </div>
            </div>
          </div>
        );
      })()}

      {/* Reset Navigation Bar Confirmation Modal (scoped to phone frame) */}
      {showResetNavModal && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Reset Navigation Bar"
          className="absolute inset-0 z-50 bg-black/60 backdrop-blur-[4px] flex items-center justify-center p-5"
          onClick={() => setShowResetNavModal(false)}
        >
          <div
            className="w-full rounded-[22px] border border-white/15 bg-[var(--yt-surface-2)] p-4.5 shadow-2xl space-y-3"
            onClick={(e) => e.stopPropagation()}
          >
            <h4 className="text-[15.5px] font-bold">Reset Navigation Bar?</h4>
            <p className="text-[12px] leading-relaxed text-[var(--yt-muted)]">
              This restores the default Liquid Glass style, Balanced frost, Medium blur, Strong gloss, Hidden labels, and default visible tabs. Your Theme and Poster settings stay unchanged.
            </p>
            <div className="flex justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => setShowResetNavModal(false)}
                className="px-4 h-9 rounded-full border border-[var(--yt-border)] text-[12px] font-semibold"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  setUndoNavSnapshot(captureNavSnapshot());
                  setLayoutPrefs((p) => ({
                    ...p,
                    navPillStyle: DEFAULT_NUVIO_LAYOUT.navPillStyle,
                    navTintMode: DEFAULT_NUVIO_LAYOUT.navTintMode,
                    navOpacity: DEFAULT_NUVIO_LAYOUT.navOpacity,
                    navTranslucent: DEFAULT_NUVIO_LAYOUT.navTranslucent,
                    navBlur: DEFAULT_NUVIO_LAYOUT.navBlur,
                    navBlurStrength: DEFAULT_NUVIO_LAYOUT.navBlurStrength,
                    navGloss: DEFAULT_NUVIO_LAYOUT.navGloss,
                    navGlow: DEFAULT_NUVIO_LAYOUT.navGlow,
                    navMotion: DEFAULT_NUVIO_LAYOUT.navMotion,
                    navLabelMode: DEFAULT_NUVIO_LAYOUT.navLabelMode,
                    navNarrow: DEFAULT_NUVIO_LAYOUT.navNarrow,
                    navAutoHideScroll: DEFAULT_NUVIO_LAYOUT.navAutoHideScroll,
                    navHideTelegram: DEFAULT_NUVIO_LAYOUT.navHideTelegram,
                    navHideLibrary: DEFAULT_NUVIO_LAYOUT.navHideLibrary,
                    navHideSearch: DEFAULT_NUVIO_LAYOUT.navHideSearch,
                  }));
                  setShowResetNavModal(false);
                  showNotice('Navigation Bar reset to defaults', true);
                }}
                className="px-4 h-9 rounded-full bg-red-500 text-white text-[12px] font-semibold"
              >
                Reset bar
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Bottom-Sheet Confirmation for Data & Storage actions (scoped to phone frame) */}
      {confirmAction && confirmAction !== 'delete-row' && (() => {
        const watchedCount = Object.values(watchedIds).filter(Boolean).length;
        const cfg =
          confirmAction === 'clear-cache'
            ? {
                title: 'Clear image & catalog cache?',
                body: `Frees ${cacheStats.summary} across ${cacheStats.totalFiles} cached files. Posters and catalog info will re-download automatically as you browse.`,
                confirmLabel: 'Clear cache',
                danger: false,
                badgeClass: 'border-[var(--yt-accent)]/35 bg-[var(--yt-accent)]/20 text-[var(--yt-accent)]',
                icon: <Trash2 className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'clear-cw'
            ? {
                title: 'Clear continue watching?',
                body: "Removes all saved resume timestamps. Your library and watched history won't be affected.",
                confirmLabel: 'Clear list',
                danger: true,
                badgeClass: 'border-[#FBBF24]/30 bg-[#FBBF24]/15 text-[#FBBF24]',
                icon: <Clock className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'clear-watched'
            ? {
                title: 'Clear watched history?',
                body: `Removes ${watchedCount} watched items from your history. Saved library items stay intact.`,
                confirmLabel: 'Clear history',
                danger: true,
                badgeClass: 'border-[#38BDF8]/30 bg-[#38BDF8]/15 text-[#38BDF8]',
                icon: <History className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'disconnect-trakt'
            ? {
                title: 'Disconnect Trakt?',
                body: 'Removes saved Trakt sign-in tokens from this device. Your local library and watch history stay intact.',
                confirmLabel: 'Disconnect',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <RefreshCw className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'disconnect-simkl'
            ? {
                title: 'Disconnect SIMKL?',
                body: 'Removes saved SIMKL sign-in tokens from this device. Your local library and watch history stay intact.',
                confirmLabel: 'Disconnect',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <RefreshCw className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'restore-drive'
            ? {
                title: 'Restore from Google Drive?',
                body: `Choose how to apply the backup from ${previewDriveLastBackup} (vivo V2204): replace your current local setup or merge newest changes.`,
                confirmLabel: 'Replace local',
                danger: false,
                badgeClass: 'border-[#7C4DEE]/35 bg-[#7C4DEE]/18 text-[#C8B3FF]',
                icon: <Download className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'signout-google'
            ? {
                title: 'Sign out of Google?',
                body: 'Pauses cloud backup on this device. Your existing Drive backup and local app setup stay safe.',
                confirmLabel: 'Sign out',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <LogOut className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'tg-signout'
            ? {
                title: 'Sign out of Telegram?',
                body: `Disconnects ${previewTgMode === 'account' ? 'R Ahmed' : 'TubeStream Bot'} from this device. Saved API keys stay on this phone unless you remove them.`,
                confirmLabel: 'Sign out',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <AlertTriangle className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'tg-switch-mode'
            ? {
                title: `Switch to ${previewTgMode === 'account' ? 'Bot Token' : 'Account Login'}?`,
                body: 'Only one Telegram connection mode runs at a time. You may need to sign in again.',
                confirmLabel: 'Switch',
                danger: false,
                badgeClass: 'border-[#7C4DEE]/35 bg-[#7C4DEE]/18 text-[#C8B3FF]',
                icon: <Cloud className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'tg-remove-keys'
            ? {
                title: 'Remove saved API keys?',
                body: "Deletes your local Telegram api_id and api_hash from this phone. You'll need to enter them again to sign back in.",
                confirmLabel: 'Remove keys',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <AlertTriangle className="h-4.5 w-4.5" />,
              }
            : confirmAction === 'tg-clear-videos'
            ? {
                title: 'Clear cached videos?',
                body: 'Deletes all cached Telegram video files from this device. Your account, API keys, and channel settings stay intact.',
                confirmLabel: 'Clear videos',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <AlertTriangle className="h-4.5 w-4.5" />,
              }
            : {
                title: 'Reset settings to defaults?',
                body: 'Restores theme, layout, and playback settings to default values. Your addons and saved library remain intact.',
                confirmLabel: 'Reset settings',
                danger: true,
                badgeClass: 'border-[#F87171]/30 bg-[#F87171]/15 text-[#F87171]',
                icon: <RotateCcw className="h-4.5 w-4.5" />,
              };
        return (
          <div
            className="absolute inset-0 z-50 flex items-end p-3.5 bg-black/60 backdrop-blur-[4px]"
            onClick={() => setConfirmAction(null)}
          >
            <div
              role="dialog"
              aria-modal="true"
              onClick={(e) => e.stopPropagation()}
              className="w-full rounded-[26px] border border-white/15 bg-[var(--yt-surface)] p-4 shadow-[0_-10px_40px_rgba(0,0,0,0.55)]"
            >
              <div className="w-9 h-1 rounded-full bg-white/20 mx-auto mb-3.5" />
              <div className="flex items-center gap-2.5 mb-2.5">
                <div className={`h-9.5 w-9.5 rounded-[13px] border grid place-items-center shrink-0 ${cfg.badgeClass}`}>
                  {cfg.icon}
                </div>
                <h3 className="text-[15.5px] font-bold tracking-[-0.01em]">{cfg.title}</h3>
              </div>
              <p className="text-[12.5px] leading-relaxed text-[var(--yt-muted)] mb-4">
                {cfg.body}
              </p>
              {confirmAction === 'restore-drive' && (
                <button
                  type="button"
                  onClick={() => {
                    showNotice('Merged backup from Google Drive');
                    setConfirmAction(null);
                    setPendingDeleteRow(null);
                  }}
                  className="w-full h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[13px] font-semibold transition-colors mb-2"
                >
                  Merge newest changes
                </button>
              )}
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => setConfirmAction(null)}
                  className="h-11 rounded-full border border-[var(--yt-border)] bg-white/[0.06] hover:bg-white/[0.11] text-[13px] font-semibold transition-colors"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={() => {
                    if (confirmAction === 'clear-cache') {
                      const freed = cacheStats.summary;
                      const files = cacheStats.totalFiles;
                      try {
                        const keysToRemove: string[] = [];
                        for (let i = 0; i < localStorage.length; i++) {
                          const k = localStorage.key(i) || '';
                          if (k.includes('catalog_cache')) keysToRemove.push(k);
                        }
                        for (const k of keysToRemove) localStorage.removeItem(k);
                      } catch {
                        // Ignore storage restrictions.
                      }
                      setCacheClearedAt(Date.now());
                      setCatalogRefreshNonce((n) => n + 1);
                      showNotice(`Cleared ${freed} (${files} files)`);
                    } else if (confirmAction === 'clear-cw') {
                      onProgressChange([]);
                      showNotice('Continue watching cleared');
                    } else if (confirmAction === 'clear-watched') {
                      onWatchedChange({});
                      showNotice('Watched history cleared');
                    } else if (confirmAction === 'disconnect-trakt') {
                      setPreviewTraktConnected(false);
                      setPreviewTraktSynced('Not synced');
                      showNotice('Trakt disconnected');
                    } else if (confirmAction === 'disconnect-simkl') {
                      setPreviewSimklConnected(false);
                      setPreviewSimklSynced('Not synced');
                      setPreviewSimklError(false);
                      showNotice('SIMKL disconnected');
                    } else if (confirmAction === 'restore-drive') {
                      showNotice('Restored backup from Google Drive');
                    } else if (confirmAction === 'signout-google') {
                      setPreviewGoogleConnected(false);
                      showNotice('Signed out of Google Drive');
                    } else if (confirmAction === 'tg-signout') {
                      setPreviewTgMode('none');
                      showNotice('Signed out of Telegram');
                    } else if (confirmAction === 'tg-switch-mode') {
                      const nextMode = previewTgMode === 'account' ? 'bot' : 'account';
                      setPreviewTgMode(nextMode);
                      showNotice(
                        nextMode === 'bot' ? 'Switched to Bot Token' : 'Switched to Account Login'
                      );
                    } else if (confirmAction === 'tg-remove-keys') {
                      setPreviewTgKeysSaved(false);
                      setPreviewTgEditingKeys(false);
                      setPreviewTgMode('none');
                      setPreviewTgApiId('');
                      setPreviewTgApiHash('');
                      showNotice('Saved API keys removed');
                    } else if (confirmAction === 'tg-clear-videos') {
                      setPreviewTgCacheUsedLabel('0 KB');
                      setPreviewTgCacheUsedPct(0);
                      showNotice('Cached Telegram videos cleared');
                    } else {
                      setLayoutPrefs(DEFAULT_NUVIO_LAYOUT);
                      setHomeRowOrder([]);
                      setHiddenHomeRows({});
                      setRemovedHomeRows({});
                      showNotice('Settings reset to defaults');
                    }
                    setConfirmAction(null);
                    setPendingDeleteRow(null);
                  }}
                  className="h-11 rounded-full text-white text-[13px] font-bold transition-all active:scale-[0.98]"
                  style={{
                    background: cfg.danger
                      ? 'linear-gradient(180deg, #F87171 0%, #EF4444 100%)'
                      : 'linear-gradient(180deg, color-mix(in srgb, var(--yt-accent) 84%, white) 0%, var(--yt-accent) 100%)',
                  }}
                >
                  {cfg.confirmLabel}
                </button>
              </div>
            </div>
          </div>
        );
      })()}

      <NuvioPlayerPreviewModal
        open={showPlayerDemo}
        onClose={() => setShowPlayerDemo(false)}
        doubleTapSeekSec={layoutPrefs.doubleTapSeekSec || 10}
      />

      {selectedPreview && (
        <RefineMatchModal
          open={showRefineMatch}
          onClose={() => setShowRefineMatch(false)}
          item={selectedPreview}
          meta={metaDetail}
          repos={csRepos}
          idMappings={csIdMappings}
          onSaveOverride={(entry) => {
            onCsIdMappingsChange(upsertIdMapping(csIdMappings, entry));
            showNotice(`Pinned ${entry.pluginName} match`);
          }}
          onResetOverride={(key) => {
            onCsIdMappingsChange(csIdMappings.filter((m) => m.key !== key));
            showNotice('Reset manual match override');
          }}
        />
      )}
      </div>
    </div>
  );
}
