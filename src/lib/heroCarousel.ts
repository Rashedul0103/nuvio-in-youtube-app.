import type { HeroStylePreset, StremioMetaPreview } from '../types/stremio';

export interface HeroStyleOption {
  id: HeroStylePreset;
  label: string;
  shortLabel: string;
  description: string;
}

export interface HeroElementVisibility {
  showWatch: boolean;
  showSave: boolean;
  showInfo: boolean;
  showDescription: boolean;
  showDots: boolean;
}

export const DEFAULT_HERO_ELEMENT_VISIBILITY: HeroElementVisibility = {
  showWatch: true,
  showSave: true,
  showInfo: true,
  showDescription: true,
  showDots: true,
};

/** Phone mockup height is 780px: 55% (429px) max for Fade/Rounded and 60% (468px) max for Peek/Deck */
export const HERO_PORTRAIT_MAX_HEIGHT_PX = 429;
export const HERO_PORTRAIT_MIN_HEIGHT_PX = 357;
export const HERO_CAROUSEL_MAX_HEIGHT_PX = 468;
export const HERO_CAROUSEL_MIN_HEIGHT_PX = 396;
export const HERO_MIN_HEIGHT_PX = HERO_PORTRAIT_MIN_HEIGHT_PX;
export const HERO_MAX_HEIGHT_PX = HERO_CAROUSEL_MAX_HEIGHT_PX;

export function getHeroHeightBounds(heroStyle?: HeroStylePreset): { min: number; max: number } {
  const isPortraitOverlay =
    heroStyle === 'portrait-fade' || heroStyle === 'portrait-rounded';
  return isPortraitOverlay
    ? { min: HERO_PORTRAIT_MIN_HEIGHT_PX, max: HERO_PORTRAIT_MAX_HEIGHT_PX }
    : { min: HERO_CAROUSEL_MIN_HEIGHT_PX, max: HERO_CAROUSEL_MAX_HEIGHT_PX };
}

export function computeHeroViewportHeight(
  visibility: HeroElementVisibility,
  heroStyle?: HeroStylePreset
): number {
  const { min, max } = getHeroHeightBounds(heroStyle);
  const hasActions = visibility.showWatch || visibility.showSave || visibility.showInfo;
  let height = max;
  if (!hasActions) height -= 34;

  const isPortraitOverlay =
    heroStyle === 'portrait-fade' || heroStyle === 'portrait-rounded';
  if (isPortraitOverlay) {
    if (!visibility.showDescription && !visibility.showDots) {
      height -= 34;
    } else if (!visibility.showDescription) {
      height -= 14;
    } else if (!visibility.showDots) {
      height -= 8;
    }
  } else {
    if (!visibility.showDescription) height -= 22;
    if (!visibility.showDots) height -= 16;
  }

  return Math.max(min, Math.min(max, height));
}

export const HERO_STYLE_OPTIONS: ReadonlyArray<HeroStyleOption> = [
  {
    id: 'centered-peek',
    label: 'Centered Peek',
    shortLabel: '1. Peek',
    description: 'Horizontal peek cards with ambient wash and centered wordmark',
  },
  {
    id: 'portrait-fade',
    label: 'Portrait Fade',
    shortLabel: '2. Fade',
    description: 'Full-bleed portrait hero fading seamlessly into catalog rows',
  },
  {
    id: 'portrait-rounded',
    label: 'Portrait Rounded',
    shortLabel: '3. Rounded',
    description: 'Rounded portrait card hero with circular countdown ring dots',
  },
  {
    id: 'fanned-deck',
    label: 'Fanned Deck',
    shortLabel: '4. Deck',
    description: '3D fanned poster stack with blurred ambient backdrop glow',
  },
];

export interface HeroCatalogRowInput {
  items: StremioMetaPreview[];
}

export interface NormalizedHeroSlide {
  item: StremioMetaPreview;
  year: string;
  rating: string;
  primaryGenre: string;
  genres: string[];
  typeLabel: string;
  kicker: string;
  duration: string;
  ambientWash: string;
  titleGradient: string;
}

const AMBIENT_WASH_PALETTE = [
  'rgba(104, 152, 168, 0.34)',
  'rgba(74, 128, 178, 0.34)',
  'rgba(164, 118, 92, 0.34)',
  'rgba(96, 134, 118, 0.34)',
  'rgba(130, 108, 168, 0.34)',
];

const WORDMARK_GRADIENTS = [
  'linear-gradient(90deg, #e0c3fc 0%, #f5b7c8 52%, #ffd8b5 100%)',
  'linear-gradient(90deg, #bae6fd 0%, #c7d2fe 52%, #f5d0fe 100%)',
  'linear-gradient(90deg, #fde68a 0%, #fecdd3 52%, #e9d5ff 100%)',
  'linear-gradient(90deg, #c7f9cc 0%, #bae6fd 52%, #ddd6fe 100%)',
  'linear-gradient(90deg, #fbcfe8 0%, #ddd6fe 52%, #bfdbfe 100%)',
];

export function extractHeroYear(releaseInfo?: string, year?: number | string): string {
  if (year !== undefined && year !== null && String(year).trim()) {
    const match = String(year).match(/\d{4}/);
    if (match) return match[0];
  }
  if (releaseInfo) {
    const match = releaseInfo.match(/\d{4}/);
    if (match) return match[0];
  }
  return '';
}

export function wrapHeroIndex(index: number, length: number): number {
  if (length <= 0) return 0;
  return ((index % length) + length) % length;
}

export function getCircularOffset(index: number, activeIndex: number, length: number): number {
  if (length <= 0) return 0;
  let diff = (index - activeIndex + length) % length;
  if (diff > length / 2) diff -= length;
  return diff;
}

export function resolveSwipeStep(dragPx: number, thresholdPx = 42): -1 | 0 | 1 {
  if (dragPx <= -thresholdPx) return 1;
  if (dragPx >= thresholdPx) return -1;
  return 0;
}

export interface CenteredPeekTransform {
  tx: number;
  scale: number;
  opacity: number;
  brightness: number;
  zIndex: number;
  isActive: boolean;
  pointerEvents: 'auto' | 'none';
}

export function computeCenteredPeekCardStyle(
  index: number,
  activeIndex: number,
  length: number,
  dragPx = 0,
  cardWidth = 280
): CenteredPeekTransform {
  const safeWidth = cardWidth > 0 ? cardWidth : 280;
  const base = getCircularOffset(index, activeIndex, length);
  const ratio = dragPx / safeWidth;
  const offset = base + ratio;
  const abs = Math.abs(offset);

  const tx = Math.round(offset * (safeWidth + 12) * 100) / 100 || 0;
  const scale = Math.round(Math.max(0.8, 1 - abs * 0.14) * 1000) / 1000;
  const opacity = abs > 1.8 ? 0 : Math.round(Math.max(0.55, 1 - abs * 0.34) * 1000) / 1000;
  const brightness = Math.round(Math.max(0.52, 1 - abs * 0.32) * 1000) / 1000;
  const zIndex = Math.round(20 - abs * 6);

  return {
    tx,
    scale,
    opacity,
    brightness,
    zIndex,
    isActive: base === 0 && Math.abs(dragPx) < 4,
    pointerEvents: opacity === 0 ? 'none' : 'auto',
  };
}

export interface FannedDeckTransform {
  translateXPercent: number;
  translateY: number;
  scale: number;
  rotateZ: number;
  rotateY: number;
  opacity: number;
  brightness: number;
  zIndex: number;
  isActive: boolean;
  pointerEvents: 'auto' | 'none';
}

export function computeFannedDeckCardStyle(
  index: number,
  activeIndex: number,
  length: number,
  dragPx = 0,
  cardWidth = 158
): FannedDeckTransform {
  const safeWidth = cardWidth > 0 ? cardWidth : 158;
  const baseOffset = getCircularOffset(index, activeIndex, length);
  const dragRatio = dragPx / safeWidth;
  const offset = baseOffset + dragRatio;
  const abs = Math.abs(offset);

  const translateXPercent = Math.round(offset * 46 * 100) / 100 || 0;
  const translateY = Math.round(Math.min(abs * 7, 16) * 100) / 100 || 0;
  const scale = Math.round(Math.max(0.68, 1 - abs * 0.14) * 1000) / 1000;
  const rotateZ = Math.round(Math.max(-15, Math.min(15, offset * 7)) * 100) / 100 || 0;
  const rotateY = Math.round(Math.max(-20, Math.min(20, offset * -7)) * 100) / 100 || 0;
  const opacity = abs > 2.4 ? 0 : Math.round(Math.max(0.32, 1 - abs * 0.26) * 1000) / 1000;
  const brightness = Math.round(Math.max(0.48, 1 - abs * 0.22) * 1000) / 1000;
  const zIndex = Math.round(30 - abs * 8);

  return {
    translateXPercent,
    translateY,
    scale,
    rotateZ,
    rotateY,
    opacity,
    brightness,
    zIndex,
    isActive: baseOffset === 0 && Math.abs(dragPx) < 4,
    pointerEvents: abs > 2.2 ? 'none' : 'auto',
  };
}

export function buildHeroItems(
  catalogRows: HeroCatalogRowInput[],
  addonsCount: number,
  showcaseItems: StremioMetaPreview[],
  limit = 6
): StremioMetaPreview[] {
  if (addonsCount > 0) {
    const seen = new Set<string>();
    const list: StremioMetaPreview[] = [];
    for (const row of catalogRows) {
      for (const item of row.items) {
        const key = `${item.type}:${item.id}`;
        if (!seen.has(key) && (item.background || item.poster)) {
          seen.add(key);
          list.push(item);
        }
        if (list.length >= limit) return list;
      }
    }
    if (list.length > 0) return list;
  }
  return showcaseItems.slice(0, Math.max(1, limit));
}

export function normalizeHeroSlides(items: StremioMetaPreview[]): NormalizedHeroSlide[] {
  return items.map((item, idx) => {
    const year = extractHeroYear(item.releaseInfo, item.year);
    const rating = item.imdbRating ? String(item.imdbRating).trim() : '';
    const genres = Array.isArray(item.genres)
      ? item.genres.map((g) => String(g).trim()).filter(Boolean)
      : [];
    const primaryGenre = genres[0] ?? (item.type === 'series' ? 'Series' : 'Film');
    const typeLabel = item.type === 'series' ? 'Series' : 'Movie';
    const kicker =
      idx === 0
        ? item.type === 'series'
          ? 'New Season'
          : 'Featured'
        : `Featured · ${typeLabel}`;
    const duration =
      item.runtime?.trim() || (item.type === 'series' ? 'Series' : '2h 08m');

    return {
      item,
      year,
      rating,
      primaryGenre,
      genres,
      typeLabel,
      kicker,
      duration,
      ambientWash: AMBIENT_WASH_PALETTE[idx % AMBIENT_WASH_PALETTE.length],
      titleGradient: WORDMARK_GRADIENTS[idx % WORDMARK_GRADIENTS.length],
    };
  });
}
