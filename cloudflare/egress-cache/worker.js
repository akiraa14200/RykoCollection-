const PUBLIC_TTLS = new Map([
  ["/rest/v1/titles", 600],
  ["/rest/v1/characters", 1800],
  ["/rest/v1/related_videos", 300],
  ["/rest/v1/manhwa_ranking_periods", 3600],
]);

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

export default {
  async fetch(request, env) {
    const incoming = new URL(request.url);
    if (incoming.pathname === "/health") {
      return json({ ok: true, service: "RykoCollection egress cache" });
    }

    const upstreamBase = env.SUPABASE_URL.replace(/\/$/, "");
    const path = incoming.pathname;
    const ttl = PUBLIC_TTLS.get(path);
    const apiKey = request.headers.get("apikey") || "";
    const authorization = request.headers.get("authorization") || "";
    const anonymousAuthorization =
      !authorization || authorization === `Bearer ${env.SUPABASE_PUBLISHABLE_KEY}`;
    const cacheable =
      request.method === "GET" &&
      ttl !== undefined &&
      apiKey === env.SUPABASE_PUBLISHABLE_KEY &&
      anonymousAuthorization;

    const cache = caches.default;
    const cacheKey = new Request(new URL(incoming.pathname + incoming.search, request.url).toString(), {
      method: "GET",
    });

    if (cacheable) {
      const hit = await cache.match(cacheKey);
      if (hit) {
        const headers = new Headers(hit.headers);
        headers.set("x-ryko-cache", "HIT");
        return new Response(hit.body, { status: hit.status, statusText: hit.statusText, headers });
      }
    }

    const headers = new Headers(request.headers);
    headers.set("apikey", env.SUPABASE_PUBLISHABLE_KEY);
    if (!authorization) headers.set("authorization", `Bearer ${env.SUPABASE_PUBLISHABLE_KEY}`);
    headers.delete("host");

    const upstreamUrl = upstreamBase + incoming.pathname + incoming.search;
    const upstream = await fetch(upstreamUrl, {
      method: request.method,
      headers,
      body: ["GET", "HEAD"].includes(request.method) ? undefined : request.body,
      redirect: "manual",
    });

    const responseHeaders = new Headers(upstream.headers);
    responseHeaders.set("x-ryko-cache", cacheable ? "MISS" : "BYPASS");

    if (
      cacheable &&
      upstream.status === 200 &&
      (upstream.headers.get("content-type") || "").includes("application/json")
    ) {
      responseHeaders.set("cache-control", `public, max-age=${ttl}, s-maxage=${ttl}`);
      const responseToCache = new Response(upstream.clone().body, {
        status: upstream.status,
        statusText: upstream.statusText,
        headers: responseHeaders,
      });
      await cache.put(cacheKey, responseToCache);
    }

    return new Response(upstream.body, {
      status: upstream.status,
      statusText: upstream.statusText,
      headers: responseHeaders,
    });
  },
};
