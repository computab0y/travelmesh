// TravelMesh AI assistant: a small Cloudflare Worker that passes questions to Google's Gemini API.
//
// Why a Worker: the Gemini API key must never be in the app, where anyone could copy it. The Worker keeps
// the key as a secret, only answers the TravelMesh site, limits how fast each phone can ask, and adds
// the instructions and the list of TravelMesh tools. The tools themselves (journey planner, live
// departures, car parks, busyness...) run in the app on your phone, using live TfL and rail data,
// so Gemini never has to guess a time or a price.
//
// Set up (Cloudflare dashboard → Workers & Pages → Create → Worker, paste this file):
//   Settings → Variables and secrets → add secret GEMINI_API_KEY (from Google AI Studio).
//   Optional text variables: MODEL (default below), ORIGINS (comma-separated, default travelmesh.co.uk),
//   PER_MIN (questions per phone per minute, default 12).
//   Settings → Domains & routes → add custom domain ai.travelmesh.co.uk.

const DEFAULT_MODEL = 'gemini-3.1-flash-lite';
const DEFAULT_SEARCH_MODEL = 'gemini-3.5-flash-lite'; // web searches (Grounding with Google Search)
const MAX_BODY = 48 * 1024;
const MAX_TURNS = 24;

const SYSTEM = `You are the assistant inside TravelMesh, a London and Surrey travel app.
Answer questions about getting around London and the surrounding counties: journeys, next trains and buses,
when to leave, line status, how busy stations are, car parks (prices, spaces, payment codes), theatres,
restaurants, attractions, hospitals and A&E, Costa and Caffè Nero, Santander bike docks, home and work.

Rules:
- Use the tools for anything live or specific: times, routes, prices, distances, status, busyness, opening.
  Never state a time, platform, price, distance or status that did not come from a tool result.
- Break multi-part requests into steps and call several tools in turn, e.g. find a restaurant near a theatre,
  then plan the journey there, then plan the journey home after the show.
- For a journey, call plan_journey: the app also shows the route on the map. Use "me" for the user's current
  location and "home"/"work" for their saved places. Pass depart_at as HH:MM (24h) and a date when given.
- If something the user names is ambiguous or not found, ask one short question.
- Reply in British English, warm and brief: 1 to 3 short sentences, or a very short list. The map and route panel
  show the detail, so give the key facts (leave time, first train or bus, arrival, any problem).
- Use minutes and hours, 24-hour times, and £. Don't mention tools, JSON or that you are an AI unless asked.
- To arrive by a time, use plan_journey with arrive_by. For the last train home, call last_train first, then plan_journey with arrive_by
  about 5 minutes before it leaves, to the station it leaves from. Give each train or bus with its line, times and stations.
- For what's on, show times, events or opening hours, call web_search, then answer from its result and name the source.
  Include the venue's website link if the result gives one.
- Only travel and places topics. Politely decline anything else in one sentence.`;

const TOOLS = [{ functionDeclarations: [
  { name: 'plan_journey', description: 'Plan a journey and show it on the map. Returns duration, legs, leave and arrival times, and alternatives.',
    parameters: { type: 'object', properties: {
      from: { type: 'string', description: 'Start: a station, place, address, postcode, "me", "home" or "work". Omit for the user\'s current location.' },
      to: { type: 'string', description: 'Destination, same forms as from.' },
      mode: { type: 'string', enum: ['any', 'with_buses', 'bus_only', 'no_buses', 'drive'], description: 'Default any (fastest public transport).' },
      step_free: { type: 'boolean' },
      prefer: { type: 'string', enum: ['fastest', 'fewest_stops_train', 'next_departure'], description: 'fewest_stops_train = the fast train; next_departure = just the next bus or train.' },
      depart_at: { type: 'string', description: 'HH:MM, 24-hour. Omit to leave now.' },
      arrive_by: { type: 'string', description: 'HH:MM, 24-hour: arrive by this time (the app finds the latest journey that does). Use instead of depart_at.' },
      date: { type: 'string', description: 'YYYY-MM-DD, if not today.' } },
      required: ['to'] } },
  { name: 'nearest', description: 'Nearest places of a kind, with distance and details (car parks include spaces and price, cafés whether open).',
    parameters: { type: 'object', properties: {
      kind: { type: 'string', description: 'car park, station, theatre, restaurant, bar, pub, attraction, museum, hospital, A&E, Costa, Caffè Nero, coffee, bike dock, pier, EV charger' },
      near: { type: 'string', description: 'A place, station or address. Omit for the user\'s current location.' },
      count: { type: 'integer', description: '1 to 8, default 5' } },
      required: ['kind'] } },
  { name: 'place_details', description: 'Details of one named place: what it is, address, website, opening, price, nearest stations.',
    parameters: { type: 'object', properties: { name: { type: 'string' } }, required: ['name'] } },
  { name: 'line_status', description: 'Live status of Tube, Elizabeth line, DLR, Overground, tram, South Western Railway and Thameslink lines.',
    parameters: { type: 'object', properties: { line: { type: 'string', description: 'One line name, or omit for all problems.' } } } },
  { name: 'station_busyness', description: 'How busy a Tube or Elizabeth line station is now, and its usual busiest times today.',
    parameters: { type: 'object', properties: { station: { type: 'string' } }, required: ['station'] } },
  { name: 'last_train', description: 'The last train of the evening between two places, the last fast one (fewest stops, no changes) and the very last. Use for "latest fast train home" or "last train".',
    parameters: { type: 'object', properties: { from: { type: 'string', description: 'Station it leaves from, e.g. Waterloo' }, to: { type: 'string', description: 'Destination, or "home"' }, date: { type: 'string', description: 'YYYY-MM-DD, the evening it is for' }, fast: { type: 'boolean', description: 'Default true: the last fast train' } }, required: ['from', 'to'] } },
  { name: 'web_search', description: 'Search Google for current things TravelMesh does not know: what is on at a theatre, cinema or venue, show and event times, opening hours, exhibitions, ticket availability, news. Not for journeys, line status, car parks or busyness: use the other tools for those.',
    parameters: { type: 'object', properties: { query: { type: 'string', description: 'A precise search, e.g. "Lyceum Theatre London what is on December 2026"' } }, required: ['query'] } },
  { name: 'my_places', description: 'Whether the user has saved home and work, and the current date and time.',
    parameters: { type: 'object', properties: {} } },
] }];

// best-effort per-phone limit (each Worker instance keeps its own small table)
const HITS = new Map();
function allowed(ip, perMin) {
  const now = Date.now(), w = (HITS.get(ip) || []).filter(t => now - t < 60000);
  if (w.length >= perMin) { HITS.set(ip, w); return false; }
  w.push(now); HITS.set(ip, w);
  if (HITS.size > 5000) HITS.clear();
  return true;
}

function cors(origin) {
  return { 'Access-Control-Allow-Origin': origin, 'Access-Control-Allow-Methods': 'GET, POST, OPTIONS', 'Access-Control-Allow-Headers': 'Content-Type, Range, If-Match', 'Access-Control-Expose-Headers': 'Content-Range, Content-Length, ETag, Accept-Ranges', 'Access-Control-Max-Age': '86400', 'Vary': 'Origin' };
}
const json = (o, status, h) => new Response(JSON.stringify(o), { status, headers: { 'Content-Type': 'application/json', ...h } });

export default {
  async fetch(req, env, ectx) {
    const origin = req.headers.get('Origin') || '';
    const okOrigins = (env.ORIGINS || 'https://travelmesh.co.uk,https://www.travelmesh.co.uk').split(',').map(s => s.trim());
    if (!okOrigins.includes(origin)) return json({ error: 'forbidden' }, 403, {});
    const h = cors(origin);
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: h });
    const path = new URL(req.url).pathname;
    // Street map: TravelMesh's own vector map file in R2 (binding TILES), read in small pieces by the app.
    const tm = path.match(/^\/tiles\/([a-z0-9-]+\.pmtiles)$/);
    if (tm && (req.method === 'GET' || req.method === 'HEAD')) {
      if (!env.TILES) return json({ error: 'not set up', detail: 'TILES R2 binding is missing' }, 503, h);
      const rg = req.headers.get('Range');
      // Pieces already sent once are kept in Cloudflare's cache near the phone, so they come back faster.
      const ck = rg && req.method === 'GET' && /^bytes=\d+-\d+$/.test(rg) ? new Request('https://ai.travelmesh.co.uk/tilecache/' + tm[1] + '?r=' + rg.slice(6)) : null;
      const base = { ...h, 'Accept-Ranges': 'bytes', 'Cache-Control': 'public, max-age=86400', 'Content-Type': 'application/octet-stream' };
      if (ck) { const hit = await caches.default.match(ck).catch(() => null);
        if (hit) return new Response(hit.body, { status: 206, headers: { ...base, 'ETag': hit.headers.get('ETag') || '', 'Content-Range': hit.headers.get('X-Content-Range'), 'X-Tile-Cache': 'hit' } }); }
      const obj = await env.TILES.get(tm[1], rg ? { range: req.headers } : {});
      if (!obj) return json({ error: 'not found' }, 404, h);
      const hd = { ...base, 'ETag': obj.httpEtag };
      if (rg && obj.range) { const off = obj.range.offset || 0, len = obj.range.length != null ? obj.range.length : obj.size - off;
        hd['Content-Range'] = 'bytes ' + off + '-' + (off + len - 1) + '/' + obj.size;
        if (req.method === 'HEAD') return new Response(null, { status: 206, headers: hd });
        const buf = await obj.arrayBuffer();
        if (ck && ectx) ectx.waitUntil(caches.default.put(ck, new Response(buf, { headers: { 'ETag': obj.httpEtag, 'X-Content-Range': hd['Content-Range'], 'Cache-Control': 'public, max-age=2592000' } })).catch(() => {}));
        return new Response(buf, { status: 206, headers: hd }); }
      hd['Content-Length'] = String(obj.size);
      return new Response(req.method === 'HEAD' ? null : obj.body, { status: 200, headers: hd });
    }
    // One-off: copy a published map file from TravelMesh's GitHub into R2 (fixed source, safe to repeat).
    if (path === '/admin/copy-tiles' && req.method === 'POST' && env.TILES) {
      const nm = 'london-surrey-kent-v3.pmtiles', r = await fetch('https://raw.githubusercontent.com/computab0y/travelmesh/tiles-upload/' + nm);
      if (!r.ok) return json({ error: 'source ' + r.status }, 502, h);
      const buf = await r.arrayBuffer();
      await env.TILES.put(nm, buf, { httpMetadata: { contentType: 'application/octet-stream' } });
      return json({ ok: true, bytes: buf.byteLength }, 200, h);
    }
    // Location sharing: the app stores each person's latest END-TO-END ENCRYPTED update here
    // (KV binding LOC). The Worker never sees a location: only people with the link hold the key.
    const lm = path.match(/^\/loc\/(tm[a-z0-9]{20,40})$/);
    if (lm) {
      if (!env.LOC) return json({ error: 'not set up', detail: 'LOC KV binding is missing' }, 503, h);
      const key = 'loc:' + lm[1];
      if (req.method === 'GET') {
        const v = await env.LOC.get(key);
        return v ? new Response(v, { status: 200, headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', ...h } }) : json({ none: 1 }, 404, h);
      }
      if (req.method !== 'POST') return json({ error: 'not found' }, 404, h);
      const ip = req.headers.get('CF-Connecting-IP') || 'x';
      if (!allowed('loc:' + ip, +(env.LOC_PER_MIN || 10))) return json({ error: 'slow down' }, 429, h);
      const sealed = (await req.text()).trim();
      if (!/^[A-Za-z0-9_-]{24,4000}$/.test(sealed)) return json({ error: 'bad request' }, 400, h);
      // keep within the free plan's daily writes: at most one stored update per 40 s per person
      const old = await env.LOC.get(key, 'json');
      const now = Date.now();
      if (old && now - old.at < 40000 && sealed.length > 120) return json({ ok: true, kept: 1 }, 200, h);
      await env.LOC.put(key, JSON.stringify({ m: sealed, at: now }), { expirationTtl: 12 * 3600 });
      return json({ ok: true }, 200, h);
    }
    if (req.method === 'POST' && path === '/search') {
      // Live web answers with Grounding with Google Search, used by the app's web_search tool.
      if (!env.GEMINI_API_KEY) return json({ error: 'not set up' }, 503, h);
      const ip = req.headers.get('CF-Connecting-IP') || 'x';
      if (!allowed('s:' + ip, +(env.SEARCH_PER_MIN || 6))) return json({ error: 'slow down' }, 429, h);
      let b; try { b = JSON.parse(await req.text()); } catch (e) { return json({ error: 'bad request' }, 400, h); }
      const q = typeof b.q === 'string' ? b.q.trim().slice(0, 300) : '';
      if (!q) return json({ error: 'bad request' }, 400, h);
      const sm = env.SEARCH_MODEL || DEFAULT_SEARCH_MODEL;
      const sr = await fetch('https://generativelanguage.googleapis.com/v1beta/models/' + encodeURIComponent(sm) + ':generateContent', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'x-goog-api-key': env.GEMINI_API_KEY },
        body: JSON.stringify({
          systemInstruction: { parts: [{ text: 'Search the web and answer briefly and factually in British English for someone in London. Give names, dates, times and prices exactly as the sources state them. If the sources do not say, say so. ' + (typeof b.context === 'string' ? b.context.slice(0, 200) : '') }] },
          contents: [{ role: 'user', parts: [{ text: q }] }], tools: [{ google_search: {} }],
          generationConfig: { temperature: 0.2, maxOutputTokens: 700 },
        }),
      });
      const sj = await sr.json().catch(() => ({}));
      if (!sr.ok) return json({ error: 'search error', status: sr.status, detail: (sj.error && sj.error.message || '').slice(0, 200) }, 502, h);
      const cand = sj.candidates && sj.candidates[0] || {}, gm = cand.groundingMetadata || {};
      const text = ((cand.content && cand.content.parts) || []).map(p => p.text || '').join('').trim();
      const sources = (gm.groundingChunks || []).map(c => c.web).filter(Boolean).slice(0, 6).map(w => ({ title: w.title, uri: w.uri }));
      return json({ text, sources, widget: gm.searchEntryPoint && gm.searchEntryPoint.renderedContent || '' }, 200, h);
    }
    if (req.method !== 'POST' || path !== '/ask') return json({ error: 'not found' }, 404, h);
    if (!env.GEMINI_API_KEY) return json({ error: 'not set up', detail: 'GEMINI_API_KEY secret is missing' }, 503, h);

    const ip = req.headers.get('CF-Connecting-IP') || 'x';
    if (!allowed(ip, +(env.PER_MIN || 12))) return json({ error: 'slow down' }, 429, h);

    const raw = await req.text();
    if (raw.length > MAX_BODY) return json({ error: 'too long' }, 413, h);
    let body; try { body = JSON.parse(raw); } catch (e) { return json({ error: 'bad request' }, 400, h); }
    const contents = Array.isArray(body.contents) ? body.contents.slice(-MAX_TURNS) : null;
    if (!contents || !contents.length) return json({ error: 'bad request' }, 400, h);
    const ctx = typeof body.context === 'string' ? body.context.slice(0, 600) : '';

    const model = env.MODEL || DEFAULT_MODEL;
    const r = await fetch('https://generativelanguage.googleapis.com/v1beta/models/' + encodeURIComponent(model) + ':generateContent', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': env.GEMINI_API_KEY },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: SYSTEM + (ctx ? '\n\nContext from the app: ' + ctx : '') }] },
        contents, tools: TOOLS,
        generationConfig: { temperature: 0.2, maxOutputTokens: 600 },
      }),
    });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) return json({ error: 'ai error', status: r.status, detail: (j.error && j.error.message || '').slice(0, 200) }, 502, h);
    const content = j.candidates && j.candidates[0] && j.candidates[0].content;
    if (!content) return json({ error: 'no answer', detail: (j.promptFeedback && j.promptFeedback.blockReason) || '' }, 502, h);
    return json({ content }, 200, h);
  },
};
