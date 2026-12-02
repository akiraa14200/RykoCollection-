# RykoCollection egress cache

This Cloudflare Worker proxies the RykoCollection Supabase API and reduces repeated public catalogue transfers.

## Public catalogue cache allowlist

Only these exact GET paths are eligible for caching:

- `/rest/v1/titles` — 10 minutes
- `/rest/v1/characters` — 30 minutes
- `/rest/v1/related_videos` — 5 minutes
- `/rest/v1/manhwa_ranking_periods` — 1 hour

For these four public catalogue endpoints, the Worker deliberately replaces any signed-in user's Authorization header with `Bearer <apikey>` before contacting Supabase. This forces Supabase to evaluate the request using the anon role and its existing RLS policies. It means only data already readable by anonymous users can enter the shared cache. If anon SELECT is not permitted, the request fails rather than returning authenticated-only data.

The full query string is part of the cache key. Requests with Range, Prefer, accept-profile, or content-profile headers bypass the cache to avoid mixing pagination, count, and schema-specific responses.

Auth, Storage, Functions, Realtime, GraphQL, writes, all non-allowlisted REST paths, and non-GET requests are proxied without caching. Only documented Supabase API path prefixes and standard API methods are allowed; other paths return 404.

The Worker contains no service-role key. It forwards the caller's publishable `apikey`; the public key is not a secret and Supabase RLS remains the access boundary.

## Deployment

Worker name: `rykocollection-egress-cache`

Worker URL: `https://rykocollection-egress-cache.rykocollection.workers.dev`

Supabase origin is configured as a Worker plain-text variable named `SUPABASE_URL`.

The health route was confirmed working by the user. Android and web client defaults on branch `egress-cache-phase2` now point to this Worker. The Android GitHub Actions workflow also builds against the Worker URL.

## Verification

- Health endpoint: `/health`
- For an allowlisted catalogue GET, expect `x-ryko-cache: MISS` on the first successful origin response and `HIT` on a repeat request while fresh and served from the same Cloudflare data center.
- For private/authenticated or pagination-sensitive requests, expect `x-ryko-cache: BYPASS`.

The Supabase project is currently restricted with HTTP 402 because its Free Plan egress quota was exceeded. A live catalogue MISS/HIT test and end-to-end client verification must wait until Supabase restores service.

## Local deployment

```sh
npx wrangler deploy --config cloudflare/egress-cache/wrangler.toml
```

Never place a Supabase service-role key in this Worker or in any client.
