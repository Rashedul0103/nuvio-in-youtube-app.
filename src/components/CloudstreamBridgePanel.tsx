import { useMemo, useState } from 'react';
import {
  AlertTriangle,
  ChevronDown,
  ChevronUp,
  Code2,
  Loader2,
  RefreshCw,
  Search,
  Trash2,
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
}: CloudstreamBridgePanelProps) {
  const [repoInput, setRepoInput] = useState('');
  const [syncingUrl, setSyncingUrl] = useState(false);
  const [refreshingId, setRefreshingId] = useState<string | null>(null);
  const [repoError, setRepoError] = useState<string | null>(null);
  const [pluginQuery, setPluginQuery] = useState('');
  const [pluginBucket, setPluginBucket] = useState<PluginFilterBucket>('all');
  const [showManifest, setShowManifest] = useState(false);
  const [expandedRepoId, setExpandedRepoId] = useState<string | null>(null);
  const [copiedManifest, setCopiedManifest] = useState(false);

  const allPlugins = useMemo(() => getAllPlugins(repos), [repos]);
  const enabledPlugins = useMemo(() => getEnabledPlugins(repos), [repos]);
  const virtualManifest = useMemo(() => buildVirtualBridgeManifest(repos), [repos]);

  const filteredPlugins = useMemo(() => {
    const q = pluginQuery.trim().toLowerCase();
    return allPlugins.filter((plugin) => {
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
  }, [allPlugins, pluginBucket, pluginQuery]);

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
        setExpandedRepoId(synced.id);
        onNotify(`Synced ${synced.name} (${synced.plugins.length} plugins)`);
      } catch (repoErr) {
        if (onInstallStremioAddon) {
          try {
            const installed = await fetchAddonManifest(normalizedKey);
            onInstallStremioAddon(installed);
            setRepoInput('');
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

  const handleRefreshRepo = async (repo: CloudstreamRepo) => {
    setRepoError(null);
    setRefreshingId(repo.id);
    try {
      const synced = await syncCloudstreamRepository(repo.repoUrl, repo);
      onReposChange(repos.map((r) => (r.id === repo.id ? synced : r)));
      onNotify(`Refreshed ${synced.name} (${synced.plugins.length} plugins)`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Refresh failed.';
      onReposChange(repos.map((r) => (r.id === repo.id ? { ...r, lastError: msg } : r)));
      setRepoError(msg);
    } finally {
      setRefreshingId(null);
    }
  };

  const handleToggleRepo = (repoId: string) => {
    onReposChange(repos.map((r) => (r.id === repoId ? { ...r, enabled: !r.enabled } : r)));
  };

  const handleRemoveRepo = (repoId: string) => {
    const target = repos.find((r) => r.id === repoId);
    onReposChange(repos.filter((r) => r.id !== repoId));
    if (target) onNotify(`Removed ${target.name}`);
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

  return (
    <div className="space-y-2.5 pt-2">
      <div className="flex items-baseline justify-between gap-2 px-0.5">
        <p className="text-[11px] font-semibold text-[var(--yt-muted)] tracking-wide">
          Cloudstream Bridge
        </p>
        <p className="text-[10.5px] text-[var(--yt-muted)] tabular-nums">
          {enabledPlugins.length} enabled · {idMappings.length} mapped
        </p>
      </div>

      {/* Addon-style bridge overview card */}
      <div className="rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 space-y-2.5 m3-card">
        <p className="text-[11.5px] text-[var(--yt-muted)] leading-snug">
          Embedded CNCVerse-style bridge. Imports Cloudstream repositories and exposes enabled extensions as a single Stremio-style addon using title search and ID mapping.
        </p>

        {!consentAccepted ? (
          <div className="pt-1 space-y-2 border-t border-[var(--yt-border)]">
            <div className="flex items-start gap-2 text-[11px] text-amber-700 dark:text-amber-300 leading-snug">
              <AlertTriangle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
              <span>
                Third-party Cloudstream repositories supply external code packages (.cs3) executed only inside the Android app. The web preview parses manifests and tests title mapping without executing bytecode.
              </span>
            </div>
            <button
              type="button"
              onClick={onAcceptConsent}
              className="w-full min-h-[44px] rounded-[10px] bg-[var(--yt-accent)] hover:opacity-90 text-white text-[12px] font-semibold transition-opacity"
            >
              Understand and enable bridge
            </button>
          </div>
        ) : (
          <form onSubmit={handleAddRepo} className="space-y-2 pt-0.5">
            <input
              type="url"
              value={repoInput}
              onChange={(e) => setRepoInput(e.target.value)}
              placeholder="repo.json, plugins.json, or CNCVerse URL"
              disabled={syncingUrl}
              className="w-full min-h-[40px] px-3 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[12px] font-mono outline-none focus:border-[var(--yt-accent)] disabled:opacity-60"
            />
            <button
              type="submit"
              disabled={syncingUrl || !repoInput.trim()}
              className="w-full min-h-[44px] rounded-[10px] bg-[var(--yt-accent)] hover:opacity-90 text-white text-[12.5px] font-semibold flex items-center justify-center gap-2 disabled:opacity-55 transition-opacity"
            >
              {syncingUrl ? (
                <>
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  Syncing repository...
                </>
              ) : (
                'Add Cloudstream repository'
              )}
            </button>
            {SUGGESTED_CLOUDSTREAM_REPOS.filter((s) => !repos.some((r) => r.repoUrl === s.url)).map(
              (preset) => (
                <button
                  key={preset.url}
                  type="button"
                  disabled={syncingUrl}
                  onClick={() => importRepoOrBridgeUrl(preset.url)}
                  className="w-full min-h-[40px] px-3 py-2 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] hover:bg-[var(--yt-surface-2)] text-left transition-colors disabled:opacity-55"
                >
                  <p className="text-[11.5px] font-semibold">Quick add · {preset.name}</p>
                  <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5">
                    {preset.role}
                  </p>
                </button>
              )
            )}
          </form>
        )}

        {repoError && (
          <div className="p-2.5 rounded-[10px] border border-[#F87171]/45 bg-[#F87171]/15 text-red-700 dark:text-[#FCA5A5] text-[11px] flex items-start gap-2">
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
      </div>

      {/* Connected repositories */}
      {repos.length > 0 && (
        <div className="rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] divide-y divide-[var(--yt-border)] m3-card overflow-hidden">
          {repos.map((repo) => {
            const repoEnabledCount = repo.plugins.filter((p) => p.enabled).length;
            const isExpanded = expandedRepoId === repo.id;
            return (
              <div key={repo.id} className={repo.enabled ? '' : 'opacity-65'}>
                <div className="px-3 py-2.5 flex items-center justify-between gap-2 min-h-[56px]">
                  <button
                    type="button"
                    onClick={() => setExpandedRepoId(isExpanded ? null : repo.id)}
                    className="min-w-0 flex-1 text-left"
                  >
                    <p className="text-[12.5px] font-semibold truncate">{repo.name}</p>
                    <p className="text-[10.5px] text-[var(--yt-muted)] truncate tabular-nums mt-0.5">
                      {repoEnabledCount}/{repo.plugins.length} on · {redactRepoUrl(repo.repoUrl)}
                    </p>
                  </button>
                  <div className="flex items-center gap-1 shrink-0">
                    <button
                      type="button"
                      onClick={() => handleRefreshRepo(repo)}
                      disabled={refreshingId === repo.id}
                      aria-label={`Refresh ${repo.name}`}
                      className="min-h-[36px] min-w-[36px] rounded-lg flex items-center justify-center hover:bg-[var(--yt-surface-2)] disabled:opacity-50"
                    >
                      <RefreshCw
                        className={`h-3.5 w-3.5 ${refreshingId === repo.id ? 'animate-spin' : ''}`}
                      />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleToggleRepo(repo.id)}
                      aria-label={`${repo.enabled ? 'Pause' : 'Enable'} ${repo.name}`}
                      className={`h-6 w-10 rounded-full relative transition-colors m3-switch ${
                        repo.enabled ? 'bg-[var(--yt-accent)]' : 'bg-[var(--yt-surface-2)] border border-[var(--yt-border)]'
                      }`}
                    >
                      <span
                        className={`block h-4 w-4 rounded-full bg-white shadow transition-transform absolute top-1 left-1 m3-switch-thumb ${
                          repo.enabled ? 'translate-x-4 m3-switch-thumb-on' : ''
                        }`}
                      />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleRemoveRepo(repo.id)}
                      aria-label={`Remove ${repo.name}`}
                      className="min-h-[36px] min-w-[36px] rounded-lg flex items-center justify-center text-red-500 hover:bg-red-500/10"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>
                {isExpanded && (repo.description || repo.lastError) && (
                  <div className="px-3 pb-2.5 text-[11px] text-[var(--yt-muted)] space-y-1">
                    {repo.description && <p className="leading-snug">{repo.description}</p>}
                    {repo.lastError && (
                      <p className="text-amber-700 dark:text-amber-300 leading-snug">{repo.lastError}</p>
                    )}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {/* Plugin directory & toggle list */}
      {allPlugins.length > 0 && (
        <div className="rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] p-3 space-y-2.5 m3-card">
          <div className="relative">
            <Search className="h-3.5 w-3.5 text-[var(--yt-muted)] absolute left-2.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={pluginQuery}
              onChange={(e) => setPluginQuery(e.target.value)}
              placeholder="Filter extensions by name or language..."
              className="w-full min-h-[38px] pl-8 pr-3 rounded-[10px] border border-[var(--yt-border)] bg-[var(--yt-bg)] text-[12px] outline-none focus:border-[var(--yt-accent)]"
            />
          </div>

          <div className="flex items-center gap-1 overflow-x-auto no-scrollbar">
            {FILTER_TABS.map((tab) => {
              const active = pluginBucket === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setPluginBucket(tab.id)}
                  className={`px-2.5 py-1.5 rounded-lg text-[11px] font-medium whitespace-nowrap shrink-0 transition-colors m3-seg ${
                    active
                      ? 'bg-[var(--yt-accent)] text-white'
                      : 'bg-[var(--yt-bg)] text-[var(--yt-muted)] border border-[var(--yt-border)] m3-seg-inactive'
                  }`}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>

          {filteredPlugins.length === 0 ? (
            <p className="text-[11.5px] text-[var(--yt-muted)] py-2">
              No extensions match the current filter.
            </p>
          ) : (
            <div className="divide-y divide-[var(--yt-border)] max-h-[280px] overflow-y-auto no-scrollbar">
              {filteredPlugins.slice(0, 80).map((plugin) => (
                <div
                  key={plugin.pluginId}
                  className={`py-2.5 flex items-center justify-between gap-2.5 min-h-[52px] ${
                    plugin.enabled ? '' : 'opacity-70'
                  }`}
                >
                  <div className="min-w-0 flex-1">
                    <p className="text-[12px] font-semibold truncate">{plugin.name}</p>
                    <p className="text-[10.5px] text-[var(--yt-muted)] truncate mt-0.5 tabular-nums">
                      {plugin.tvTypes.slice(0, 2).join('/')} · {plugin.language || 'multi'} · v
                      {plugin.version} · {pluginStatusLabel(plugin.status)}
                    </p>
                    {plugin.enabled && (
                      <p className="text-[10px] text-amber-700 dark:text-amber-300 mt-0.5">
                        Mapped in preview · .cs3 runs on Android
                      </p>
                    )}
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={plugin.enabled}
                    aria-label={`Enable ${plugin.name}`}
                    onClick={() => handleTogglePlugin(plugin.repoId, plugin.pluginId)}
                    className={`h-6 w-10 rounded-full relative transition-colors shrink-0 m3-switch ${
                      plugin.enabled
                        ? 'bg-[var(--yt-accent)]'
                        : 'bg-[var(--yt-surface-2)] border border-[var(--yt-border)]'
                    }`}
                  >
                    <span
                      className={`block h-4 w-4 rounded-full bg-white shadow transition-transform absolute top-1 left-1 m3-switch-thumb ${
                        plugin.enabled ? 'translate-x-4 m3-switch-thumb-on' : ''
                      }`}
                    />
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Virtual manifest inspector & ID map cache */}
      <div className="rounded-[12px] border border-[var(--yt-border)] bg-[var(--yt-surface)] overflow-hidden m3-card">
        <button
          type="button"
          onClick={() => setShowManifest((v) => !v)}
          className="w-full min-h-[44px] px-3 py-2 flex items-center justify-between gap-2 text-left text-[11.5px] font-semibold"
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
                    className="text-[11px] font-semibold text-red-500 hover:underline whitespace-nowrap"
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
