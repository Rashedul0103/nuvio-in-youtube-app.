import { useMemo, useState } from 'react';
import { Check, Search, X } from 'lucide-react';
import {
  buildMappingTestCandidates,
  buildResolvedTitleContext,
  getEnabledPlugins,
  makeIdMapKey,
} from '../lib/cloudstreamBridge';
import type {
  CloudstreamIdMapping,
  CloudstreamMatchCandidate,
  CloudstreamRepo,
} from '../types/cloudstream';
import type { StremioMetaDetail, StremioMetaPreview } from '../types/stremio';

interface RefineMatchModalProps {
  open: boolean;
  onClose: () => void;
  item: StremioMetaPreview;
  meta: StremioMetaDetail | null;
  repos: CloudstreamRepo[];
  idMappings: CloudstreamIdMapping[];
  onSaveOverride: (entry: CloudstreamIdMapping) => void;
  onResetOverride: (key: string) => void;
}

export function RefineMatchModal({
  open,
  onClose,
  item,
  meta,
  repos,
  idMappings,
  onSaveOverride,
  onResetOverride,
}: RefineMatchModalProps) {
  const context = useMemo(
    () => buildResolvedTitleContext(item.id, item.type, meta ?? item, item.name),
    [item, meta]
  );
  const [customQuery, setCustomQuery] = useState(context.title);
  const enabledPlugins = useMemo(() => getEnabledPlugins(repos), [repos]);

  const candidates = useMemo(
    () => buildMappingTestCandidates(context, enabledPlugins, customQuery),
    [context, enabledPlugins, customQuery]
  );

  if (!open) return null;

  const handleSelectCandidate = (candidate: CloudstreamMatchCandidate) => {
    const key = makeIdMapKey(context.stremioId, candidate.pluginId);
    onSaveOverride({
      key,
      stremioId: context.stremioId,
      pluginId: candidate.pluginId,
      pluginName: candidate.pluginName,
      providerRef: candidate.providerRef,
      matchedTitle: candidate.title,
      matchedYear: candidate.year,
      mediaType: candidate.type,
      matchScore: candidate.score,
      userOverride: true,
      updatedAt: Date.now(),
      queryUsed: customQuery.trim() || context.title,
    });
  };

  return (
    <div
      className="fixed inset-0 z-50 bg-black/60 backdrop-blur-sm flex items-end sm:items-center justify-center p-0 sm:p-4"
      onClick={onClose}
    >
      <div
        className="w-full sm:max-w-md max-h-[82vh] bg-white dark:bg-[#141416] text-neutral-900 dark:text-[#F4F4F6] rounded-t-3xl sm:rounded-2xl border border-neutral-200 dark:border-white/10 flex flex-col overflow-hidden"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="w-10 h-1 bg-neutral-300 dark:bg-white/20 rounded-full mx-auto mt-2.5 sm:hidden" />

        <div className="px-4 py-3 border-b border-neutral-200 dark:border-white/10 flex items-center justify-between gap-3">
          <div className="min-w-0">
            <h3 className="font-display text-sm font-semibold truncate">
              Refine Cloudstream match
            </h3>
            <p className="text-[11px] text-neutral-500 dark:text-neutral-400 truncate mt-0.5 font-mono">
              {context.stremioId} → {context.title}
              {context.year ? ` (${context.year})` : ''}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close match dialog"
            className="min-h-[40px] min-w-[40px] rounded-full flex items-center justify-center hover:bg-neutral-100 dark:hover:bg-white/10 shrink-0"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="p-4 space-y-3 overflow-y-auto flex-1">
          <div className="space-y-1.5">
            <label className="text-[11px] font-medium text-neutral-500 dark:text-neutral-400 block">
              Search title sent to enabled extensions
            </label>
            <div className="relative">
              <Search className="h-3.5 w-3.5 text-neutral-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={customQuery}
                onChange={(e) => setCustomQuery(e.target.value)}
                placeholder="Type alternate title..."
                className="w-full min-h-[42px] pl-9 pr-3 rounded-xl border border-neutral-200 dark:border-white/15 bg-neutral-50 dark:bg-black/30 text-[13px] outline-none focus:border-[#FF0033]"
              />
            </div>
            <p className="text-[11px] text-neutral-500 dark:text-neutral-400 leading-snug">
              Queries tried: {context.searchQueries.join(' · ')}
            </p>
          </div>

          {enabledPlugins.length === 0 ? (
            <p className="text-xs text-neutral-500 dark:text-neutral-400 py-4 text-center">
              Enable at least one Cloudstream extension in Settings → Addons &amp; Sources to map this title.
            </p>
          ) : (
            <div className="space-y-1 divide-y divide-neutral-200 dark:divide-white/10">
              {candidates.map((cand) => {
                const key = makeIdMapKey(context.stremioId, cand.pluginId);
                const saved = idMappings.find((m) => m.key === key);
                const isSelected = saved?.providerRef === cand.providerRef;
                return (
                  <div
                    key={cand.pluginId}
                    className="py-3 flex items-center justify-between gap-3"
                  >
                    <div className="min-w-0 flex-1 space-y-0.5">
                      <p className="text-[12.5px] font-semibold truncate">{cand.pluginName}</p>
                      <p className="text-[11px] text-neutral-500 dark:text-neutral-400 font-mono truncate">
                        {cand.providerRef}
                      </p>
                      <p className="text-[10.5px] text-neutral-500 dark:text-neutral-400 tabular-nums">
                        Match {cand.score}/100 · {cand.reason}
                        {saved?.userOverride ? ' · Manual override' : ''}
                      </p>
                    </div>
                    <div className="flex items-center gap-1.5 shrink-0">
                      {saved?.userOverride && (
                        <button
                          type="button"
                          onClick={() => onResetOverride(key)}
                          className="min-h-[36px] px-2.5 rounded-lg border border-neutral-200 dark:border-white/15 text-[11px] font-medium hover:bg-neutral-100 dark:hover:bg-white/5"
                        >
                          Reset
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => handleSelectCandidate(cand)}
                        className={`min-h-[36px] px-3 rounded-lg text-[11.5px] font-semibold inline-flex items-center gap-1 transition-colors ${
                          isSelected
                            ? 'bg-emerald-600 text-white'
                            : 'bg-[#FF0033] hover:opacity-90 text-white'
                        }`}
                      >
                        {isSelected ? (
                          <>
                            <Check className="h-3.5 w-3.5" />
                            Pinned
                          </>
                        ) : (
                          'Pin match'
                        )}
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          <p className="text-[10.5px] text-neutral-500 dark:text-neutral-400 leading-snug pt-1 border-t border-neutral-200 dark:border-white/10">
            Web preview saves real title-to-provider ID mappings for inspection. Executing .cs3 scrapers to fetch live video streams requires the standalone Android app.
          </p>
        </div>
      </div>
    </div>
  );
}
