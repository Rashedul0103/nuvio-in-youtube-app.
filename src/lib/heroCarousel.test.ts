import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_HERO_ELEMENT_VISIBILITY,
  HERO_CAROUSEL_MAX_HEIGHT_PX,
  HERO_CAROUSEL_MIN_HEIGHT_PX,
  HERO_PORTRAIT_MAX_HEIGHT_PX,
  HERO_PORTRAIT_MIN_HEIGHT_PX,
  HERO_STYLE_OPTIONS,
  buildHeroItems,
  computeCenteredPeekCardStyle,
  computeFannedDeckCardStyle,
  computeHeroViewportHeight,
  getCircularOffset,
  normalizeHeroSlides,
  resolveSwipeStep,
  wrapHeroIndex,
} from './heroCarousel';
import { DEFAULT_NUVIO_LAYOUT, sanitizeNuvioLayout } from './storage';
import type { StremioMetaPreview } from '../types/stremio';

const SAMPLE_SHOWCASE: StremioMetaPreview[] = [
  {
    id: 'm1',
    type: 'series',
    name: 'Meridian Nine',
    poster: '/poster1.jpg',
    background: '/bg1.jpg',
    releaseInfo: '2026',
    imdbRating: '8.7',
    genres: ['Sci-Fi', 'Drama'],
    description: 'Station crew intercepts an unscheduled signal.',
  },
  {
    id: 'm2',
    type: 'movie',
    name: 'Tidal Margin',
    poster: '/poster2.jpg',
    releaseInfo: '2025',
    imdbRating: '8.3',
    genres: ['Mystery'],
  },
  {
    id: 'm3',
    type: 'movie',
    name: 'Nocturne Alley',
    poster: '/poster3.jpg',
    releaseInfo: '2024',
    imdbRating: '8.1',
    genres: ['Thriller'],
  },
  {
    id: 'm4',
    type: 'movie',
    name: 'Ochre Caravan',
    poster: '/poster4.jpg',
    releaseInfo: '2024',
    imdbRating: '7.9',
    genres: ['Adventure'],
  },
  {
    id: 'm5',
    type: 'series',
    name: 'Fjord Solstice',
    poster: '/poster5.jpg',
    releaseInfo: '2026',
    imdbRating: '8.5',
    genres: ['Drama'],
  },
];

test('wrapHeroIndex and getCircularOffset wrap symmetrically across array bounds', () => {
  assert.equal(wrapHeroIndex(-1, 5), 4);
  assert.equal(wrapHeroIndex(5, 5), 0);
  assert.equal(getCircularOffset(4, 0, 5), -1);
  assert.equal(getCircularOffset(0, 4, 5), 1);
  assert.equal(getCircularOffset(2, 0, 5), 2);
});

test('resolveSwipeStep snaps next/prev beyond threshold and stays within threshold', () => {
  assert.equal(resolveSwipeStep(-50, 42), 1);
  assert.equal(resolveSwipeStep(50, 42), -1);
  assert.equal(resolveSwipeStep(18, 42), 0);
  assert.equal(resolveSwipeStep(-18, 42), 0);
});

test('computeCenteredPeekCardStyle centers active card and scales side peeks', () => {
  const active = computeCenteredPeekCardStyle(0, 0, 5, 0, 280);
  assert.equal(active.tx, 0);
  assert.equal(active.scale, 1);
  assert.equal(active.opacity, 1);
  assert.equal(active.isActive, true);
  assert.equal(active.zIndex, 20);

  const next = computeCenteredPeekCardStyle(1, 0, 5, 0, 280);
  assert.equal(next.tx, 292);
  assert.equal(next.scale, 0.86);
  assert.equal(next.isActive, false);
  assert.ok(next.opacity > 0.5 && next.opacity < 1);

  const far = computeCenteredPeekCardStyle(2, 0, 5, 0, 280);
  assert.equal(far.opacity, 0);
  assert.equal(far.pointerEvents, 'none');
});

test('computeFannedDeckCardStyle fans cards with 3D rotation and depth ordering', () => {
  const active = computeFannedDeckCardStyle(0, 0, 5, 0, 196);
  assert.equal(active.translateXPercent, 0);
  assert.equal(active.rotateZ, 0);
  assert.equal(active.rotateY, 0);
  assert.equal(active.zIndex, 30);

  const left = computeFannedDeckCardStyle(4, 0, 5, 0, 196);
  assert.equal(left.translateXPercent, -46);
  assert.ok(left.rotateZ < 0);
  assert.ok(left.rotateY > 0);
  assert.ok(left.zIndex < active.zIndex);
});

test('computeHeroViewportHeight uses 55% (429px) for Fade/Rounded and 60% (468px) for Peek/Deck and shrinks as elements hide', () => {
  assert.equal(HERO_PORTRAIT_MAX_HEIGHT_PX, 429);
  assert.equal(HERO_CAROUSEL_MAX_HEIGHT_PX, 468);

  const peekFull = computeHeroViewportHeight(DEFAULT_HERO_ELEMENT_VISIBILITY, 'centered-peek');
  const deckFull = computeHeroViewportHeight(DEFAULT_HERO_ELEMENT_VISIBILITY, 'fanned-deck');
  const fadeFull = computeHeroViewportHeight(DEFAULT_HERO_ELEMENT_VISIBILITY, 'portrait-fade');
  const roundedFull = computeHeroViewportHeight(DEFAULT_HERO_ELEMENT_VISIBILITY, 'portrait-rounded');

  assert.equal(peekFull, 468);
  assert.equal(deckFull, 468);
  assert.equal(fadeFull, 429);
  assert.equal(roundedFull, 429);

  const noDesc = computeHeroViewportHeight(
    { ...DEFAULT_HERO_ELEMENT_VISIBILITY, showDescription: false },
    'centered-peek'
  );
  assert.ok(noDesc < peekFull && noDesc >= HERO_CAROUSEL_MIN_HEIGHT_PX);

  const noActions = computeHeroViewportHeight(
    {
      ...DEFAULT_HERO_ELEMENT_VISIBILITY,
      showWatch: false,
      showSave: false,
      showInfo: false,
    },
    'fanned-deck'
  );
  assert.ok(noActions < deckFull && noActions >= HERO_CAROUSEL_MIN_HEIGHT_PX);

  const peekAllHidden = computeHeroViewportHeight(
    {
      showWatch: false,
      showSave: false,
      showInfo: false,
      showDescription: false,
      showDots: false,
    },
    'centered-peek'
  );
  assert.equal(peekAllHidden, HERO_CAROUSEL_MIN_HEIGHT_PX);

  const portraitAllHidden = computeHeroViewportHeight(
    {
      showWatch: false,
      showSave: false,
      showInfo: false,
      showDescription: false,
      showDots: false,
    },
    'portrait-rounded'
  );
  assert.ok(portraitAllHidden < roundedFull && portraitAllHidden >= HERO_PORTRAIT_MIN_HEIGHT_PX);
});

test('buildHeroItems falls back to showcase items when no addons or catalogs are loaded', () => {
  const emptyAddons = buildHeroItems([], 0, SAMPLE_SHOWCASE);
  assert.equal(emptyAddons.length, 5);
  assert.equal(emptyAddons[0].id, 'm1');

  const liveAddons = buildHeroItems(
    [
      {
        items: [
          { id: 'live-1', type: 'movie', name: 'Live Film', poster: '/live.jpg' },
          { id: 'live-no-art', type: 'movie', name: 'No Art' },
        ],
      },
    ],
    1,
    SAMPLE_SHOWCASE
  );
  assert.equal(liveAddons.length, 1);
  assert.equal(liveAddons[0].id, 'live-1');
});

test('normalizeHeroSlides derives year, genre, rating, and styles cleanly', () => {
  const slides = normalizeHeroSlides(SAMPLE_SHOWCASE.slice(0, 2));
  assert.equal(slides[0].year, '2026');
  assert.equal(slides[0].primaryGenre, 'Sci-Fi');
  assert.equal(slides[0].kicker, 'New Season');
  assert.equal(slides[1].kicker, 'Featured · Movie');
  assert.ok(slides[0].titleGradient.includes('linear-gradient'));
});

test('HERO_STYLE_OPTIONS includes only the 4 demo presets and storage migrates legacy classic', () => {
  assert.deepEqual(
    HERO_STYLE_OPTIONS.map((o) => o.id),
    ['centered-peek', 'portrait-fade', 'portrait-rounded', 'fanned-deck']
  );
  assert.equal(DEFAULT_NUVIO_LAYOUT.heroStyle, 'centered-peek');
  assert.equal(
    sanitizeNuvioLayout({ heroStyle: 'classic' as never }).heroStyle,
    'centered-peek'
  );
  assert.equal(
    sanitizeNuvioLayout({ heroShowWatch: false, heroShowDescription: false }).heroShowWatch,
    false
  );
  assert.equal(
    sanitizeNuvioLayout({ heroShowWatch: false, heroShowDescription: false }).heroShowDescription,
    false
  );
  assert.equal(sanitizeNuvioLayout({}).heroShowDots, true);
});
