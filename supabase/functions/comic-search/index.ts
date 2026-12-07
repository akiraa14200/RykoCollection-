import "jsr:@supabase/functions-js/edge-runtime.d.ts";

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
  } catch { /* Legacy projects may not expose the JSON key map. */ }
  return keys;
}

async function braveSearch(query: string, limit: number): Promise<Result[]> {
  const key = Deno.env.get("BRAVE_SEARCH_API_KEY");
  if (!key) throw new Error("Brave search key is not configured.");
  const url = new URL("https://api.search.brave.com/res/v1/web/search");
  url.searchParams.set("q", query);
  url.searchParams.set("count", String(limit));
  const response = await fetch(url, {
    headers: { "Accept": "application/json", "X-Subscription-Token": key },
    signal: AbortSignal.timeout(4_000),
  });
  if (!response.ok) throw new Error("Brave Search returned HTTP " + response.status);
  const body = await response.json();
  return (body?.web?.results || []).slice(0, limit).map((item: any) => ({
    title: String(item.title || ""),
    url: String(item.url || ""),
    snippet: String(item.description || ""),
  })).filter((item: Result) => item.url.startsWith("https://"));
}

async function googleSearch(query: string, limit: number): Promise<Result[]> {
  const key = Deno.env.get("GOOGLE_CSE_API_KEY");
  const cx = Deno.env.get("GOOGLE_CSE_CX");
  if (!key || !cx) throw new Error("Google Custom Search is not configured.");
  const url = new URL("https://www.googleapis.com/customsearch/v1");
  url.searchParams.set("q", query);
  url.searchParams.set("key", key);
  url.searchParams.set("cx", cx);
  url.searchParams.set("num", String(Math.min(limit, 10)));
  const response = await fetch(url, { signal: AbortSignal.timeout(4_000) });
  if (!response.ok) throw new Error("Google Custom Search returned HTTP " + response.status);
  const body = await response.json();
  return (body?.items || []).slice(0, limit).map((item: any) => ({
    title: String(item.title || ""),
    url: String(item.link || ""),
    snippet: String(item.snippet || ""),
  })).filter((item: Result) => item.url.startsWith("https://"));
}

/** Public MediaWiki search is the no-key fallback; its limited coverage is not treated as official verification. */
async function wikipediaSearch(query: string, limit: number): Promise<Result[]> {
  const url = new URL("https://en.wikipedia.org/w/api.php");
  url.searchParams.set("action", "query");
  url.searchParams.set("list", "search");
  url.searchParams.set("srsearch", query);
  url.searchParams.set("srlimit", String(limit));
  url.searchParams.set("format", "json");
  url.searchParams.set("origin", "*");
  const response = await fetch(url, {
    headers: { "User-Agent": "RykoCollection/1.0 (comic origin classification)" },
    signal: AbortSignal.timeout(4_000),
  });
  if (!response.ok) throw new Error("Wikipedia search returned HTTP " + response.status);
  const body = await response.json();
  return (body?.query?.search || []).slice(0, limit).map((item: any) => ({
    title: String(item.title || ""),
    url: "https://en.wikipedia.org/wiki/" + encodeURIComponent(String(item.title || "").replaceAll(" ", "_")),
    snippet: String(item.snippet || "").replace(/<[^>]*>/g, " ").replace(/&quot;/g, '"').replace(/&#039;/g, "'"),
  }));
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") {
    return Response.json({ error: "Method not allowed", results: [] }, { status: 405, headers: corsHeaders });
  }
  try {
    const suppliedKey = req.headers.get("apikey") || "";
    const validKeys = configuredPublishableKeys();
    if (!suppliedKey || (validKeys.length > 0 && !validKeys.includes(suppliedKey))) {
      return Response.json({ error: "Invalid Supabase publishable key.", results: [] }, { status: 401, headers: corsHeaders });
    }
    const body = await req.json().catch(() => ({}));
    const query = String(body?.query || "").trim().slice(0, 240);
    const limit = Math.max(1, Math.min(5, Number(body?.limit) || 5));
    if (query.length < 3) {
      return Response.json({ error: "Search query is too short.", results: [] }, { status: 400, headers: corsHeaders });
    }

    let results: Result[] = [];
    let provider = "";
    if (Deno.env.get("BRAVE_SEARCH_API_KEY")) {
      results = await braveSearch(query, limit);
      provider = "Brave Search";
    } else if (Deno.env.get("GOOGLE_CSE_API_KEY") && Deno.env.get("GOOGLE_CSE_CX")) {
      results = await googleSearch(query, limit);
      provider = "Google Custom Search";
    } else {
      results = await wikipediaSearch(query, limit);
      provider = "Wikipedia Search (fallback)";
    }
    const unique = [...new Map(results.map((item) => [
      item.url.toLowerCase().split("#")[0].split("?")[0].replace(/\/$/, ""), item,
    ])).values()].slice(0, limit);
    return Response.json({ results: unique, provider }, {
      headers: { ...corsHeaders, "Cache-Control": "public, max-age=60" },
    });
  } catch (error) {
    const message = error instanceof Error ? error.message : "Comic search failed.";
    return Response.json({ error: message, results: [] }, {
      status: 502, headers: { ...corsHeaders, "Cache-Control": "no-store" },
    });
  }
});
