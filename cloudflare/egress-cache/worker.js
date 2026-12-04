const PUBLIC_TTLS = new Map([
  ["/rest/v1/titles", 600],
  ["/rest/v1/characters", 1800],
  ["/rest/v1/related_videos", 300],
  ["/rest/v1/manhwa_ranking_periods", 3600],
]);
const ALLOWED_PREFIXES = [
  "/rest/v1/", "/auth/v1/", "/storage/v1/", "/functions/v1/",
  "/realtime/v1/", "/graphql/v1/",
];
const ALLOWED_METHODS = new Set(["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]);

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
    if (!ALLOWED_METHODS.has(request.method) || !ALLOWED_PREFIXES.some((prefix) => incoming.pathname.startsWith(prefix))) {
      return json({ error: "Not found" }, 404);
    }

    const ttl = PUBLIC_TTLS.get(incoming.pathname);
    const apiKey = request.headers.get("apikey") || "";
    const accept = (request.headers.get("accept") || "").toLowerCase();
    const safeHeaders =
      !request.headers.has("range") &&
      !request.headers.has("prefer") &&
      !request.headers.has("accept-profile") &&
      !request.headers.has("content-profile") &&
      (!accept || accept.includes("application/json") || accept.includes("*/*"));

    // These four endpoints contain public catalogue data only. For these exact
    // GET paths, deliberately use the Supabase anon role even if the app has a
    // signed-in session. RLS still applies, and user-specific rows are never cached.
    const cacheable =
      request.method === "GET" &&
      ttl !== undefined &&
      apiKey.length > 0 &&
      safeHeaders;

    const cache = caches.default;
    const cacheKey = new Request(
      new URL(incoming.pathname + incoming.search, request.url).toString(),
      { method: "GET" },
    );

    if (cacheable) {
      const hit = await cache.match(cacheKey);
      if (hit) {
        const headers = new Headers(hit.headers);
        headers.set("x-ryko-cache", "HIT");
        return new Response(hit.body, { status: hit.status, statusText: hit.statusText, headers });
      }
    }

    const headers = new Headers(request.headers);
    headers.delete("host");
    if (cacheable) {
      // Enforce anon-role RLS for public catalogue reads; never cache a user's
      // authenticated response or any private account data.
      headers.set("authorization", `Bearer ${apiKey}`);
    }

    const upstream = await fetch(env.SUPABASE_URL.replace(/\/$/, "") + incoming.pathname + incoming.search, {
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
      await cache.put(cacheKey, new Response(upstream.clone().body, {
        status: upstream.status,
        statusText: upstream.statusText,
        headers: responseHeaders,
      }));
    }

    return new Response(upstream.body, {
      status: upstream.status,
      statusText: upstream.statusText,
      headers: responseHeaders,
    });
  },
};