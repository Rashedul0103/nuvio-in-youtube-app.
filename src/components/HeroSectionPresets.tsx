import { useRef, useState } from 'react';
import { Check, ChevronLeft, ChevronRight, Film, Info, Play, Plus } from 'lucide-react';
import type { HeroStylePreset, StremioMetaPreview } from '../types/stremio';
import {
  computeCenteredPeekCardStyle,
  computeFannedDeckCardStyle,
  computeHeroViewportHeight,
  normalizeHeroSlides,
  resolveSwipeStep,
  wrapHeroIndex,
  type HeroElementVisibility,
} from '../lib/heroCarousel';

interface HeroSectionPresetsProps {
  heroStyle: HeroStylePreset;
  items: StremioMetaPreview[];
  heroIndex: number;
  onSelectIndex: (nextIndex: number) => void;
  heroScrollY: number;
  isDarkPreview: boolean;
  visibility: HeroElementVisibility;
  isItemSaved: (item: StremioMetaPreview) => boolean;
  onWatch: (item: StremioMetaPreview) => void;
  onToggleSave: (item: StremioMetaPreview) => void;
  onInfo: (item: StremioMetaPreview) => void;
  autoRotate: boolean;
  slideDurationMs?: number;
}

function HeroArtwork({
  src,
  alt,
  className = '',
  objectPositionClass = 'object-center',
}: {
  src?: string;
  alt: string;
  className?: string;
  objectPositionClass?: string;
}) {
  const [failed, setFailed] = useState(false);

  if (!src || failed) {
    return (
      <div
        className={`bg-gradient-to-br from-[#1f2433] via-[#151822] to-[#0d0f14] flex flex-col items-center justify-center p-3 text-center ${className}`}
      >
        <Film className="h-6 w-6 text-white/35 mb-1" />
        <span className="text-[10px] font-medium text-white/60 line-clamp-2">{alt}</span>
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt}
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
      className={`object-cover ${objectPositionClass} ${className}`}
    />
  );
}

export function HeroSectionPresets({
  heroStyle,
  items,
  heroIndex,
  onSelectIndex,
  heroScrollY,
  isDarkPreview,
  visibility,
  isItemSaved,
  onWatch,
  onToggleSave,
  onInfo,
  autoRotate,
  slideDurationMs = 5200,
}: HeroSectionPresetsProps) {
  const slides = normalizeHeroSlides(items);
  const safeIndex = slides.length > 0 ? wrapHeroIndex(heroIndex, slides.length) : 0;
  const activeSlide = slides[safeIndex];

  const [dragPx, setDragPx] = useState(0);
  const [isDragging, setIsDragging] = useState(false);
  const dragStartXRef = useRef<number | null>(null);
  const didSwipeRef = useRef(false);

  if (!activeSlide) return null;

  const activeItem = activeSlide.item;
  const saved = isItemSaved(activeItem);
  const total = slides.length;
  const heroHeightPx = computeHeroViewportHeight(visibility, heroStyle);
  const hasActions = visibility.showWatch || visibility.showSave || visibility.showInfo;

  const handlePointerDown = (e: React.PointerEvent<HTMLElement>) => {
    const target = e.target as HTMLElement | null;
    if (target?.closest('button')) return;
    dragStartXRef.current = e.clientX;
    didSwipeRef.current = false;
    setIsDragging(true);
    setDragPx(0);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLElement>) => {
    if (dragStartXRef.current === null) return;
    const dx = e.clientX - dragStartXRef.current;
    if (Math.abs(dx) > 8) {
      didSwipeRef.current = true;
    }
    setDragPx(dx);
  };

  const handlePointerEnd = (e: React.PointerEvent<HTMLElement>, threshold = 42) => {
    const startX = dragStartXRef.current;
    dragStartXRef.current = null;
    setIsDragging(false);
    setDragPx(0);
    if (startX === null || total <= 1) return;
    const dx = e.clientX - startX;
    const step = resolveSwipeStep(dx, threshold);
    if (step !== 0) {
      didSwipeRef.current = true;
      onSelectIndex(wrapHeroIndex(safeIndex + step, total));
    }
  };

  const handlePointerCancel = () => {
    dragStartXRef.current = null;
    setIsDragging(false);
    setDragPx(0);
  };

  const renderActionButtons = (variant: 'compact' | 'standard') => {
    if (!hasActions) return null;
    const hClass = variant === 'compact' ? 'h-7' : 'h-8';
    const textClass = variant === 'compact' ? 'text-[11px]' : 'text-[11.5px]';
    const padWatch = variant === 'compact' ? 'px-3' : 'px-3.5';
    const padSave = variant === 'compact' ? 'px-2.5' : 'px-3';
    const infoSize = variant === 'compact' ? 'h-7 w-7' : 'h-8 w-8';

    return (
      <div
        className="flex items-center gap-1.5"
        onClick={(e) => e.stopPropagation()}
      >
        {visibility.showWatch && (
          <button
            type="button"
            onClick={() => onWatch(activeItem)}
            className={`${hClass} ${padWatch} rounded-full bg-white hover:bg-white/92 text-[#0c0c10] ${textClass} font-bold inline-flex items-center gap-1 shadow-[0_4px_12px_rgba(0,0,0,0.3)] transition-[background-color,transform] duration-150 active:scale-[0.96] whitespace-nowrap`}
          >
            <Play className="h-3 w-3 fill-current" />
            Watch
          </button>
        )}

        {visibility.showSave && (
          <button
            type="button"
            onClick={() => onToggleSave(activeItem)}
            aria-pressed={saved}
            className={`${hClass} ${padSave} rounded-full ${textClass} font-semibold inline-flex items-center gap-1 backdrop-blur-md border transition-[background-color,color,border-color,transform] duration-150 active:scale-[0.96] whitespace-nowrap ${
              saved
                ? 'bg-white/95 text-[#0c0c10] border-white'
                : 'bg-white/[0.15] hover:bg-white/[0.24] text-white border-white/[0.24]'
            }`}
          >
            {saved ? (
              <Check className="h-3 w-3 stroke-[2.5]" />
            ) : (
              <Plus className="h-3 w-3 stroke-[2.5]" />
            )}
            {saved ? 'Saved' : 'Save'}
          </button>
        )}

        {visibility.showInfo && (
          <button
            type="button"
            onClick={() => onInfo(activeItem)}
            aria-label={`More details for ${activeItem.name}`}
            className={`${infoSize} rounded-full bg-white/[0.14] hover:bg-white/[0.24] border border-white/[0.24] backdrop-blur-md text-white inline-flex items-center justify-center transition-[background-color,transform] duration-150 active:scale-[0.95] shrink-0`}
          >
            <Info className="h-3.5 w-3.5" />
          </button>
        )}
      </div>
    );
  };

  /* 1. CENTERED PEEK HERO CAROUSEL */
  if (heroStyle === 'centered-peek') {
    const isEclipseWordmark =
      safeIndex === 0 && activeItem.name.trim().toUpperCase() === 'DUNE';
    return (
      <section
        aria-roledescription="carousel"
        aria-label="Featured titles carousel"
        data-hero-style="centered-peek"
        style={{ height: `${heroHeightPx}px` }}
        className="relative w-full overflow-hidden bg-[#111417] text-white pt-[54px] pb-2 flex flex-col justify-end gap-1.5 select-none transition-[height] duration-200 ease-out"
      >
        {/* Ambient radial color wash synced to active slide */}
        <div
          aria-hidden="true"
          className="absolute inset-0 pointer-events-none transition-[background] duration-500"
          style={{
            background: `radial-gradient(circle at 50% 34%, ${activeSlide.ambientWash} 0%, rgba(17, 20, 23, 0) 74%)`,
          }}
        />
        {/* Smooth bottom gradient blend into catalog rows */}
        <div
          aria-hidden="true"
          className="absolute inset-x-0 bottom-0 h-10 pointer-events-none z-[1]"
          style={{
            background:
              'linear-gradient(to bottom, transparent 0%, color-mix(in srgb, var(--yt-bg) 50%, transparent) 58%, var(--yt-bg) 100%)',
          }}
        />

        {/* Large Centered Peek Stage anchored tightly above title block */}
        <div
          data-hero-stage="centered-peek"
          className="relative z-10 w-full h-[256px] shrink-0 flex items-center justify-center overflow-hidden touch-pan-y cursor-grab active:cursor-grabbing"
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={(e) => handlePointerEnd(e, 42)}
          onPointerCancel={handlePointerCancel}
        >
          {slides.map((slide, idx) => {
            const t = computeCenteredPeekCardStyle(idx, safeIndex, total, dragPx, 300);
            const activeCard = idx === safeIndex && !isDragging;
            return (
              <button
                key={`${slide.item.type}:${slide.item.id}`}
                type="button"
                aria-label={
                  activeCard
                    ? `Watch ${slide.item.name}`
                    : `Show ${slide.item.name}`
                }
                onClick={() => {
                  if (didSwipeRef.current) return;
                  if (idx === safeIndex) {
                    onWatch(slide.item);
                  } else {
                    onSelectIndex(idx);
                  }
                }}
                className={`absolute w-[300px] h-[244px] rounded-[20px] overflow-hidden bg-[#1c2126] border border-white/[0.14] shadow-[0_18px_40px_rgba(0,0,0,0.56)] focus-visible:outline-2 focus-visible:outline-white ${
                  isDragging
                    ? ''
                    : 'transition-[transform,opacity,filter] duration-500 ease-[cubic-bezier(0.22,1,0.36,1)]'
                }`}
                style={{
                  transform: `translate3d(${t.tx}px, 0, 0) scale(${t.scale})`,
                  opacity: t.opacity,
                  filter: `brightness(${t.brightness})`,
                  zIndex: t.zIndex,
                  pointerEvents: t.pointerEvents,
                }}
              >
                <HeroArtwork
                  src={slide.item.background || slide.item.poster}
                  alt={slide.item.name}
                  className="w-full h-full"
                  objectPositionClass="object-[center_26%]"
                />
                <div
                  aria-hidden="true"
                  className="absolute inset-0 pointer-events-none"
                  style={{
                    background:
                      'linear-gradient(180deg, rgba(0,0,0,0.28) 0%, transparent 36%, transparent 72%, rgba(0,0,0,0.26) 100%)',
                  }}
                />
                <span
                  className={`absolute top-2.5 left-3.5 z-10 text-[9px] font-bold tracking-[0.11em] uppercase text-white/95 drop-shadow-[0_1px_4px_rgba(0,0,0,0.7)] transition-opacity duration-300 ${
                    activeCard ? 'opacity-100' : 'opacity-0'
                  }`}
                >
                  {slide.kicker}
                </span>
              </button>
            );
          })}
        </div>

        {/* Centered Emblem / Bigger Stylized Wordmark + Metadata + Optional Synopsis / Actions / Dashes */}
        <div
          data-hero-info="centered-peek"
          className="relative z-10 text-center px-5 pb-0.5 pt-0 flex flex-col items-center gap-1"
        >
          <div className="flex items-center justify-center min-h-[34px]">
            {activeItem.logo ? (
              <img
                src={activeItem.logo}
                alt={activeItem.name}
                referrerPolicy="no-referrer"
                className="max-h-[42px] max-w-[236px] object-contain drop-shadow-[0_3px_14px_rgba(0,0,0,0.6)]"
              />
            ) : isEclipseWordmark ? (
              <div
                aria-label={activeItem.name}
                className="inline-flex items-center justify-center gap-2 tracking-[0.26em] text-[12px] font-light text-white/85"
              >
                <span className="opacity-35">⊃</span>
                <div className="w-8 h-8 rounded-full bg-[#060708] border border-[#f2b44b] flex items-center justify-center text-[10px] text-[#f6e7c8] shadow-[0_0_12px_rgba(242,180,75,0.45)]">
                  UN
                </div>
                <span className="opacity-35">∈</span>
              </div>
            ) : (
              <h2 className="font-display text-[23px] font-light tracking-[0.14em] uppercase text-slate-50 drop-shadow-[0_3px_16px_rgba(0,0,0,0.55)] line-clamp-1">
                {activeItem.name}
              </h2>
            )}
          </div>

          <div className="flex items-center justify-center gap-1.5 text-[11px] font-medium text-slate-200/75 tabular-nums">
            {activeSlide.year && <span>{activeSlide.year}</span>}
            {activeSlide.rating && (
              <>
                {activeSlide.year && <span aria-hidden="true">·</span>}
                <span className="inline-flex items-center gap-1 text-slate-200/90">
                  <span className="text-[#fbbf24]">★</span>
                  {activeSlide.rating}
                </span>
              </>
            )}
            {activeSlide.primaryGenre && (
              <>
                {(activeSlide.year || activeSlide.rating) && <span aria-hidden="true">·</span>}
                <span>{activeSlide.primaryGenre}</span>
              </>
            )}
          </div>

          {visibility.showDescription && activeItem.description && (
            <p className="max-w-[300px] mx-auto text-[11px] leading-[1.3] text-slate-200/72 line-clamp-1">
              {activeItem.description}
            </p>
          )}

          {hasActions && (
            <div className="flex items-center justify-center pt-0.5">
              {renderActionButtons('compact')}
            </div>
          )}

          {visibility.showDots && total > 1 && (
            <div
              className="flex items-center justify-center gap-1.5 pt-0.5"
              role="tablist"
              aria-label="Hero slides"
            >
              {slides.map((slide, idx) => {
                const active = idx === safeIndex;
                return (
                  <button
                    key={`${slide.item.type}:${slide.item.id}`}
                    type="button"
                    role="tab"
                    aria-selected={active}
                    aria-label={`Show ${slide.item.name}`}
                    onClick={() => onSelectIndex(idx)}
                    className="py-0.5 px-0.5 flex items-center justify-center cursor-pointer"
                  >
                    <span
                      className={`block h-[3px] rounded-full transition-[width,background-color] duration-300 ${
                        active ? 'w-4 bg-white' : 'w-[10px] bg-white/[0.32] hover:bg-white/60'
                      }`}
                    />
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </section>
    );
  }

  /* 2. PORTRAIT CARD HERO V1 (SEAMLESS FADE INTO ROWS) */
  if (heroStyle === 'portrait-fade') {
    return (
      <section
        aria-roledescription="carousel"
        aria-label="Featured portrait hero"
        data-hero-style="portrait-fade"
        style={{ height: `${heroHeightPx}px` }}
        className="group relative w-full overflow-hidden bg-[#08070c] text-white select-none touch-pan-y cursor-pointer transition-[height] duration-200 ease-out"
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={(e) => handlePointerEnd(e, 42)}
        onPointerCancel={handlePointerCancel}
        onClick={() => {
          if (didSwipeRef.current) return;
          onWatch(activeItem);
        }}
      >
        <div
          className="absolute inset-0 will-change-transform"
          style={{
            transform: `translate3d(0, ${Math.min(54, heroScrollY * 0.2)}px, 0)`,
          }}
        >
          {slides.map((slide, idx) => (
            <div
              key={`${slide.item.type}:${slide.item.id}`}
              className={`absolute inset-0 transition-opacity duration-700 ease-[cubic-bezier(0.22,1,0.36,1)] pointer-events-none ${
                idx === safeIndex ? 'opacity-100' : 'opacity-0'
              }`}
            >
              <HeroArtwork
                src={slide.item.poster || slide.item.background}
                alt={slide.item.name}
                className="w-full h-full"
                objectPositionClass="object-[center_20%]"
              />
            </div>
          ))}
        </div>

        {/* Multi-stop dark gradient dissolving seamlessly into --yt-bg */}
        <div
          aria-hidden="true"
          className="absolute inset-0 z-[2] pointer-events-none"
          style={{
            background: isDarkPreview
              ? 'linear-gradient(180deg, rgba(8,7,12,0.5) 0%, rgba(8,7,12,0.08) 28%, rgba(8,7,12,0.56) 54%, rgba(8,7,12,0.88) 78%, color-mix(in srgb, var(--yt-bg) 72%, rgba(8,7,12,0.92)) 91%, var(--yt-bg) 100%)'
              : 'linear-gradient(180deg, rgba(8,7,12,0.48) 0%, rgba(8,7,12,0.08) 28%, rgba(8,7,12,0.56) 54%, rgba(8,7,12,0.88) 80%, color-mix(in srgb, var(--yt-bg) 68%, rgba(8,7,12,0.9)) 93%, var(--yt-bg) 100%)',
          }}
        />

        {/* Top-right status badge below floating header */}
        <span className="absolute top-[70px] right-3.5 z-10 px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/92 bg-[#12101a]/70 border border-white/[0.14] backdrop-blur-md">
          {activeSlide.kicker}
        </span>

        {total > 1 && (
          <>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onSelectIndex(wrapHeroIndex(safeIndex - 1, total));
              }}
              aria-label="Previous featured title"
              className="absolute left-2 top-[44%] -translate-y-1/2 z-20 h-8 w-8 rounded-full bg-black/40 hover:bg-black/65 backdrop-blur-md border border-white/15 text-white flex items-center justify-center opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onSelectIndex(wrapHeroIndex(safeIndex + 1, total));
              }}
              aria-label="Next featured title"
              className="absolute right-2 top-[44%] -translate-y-1/2 z-20 h-8 w-8 rounded-full bg-black/40 hover:bg-black/65 backdrop-blur-md border border-white/15 text-white flex items-center justify-center opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
            >
              <ChevronRight className="h-4 w-4" />
            </button>
          </>
        )}

        {/* Bottom editorial wordmark + frosted meta pills + optional actions / description / dots */}
        <div className="absolute inset-x-0 bottom-0 z-10 px-4 pb-7 space-y-2">
          {activeItem.logo ? (
            <img
              src={activeItem.logo}
              alt={activeItem.name}
              referrerPolicy="no-referrer"
              className="max-h-[42px] max-w-[205px] object-contain object-left drop-shadow-[0_4px_14px_rgba(0,0,0,0.5)]"
            />
          ) : (
            <h2
              className={`font-display font-light uppercase leading-[1.03] tracking-[0.08em] bg-clip-text text-transparent drop-shadow-[0_4px_14px_rgba(0,0,0,0.36)] line-clamp-1 ${
                activeItem.name.length > 14 ? 'text-[24px]' : 'text-[31px]'
              }`}
              style={{ backgroundImage: activeSlide.titleGradient }}
            >
              {activeItem.name}
            </h2>
          )}

          {/* Frosted glass pills matching portrait_card_hero_demo__1 */}
          <div className="flex items-center gap-1.5 flex-wrap">
            {activeSlide.year && (
              <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md tabular-nums">
                {activeSlide.year}
              </span>
            )}
            <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md">
              {activeSlide.typeLabel}
            </span>
            {activeSlide.primaryGenre && (
              <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md">
                {activeSlide.primaryGenre}
              </span>
            )}
            {activeSlide.rating && (
              <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/92 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md inline-flex items-center gap-1 tabular-nums">
                <span className="text-[#fbbf24]">★</span>
                {activeSlide.rating}
              </span>
            )}
          </div>

          {renderActionButtons('compact')}

          {(visibility.showDescription || visibility.showDots) && (
            <div
              className="flex items-end justify-between gap-3 pt-0.5"
              onClick={(e) => e.stopPropagation()}
            >
              {visibility.showDescription ? (
                <p className="text-[11px] leading-[1.3] text-white/80 line-clamp-2 max-w-[232px]">
                  {activeItem.description ||
                    `Stream ${activeItem.name} on TubeStream with connected addons.`}
                </p>
              ) : (
                <span />
              )}

              {visibility.showDots && total > 1 && (
                <div
                  className="flex items-center gap-1 shrink-0 pb-0.5"
                  role="tablist"
                  aria-label="Hero slides"
                >
                  {slides.map((slide, idx) => {
                    const active = idx === safeIndex;
                    return (
                      <button
                        key={`${slide.item.type}:${slide.item.id}`}
                        type="button"
                        role="tab"
                        aria-selected={active}
                        aria-label={`Show ${slide.item.name}`}
                        onClick={() => onSelectIndex(idx)}
                        className="p-1 flex items-center justify-center cursor-pointer"
                      >
                        <span
                          className={`block h-[5px] rounded-full transition-[width,background-color] duration-200 ${
                            active ? 'w-3.5 bg-white' : 'w-[5px] bg-white/35 hover:bg-white/60'
                          }`}
                        />
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          )}
        </div>
      </section>
    );
  }

  /* 3. PORTRAIT CARD HERO V2 (SIGNATURE ROUNDED-BOTTOM CARD + CIRCULAR COUNTDOWN RINGS) */
  if (heroStyle === 'portrait-rounded') {
    const ringCircumference = 2 * Math.PI * 6;
    return (
      <section
        aria-roledescription="carousel"
        aria-label="Featured rounded portrait hero"
        data-hero-style="portrait-rounded"
        style={{ height: `${heroHeightPx}px` }}
        className="group relative w-full pb-3 flex flex-col select-none touch-pan-y cursor-pointer transition-[height] duration-200 ease-out"
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={(e) => handlePointerEnd(e, 42)}
        onPointerCancel={handlePointerCancel}
        onClick={() => {
          if (didSwipeRef.current) return;
          onWatch(activeItem);
        }}
      >
        {/* Subtle violet ambient halo behind the floating rounded card edge */}
        <div
          aria-hidden="true"
          className="absolute inset-x-0 bottom-0 h-14 pointer-events-none"
          style={{
            background:
              'linear-gradient(180deg, color-mix(in srgb, var(--yt-bg) 82%, rgba(92, 72, 152, 0.28)) 0%, var(--yt-bg) 100%)',
          }}
        />

        {/* Signature Rounded-Bottom Portrait Card (crisp rounded-[28px] silhouette + shadow) */}
        <div className="relative flex-1 w-full rounded-b-[28px] overflow-hidden bg-[#171326] border-b border-x border-white/[0.16] shadow-[0_16px_34px_rgba(0,0,0,0.55)] text-white">
          {slides.map((slide, idx) => (
            <div
              key={`${slide.item.type}:${slide.item.id}`}
              className={`absolute inset-0 transition-opacity duration-700 ease-[cubic-bezier(0.22,1,0.36,1)] pointer-events-none ${
                idx === safeIndex ? 'opacity-100' : 'opacity-0'
              }`}
            >
              <HeroArtwork
                src={slide.item.poster || slide.item.background}
                alt={slide.item.name}
                className="w-full h-full"
                objectPositionClass="object-[center_20%]"
              />
            </div>
          ))}

          {/* Internal dark-violet gradient scrim keeping the rounded card shape unmistakable */}
          <div
            aria-hidden="true"
            className="absolute inset-0 z-[2] pointer-events-none"
            style={{
              background:
                'linear-gradient(180deg, rgba(16,13,28,0.44) 0%, rgba(16,13,28,0.04) 28%, rgba(18,14,32,0.50) 58%, rgba(24,18,40,0.88) 84%, rgba(26,20,44,0.96) 100%)',
            }}
          />

          {/* Top-right status pill below floating header */}
          <span className="absolute top-[68px] right-3.5 z-10 px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/92 bg-[#12101a]/70 border border-white/[0.14] backdrop-blur-md">
            {activeSlide.kicker}
          </span>

          {total > 1 && (
            <>
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  onSelectIndex(wrapHeroIndex(safeIndex - 1, total));
                }}
                aria-label="Previous featured title"
                className="absolute left-2 top-[44%] -translate-y-1/2 z-20 h-8 w-8 rounded-full bg-black/40 hover:bg-black/65 backdrop-blur-md border border-white/15 text-white flex items-center justify-center opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
              >
                <ChevronLeft className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  onSelectIndex(wrapHeroIndex(safeIndex + 1, total));
                }}
                aria-label="Next featured title"
                className="absolute right-2 top-[44%] -translate-y-1/2 z-20 h-8 w-8 rounded-full bg-black/40 hover:bg-black/65 backdrop-blur-md border border-white/15 text-white flex items-center justify-center opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
              >
                <ChevronRight className="h-4 w-4" />
              </button>
            </>
          )}

          {/* Bottom editorial content + Frosted meta pills + SVG circular countdown rings */}
          <div className="absolute inset-x-0 bottom-0 z-10 px-4 pb-3.5 space-y-2">
            {activeItem.logo ? (
              <img
                src={activeItem.logo}
                alt={activeItem.name}
                referrerPolicy="no-referrer"
                className="max-h-[42px] max-w-[205px] object-contain object-left drop-shadow-[0_4px_14px_rgba(0,0,0,0.5)]"
              />
            ) : (
              <h2
                className={`font-display font-light uppercase leading-[1.03] tracking-[0.08em] bg-clip-text text-transparent drop-shadow-[0_4px_14px_rgba(0,0,0,0.36)] line-clamp-1 ${
                  activeItem.name.length > 14 ? 'text-[24px]' : 'text-[31px]'
                }`}
                style={{ backgroundImage: activeSlide.titleGradient }}
              >
                {activeItem.name}
              </h2>
            )}

            <div className="flex items-center gap-1.5 flex-wrap">
              {activeSlide.year && (
                <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md tabular-nums">
                  {activeSlide.year}
                </span>
              )}
              <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md">
                {activeSlide.typeLabel}
              </span>
              {activeSlide.primaryGenre && (
                <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/90 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md">
                  {activeSlide.primaryGenre}
                </span>
              )}
              {activeSlide.rating && (
                <span className="px-2.5 py-0.5 rounded-full text-[10.5px] font-medium text-white/92 bg-white/[0.12] border border-white/[0.12] backdrop-blur-md inline-flex items-center gap-1 tabular-nums">
                  <span className="text-[#fbbf24]">★</span>
                  {activeSlide.rating}
                </span>
              )}
            </div>

            {renderActionButtons('compact')}

            {(visibility.showDescription || visibility.showDots) && (
              <div
                className="flex items-end justify-between gap-3 pt-0.5"
                onClick={(e) => e.stopPropagation()}
              >
                {visibility.showDescription ? (
                  <p className="text-[11px] leading-[1.3] text-white/82 line-clamp-2 max-w-[220px]">
                    {activeItem.description ||
                      `Stream ${activeItem.name} on TubeStream with connected addons.`}
                  </p>
                ) : (
                  <span />
                )}

                {visibility.showDots && total > 1 && (
                  <div
                    className="flex items-center gap-1 shrink-0 pb-0.5"
                    role="tablist"
                    aria-label="Hero slides"
                  >
                    {slides.map((slide, idx) => {
                      const active = idx === safeIndex;
                      return (
                        <button
                          key={`${slide.item.type}:${slide.item.id}`}
                          type="button"
                          role="tab"
                          aria-selected={active}
                          aria-label={`Show ${slide.item.name}`}
                          onClick={() => onSelectIndex(idx)}
                          className="relative w-4 h-4 inline-flex items-center justify-center cursor-pointer"
                        >
                          <span
                            className={`w-[4.5px] h-[4.5px] rounded-full transition-[background-color,transform] duration-200 ${
                              active ? 'bg-white scale-110' : 'bg-white/[0.34] hover:bg-white/60'
                            }`}
                          />
                          <svg
                            width="15"
                            height="15"
                            viewBox="0 0 16 16"
                            aria-hidden="true"
                            className={`absolute inset-0 m-auto -rotate-90 transition-opacity duration-200 ${
                              active ? 'opacity-100' : 'opacity-0'
                            }`}
                          >
                            <circle
                              cx="8"
                              cy="8"
                              r="6"
                              fill="none"
                              stroke="rgba(255,255,255,0.22)"
                              strokeWidth="1.5"
                            />
                            {active && (
                              <circle
                                key={`ring-${safeIndex}-${autoRotate}`}
                                cx="8"
                                cy="8"
                                r="6"
                                fill="none"
                                stroke="#ffffff"
                                strokeWidth="1.6"
                                strokeLinecap="round"
                                className={autoRotate ? 'animate-hero-ring' : ''}
                                style={
                                  {
                                    '--hero-ring-circ': String(ringCircumference),
                                    '--hero-slide-ms': `${slideDurationMs}ms`,
                                    strokeDasharray: autoRotate ? undefined : `${ringCircumference}`,
                                    strokeDashoffset: autoRotate ? undefined : '0',
                                  } as React.CSSProperties
                                }
                              />
                            )}
                          </svg>
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      </section>
    );
  }

  /* 4. HERO BANNER CAROUSEL (3D FANNED POSTER DECK) */
  const activePoster = activeItem.poster || activeItem.background;
  return (
    <section
      aria-roledescription="carousel"
      aria-label="Featured 3D deck hero"
      data-hero-style="fanned-deck"
      style={{ height: `${heroHeightPx}px` }}
      className="relative w-full overflow-hidden bg-[#0b1114] text-white pt-[54px] pb-2 flex flex-col justify-end gap-1.5 select-none transition-[height] duration-200 ease-out"
    >
      {/* Synced blurred ambient backdrop glow dissolving smoothly into --yt-bg */}
      <div
        aria-hidden="true"
        className="absolute inset-0 pointer-events-none overflow-hidden"
      >
        {activePoster && (
          <div
            className="w-full h-full bg-cover bg-[center_32%] blur-[52px] saturate-[1.45] opacity-42 scale-125 transition-[background-image] duration-500"
            style={{ backgroundImage: `url("${activePoster}")` }}
          />
        )}
        <div
          className="absolute inset-0"
          style={{
            background:
              'linear-gradient(180deg, rgba(11,17,20,0.68) 0%, rgba(11,17,20,0.22) 34%, rgba(11,17,20,0.86) 80%, color-mix(in srgb, var(--yt-bg) 56%, rgba(11,17,20,0.92)) 93%, var(--yt-bg) 100%)',
          }}
        />
      </div>

      {/* Large 3D Fanned Card Deck Stage anchored tightly above title block */}
      <div
        data-hero-stage="fanned-deck"
        className="group relative z-10 h-[254px] shrink-0 flex items-center justify-center touch-pan-y cursor-grab active:cursor-grabbing"
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={(e) => handlePointerEnd(e, 42)}
        onPointerCancel={handlePointerCancel}
      >
        {total > 1 && (
          <>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onSelectIndex(wrapHeroIndex(safeIndex - 1, total));
              }}
              aria-label="Previous card"
              className="absolute left-2.5 top-1/2 -translate-y-1/2 z-40 h-8 w-8 rounded-full border border-white/[0.16] bg-[#0e151a]/65 hover:bg-white/20 text-white flex items-center justify-center backdrop-blur-md opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onSelectIndex(wrapHeroIndex(safeIndex + 1, total));
              }}
              aria-label="Next card"
              className="absolute right-2.5 top-1/2 -translate-y-1/2 z-40 h-8 w-8 rounded-full border border-white/[0.16] bg-[#0e151a]/65 hover:bg-white/20 text-white flex items-center justify-center backdrop-blur-md opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity duration-200"
            >
              <ChevronRight className="h-4 w-4" />
            </button>
          </>
        )}

        <div
          className="relative w-[196px] h-[242px]"
          style={{ perspective: '1050px' }}
        >
          {slides.map((slide, idx) => {
            const t = computeFannedDeckCardStyle(idx, safeIndex, total, dragPx, 196);
            const activeCard = idx === safeIndex && !isDragging;
            return (
              <button
                key={`${slide.item.type}:${slide.item.id}`}
                type="button"
                aria-label={
                  activeCard
                    ? `Watch ${slide.item.name}`
                    : `Bring ${slide.item.name} to front`
                }
                onClick={() => {
                  if (didSwipeRef.current) return;
                  if (idx === safeIndex) {
                    onWatch(slide.item);
                  } else {
                    onSelectIndex(idx);
                  }
                }}
                className={`absolute inset-0 rounded-[18px] overflow-hidden bg-[#1a2328] border origin-[center_75%] focus-visible:outline-2 focus-visible:outline-white ${
                  activeCard
                    ? 'border-white/25 shadow-[0_20px_40px_rgba(0,0,0,0.65)]'
                    : 'border-white/[0.14] shadow-[0_16px_32px_rgba(0,0,0,0.54)]'
                } ${
                  isDragging
                    ? ''
                    : 'transition-[transform,opacity,filter,box-shadow] duration-500 ease-[cubic-bezier(0.22,1,0.36,1)]'
                }`}
                style={{
                  transform: `translate3d(${t.translateXPercent}%, ${t.translateY}px, 0) scale(${t.scale}) rotateZ(${t.rotateZ}deg) rotateY(${t.rotateY}deg)`,
                  opacity: t.opacity,
                  filter: `brightness(${t.brightness})`,
                  zIndex: t.zIndex,
                  pointerEvents: t.pointerEvents,
                }}
              >
                <HeroArtwork
                  src={slide.item.poster || slide.item.background}
                  alt={slide.item.name}
                  className="w-full h-full"
                />
                <div
                  aria-hidden="true"
                  className="absolute inset-0 pointer-events-none"
                  style={{
                    background:
                      'linear-gradient(180deg, rgba(255,255,255,0.08) 0%, transparent 28%, transparent 62%, rgba(0,0,0,0.48) 100%)',
                  }}
                />
              </button>
            );
          })}
        </div>
      </div>

      {/* Bigger Stylized Title + Inline Year/Rating/Genre Metadata (like Peek) + Optional Synopsis / Actions / Dots */}
      <div
        data-hero-info="fanned-deck"
        className="relative z-10 text-center px-5 pb-0.5 pt-0 flex flex-col items-center gap-1"
      >
        <div className="flex items-center justify-center min-h-[34px]">
          {activeItem.logo ? (
            <img
              src={activeItem.logo}
              alt={activeItem.name}
              referrerPolicy="no-referrer"
              className="max-h-[42px] max-w-[236px] object-contain drop-shadow-[0_3px_14px_rgba(0,0,0,0.6)]"
            />
          ) : (
            <h2 className="font-display text-[23px] font-light tracking-[0.14em] uppercase text-slate-50 drop-shadow-[0_3px_16px_rgba(0,0,0,0.55)] line-clamp-1">
              {activeItem.name}
            </h2>
          )}
        </div>

        <div className="flex items-center justify-center gap-1.5 text-[11px] font-medium text-slate-200/78 tabular-nums flex-wrap">
          {activeSlide.year && <span>{activeSlide.year}</span>}
          {activeSlide.rating && (
            <>
              {activeSlide.year && <span aria-hidden="true">·</span>}
              <span className="inline-flex items-center gap-1 text-slate-200/92">
                <span className="text-[#fbbf24]">★</span>
                {activeSlide.rating}
              </span>
            </>
          )}
          {activeSlide.primaryGenre && (
            <>
              {(activeSlide.year || activeSlide.rating) && <span aria-hidden="true">·</span>}
              <span>{activeSlide.primaryGenre}</span>
            </>
          )}
          {activeSlide.duration && (
            <>
              <span aria-hidden="true">·</span>
              <span>{activeSlide.duration}</span>
            </>
          )}
        </div>

        {visibility.showDescription && activeItem.description && (
          <p className="max-w-[300px] mx-auto text-[10.5px] leading-[1.25] text-white/70 line-clamp-1">
            {activeItem.description}
          </p>
        )}

        {hasActions && (
          <div className="flex items-center justify-center pt-0.5">
            {renderActionButtons('compact')}
          </div>
        )}

        {visibility.showDots && total > 1 && (
          <div
            className="flex items-center justify-center gap-1.5"
            role="tablist"
            aria-label="Slide indicators"
          >
            {slides.map((slide, idx) => {
              const active = idx === safeIndex;
              return (
                <button
                  key={`${slide.item.type}:${slide.item.id}`}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  aria-label={`Show ${slide.item.name}`}
                  onClick={() => onSelectIndex(idx)}
                  className="py-0.5 px-0.5 flex items-center justify-center cursor-pointer"
                >
                  <span
                    className={`block h-[4px] rounded-full transition-[width,background-color] duration-300 ${
                      active ? 'w-[18px] bg-white' : 'w-[4px] bg-white/30 hover:bg-white/55'
                    }`}
                  />
                </button>
              );
            })}
          </div>
        )}
      </div>
    </section>
  );
}
