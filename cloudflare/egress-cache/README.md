# RykoCollection egress cache

This Cloudflare Worker is a transparent proxy to the RykoCollection Supabase project.

## Public catalogue cache allowlist

Only anonymous JSON GET responses for these exact paths are cache candidates:

- `/rest/v1/titles` — 10 minutes
- `/rest/v1/characters` — 30 minutes
- `/rest/v1/related_videos` — 5 minutes
- `/rest/v1/manhwa_ranking_periods` — 1 hour

The full query string is part of the cache key. Requests with a Range, Prefer, accept-profile, or content-profile header bypass the cache to avoid mixing pagination, count, and schema-specific responses. Requests with a user Authorization token also bypass the cache.

Auth, Storage, Functions, Realtime, GraphQL, and other REST paths are proxied but never cached. Only the documented Supabase API path prefixes and standard API methods are allowed; other paths return 404.

The Worker forwards the caller's existing Supabase `apikey` and Authorization headers. It does not contain a service-role key or require a duplicate publishable-key secret.

## Deployment

Worker name: `rykocollection-egress-cache`

Worker URL: `https://rykocollection-egress-cache.rykocollection.workers.dev`

Supabase origin is configured as a Worker plain-text variable named `SUPABASE_URL`.

The Worker has been uploaded and enabled on the `workers.dev` subdomain. The app's Supabase URL has **not** been changed yet. Do not switch web or Android clients until the health route and anonymous catalogue cache behavior have been verified.

## Verification

- Health endpoint: `/health`
- A cacheable catalogue request should return `x-ryko-cache: MISS` the first time and `HIT` on a repeat request in the same Cloudflare data center while the entry is fresh.
- Private/authenticated or pagination-sensitive requests should return `x-ryko-cache: BYPASS`.

Supabase currently returns HTTP 402 because the Free Plan egress quota is exceeded. Until Supabase access is restored, the proxy cannot populate catalogue cache entries from the origin. Once access returns, verify a cache miss and hit before client integration.

## Local deployment

```sh
npx wrangler deploy --config cloudflare/egress-cache/wrangler.toml
```

Never place a Supabase service-role key in this Worker or in any client.
