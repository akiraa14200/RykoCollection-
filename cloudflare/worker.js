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
const CLASSIFICATION_TTL = 60 * 60 * 24 * 30;
const UNKNOWN_TTL = 60 * 60 * 24;

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}
function normalize(value) {
  return String(value || "").normalize("NFKC").toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, " ").trim().replace(/\s+/g, " ");
}
function titleMatch(candidate, titles) {
  const text = normalize(candidate);
  return titles.some((title) => {
    const needle = normalize(title);
    return needle.length >= 3 && (text.includes(needle) || needle.includes(text.slice(0, Math.min(text.length, 40))));
  });
}
function countryType(country) {
  const c = String(country || "").toLowerCase();
  if (/japan|japanese/.test(c)) return "MANGA";
  if (/south korea|republic of korea|korean/.test(c)) return "MANHWA";
  if (/china|chinese|taiwan|hong kong/.test(c)) return "MANHUA";
  return "UNKNOWN";
}
function wikiCountry(text) {
  // Match country directly to an origin/first-publication phrase. A passing mention
  // of another country's translation, publisher, or audience must not affect the result.
  const patterns = [
    ["JP", /\\b(?:originat(?:ed|ing) in|country of origin\\s*:?|originally (?:published|serialized|released) in|first (?:published|serialized|released) in|debuted in)\\s+(?:japan|japanese)\\b/i],
    ["KR", /\\b(?:originat(?:ed|ing) in|country of origin\\s*:?|originally (?:published|serialized|released) in|first (?:published|serialized|released) in|debuted in)\\s+(?:south korea|the republic of korea|korea|korean)\\b/i],
    ["CN", /\\b(?:originat(?:ed|ing) in|country of origin\\s*:?|originally (?:published|serialized|released) in|first (?:published|serialized|released) in|debuted in)\\s+(?:china|mainland china|taiwan|hong kong|chinese)\\b/i],
  ];
  return patterns.find(([, re]) => re.test(text))?.[0] || null;
}
async function fetchJson(url, timeoutMs = 4200) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(url, {
      signal: controller.signal,
      headers: { "accept": "application/json", "user-agent": "RykoCollection/1.0 (comic-origin research)" },
    });
    if (!response.ok) throw new Error("Research source returned " + response.status);
    return await response.json();
  } finally { clearTimeout(timer); }
}
async function wikidataEvidence(titles) {
  const searchTerms = titles.slice(0, 3);
  const searches = await Promise.allSettled(searchTerms.map((title) => {
    const url = new URL("https://www.wikidata.org/w/api.php");
    url.search = new URLSearchParams({
      action: "wbsearchentities", search: title, language: "en", uselang: "en",
      type: "item", limit: "4", format: "json",
    });
    return fetchJson(url.toString());
  }));
  const ids = new Set();
  for (const result of searches) {
    if (result.status !== "fulfilled") continue;
    for (const item of result.value.search || []) {
      if (titleMatch(item.label + " " + (item.description || ""), titles)) ids.add(item.id);
    }
  }
  const selectedIds = [...ids].slice(0, 5);
  if (!selectedIds.length) return [];
  const entityUrl = new URL("https://www.wikidata.org/w/api.php");
  entityUrl.search = new URLSearchParams({
    action: "wbgetentities", ids: selectedIds.join("|"),
    props: "labels|descriptions|claims", languages: "en", format: "json",
  });
  const entityData = await fetchJson(entityUrl.toString());
  const entities = Object.values(entityData.entities || {});
  const countryIds = [...new Set(entities.flatMap((entity) =>
    (entity.claims?.P495 || [])
      .map((claim) => claim.mainsnak?.datavalue?.value?.id)
      .filter(Boolean)
  ))];
  let countryLabels = {};
  if (countryIds.length) {
    const countryUrl = new URL("https://www.wikidata.org/w/api.php");
    countryUrl.search = new URLSearchParams({
      action: "wbgetentities", ids: countryIds.join("|"),
      props: "labels", languages: "en", format: "json",
    });
    const countryData = await fetchJson(countryUrl.toString());
    countryLabels = Object.fromEntries(Object.entries(countryData.entities || {}).map(([id, entity]) =>
      [id, entity.labels?.en?.value || ""]
    ));
  }
  const evidence = [];
  for (const entity of entities) {
    const label = entity.labels?.en?.value || "";
    const description = entity.descriptions?.en?.value || "";
    if (!titleMatch(label + " " + description, titles)) continue;
    for (const countryId of (entity.claims?.P495 || [])
      .map((claim) => claim.mainsnak?.datavalue?.value?.id).filter(Boolean)) {
      const country = countryLabels[countryId];
      if (country) evidence.push({
        source: "Wikidata", url: "https://www.wikidata.org/wiki/" + entity.id,
        matchedTitle: label, country, property: "P495 (country of origin)",
        reliability: 90, explicitOrigin: true,
      });
    }
  }
  return evidence;
}
async function wikipediaEvidence(titles) {
  const evidence = [];
  const queries = titles.slice(0, 3);
  const results = await Promise.allSettled(queries.map(async (title) => {
    const searchUrl = new URL("https://en.wikipedia.org/w/api.php");
    searchUrl.search = new URLSearchParams({
      action: "query", list: "search", srsearch: '"' + title + '"', srlimit: "4",
      format: "json", origin: "*",
    });
    const search = await fetchJson(searchUrl.toString());
    const pages = (search.query?.search || []).filter((page) => titleMatch(page.title + " " + page.snippet, titles)).slice(0, 3);
    return Promise.all(pages.map(async (page) => {
      const extractUrl = new URL("https://en.wikipedia.org/w/api.php");
      extractUrl.search = new URLSearchParams({
        action: "query", prop: "extracts", exintro: "1", explaintext: "1",
        redirects: "1", titles: page.title, format: "json", origin: "*",
      });
      const extract = await fetchJson(extractUrl.toString());
      const item = Object.values(extract.query?.pages || {})[0];
      const text = item?.extract || page.snippet || "";
      const country = wikiCountry(text);
      if (!country) return null;
      return {
        source: "Wikipedia", url: "https://en.wikipedia.org/wiki/" + encodeURIComponent(page.title.replace(/ /g, "_")),
        matchedTitle: page.title, country, excerpt: text.slice(0, 420),
        reliability: 65, explicitOrigin: true,
      };
    }));
  }));
  for (const result of results) if (result.status === "fulfilled") evidence.push(...result.value.filter(Boolean));
  return evidence;
}
function decide(evidence) {
  const scores = new Map();
  for (const item of evidence) {
    if (!item.explicitOrigin || !item.country) continue;
    const type = countryType(item.country);
    if (type === "UNKNOWN") continue;
    scores.set(type, (scores.get(type) || 0) + item.reliability);
  }
  const ranked = [...scores.entries()].sort((a, b) => b[1] - a[1]);
  if (!ranked.length) return {
    type: "UNKNOWN", confidence: 0,
    reason: "Available public sources did not establish the original publication country.",
    verified: false,
  };
  if (ranked.length > 1 && ranked[0][1] - ranked[1][1] < 25) return {
    type: "UNKNOWN", confidence: 0,
    reason: "Independent evidence conflicts about the original publication country.",
    verified: false,
  };
  const [type, score] = ranked[0];
  const distinctSources = new Set(evidence.filter((e) => countryType(e.country) === type).map((e) => new URL(e.url).hostname)).size;
  const hasWikidata = evidence.some((e) => e.source === "Wikidata" && countryType(e.country) === type);
  const confidence = hasWikidata && distinctSources >= 1 ? 92
    : distinctSources >= 2 && score >= 120 ? 82 : 0;
  if (confidence < 70) return {
    type: "UNKNOWN", confidence: 0,
    reason: "Evidence is not sufficiently independent or reliable for automatic classification.",
    verified: false,
  };
  return {
    type, confidence,
    reason: "Original-country evidence was found in " + (hasWikidata ? "Wikidata" : "multiple independent sources") + ".",
    verified: true,
  };
}
async function researchComic(input, env) {
  const titles = [input.title, ...(input.alternative_titles || [])]
    .map((v) => String(v || "").trim()).filter(Boolean).slice(0, 5);
  if (!titles.length || !Number.isInteger(Number(input.anilist_id)) || Number(input.anilist_id) <= 0) {
    return json({ error: "A valid AniList ID and title are required." }, 400);
  }
  const key = "comic:" + Number(input.anilist_id);
  const cached = await env.COMIC_CLASSIFICATIONS.get(key, "json");
  if (cached?.manually_corrected) return json({ classification: cached, cache: "manual" });
  if (cached && Date.now() - cached.updated_at < (cached.type === "UNKNOWN" ? UNKNOWN_TTL : CLASSIFICATION_TTL) * 1000) {
    return json({ classification: cached, cache: "hit" });
  }
  const results = await Promise.allSettled([wikidataEvidence(titles), wikipediaEvidence(titles)]);
  const evidence = results.flatMap((r) => r.status === "fulfilled" ? r.value : []);
  const decision = decide(evidence);
  const record = {
    anilist_id: Number(input.anilist_id), title: titles[0], alternative_titles: titles.slice(1),
    ...decision, reason: decision.reason, sources: evidence.slice(0, 8).map((item) => item.url),
    evidence: evidence.slice(0, 8),
    manually_corrected: false, updated_at: Date.now(),
  };
  await env.COMIC_CLASSIFICATIONS.put(key, JSON.stringify(record), {
    expirationTtl: record.type === "UNKNOWN" ? UNKNOWN_TTL : CLASSIFICATION_TTL,
    metadata: { title: record.title, type: record.type, confidence: record.confidence, manually_corrected: false },
  });
  return json({ classification: record, cache: "miss" });
}
async function requireAdmin(request, env) {
  const authorization = request.headers.get("authorization") || "";
  const apiKey = request.headers.get("apikey") || "";
  if (!authorization.startsWith("Bearer ") || !apiKey) return null;
  const base = env.SUPABASE_URL.replace(/\/$/, "");
  const userResponse = await fetch(base + "/auth/v1/user", {
    headers: { authorization, apikey: apiKey, accept: "application/json" },
  });
  if (!userResponse.ok) return null;
  const user = await userResponse.json();
  if (!user?.id) return null;
  const membershipUrl = new URL(base + "/rest/v1/admin_users");
  membershipUrl.search = new URLSearchParams({ select: "user_id", user_id: "eq." + user.id, limit: "1" });
  const membershipResponse = await fetch(membershipUrl, {
    headers: { authorization, apikey: apiKey, accept: "application/json" },
  });
  if (!membershipResponse.ok) return null;
  const memberships = await membershipResponse.json();
  return Array.isArray(memberships) && memberships.some((row) => row.user_id === user.id) ? user : null;
}
async function adminRoute(request, env, url) {
  const user = await requireAdmin(request, env);
  if (!user) return json({ error: "Administrator authentication required." }, 403);
  if (request.method === "GET" && url.pathname === "/comic/admin/list") {
    const listed = await env.COMIC_CLASSIFICATIONS.list({ prefix: "comic:", limit: 1000 });
    const records = await Promise.all(listed.keys.map((item) => env.COMIC_CLASSIFICATIONS.get(item.name, "json")));
    return json({ records: records.filter(Boolean), cursor: listed.cursor || null, complete: !listed.list_complete ? false : true });
  }
  if (request.method === "POST" && url.pathname === "/comic/admin/override") {
    const body = await request.json();
    const id = Number(body.anilist_id);
    const allowed = new Set(["MANGA", "MANHWA", "MANHUA", "UNKNOWN"]);
    if (!Number.isInteger(id) || id <= 0 || !allowed.has(body.type) || !String(body.title || "").trim()) {
      return json({ error: "Invalid override payload." }, 400);
    }
    const key = "comic:" + id;
    const previous = await env.COMIC_CLASSIFICATIONS.get(key, "json");
    const record = {
      ...(previous || {}), anilist_id: id, title: String(body.title).slice(0, 180),
      type: body.type, confidence: body.type === "UNKNOWN" ? 0 : 100,
      reason: "Manually corrected by an administrator.", verified: body.type !== "UNKNOWN",
      manually_corrected: true, updated_at: Date.now(),
    };
    // Manual administrator corrections have no expiry; only an explicit reset removes them.
    await env.COMIC_CLASSIFICATIONS.put(key, JSON.stringify(record), {
      metadata: { title: record.title, type: record.type, confidence: record.confidence, manually_corrected: true },
    });
    return json({ ok: true, classification: record });
  }
  if (request.method === "POST" && url.pathname === "/comic/admin/reset") {
    const body = await request.json();
    const id = Number(body.anilist_id);
    if (!Number.isInteger(id) || id <= 0) return json({ error: "Invalid AniList ID." }, 400);
    await env.COMIC_CLASSIFICATIONS.delete("comic:" + id);
    return json({ ok: true });
  }
  return json({ error: "Not found" }, 404);
}
export default {
  async fetch(request, env) {
    const incoming = new URL(request.url);
    if (incoming.pathname === "/health") return json({ ok: true, service: "RykoCollection egress cache" });
    if (incoming.pathname === "/comic/research" && request.method === "POST") {
      if (!env.COMIC_CLASSIFICATIONS) return json({ error: "Classification storage is not configured." }, 503);
      try { return await researchComic(await request.json(), env); }
      catch (error) { return json({ error: "Comic research failed.", detail: String(error?.message || error) }, 502); }
    }
    if (incoming.pathname.startsWith("/comic/admin/")) {
      if (!env.COMIC_CLASSIFICATIONS) return json({ error: "Classification storage is not configured." }, 503);
      try { return await adminRoute(request, env, incoming); }
      catch (error) { return json({ error: "Admin classification request failed.", detail: String(error?.message || error) }, 502); }
    }
    if (!ALLOWED_METHODS.has(request.method) || !ALLOWED_PREFIXES.some((prefix) => incoming.pathname.startsWith(prefix))) {
      return json({ error: "Not found" }, 404);
    }
    const ttl = PUBLIC_TTLS.get(incoming.pathname);
    const apiKey = request.headers.get("apikey") || "";
    const authorization = request.headers.get("authorization") || "";
    const accept = (request.headers.get("accept") || "").toLowerCase();
    const safeHeaders = !request.headers.has("range") && !request.headers.has("prefer") &&
      !request.headers.has("accept-profile") && !request.headers.has("content-profile") &&
      (!accept || accept.includes("application/json") || accept.includes("*/*"));
    const anonymousAuthorization = !authorization || authorization === `Bearer ${apiKey}`;
    const cacheable = request.method === "GET" && ttl !== undefined && apiKey.length > 0 &&
      anonymousAuthorization && safeHeaders;
    const cache = caches.default;
    const cacheKey = new Request(new URL(incoming.pathname + incoming.search, request.url).toString(), { method: "GET" });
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
    const upstream = await fetch(env.SUPABASE_URL.replace(/\/$/, "") + incoming.pathname + incoming.search, {
      method: request.method, headers,
      body: ["GET", "HEAD"].includes(request.method) ? undefined : request.body,
      redirect: "manual",
    });
    const responseHeaders = new Headers(upstream.headers);
    responseHeaders.set("x-ryko-cache", cacheable ? "MISS" : "BYPASS");
    if (cacheable && upstream.status === 200 &&
        (upstream.headers.get("content-type") || "").includes("application/json")) {
      responseHeaders.set("cache-control", `public, max-age=${ttl}, s-maxage=${ttl}`);
      await cache.put(cacheKey, new Response(upstream.clone().body, {
        status: upstream.status, statusText: upstream.statusText, headers: responseHeaders,
      }));
    }
    return new Response(upstream.body, { status: upstream.status, statusText: upstream.statusText, headers: responseHeaders });
  },
};
