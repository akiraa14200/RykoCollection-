# RykoTube NewPipe search provider

RykoTube uses NewPipeExtractor v0.27.1 as an optional YouTube search metadata provider.

- Search is initiated only after the user enters at least two characters.
- Requests are debounced before extraction.
- Results are displayed alongside AniList title matches.
- Video playback remains on the existing YouTube player path.
- The extractor is not used to download or redistribute video media.
- Search can fail when YouTube changes its internal endpoints or applies access restrictions; the AniList trailer feed remains available as a fallback.

## Licensing

NewPipeExtractor is licensed under GPL-3.0-or-later. Review the upstream license and determine the distribution/source-code obligations for RykoCollection before publishing builds that bundle it.

Upstream: https://github.com/TeamNewPipe/NewPipeExtractor
