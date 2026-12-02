# RykoCollection egress cache

This Worker is a transparent Supabase API proxy. It only caches anonymous GET responses for the explicitly public catalogue endpoints below:

- `/rest/v1/titles` — 10 minutes
- `/rest/v1/characters` — 30 minutes
- `/rest/v1/related_videos` — 5 minutes
- `/rest/v1/manhwa_ranking_periods` — 1 hour

Authenticated requests, writes, Auth, Storage, Realtime, Functions, and every unlisted endpoint bypass the cache and are proxied unchanged. Cache keys include the full query string so filtered/paginated results are not mixed.

## Deployment

Set the Worker variable `SUPABASE_PUBLISHABLE_KEY` to the project's publishable key. Do not put a service-role key in this Worker or in any client.

Deploy with Wrangler:

```sh
npx wrangler deploy --config cloudflare/egress-cache/wrangler.toml
```

Health check: `/health`. Successful public catalogue responses include `x-ryko-cache: HIT`, `MISS`, or `BYPASS`.

The app must use the Worker base URL for its Supabase client before this cache affects traffic. Do not change the client URL until the Worker health check and an anonymous catalogue request both pass.
