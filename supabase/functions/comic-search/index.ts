import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
type Result = { title: string; url: string; snippet: string };

function configuredPublishableKeys(): string[] {
  const keys: string[] = [];
  for (const name of ["SUPABASE_ANON_KEY", "SUPABASE_PUBLISHABLE_KEY"]) {
    const value = Deno.env.get(name);
    if (value) keys.push(value);
  }
  try {
    const parsed = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") || "{}");
    keys.push(...Object.values(parsed).filter((v): v is string => typeof v === "string"));
  } catch { /* legacy project */ }
  return keys;
}

async function search(query: string, limit: number): Promise<Result[]> {
  const brave = Deno.env.get("BRAVE_SEARCH_API_KEY");
  if (brave) {
    const url = new URL("https://api.search.brave.com/res/v1/web/search");
    url.searchParams.set("q", query);
    url.searchParams.set("count", String(limit));
    const response = await fetch(url, {
      headers: { "Accept": "application/json", "X-Subscription-Token": brave },
      signal: AbortSignal.timeout(4_000),
    });
    if (!response.ok) throw new Error("Brave Search HTTP " + response.status);
    const body = await response.json();
    return (body?.web?.results || []).slice(0, limit).map((item: any) => ({
      title: String(item.title || ""), url: String(item.url || ""), snippet: String(item.description || ""),
    })).filter((item: Result) => item.url.startsWith("https://"));
  }
  const googleKey = Deno.env.get("GOOGLE_CSE_API_KEY");
  const googleCx = Deno.env.get("GOOGLE_CSE_CX");
  if (googleKey && googleCx) {
    const url = new URL("https://www.googleapis.com/customsearch/v1");
    url.searchParams.set("q", query);
    url.searchParams.set("key", googleKey);
    url.searchParams.set("cx", googleCx);
    url.searchParams.set("num", String(Math.min(limit, 10)));
    const response = await fetch(url, { signal: AbortSignal.timeout(4_000) });
    if (!response.ok) throw new Error("Google Custom Search HTTP " + response.status);
    const body = await response.json();
    return (body?.items || []).slice(0, limit).map((item: any) => ({
      title: String(item.title || ""), url: String(item.link || ""), snippet: String(item.snippet || ""),
    })).filter((item: Result) => item.url.startsWith("https://"));
  }

  // Public MediaWiki search is a no-key fallback. It is never treated as official verification.
  const url = new URL("https://en.wikipedia.org/w/api.php");
  url.searchParams.set("action", "query");
  url.searchParams.set("list", "search");
  url.searchParams.set("srsearch", query);
  url.searchParams.set("srlimit", String(limit));
  url.searchParams.set("format", "json");
  const response = await fetch(url, {
    headers: { "User-Agent": "RykoCollection/1.0 (comic origin classification)" },
    signal: AbortSignal.timeout(4_000),
  });
  if (!response.ok) throw new Error("Wikipedia search HTTP " + response.status);
  const body = await response.json();
  return (body?.query?.search || []).slice(0, limit).map((item: any) => ({
    title: String(item.title || ""),
    url: "https://en.wikipedia.org/wiki/" + encodeURIComponent(String(item.title || "").replaceAll(" ", "_")),
    snippet: String(item.snippet || "").replace(/<[^>]*>/g, " ").replace(/&quot;/g, '"').replace(/&#039;/g, "'"),
  }));
}

function norm(value: string) {
  return value.toLowerCase().replace(/[^a-z0-9]+/g, " ").trim().replace(/\s+/g, " ");
}
function hostOf(url: string) {
  try { return new URL(url).hostname.toLowerCase().replace(/^www\./, ""); } catch { return ""; }
}
function official(host: string): string | null {
  const domains: Record<string, string> = {
    "webtoons.com": "WEBTOONS", "comic.naver.com": "NAVER WEBTOON",
    "page.kakao.com": "KAKAO PAGE", "kakao.com": "KAKAO",
    "lezhin.com": "LEZHIN", "ridibooks.com": "RIDI", "bomtoon.com": "BOMTOON",
    "shueisha.co.jp": "SHUEISHA", "shogakukan.co.jp": "SHOGAKUKAN",
    "kodansha.co.jp": "KODANSHA", "manga-plus.com": "MANGA PLUS",
    "comic-walker.com": "COMIC WALKER", "kadokawa.co.jp": "KADOKAWA",
    "kuaikanmanhua.com": "KUAiKAN", "ac.qq.com": "TENCENT ANIMATION",
  };
  return Object.entries(domains).find(([domain]) => host === domain || host.endsWith("." + domain))?.[1] || null;
}
function countryOf(text: string): string | null {
  if (/\b(south korea|republic of korea|korean webtoon|korean manhwa|published in korea|serialized in korea|originally from korea)\b/i.test(text)) return "KR";
  if (/\b(japanese manga|japanese comic|published in japan|serialized in japan|originally from japan|japan-based publisher)\b/i.test(text)) return "JP";
  if (/\b(chinese manhua|chinese comic|published in china|serialized in china|originally from china|mainland china)\b/i.test(text)) return "CN";
  if (/\b(taiwanese manhua|published in taiwan|hong kong comic)\b/i.test(text)) return "TW";
  return null;
}
function classify(results: Result[]) {
  const byCountry = new Map<string, { score: number; best: Result; official: boolean; hosts: Set<string> }>();
  for (const item of results) {
    const country = countryOf(item.title + " " + item.snippet);
    if (!country) continue;
    const host = hostOf(item.url);
    const platform = official(host);
    const reliability = platform ? 95 : host.endsWith(".go.jp") || host.endsWith(".gov.kr") || host.endsWith(".gov.cn") ? 95 :
      host === "britannica.com" || host.endsWith(".britannica.com") || host === "worldcat.org" ? 75 :
      host === "wikipedia.org" || host.endsWith(".wikipedia.org") ? 45 : 35;
    const explicitOrigin = /\b(originally|first|initially|debuted|serialized|published)\b/i.test(item.snippet);
    const points = reliability + (explicitOrigin ? 15 : 0);
    const current = byCountry.get(country) || { score: 0, best: item, official: false, hosts: new Set<string>() };
    current.score += points;
    current.hosts.add(host);
    if (reliability > (official(hostOf(current.best.url)) ? 95 : 35)) current.best = item;
    current.official ||= !!platform && explicitOrigin;
    byCountry.set(country, current);
  }
  const ranked = [...byCountry.entries()].sort((a, b) => b[1].score - a[1].score);
  if (!ranked.length) return {
    type: "UNKNOWN", confidence: 0,
    reason: "Search evidence did not establish the original publication country.",
    sources: results.slice(0, 4).map(x => x.url), verified: false,
  };
  const [country, winner] = ranked[0];
  if (ranked.length > 1 && winner.score - ranked[1][1].score < 25) return {
    type: "UNKNOWN", confidence: 0,
    reason: "Sources conflict about the original publication country.",
    sources: results.slice(0, 4).map(x => x.url), verified: false,
  };
  const confidence = winner.official ? 94 : winner.hosts.size >= 2 && winner.score >= 130 ? 82 :
    winner.hosts.size >= 2 && winner.score >= 90 ? 70 : 0;
  const type = confidence < 70 ? "UNKNOWN" : country === "JP" ? "MANGA" :
    country === "KR" ? "MANHWA" : country === "CN" || country === "TW" ? "MANHUA" : "UNKNOWN";
  const countryLabel = country === "JP" ? "Japan" : country === "KR" ? "South Korea" :
    country === "CN" ? "China" : country === "TW" ? "Taiwan" : "unknown";
  return {
    type, confidence,
    reason: type === "UNKNOWN" ? "Evidence for " + countryLabel + " is not strong enough for automatic classification." :
      "Original publication evidence points to " + countryLabel + ".",
    sources: results.slice(0, 4).map(x => x.url),
    verified: winner.official && type !== "UNKNOWN",
  };
}

async function research(body: any) {
  const id = Number(body?.anilist_id);
  const title = String(body?.title || "").trim().slice(0, 180);
  const alternatives = Array.isArray(body?.alternative_titles)
    ? body.alternative_titles.map((x: unknown) => String(x).trim()).filter(Boolean).slice(0, 4) : [];
  if (!Number.isInteger(id) || id <= 0 || title.length < 2) throw new Error("A valid AniList ID and title are required.");

  const url = Deno.env.get("SUPABASE_URL");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    Deno.env.get("SUPABASE_SECRET_KEY") ||
    (() => { try { return JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default; } catch { return ""; } })();
  const admin = url && serviceKey ? createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } }) : null;

  if (admin) {
    const { data: old } = await admin.from("comic_classifications")
      .select("*").eq("anilist_id", id).maybeSingle();
    if (old?.manually_corrected) {
      return { ...old, type: old.comic_type, manually_corrected: true };
    }
  }

  const aliases = [title, ...alternatives].map((x) => '"' + x.replace(/"/g, "") + '"').join(" OR ");
  const queries = [
    aliases + " original publication country publisher",
    aliases + " official webcomic platform original serialization",
    aliases + " creator author originally published",
  ];
  const groups = await Promise.all(queries.map(async (query) => {
    try { return await search(query, 5); } catch (error) {
      console.warn("[comic-search] one query failed", error instanceof Error ? error.message : String(error));
      return [];
    }
  }));
  const needles = [title, ...alternatives].map(norm).filter((x) => x.length >= 3);
  const results = [...new Map(groups.flat().map((item) => [
    item.url.toLowerCase().split("#")[0].split("?")[0].replace(/\/$/, ""), item,
  ])).values()]
    .filter((item) => {
      const text = norm(item.title + " " + item.snippet);
      return needles.some((needle) => text.includes(needle) || needle.includes(text.slice(0, 40)));
    }).slice(0, 8);

  const classification = classify(results);
  const record = {
    anilist_id: id,
    title,
    alternative_titles: alternatives,
    comic_type: classification.type,
    confidence: classification.confidence,
    reason: classification.reason,
    sources: classification.sources,
    verified: classification.verified,
    manually_corrected: false,
    last_checked: new Date().toISOString(),
    updated_at: new Date().toISOString(),
  };
  let persisted = false;
  if (admin) {
    const { data: latest } = await admin.from("comic_classifications")
      .select("manually_corrected").eq("anilist_id", id).maybeSingle();
    if (!latest?.manually_corrected) {
      const { error } = await admin.from("comic_classifications")
        .upsert(record, { onConflict: "anilist_id" });
      if (!error) persisted = true;
      else console.error("[comic-search] persistence unavailable:", error.message);
    }
  }
  return { ...classification, manually_corrected: false, persisted };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return Response.json({ error: "Method not allowed" }, { status: 405, headers: corsHeaders });
  try {
    const suppliedKey = req.headers.get("apikey") || "";
    const validKeys = configuredPublishableKeys();
    if (!suppliedKey || validKeys.length === 0 || !validKeys.includes(suppliedKey)) {
      return Response.json({ error: "Invalid Supabase publishable key." }, { status: 401, headers: corsHeaders });
    }
    const body = await req.json().catch(() => ({}));
    if (body?.action === "research" || body?.anilist_id) {
      const classification = await research(body);
      return Response.json({ classification }, { headers: { ...corsHeaders, "Cache-Control": "no-store" } });
    }
    const query = String(body?.query || "").trim().slice(0, 240);
    const limit = Math.max(1, Math.min(5, Number(body?.limit) || 5));
    if (query.length < 3) return Response.json({ error: "Search query is too short.", results: [] }, { status: 400, headers: corsHeaders });
    const results = await search(query, limit);
    return Response.json({ results }, { headers: { ...corsHeaders, "Cache-Control": "public, max-age=60" } });
  } catch (error) {
    const message = error instanceof Error ? error.message : "Comic search failed.";
    return Response.json({ error: message }, { status: 502, headers: { ...corsHeaders, "Cache-Control": "no-store" } });
  }
});
