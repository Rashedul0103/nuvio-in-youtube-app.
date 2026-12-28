# CloudStream extension bridge

TubeStream's CloudStream bridge is an in-process compatibility layer. It does not start
CNCVerse Bridge, expose a local HTTP port, or require a second app.

## User flow

1. Open **Settings → Addons & Sources → CloudStream repositories**.
2. Add a CloudStream repository URL and refresh its index.
3. Review the extension name, repository and version.
4. Choose **Install**. TubeStream displays an executable-code warning and requires an
   explicit confirmation.
5. Installed and enabled providers are queried alongside Stremio catalogs in global search.
6. A CloudStream result retains its extension/provider identity and original provider URL.
   Opening it calls that provider's `load()`, then `loadLinks()`; returned direct links,
   headers, quality and subtitles are handed to TubeStream's existing player path.

## Trust and security

CloudStream .cs3 files contain executable DEX code. Once loaded, an extension runs inside
TubeStream's process with the app's granted permissions. This implementation cannot sandbox
or safely treat an arbitrary repository as trusted. Install only extensions from repositories
you trust. Repository metadata and optional SHA-256 hashes are checked, and archive structure
and download size are validated, but a hash published by the same repository is not proof
that the code is benign. Removing an extension prevents future loading; it cannot undo code
that has already run in the current process, so restart TubeStream after uninstalling.

The loader does not disable TLS certificate validation. Some providers may still fail when
they depend on CloudStream app features, a missing extractor, a WebView challenge, device
specific behavior, or an API version that the bundled runtime does not support.

## Runtime compatibility

The public CloudStream API is pinned to `com.github.recloudstream.cloudstream:library:v4.7.0`.
TubeStream supplies small Android app compatibility classes for APIs that CloudStream
normally provides from its own app module. Provider-specific search URLs are treated as
opaque identities; TubeStream does not force them to map to IMDb/TMDB or Stremio IDs.

The bridge is designed for direct HTTP(S) streams with request headers. Torrent/magnet links,
provider-specific custom player actions, app-owned WebView flows, some extractor callbacks,
and every third-party extension are not guaranteed to work in this first integration.

## Third-party licensing and provenance

- CloudStream is licensed under GPL-3.0: https://github.com/recloudstream/cloudstream
- NuvioTV is licensed under GPL-3.0 and was reviewed as an implementation reference for
  compatibility requirements: https://github.com/NuvioMedia/NuvioTV
- CNCVerse Bridge was inspected for architectural understanding only. Its all-rights-reserved
  implementation code is not copied or included in TubeStream.

TubeStream must distribute the applicable GPL-3.0 license text and preserve third-party
copyright notices when distributing builds that include the CloudStream library or
GPL-derived compatibility code.
