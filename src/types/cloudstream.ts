export type CloudstreamTvType = 'Movie' | 'TvSeries' | 'Anime' | 'Live' | 'Documentary' | 'Other';

export interface CloudstreamRepo {
  /** Stable hash ID derived from normalized repository URL. */
  id: string;
  /** Exact normalized repo.json or plugins.json URL. */
  repoUrl: string;
  name: string;
  description?: string;
  iconUrl?: string;
  /** Resolved child plugin list URLs declared by repo.json. */
  pluginLists: string[];
  enabled: boolean;
  lastSyncedAt: number;
  lastError?: string;
  plugins: CloudstreamPlugin[];
}

export interface CloudstreamPlugin {
  /** Unique key across all repos: `${repoId}:${internalName}`. */
  pluginId: string;
  repoId: string;
  repoName: string;
  name: string;
  internalName: string;
  version: number | string;
  description?: string;
  authors: string[];
  language?: string;
  tvTypes: string[];
  /** Raw .cs3 package download URL if declared by the repo manifest. */
  downloadUrl?: string;
  iconUrl?: string;
  /** Cloudstream status integer (e.g., 1 = Ok, 2 = Slow, 3 = Beta, 0 = Down). */
  status?: number;
  enabled: boolean;
  /** Runtime execution state for the current host environment. */
  runtimeState: 'android-only' | 'ready' | 'disabled' | 'error';
  fileSize?: number;
}

export interface CloudstreamIdMapping {
  /** Composite cache key: `${stremioId}::${pluginId}`. */
  key: string;
  stremioId: string;
  pluginId: string;
  pluginName: string;
  /** Extension-internal URL, slug, or data reference. */
  providerRef: string;
  matchedTitle: string;
  matchedYear?: string;
  mediaType: string;
  /** Confidence score from 0 to 100. */
  matchScore: number;
  /** True when the user manually picked or overrode the match. */
  userOverride: boolean;
  updatedAt: number;
  /** Original resolved query used to look up this item. */
  queryUsed: string;
}

export interface CloudstreamMatchCandidate {
  providerRef: string;
  title: string;
  year?: string;
  type: string;
  poster?: string;
  pluginId: string;
  pluginName: string;
  score: number;
  reason: string;
}

export interface ResolvedTitleContext {
  stremioId: string;
  type: string;
  title: string;
  year?: string;
  season?: number;
  episode?: number;
  searchQueries: string[];
  sourceAddon?: string;
}

export interface CloudstreamRepoSyncResponse {
  repo: {
    name: string;
    description?: string;
    iconUrl?: string;
    manifestVersion?: number;
    pluginLists: string[];
  };
  plugins: Array<{
    name: string;
    internalName: string;
    version: number | string;
    description?: string;
    authors: string[];
    language?: string;
    tvTypes: string[];
    url?: string;
    iconUrl?: string;
    status?: number;
    fileSize?: number;
  }>;
  warnings: string[];
}

export interface SyntheticCsIdParts {
  repoId: string;
  pluginId: string;
  internalName: string;
  providerRef: string;
}
