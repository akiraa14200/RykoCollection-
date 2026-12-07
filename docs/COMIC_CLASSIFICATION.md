# Comic origin classification

## Purpose

AniList groups manga, manhwa, and manhua under its manga media format. This feature determines the original publication category independently of AniList's format field.

Allowed results:

- `MANGA`
- `MANHWA`
- `MANHUA`
- `UNKNOWN`

A translated edition, local publisher, reading language, or platform hosting region is not evidence of original origin.

## Research pipeline

1. Android sends AniList ID, primary title, and up to four alternate titles to `POST /comic/research` on the existing Cloudflare Worker.
2. Worker checks the `COMIC_CLASSIFICATIONS` KV namespace first. Manual corrections always win.
3. On a cache miss, Wikidata entity search and English Wikipedia/MediaWiki search run concurrently.
4. Wikidata `P495` (country of origin) and explicit first/original-publication wording in Wikipedia introductions are evaluated. A country mention without original-publication context is ignored.
5. Conflicting or insufficient evidence returns `UNKNOWN`. No Google scraping, Google API key, paid search service, or per-title AI call is used.
6. Android immediately renders Room cache, then refreshes shared classification asynchronously.

The free public-source pipeline has coverage limits. Missing or ambiguous source data is intentionally left as `UNKNOWN`, not guessed.

## Worker routes

- `POST /comic/research` — public, on-demand research and cache lookup.
- `GET /comic/admin/list` — authenticated admin listing.
- `POST /comic/admin/override` — authenticated manual override.
- `POST /comic/admin/reset` — authenticated reset.

Admin routes validate the signed-in user through Supabase Auth and check membership in the existing `admin_users` table using that user's token. Supabase is not used as classification storage; classification records live in Cloudflare KV.

## Cloudflare configuration required before deployment

- Existing Worker: `rykocollection-egress-cache`
- Existing environment variable: `SUPABASE_URL` (preserve)
- KV namespace: `RYKO_COMIC_CLASSIFICATIONS`
- KV namespace ID: `168f43bcfa024047a40cbcd6abde839c`
- Worker binding name: `COMIC_CLASSIFICATIONS`

The KV namespace exists, but the binding is not yet attached to the live Worker. The Worker source in `cloudflare/worker.js` is repository source only and has not been deployed. Do not deploy until the source passes validation and deployment is explicitly approved.

## Android configuration

The native app uses `BuildConfig.RYKO_WORKER_URL`, configurable with Gradle property or environment variable `RYKO_WORKER_URL`. The default is the existing Worker URL:

`https://rykocollection-egress-cache.rykocollection.workers.dev`

Room database: `ryko-comic-classifications.db`.

## Verification

GitHub Actions runs `node --check cloudflare/worker.js` before the Android Gradle build. A successful syntax check does not prove live Worker routing, KV binding, external API coverage, or admin authorization; those require a later staging/deployment test.
