import { useMemo, useState } from 'react';
import {
  AlertTriangle,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  Code2,
  Loader2,
  Plus,
  RefreshCw,
  Search,
} from 'lucide-react';
import {
  buildVirtualBridgeManifest,
  classifyPluginBucket,
  getAllPlugins,
  getEnabledPlugins,
  pluginStatusLabel,
  redactRepoUrl,
  SUGGESTED_CLOUDSTREAM_REPOS,
  syncCloudstreamRepository,
} from '../lib/cloudstreamBridge';
import type { CloudstreamIdMapping, CloudstreamRepo } from '../types/cloudstream';
import type { InstalledAddon } from '../types/stremio';
import { fetchAddonManifest } from '../lib/stremioClient';

interface CloudstreamBridgePanelProps {
  repos: CloudstreamRepo[];
  onReposChange: (next: CloudstreamRepo[]) => void;
  idMappings: CloudstreamIdMapping[];
  onClearIdMappings: () => void;
  consentAccepted: boolean;
  onAcceptConsent: () => void;
  onNotify: (message: string) => void;
  onInstallStremioAddon?: (addon: InstalledAddon) => void;
  /** Controlled two-level view: null = repositories list, '' = downloaded/enabled, else repo.id */
  activeRepoView?: string | null;
  onActiveRepoViewChange?: (next: string | null) => void;
}

type PluginFilterBucket = 'all' | 'movie' | 'series' | 'anime' | 'live';

const FILTER_TABS: Array<{ id: PluginFilterBucket; label: string }> = [
  { id: 'all', label: 'All' },
  { id: 'movie', label: 'Movies' },
  { id: 'series', label: 'Series' },
  { id: 'anime', label: 'Anime' },
  { id: 'live', label: 'Live' },
];

export function CloudstreamBridgePanel({
  repos,
  onReposChange,
  idMappings,
  onClearIdMappings,
  consentAccepted,
  onAcceptConsent,
  onNotify,
  onInstallStremioAddon,
  activeRepoView,
  onActiveRepoViewChange,
}: CloudstreamBridgePanelProps) {
  const [internalRepoView, setInternalRepoView] = useState<string | null>(null);
  const currentView = activeRepoView !== undefined ? activeRepoView : internalRepoView;
  const setCurrentView = (next: string | null) => {
    if (onActiveRepoViewChange) onActiveRepoViewChange(next);
    else setInternalRepoView(next);
  };

  const [showAddForm, setShowAddForm] = useState(false);
  const [repoInput, setRepoInput] = useState('');
  const [syncingUrl, setSyncingUrl] = useState(false);
  const [refreshingAll, setRefreshingAll] = useState(false);
  const [repoError, setRepoError] = useState<string | null>(null);
  const [pluginQuery, setPluginQuery] = useState('');
  const [pluginBucket, setPluginBucket] = useState<PluginFilterBucket>('all');
  const [showManifest, setShowManifest] = useState(false);
  const [copiedManifest, setCopiedManifest] = useState(false);

  const allPlugins = useMemo(() => getAllPlugins(repos), [repos]);
  const enabledPlugins = useMemo(() => getEnabledPlugins(repos), [repos]);
  const virtualManifest = useMemo(() => buildVirtualBridgeManifest(repos), [repos]);

  const disabledCount = useMemo(
    () => allPlugins.filter((p) => !p.enabled && p.runtimeState === 'disabled').length,
    [allPlugins]
  );
  const notDownloadedCount = Math.max(0, allPlugins.length - enabledPlugins.length - disabledCount);
  const totalCount = allPlugins.length;
  const downloadedPct = totalCount ? (enabledPlugins.length / totalCount) * 100 : 0;
  const disabledPct = totalCount ? (disabledCount / totalCount) * 100 : 0;

  const activeRepo = useMemo(
    () => (currentView && currentView !== '' ? repos.find((r) => r.id === currentView) ?? null : null),
    [currentView, repos]
  );

  const filteredPlugins = useMemo(() => {
    const q = pluginQuery.trim().toLowerCase();
    return allPlugins.filter((plugin) => {
      if (currentView === '') {
        if (!plugin.enabled) return false;
      } else if (currentView) {
        if (plugin.repoId !== currentView) return false;
      }
      if (pluginBucket !== 'all' && classifyPluginBucket(plugin.tvTypes) !== pluginBucket) {
        return false;
      }
      if (!q) return true;
      return (
        plugin.name.toLowerCase().includes(q) ||
        plugin.internalName.toLowerCase().includes(q) ||
        (plugin.description || '').toLowerCase().includes(q) ||
        (plugin.language || '').toLowerCase().includes(q) ||
        plugin.repoName.toLowerCase().includes(q)
      );
    });
  }, [allPlugins, currentView, pluginBucket, pluginQuery]);

  const importRepoOrBridgeUrl = async (rawUrl: string) => {
    if (!consentAccepted) {
      setRepoError('Accept the third-party repository notice before importing a repo.');
      return;
    }
    setRepoError(null);
    setSyncingUrl(true);
    try {
      const normalizedKey = rawUrl.trim();
      const looksLikeManifest =
        /^stremio:\/\//i.test(normalizedKey) || /\/manifest\.json(\?.*)?$/i.test(normalizedKey);
      if (looksLikeManifest && onInstallStremioAddon) {
        const installed = await fetchAddonManifest(normalizedKey);
        onInstallStremioAddon(installed);
        setRepoInput('');
        setShowAddForm(false);
        onNotify(`Installed ${installed.manifest.name} as a live bridge addon`);
        return;
      }
      const existing = repos.find((r) => r.repoUrl === normalizedKey);
      try {
        const synced = await syncCloudstreamRepository(normalizedKey, existing);
        const next = repos.some((r) => r.id === synced.id)
          ? repos.map((r) => (r.id === synced.id ? synced : r))
          : [...repos, synced];
        onReposChange(next);
        setRepoInput('');
        setShowAddForm(false);
        onNotify(`Synced ${synced.name} (${synced.plugins.length} plugins)`);
      } catch (repoErr) {
        if (onInstallStremioAddon) {
          try {
            const installed = await fetchAddonManifest(normalizedKey);
            onInstallStremioAddon(installed);
            setRepoInput('');
            setShowAddForm(false);
            onNotify(`Connected bridge addon: ${installed.manifest.name}`);
            return;
          } catch {
            // Fall through to helpful error
          }
        }
        if (/cncverse\.dpdns\.org/i.test(normalizedKey)) {
          throw new Error(
            'cncverse.dpdns.org requires a profile-specific manifest URL. Use the one-click CNC Repo below or paste your profile manifest link.'
          );
        }
        throw repoErr;
      }
    } catch (err) {
      setRepoError(err instanceof Error ? err.message : 'Could not load repository.');
    } finally {
      setSyncingUrl(false);
    }
  };

  const handleAddRepo = async (e: React.FormEvent) => {
    e.preventDefault();
    await importRepoOrBridgeUrl(repoInput);
  };

  const handleRefreshAll = async () => {
    if (repos.length === 0 || refreshingAll) return;
    setRepoError(null);
    setRefreshingAll(true);
    try {
      const updated: CloudstreamRepo[] = [];
      for (const repo of repos) {
        try {
          updated.push(await syncCloudstreamRepository(repo.repoUrl, repo));
        } catch (err) {
          const msg = err instanceof Error ? err.message : 'Refresh failed.';
          updated.push({ ...repo, lastError: msg });
        }
      }
      onReposChange(updated);
      onNotify('Repositories refreshed');
    } finally {
      setRefreshingAll(false);
    }
  };

  const handleRemoveRepo = (repoId: string) => {
    const target = repos.find((r) => r.id === repoId);
    onReposChange(repos.filter((r) => r.id !== repoId));
    if (currentView === repoId) setCurrentView(null);
    if (target) onNotify(`Deleted ${target.name}`);
  };

  const handleTogglePlugin = (repoId: string, pluginId: string) => {
    onReposChange(
      repos.map((repo) => {
        if (repo.id !== repoId) return repo;
        return {
          ...repo,
          plugins: repo.plugins.map((plugin) => {
            if (plugin.pluginId !== pluginId) return plugin;
            const nextEnabled = !plugin.enabled;
            return {
              ...plugin,
              enabled: nextEnabled,
              runtimeState: nextEnabled ? 'android-only' : 'disabled',
            };
          }),
        };
      })
    );
  };

  if (!consentAccepted) {
    return (
      <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 space-y-3 m3-card">
        <p className="text-[15px] font-bold">Before you start</p>
        <div className="flex items-start gap-2.5 text-[12px] text-[var(--yt-muted)] leading-relaxed">
          <AlertTriangle className="h-4 w-4 text-amber-400 shrink-0 mt-0.5" />
          <span>
            CloudStream extensions are third-party code. They run inside this app and can read its data. Only add repositories you trust.
          </span>
        </div>
        <button
          type="button"
          onClick={onAcceptConsent}
          className="w-full h-11 rounded-full bg-[var(--yt-accent)] hover:opacity-95 text-white text-[13px] font-bold transition-opacity"
        >
          I understand, continue
        </button>
      </div>
    );
  }

  // Level 2: Repository extensions or downloaded/enabled view
  if (currentView !== null) {
    return (
      <div className="space-y-3 pt-1">
        {currentView !== '' && !activeRepo ? (
          <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 text-center text-[12px] text-[var(--yt-muted)]">
            Repository not found.
          </div>
        ) : (
          <>
            <div className="relative">
              <Search className="h-4 w-4 text-[var(--yt-muted)] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
              <input
                type="search"
                value={pluginQuery}
                onChange={(e) => setPluginQuery(e.target.value)}
                placeholder="Search extensions"
                className="w-full h-[41px] pl-9 pr-3 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/80 text-[12.5px] outline-none focus:border-[var(--yt-accent)]"
              />
            </div>

            {filteredPlugins.length > 0 || pluginBucket !== 'all' ? (
              <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
                {FILTER_TABS.map((tab) => {
                  const active = pluginBucket === tab.id;
                  return (
                    <button
                      key={tab.id}
                      type="button"
                      onClick={() => setPluginBucket(tab.id)}
                      className="px-3 py-1.5 rounded-full text-[11px] font-bold whitespace-nowrap shrink-0 border transition-colors"
                      style={
                        active
                          ? {
                              background: 'var(--yt-accent)',
                              borderColor: 'rgba(255,255,255,0.22)',
                              color: '#fff',
                            }
                          : {
                              background: 'color-mix(in srgb, var(--yt-bg) 75%, transparent)',
                              borderColor: 'var(--yt-border)',
                              color: 'var(--yt-muted)',
                            }
                      }
                    >
                      {tab.label}
                    </button>
                  );
                })}
              </div>
            ) : null}

            {filteredPlugins.length === 0 ? (
              <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 text-center text-[12px] text-[var(--yt-muted)]">
                {currentView === ''
                  ? 'Nothing enabled yet.'
                  : 'No extensions match your search.'}
              </div>
            ) : (
              <div className="space-y-2.5">
                {filteredPlugins.slice(0, 80).map((plugin) => (
                  <section
                    key={plugin.pluginId}
                    className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 flex items-start justify-between gap-3"
                  >
                    <div className="flex items-start gap-2.5 min-w-0 flex-1">
                      <div
                        className="w-11 h-11 rounded-[13px] shrink-0 flex items-center justify-center text-[16px] font-extrabold text-white border border-white/15"
                        style={{
                          background:
                            'linear-gradient(145deg, color-mix(in srgb, var(--yt-accent) 45%, #1e293b), color-mix(in srgb, var(--yt-accent) 18%, #0f172a))',
                        }}
                      >
                        {plugin.name.slice(0, 1).toUpperCase()}
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-1.5 flex-wrap">
                          <span className="text-[13.5px] font-bold truncate">{plugin.name}</span>
                          <span className="text-[10px] font-bold text-[var(--yt-muted)] bg-[var(--yt-bg)]/80 border border-[var(--yt-border)] px-1.5 py-0.5 rounded-full tabular-nums">
                            v{plugin.version}
                          </span>
                        </div>
                        <p className="text-[11px] text-[var(--yt-muted)] line-clamp-2 mt-0.5 leading-snug">
                          {plugin.description || `${plugin.tvTypes.slice(0, 2).join(' · ') || 'Provider'} · ${plugin.language || 'multi'} · ${pluginStatusLabel(plugin.status)}`}
                        </p>
                      </div>
                    </div>
                    <div className="flex flex-col items-end gap-1.5 shrink-0">
                      <button
                        type="button"
                        role="switch"
                        aria-checked={plugin.enabled}
                        aria-label={`Toggle ${plugin.name}`}
                        onClick={() => handleTogglePlugin(plugin.repoId, plugin.pluginId)}
                        className="w-[42px] h-[24px] rounded-full relative transition-colors border"
                        style={
                          plugin.enabled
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
                            plugin.enabled
                              ? 'translate-x-[20px] bg-white'
                              : 'translate-x-[2px] bg-neutral-300'
                          }`}
                        />
                      </button>
                      <span
                        className="text-[10px] font-semibold"
                        style={{
                          color: plugin.enabled ? '#6ee7b7' : 'var(--yt-muted)',
                        }}
                      >
                        {plugin.enabled ? 'Enabled' : 'Disabled'}
                      </span>
                    </div>
                  </section>
                ))}
              </div>
            )}
          </>
        )}
      </div>
    );
  }

  // Level 1: Repositories list + Overview card
  return (
    <div className="space-y-3 pt-1">
      {/* Section Header */}
      <div className="flex items-center justify-between px-1">
        <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
          Repositories
        </span>
        <span
          className="text-[10.5px] font-bold px-2 py-0.5 rounded-full border tabular-nums"
          style={{
            background: 'color-mix(in srgb, var(--yt-accent) 20%, transparent)',
            borderColor: 'color-mix(in srgb, var(--yt-accent) 38%, transparent)',
            color: 'color-mix(in srgb, var(--yt-accent) 52%, white)',
          }}
        >
          {repos.length}
        </span>
      </div>

      {repos.length === 0 ? (
        <div className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-4 text-[12px] text-[var(--yt-muted)] leading-relaxed">
          No sites are installed by default. Add a repository, then download extensions from it.
        </div>
      ) : (
        <div className="space-y-2.5">
          {repos.map((repo) => (
            <div
              key={repo.id}
              role="button"
              tabIndex={0}
              onClick={() => {
                setPluginQuery('');
                setPluginBucket('all');
                setCurrentView(repo.id);
              }}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  e.preventDefault();
                  setPluginQuery('');
                  setPluginBucket('all');
                  setCurrentView(repo.id);
                }
              }}
              className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 flex items-center justify-between gap-2.5 cursor-pointer hover:border-[var(--yt-accent)]/40 transition-colors"
            >
              <div className="flex items-center gap-2.5 min-w-0">
                <div
                  className="w-[42px] h-[42px] rounded-[13px] shrink-0 flex items-center justify-center text-[16px] font-extrabold text-white border border-white/15"
                  style={{
                    background:
                      'linear-gradient(145deg, color-mix(in srgb, var(--yt-accent) 42%, transparent), rgba(56,189,248,0.22))',
                  }}
                >
                  {repo.name.slice(0, 1).toUpperCase()}
                </div>
                <div className="min-w-0">
                  <p className="text-[13.5px] font-bold truncate">{repo.name}</p>
                  <p className="text-[10px] font-mono text-[var(--yt-muted)] truncate mt-0.5">
                    {redactRepoUrl(repo.repoUrl)}
                  </p>
                </div>
              </div>
              <div className="flex items-center gap-1.5 shrink-0" onClick={(e) => e.stopPropagation()}>
                <button
                  type="button"
                  onClick={() => handleRemoveRepo(repo.id)}
                  className="h-[30px] px-2.5 rounded-full text-[11px] font-semibold border border-[#f87171]/35 bg-[#f87171]/10 text-[#fca5a5] hover:bg-[#f87171]/20 transition-colors"
                >
                  Delete
                </button>
                <ChevronRight className="h-4 w-4 text-[var(--yt-muted)]" />
              </div>
            </div>
          ))}
        </div>
      )}

      {showAddForm ? (
        <form
          onSubmit={handleAddRepo}
          className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 space-y-2.5"
        >
          <input
            type="url"
            value={repoInput}
            onChange={(e) => setRepoInput(e.target.value)}
            placeholder="repo.json, plugins.json, or CNCVerse URL"
            disabled={syncingUrl}
            className="w-full h-[40px] px-3 rounded-[13px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/80 text-[12px] font-mono outline-none focus:border-[var(--yt-accent)] disabled:opacity-60"
          />
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setShowAddForm(false)}
              className="flex-1 h-[40px] rounded-full border border-[var(--yt-border)] bg-white/5 text-[12.5px] font-semibold"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={syncingUrl || !repoInput.trim()}
              className="flex-1 h-[40px] rounded-full bg-[var(--yt-accent)] text-white text-[12.5px] font-bold flex items-center justify-center gap-1.5 disabled:opacity-55"
            >
              {syncingUrl && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              Add
            </button>
          </div>
          {SUGGESTED_CLOUDSTREAM_REPOS.filter((s) => !repos.some((r) => r.repoUrl === s.url)).map(
            (preset) => (
              <button
                key={preset.url}
                type="button"
                disabled={syncingUrl}
                onClick={() => importRepoOrBridgeUrl(preset.url)}
                className="w-full px-3 py-2 rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-bg)]/60 hover:bg-[var(--yt-surface-2)] text-left transition-colors disabled:opacity-55"
              >
                <p className="text-[11.5px] font-semibold">Quick add · {preset.name}</p>
                <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5">
                  {preset.role}
                </p>
              </button>
            )
          )}
        </form>
      ) : (
        <button
          type="button"
          onClick={() => setShowAddForm(true)}
          className="w-full h-[44px] rounded-full bg-[var(--yt-accent)] hover:opacity-95 text-white text-[13px] font-bold flex items-center justify-center gap-1.5 shadow-lg transition-opacity"
        >
          <Plus className="h-4 w-4" />
          Add repository
        </button>
      )}

      {repos.length > 0 && (
        <button
          type="button"
          onClick={handleRefreshAll}
          disabled={refreshingAll}
          className="w-full h-[41px] rounded-full text-[13px] font-semibold flex items-center justify-center gap-1.5 border transition-colors disabled:opacity-60"
          style={{
            background: 'color-mix(in srgb, var(--yt-accent) 16%, transparent)',
            borderColor: 'color-mix(in srgb, var(--yt-accent) 38%, transparent)',
            color: 'color-mix(in srgb, var(--yt-accent) 52%, white)',
          }}
        >
          <RefreshCw className={`h-3.5 w-3.5 ${refreshingAll ? 'animate-spin' : ''}`} />
          {refreshingAll ? 'Refreshing…' : 'Refresh repositories'}
        </button>
      )}

      {repoError && (
        <div className="p-2.5 rounded-[12px] border border-[#F87171]/45 bg-[#F87171]/15 text-[#FCA5A5] text-[11px] flex items-start gap-2">
          <span className="flex-1">{repoError}</span>
          <button
            type="button"
            onClick={() => setRepoError(null)}
            aria-label="Dismiss repository error"
            className="text-[14px] leading-none shrink-0"
          >
            ×
          </button>
        </div>
      )}

      {/* Overview Card */}
      <div className="flex items-center justify-between px-1 pt-1">
        <span className="text-[11px] font-bold tracking-[0.06em] uppercase text-[var(--yt-muted)]">
          Overview
        </span>
      </div>
      <section className="rounded-[20px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3.5 space-y-3">
        <div className="flex items-center justify-between">
          <span className="text-[15px] font-bold">Extensions</span>
          <span className="text-[11px] font-bold text-[var(--yt-muted)] tabular-nums">
            {totalCount} total
          </span>
        </div>

        <div className="h-[9px] rounded-full bg-black/35 border border-white/5 overflow-hidden flex">
          <div
            className="h-full transition-all duration-300"
            style={{ width: `${downloadedPct}%`, background: 'var(--yt-accent)' }}
          />
          <div
            className="h-full transition-all duration-300"
            style={{ width: `${disabledPct}%`, background: '#fbbf24' }}
          />
        </div>

        <div className="grid grid-cols-3 gap-2">
          <div className="rounded-[12px] border border-white/5 bg-black/25 px-2.5 py-2">
            <div className="text-[15px] font-extrabold tabular-nums flex items-center gap-1.5">
              <span className="w-[7px] h-[7px] rounded-full bg-[var(--yt-accent)] shrink-0" />
              {enabledPlugins.length}
            </div>
            <div className="text-[10px] text-[var(--yt-muted)] mt-0.5 truncate">Downloaded</div>
          </div>
          <div className="rounded-[12px] border border-white/5 bg-black/25 px-2.5 py-2">
            <div className="text-[15px] font-extrabold tabular-nums flex items-center gap-1.5">
              <span className="w-[7px] h-[7px] rounded-full bg-amber-400 shrink-0" />
              {disabledCount}
            </div>
            <div className="text-[10px] text-[var(--yt-muted)] mt-0.5 truncate">Disabled</div>
          </div>
          <div className="rounded-[12px] border border-white/5 bg-black/25 px-2.5 py-2">
            <div className="text-[15px] font-extrabold tabular-nums flex items-center gap-1.5">
              <span className="w-[7px] h-[7px] rounded-full bg-neutral-500 shrink-0" />
              {notDownloadedCount}
            </div>
            <div className="text-[10px] text-[var(--yt-muted)] mt-0.5 truncate">Not downloaded</div>
          </div>
        </div>

        <button
          type="button"
          onClick={() => {
            setPluginQuery('');
            setPluginBucket('all');
            setCurrentView('');
          }}
          className="w-full h-[38px] rounded-[12px] px-3 text-[12.5px] font-bold flex items-center justify-between border transition-colors"
          style={{
            background: 'color-mix(in srgb, var(--yt-accent) 16%, transparent)',
            borderColor: 'color-mix(in srgb, var(--yt-accent) 36%, transparent)',
            color: 'color-mix(in srgb, var(--yt-accent) 52%, white)',
          }}
        >
          <span>View downloaded</span>
          <ChevronRight className="h-4 w-4" />
        </button>
      </section>

      {/* Collapsible Virtual manifest inspector */}
      <div className="rounded-[16px] border border-[var(--yt-border)] bg-[var(--yt-surface)] overflow-hidden">
        <button
          type="button"
          onClick={() => setShowManifest((v) => !v)}
          className="w-full min-h-[42px] px-3 py-2 flex items-center justify-between gap-2 text-left text-[11.5px] font-semibold"
        >
          <span className="inline-flex items-center gap-1.5">
            <Code2 className="h-3.5 w-3.5 text-[var(--yt-muted)]" />
            Virtual manifest & ID map
          </span>
          {showManifest ? (
            <ChevronUp className="h-4 w-4 text-[var(--yt-muted)]" />
          ) : (
            <ChevronDown className="h-4 w-4 text-[var(--yt-muted)]" />
          )}
        </button>

        {showManifest && (
          <div className="px-3 pb-3 space-y-2.5 border-t border-[var(--yt-border)] pt-2.5">
            <div className="flex items-center justify-between gap-2 text-[11px] text-[var(--yt-muted)]">
              <span className="tabular-nums">
                {virtualManifest.catalogs?.length ?? 0} catalogs · {idMappings.length} cached ID
                {idMappings.length === 1 ? '' : 's'}
              </span>
              <div className="flex items-center gap-3 shrink-0">
                <button
                  type="button"
                  onClick={() => {
                    navigator.clipboard
                      ?.writeText(JSON.stringify(virtualManifest, null, 2))
                      .catch(() => {});
                    setCopiedManifest(true);
                    window.setTimeout(() => setCopiedManifest(false), 1600);
                  }}
                  className="text-[11px] font-semibold text-[var(--yt-text)] hover:underline whitespace-nowrap"
                >
                  {copiedManifest ? 'Copied JSON' : 'Copy JSON'}
                </button>
                {idMappings.length > 0 && (
                  <button
                    type="button"
                    onClick={onClearIdMappings}
                    className="text-[11px] font-semibold text-red-400 hover:underline whitespace-nowrap"
                  >
                    Clear map
                  </button>
                )}
              </div>
            </div>
            <pre className="p-2.5 rounded-lg bg-[var(--yt-bg)] border border-[var(--yt-border)] text-[10px] font-mono leading-relaxed max-h-[160px] overflow-auto">
              {JSON.stringify(virtualManifest, null, 2)}
            </pre>
          </div>
        )}
      </div>
    </div>
  );
}
