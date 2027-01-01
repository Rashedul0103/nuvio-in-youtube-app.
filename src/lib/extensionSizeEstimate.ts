import type { PatchConfig } from '../types/stremio';

export interface ExtensionSizeEstimate {
  totalKb: number;
  formattedTotal: string;
  savedVsHeavyMb: string;
  breakdown: { label: string; kb: number; note: string }[];
}

export function estimateExtensionSize(config: PatchConfig): ExtensionSizeEstimate {
  const reuseHostPlayer = config.playerMode === 'native-host-reuse';
  const breakdown: { label: string; kb: number; note: string }[] = [
    {
      label: 'Extension Java bytecode (dex)',
      kb: reuseHostPlayer ? 48 : 56,
      note: reuseHostPlayer
        ? 'Full TubeStream UI + caching + backup + Android VideoView/external player fallback (no Media3)'
        : 'Full TubeStream UI + caching + SAF backup + Media3 player wrapper',
    },
    {
      label: 'JSON parser',
      kb: config.useAndroidOrgJson ? 0 : 285,
      note: config.useAndroidOrgJson
        ? 'Reuses Android built-in org.json'
        : 'Bundles com.google.code.gson',
    },
    {
      label: 'Video player runtime',
      kb: reuseHostPlayer ? 0 : 4950,
      note: reuseHostPlayer
        ? 'Uses Android VideoView + external player handoff; no YouTube player launcher is registered'
        : 'Bundles Media3 ExoPlayer + HLS + DataSource + Common; programmatic SurfaceView controls (MKV, AC3, proxyHeaders, .srt/.vtt)',
    },
    {
      label: 'Icons & color resources',
      kb: config.reuseHostOverlay ? 0 : 18,
      note: config.reuseHostOverlay
        ? 'Reuses YouTube-provided icon assets and Morphe theme colors where available'
        : 'Bundles custom XML vector icon & color tokens',
    },
    {
      label: 'Poster & JSON cache',
      kb: 0,
      note: 'Zero-dependency LruCache + SHA-256 disk TTL cache (no Glide/Coil/OkHttp)',
    },
  ];

  const totalKb = breakdown.reduce((sum, item) => sum + item.kb, 0);
  const heavyBaselineKb = 56 + 285 + 4950 + 18;
  const savedKb = Math.max(0, heavyBaselineKb - totalKb);

  const formattedTotal =
    totalKb >= 1024 ? `~${(totalKb / 1024).toFixed(1)} MB` : `~${totalKb} KB`;
  const savedVsHeavyMb = (savedKb / 1024).toFixed(1);

  return { totalKb, formattedTotal, savedVsHeavyMb, breakdown };
}
