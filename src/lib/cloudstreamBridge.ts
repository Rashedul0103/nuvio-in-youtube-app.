import type {
  CloudstreamIdMapping,
  CloudstreamMatchCandidate,
  CloudstreamPlugin,
  CloudstreamRepo,
  CloudstreamRepoSyncResponse,
  ResolvedTitleContext,
  SyntheticCsIdParts,
} from '../types/cloudstream';
import type {
  InstalledAddon,
  StremioCatalogDef,
  StremioManifest,
  StremioMetaDetail,
  StremioMetaPreview,
} from '../types/stremio';

export const VIRTUAL_BRIDGE_MANIFEST_URL = 'tubestream://cloudstream-bridge/manifest.json';
export const VIRTUAL_BRIDGE_BASE_URL = 'tubestream://cloudstream-bridge';
export const VIRTUAL_BRIDGE_ADDON_ID = 'app.tubestream.cloudstream.bridge';
export const SYNTHETIC_CS_PREFIX = 'cs:';

/** Default TTL for non-overridden automatic ID mappings (7 days). */
export const ID_MAP_TTL_MS = 7 * 24 * 60 * 60 * 1000;

/** Max stored mappings to keep client storage bounded. */
const MAX_ID_MAPPINGS = 300;

/** Safe short hash for deriving stable repo IDs without exposing URL tokens. */
export function stableShortHash(input: string): string {
  let h1 = 0x811c9dc5;
  let h2 = 0x9e3779b9;
  for (let i = 0; i < input.length; i += 1) {
    const c = input.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 0x01000193) >>> 0;
    h2 = Math.imul(h2 ^ (c + i), 0x85ebca6b) >>> 0;
  }
  return `${h1.toString(36)}${h2.toString(36)}`.slice(0, 10);
}

export function normalizeCloudstreamRepoUrl(input: string): string {
  const trimmed = input.trim();
  if (!trimmed) {
    throw new Error('Paste a Cloudstream repository URL (repo.json or plugins.json).');
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error('That does not look like a valid HTTP or HTTPS repository URL.');
  }
  if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
    throw new Error('Only HTTP and HTTPS repository links are supported.');
  }
  if (parsed.username || parsed.password) {
    throw new Error('Repository URLs cannot contain embedded credentials.');
  }
  return parsed.toString();
}

export function redactRepoUrl(rawUrl: string): string {
  try {
    const parsed = new URL(rawUrl);
    const segments = parsed.pathname.split('/').filter(Boolean).map((seg) => {
      if (seg.endsWith('.json')) return seg;
      if (seg.length > 24 || /[=|:%]/.test(seg) || /^[a-f0-9]{20,}$/i.test(seg)) {
        return `${seg.slice(0, 4)}••••`;
      }
      return seg;
    });
    return `${parsed.origin}/${segments.join('/')}${parsed.search ? '?••••' : ''}`;
  } catch {
    return '••••/repo.json';
  }
}

export function sanitizeSafeHttpUrl(raw?: string): string | undefined {
  if (!raw || typeof raw !== 'string') return undefined;
  const trimmed = raw.trim();
  if (!trimmed) return undefined;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol === 'https:' || parsed.protocol === 'http:') {
      return parsed.toString();
    }
  } catch {
    // Ignore invalid URL
  }
  return undefined;
}

export function isVirtualBridgeAddon(addon: Pick<InstalledAddon, 'manifestUrl'>): boolean {
  return addon.manifestUrl === VIRTUAL_BRIDGE_MANIFEST_URL;
}

export function isSyntheticCsId(id?: string): boolean {
  return typeof id === 'string' && id.startsWith(SYNTHETIC_CS_PREFIX);
}

function toBase64Url(value: string): string {
  const bytes = new TextEncoder().encode(value);
  let binary = '';
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function fromBase64Url(value: string): string {
  const padded = value.replace(/-/g, '+').replace(/_/g, '/');
  const padLen = (4 - (padded.length % 4)) % 4;
  const binary = atob(padded + '='.repeat(padLen));
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return new TextDecoder().decode(bytes);
}

/**
 * Encodes a Cloudstream-originated catalog entry into a synthetic Stremio ID:
 * cs:<repoId>:<internalName>:<base64url(providerRef)>
 */
export function buildSyntheticCsId(
  repoId: string,
  internalName: string,
  providerRef: string
): string {
  const safeRepo = encodeURIComponent(repoId);
  const safePlugin = encodeURIComponent(internalName);
  return `${SYNTHETIC_CS_PREFIX}${safeRepo}:${safePlugin}:${toBase64Url(providerRef)}`;
}

export function parseSyntheticCsId(id: string): SyntheticCsIdParts | null {
  if (!isSyntheticCsId(id)) return null;
  const rest = id.slice(SYNTHETIC_CS_PREFIX.length);
  const parts = rest.split(':');
  if (parts.length < 3) return null;
  try {
    const repoId = decodeURIComponent(parts[0]);
    const internalName = decodeURIComponent(parts[1]);
    const providerRef = fromBase64Url(parts.slice(2).join(':'));
    if (!repoId || !internalName || !providerRef) return null;
    return {
      repoId,
      pluginId: `${repoId}:${internalName}`,
      internalName,
      providerRef,
    };
  } catch {
    return null;
  }
}

/**
 * Strips punctuation, edition tags, and diacritics so Stremio titles match
 * Cloudstream site search indexes (following the CNCVerse title-search pattern).
 */
export function normalizeTitleForSearch(raw: string): string {
  return raw
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/&/g, ' and ')
    .replace(/\b(extended|unrated|director'?s?\s*cut|remastered|imax|uhd|4k|hdr|1080p|720p)\b/gi, ' ')
    .replace(/[:\-–—_./\\|()\[\]{}'"`!?,;]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .toLowerCase();
}

export function parseEpisodeVideoId(videoId: string): {
  baseId: string;
  season?: number;
  episode?: number;
} {
  const parts = videoId.split(':');
  if (parts.length >= 3 && parts[0].startsWith('tt')) {
    const s = Number.parseInt(parts[1], 10);
    const e = Number.parseInt(parts[2], 10);
    if (Number.isFinite(s) && Number.isFinite(e) && s >= 0 && e >= 0) {
      return { baseId: parts[0], season: s, episode: e };
    }
  }
  return { baseId: videoId };
}

export function buildSearchQueries(
  title: string,
  year?: string,
  type?: string,
  season?: number,
  episode?: number
): string[] {
  const cleanTitle = title.trim();
  const normalized = normalizeTitleForSearch(cleanTitle);
  const queries: string[] = [];
  const push = (q: string) => {
    const trimmed = q.trim();
    if (trimmed && !queries.includes(trimmed)) queries.push(trimmed);
  };
  if (cleanTitle) push(cleanTitle);
  if (normalized && normalized !== cleanTitle.toLowerCase()) push(normalized);
  if (year && cleanTitle) push(`${cleanTitle} ${year}`);
  if (type === 'series' && typeof season === 'number' && typeof episode === 'number') {
    const sPad = String(season).padStart(2, '0');
    const ePad = String(episode).padStart(2, '0');
    push(`${cleanTitle} S${sPad}E${ePad}`);
  }
  return queries;
}

export function buildResolvedTitleContext(
  videoId: string,
  type: string,
  meta?: Pick<StremioMetaDetail | StremioMetaPreview, 'name' | 'year' | 'releaseInfo' | 'addonName'> | null,
  fallbackTitle?: string,
  fallbackYear?: string
): ResolvedTitleContext {
  const parsedEp = parseEpisodeVideoId(videoId);
  const title = (meta?.name || fallbackTitle || parsedEp.baseId).trim();
  const rawYear = meta?.year ? String(meta.year) : meta?.releaseInfo || fallbackYear || '';
  const yearMatch = rawYear.match(/\d{4}/);
  const year = yearMatch ? yearMatch[0] : undefined;
  return {
    stremioId: parsedEp.baseId,
    type,
    title,
    year,
    season: parsedEp.season,
    episode: parsedEp.episode,
    searchQueries: buildSearchQueries(title, year, type, parsedEp.season, parsedEp.episode),
    sourceAddon: meta?.addonName,
  };
}

function tokenOverlapScore(target: string, candidate: string): number {
  const aTokens = normalizeTitleForSearch(target).split(' ').filter(Boolean);
  const bTokens = normalizeTitleForSearch(candidate).split(' ').filter(Boolean);
  if (aTokens.length === 0 || bTokens.length === 0) return 0;
  const bSet = new Set(bTokens);
  let hits = 0;
  for (const t of aTokens) {
    if (bSet.has(t)) hits += 1;
  }
  const precision = hits / bTokens.length;
  const recall = hits / aTokens.length;
  if (precision + recall === 0) return 0;
  return (2 * precision * recall) / (precision + recall);
}

/**
 * Scores how closely a Cloudstream search result matches a Stremio title/year/type.
 */
export function scoreTitleMatch(
  targetTitle: string,
  targetYear: string | undefined,
  targetType: string,
  candidateTitle: string,
  candidateYear: string | undefined,
  candidateType: string
): { score: number; reason: string } {
  const normTarget = normalizeTitleForSearch(targetTitle);
  const normCand = normalizeTitleForSearch(candidateTitle);
  if (!normTarget || !normCand) return { score: 0, reason: 'Empty title' };

  let score = 0;
  const reasons: string[] = [];

  if (normTarget === normCand) {
    score += 70;
    reasons.push('Exact title');
  } else {
    const f1 = tokenOverlapScore(normTarget, normCand);
    const titlePts = Math.round(f1 * 62);
    score += titlePts;
    if (normCand.includes(normTarget) || normTarget.includes(normCand)) {
      score = Math.max(score, 52);
      reasons.push('Substring match');
    } else if (f1 >= 0.6) {
      reasons.push('Close title match');
    } else if (f1 > 0) {
      reasons.push('Partial title');
    }
  }

  if (targetYear && candidateYear) {
    const ty = Number.parseInt(targetYear, 10);
    const cy = Number.parseInt(candidateYear, 10);
    if (Number.isFinite(ty) && Number.isFinite(cy)) {
      if (ty === cy) {
        score += 20;
        reasons.push('Exact year');
      } else if (Math.abs(ty - cy) === 1) {
        score += 10;
        reasons.push('Year ±1');
      } else {
        score -= 10;
        reasons.push('Year mismatch');
      }
    }
  } else {
    score += 5;
  }

  const normType = (t: string) => {
    const low = t.toLowerCase();
    if (low === 'tvseries' || low === 'series' || low === 'show' || low === 'anime') return 'series';
    if (low === 'movie' || low === 'film' || low === 'documentary') return 'movie';
    if (low === 'live' || low === 'tv') return 'live';
    return low;
  };
  if (normType(targetType) === normType(candidateType)) {
    score += 10;
    reasons.push('Type match');
  } else {
    score -= 8;
  }

  const clamped = Math.max(0, Math.min(100, score));
  return { score: clamped, reason: reasons.join(' · ') || 'Text similarity' };
}

export function makeIdMapKey(stremioId: string, pluginId: string): string {
  const baseId = parseEpisodeVideoId(stremioId).baseId;
  return `${baseId}::${pluginId}`;
}

export function pruneIdMappings(mappings: CloudstreamIdMapping[]): CloudstreamIdMapping[] {
  const now = Date.now();
  const valid = mappings.filter(
    (m) => m.userOverride || now - m.updatedAt <= ID_MAP_TTL_MS
  );
  valid.sort((a, b) => {
    if (a.userOverride !== b.userOverride) return a.userOverride ? -1 : 1;
    return b.updatedAt - a.updatedAt;
  });
  return valid.slice(0, MAX_ID_MAPPINGS);
}

export function upsertIdMapping(
  mappings: CloudstreamIdMapping[],
  entry: CloudstreamIdMapping
): CloudstreamIdMapping[] {
  const filtered = mappings.filter((m) => m.key !== entry.key);
  return pruneIdMappings([entry, ...filtered]);
}

export function mapPluginTvTypesToStremioTypes(tvTypes: string[]): string[] {
  const out = new Set<string>();
  for (const raw of tvTypes) {
    const t = raw.toLowerCase();
    if (t.includes('movie') || t.includes('doc')) out.add('movie');
    if (t.includes('series') || t.includes('tv') || t.includes('anime') || t.includes('drama')) {
      out.add('series');
    }
    if (t.includes('live') || t.includes('iptv') || t.includes('sport')) {
      out.add('tv');
    }
  }
  if (out.size === 0) {
    out.add('movie');
    out.add('series');
  }
  return Array.from(out);
}

export function getEnabledPlugins(repos: CloudstreamRepo[]): CloudstreamPlugin[] {
  const list: CloudstreamPlugin[] = [];
  for (const repo of repos) {
    if (!repo.enabled) continue;
    for (const plugin of repo.plugins) {
      if (plugin.enabled) list.push(plugin);
    }
  }
  return list;
}

export function getAllPlugins(repos: CloudstreamRepo[]): CloudstreamPlugin[] {
  const list: CloudstreamPlugin[] = [];
  for (const repo of repos) {
    for (const plugin of repo.plugins) {
      list.push(plugin);
    }
  }
  return list;
}

export function pluginStatusLabel(status?: number): string {
  if (status === 1) return 'Active';
  if (status === 2) return 'Slow';
  if (status === 3) return 'Beta';
  if (status === 0) return 'Down';
  return 'Unknown';
}

export function classifyPluginBucket(tvTypes: string[]): 'movie' | 'series' | 'anime' | 'live' | 'other' {
  const joined = tvTypes.join(' ').toLowerCase();
  if (joined.includes('live') || joined.includes('sport') || joined.includes('iptv')) return 'live';
  if (joined.includes('anime')) return 'anime';
  if (joined.includes('series') || joined.includes('tv') || joined.includes('drama')) return 'series';
  if (joined.includes('movie') || joined.includes('doc')) return 'movie';
  return 'other';
}

/**
 * Synthesizes a single virtual Stremio addon representing all enabled Cloudstream
 * repositories and extensions. Returns null when no plugins are enabled.
 */
export function buildVirtualBridgeManifest(repos: CloudstreamRepo[]): StremioManifest {
  const enabledPlugins = getEnabledPlugins(repos);
  const catalogs: StremioCatalogDef[] = [];
  const allTypes = new Set<string>(['movie', 'series']);

  for (const plugin of enabledPlugins) {
    const mappedTypes = mapPluginTvTypesToStremioTypes(plugin.tvTypes);
    for (const t of mappedTypes) allTypes.add(t);
    const primaryType = mappedTypes[0] ?? 'movie';
    catalogs.push({
      type: primaryType,
      id: `cs_${plugin.pluginId}`,
      name: `${plugin.name} · ${plugin.repoName}`,
      extra: [
        { name: 'search', isRequired: false },
        { name: 'skip', isRequired: false },
      ],
    });
  }

  return {
    id: VIRTUAL_BRIDGE_ADDON_ID,
    version: '1.0.0',
    name: 'Cloudstream Bridge',
    description:
      enabledPlugins.length > 0
        ? `Embedded CNCVerse-style bridge exposing ${enabledPlugins.length} enabled extension${
            enabledPlugins.length === 1 ? '' : 's'
          } via title search and ID mapping.`
        : 'Embedded Cloudstream bridge. Add a repository and enable extensions in Settings.',
    types: Array.from(allTypes),
    catalogs,
    idPrefixes: ['tt', SYNTHETIC_CS_PREFIX],
    resources: [
      { name: 'catalog', types: Array.from(allTypes) },
      { name: 'meta', types: Array.from(allTypes), idPrefixes: [SYNTHETIC_CS_PREFIX] },
      { name: 'stream', types: Array.from(allTypes), idPrefixes: ['tt', SYNTHETIC_CS_PREFIX] },
      { name: 'subtitles', types: Array.from(allTypes), idPrefixes: ['tt', SYNTHETIC_CS_PREFIX] },
    ],
  };
}

export function buildVirtualBridgeAddon(repos: CloudstreamRepo[]): InstalledAddon | null {
  const enabledPlugins = getEnabledPlugins(repos);
  if (enabledPlugins.length === 0) return null;
  return {
    manifestUrl: VIRTUAL_BRIDGE_MANIFEST_URL,
    baseUrl: VIRTUAL_BRIDGE_BASE_URL,
    manifest: buildVirtualBridgeManifest(repos),
    installedAt: 0,
    enabled: true,
  };
}

/**
 * Fetches and parses a real Cloudstream repo.json or plugins.json via the SSRF-protected backend proxy.
 */
export async function syncCloudstreamRepository(
  rawUrl: string,
  existingRepo?: CloudstreamRepo
): Promise<CloudstreamRepo> {
  const repoUrl = normalizeCloudstreamRepoUrl(rawUrl);
  const response = await fetch('/api/cloudstream/repo', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ url: repoUrl }),
  });
  const payload = await response.json().catch(() => ({ error: 'Invalid server response.' }));
  if (!response.ok) {
    throw new Error(payload?.error || `Repository sync failed (${response.status}).`);
  }
  const data = payload as CloudstreamRepoSyncResponse;
  const repoId = existingRepo?.id ?? stableShortHash(repoUrl);
  const existingToggleMap = new Map<string, boolean>();
  if (existingRepo) {
    for (const p of existingRepo.plugins) {
      existingToggleMap.set(p.internalName, p.enabled);
    }
  }

  const plugins: CloudstreamPlugin[] = (data.plugins ?? []).map((item) => {
    const pluginId = `${repoId}:${item.internalName}`;
    const enabled = existingToggleMap.get(item.internalName) ?? false;
    return {
      pluginId,
      repoId,
      repoName: data.repo.name,
      name: item.name,
      internalName: item.internalName,
      version: item.version,
      description: item.description,
      authors: Array.isArray(item.authors) ? item.authors : [],
      language: item.language,
      tvTypes: Array.isArray(item.tvTypes) && item.tvTypes.length > 0 ? item.tvTypes : ['Movie', 'TvSeries'],
      downloadUrl: sanitizeSafeHttpUrl(item.url),
      iconUrl: sanitizeSafeHttpUrl(item.iconUrl),
      status: typeof item.status === 'number' ? item.status : undefined,
      enabled,
      runtimeState: enabled ? 'android-only' : 'disabled',
      fileSize: typeof item.fileSize === 'number' ? item.fileSize : undefined,
    };
  });

  return {
    id: repoId,
    repoUrl,
    name: data.repo.name,
    description: data.repo.description,
    iconUrl: sanitizeSafeHttpUrl(data.repo.iconUrl),
    pluginLists: data.repo.pluginLists ?? [],
    enabled: existingRepo?.enabled ?? true,
    lastSyncedAt: Date.now(),
    lastError: data.warnings?.length ? data.warnings.join(' · ') : undefined,
    plugins,
  };
}

/**
 * Generates deterministic candidate preview matches for the Web Preview's Refine Match inspector
 * so users can test CNCVerse-style title normalization, scoring, and manual override persistence.
 * Explicitly labeled as mapping preview entries (never fabricated playable video streams).
 */
export function buildMappingTestCandidates(
  context: ResolvedTitleContext,
  plugins: CloudstreamPlugin[],
  customQuery?: string
): CloudstreamMatchCandidate[] {
  const effectiveQuery = (customQuery || context.title).trim();
  const normalized = normalizeTitleForSearch(effectiveQuery);
  const slug = normalized.replace(/\s+/g, '-') || 'item';
  return plugins.slice(0, 12).map((plugin) => {
    const pluginTypes = mapPluginTvTypesToStremioTypes(plugin.tvTypes);
    const matchedType = pluginTypes.includes(context.type) ? context.type : pluginTypes[0] ?? context.type;
    const providerRef = `/${plugin.internalName.toLowerCase()}/${slug}${context.year ? `-${context.year}` : ''}`;
    const scored = scoreTitleMatch(
      context.title,
      context.year,
      context.type,
      effectiveQuery,
      context.year,
      matchedType
    );
    return {
      providerRef,
      title: effectiveQuery,
      year: context.year,
      type: matchedType,
      pluginId: plugin.pluginId,
      pluginName: plugin.name,
      score: scored.score,
      reason: scored.reason,
    };
  });
}

export function buildBridgeExportPayload(repos: CloudstreamRepo[]) {
  return repos.map((repo) => ({
    id: repo.id,
    repoUrl: repo.repoUrl,
    name: repo.name,
    enabled: repo.enabled,
    enabledPlugins: repo.plugins.filter((p) => p.enabled).map((p) => p.internalName),
  }));
}

export const SUGGESTED_CLOUDSTREAM_REPOS = [
  {
    name: 'CNC Repo (All Languages)',
    role: 'Verified NivinCNC Cloudstream repository (Live TV, sports, movies, series, anime)',
    url: 'https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json',
  },
] as const;

export type AutoImportResult =
  | { kind: 'stremio-addon'; addon: InstalledAddon }
  | { kind: 'cloudstream-repo'; repo: CloudstreamRepo };

/**
 * Smart CNCVerse-style importer: accepts a bare bridge URL (e.g. https://cncverse.dpdns.org),
 * a Stremio /manifest.json URL, or a Cloudstream repo.json / plugins.json / index.min.json URL.
 * Automatically detects the format so users never have to guess which input box to use.
 */
export async function autoDetectAndImportUrl(
  rawUrl: string,
  existingRepos: CloudstreamRepo[],
  fetchStremioManifest: (url: string) => Promise<InstalledAddon>
): Promise<AutoImportResult> {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    throw new Error('Paste a Stremio/CNCVerse manifest URL or Cloudstream repository URL.');
  }

  // If the URL explicitly ends with /manifest.json or uses stremio://, try Stremio first.
  const looksLikeStremio =
    /^stremio:\/\//i.test(trimmed) || /\/manifest\.json(\?.*)?$/i.test(trimmed);
  const looksLikeCsRepo =
    /(?:repo|plugins|index(?:\.min)?|builds?|[A-Z]{2,})\.json(\?.*)?$/i.test(trimmed);

  const tryStremio = async (): Promise<InstalledAddon> => fetchStremioManifest(trimmed);
  const tryCsRepo = async (): Promise<CloudstreamRepo> => {
    const normalized = normalizeCloudstreamRepoUrl(trimmed);
    const existing = existingRepos.find((r) => r.repoUrl === normalized);
    return syncCloudstreamRepository(normalized, existing);
  };

  if (looksLikeStremio) {
    try {
      return { kind: 'stremio-addon', addon: await tryStremio() };
    } catch (err) {
      if (/cncverse\.dpdns\.org/i.test(trimmed)) {
        throw new Error(
          'That CNCVerse bridge URL needs a profile-specific manifest link from cncverse.dpdns.org — or add the CNCVerse Cloudstream repo below.'
        );
      }
      throw err;
    }
  }

  if (looksLikeCsRepo) {
    try {
      return { kind: 'cloudstream-repo', repo: await tryCsRepo() };
    } catch (repoErr) {
      try {
        return { kind: 'stremio-addon', addon: await tryStremio() };
      } catch {
        throw repoErr;
      }
    }
  }

  // Ambiguous URL (e.g., https://cncverse.dpdns.org/): try Stremio /manifest.json first,
  // then fall back to Cloudstream repo.json/plugins.json detection.
  let stremioErr: unknown;
  try {
    return { kind: 'stremio-addon', addon: await tryStremio() };
  } catch (err) {
    stremioErr = err;
  }
  try {
    return { kind: 'cloudstream-repo', repo: await tryCsRepo() };
  } catch {
    if (/cncverse\.dpdns\.org/i.test(trimmed)) {
      throw new Error(
        'That CNCVerse bridge URL needs a profile-specific manifest link from cncverse.dpdns.org — or add the CNCVerse Cloudstream repo below.'
      );
    }
    throw stremioErr instanceof Error
      ? stremioErr
      : new Error('URL did not return a valid Stremio manifest or Cloudstream repository JSON.');
  }
}

