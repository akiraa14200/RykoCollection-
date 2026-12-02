import { createClient } from '@supabase/supabase-js';

// Route this project's Supabase traffic through Cloudflare. The Worker only
// caches anonymous-role GETs for explicitly public catalogue tables; Auth and
// private user requests are forwarded without caching.
const supabaseUrl = import.meta.env.VITE_SUPABASE_PROXY_URL || 'https://rykocollection-egress-cache.rykocollection.workers.dev';
const supabasePublishableKey = import.meta.env.VITE_SUPABASE_PUBLISHABLE_KEY || 'sb_publishable_XrJYTYAGNjlfPsWlP1SfUg_-yr9HBrq';

export const supabase = createClient(supabaseUrl, supabasePublishableKey, {
  auth: {
    persistSession: true,
    autoRefreshToken: true,
    detectSessionInUrl: true
  }
});
