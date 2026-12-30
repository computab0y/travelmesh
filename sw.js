// TravelMesh service worker: keeps the app working offline.
const CACHE = 'travelmesh-v132';
// Street map tiles you have looked at are kept (up to MAXT) so the street map also works offline.
const TILES = 'travelmesh-tiles', MAXT = 4000;
let trimming = false;
// TravelMesh's own street map is read in pieces; pieces you have seen are kept (up to MAXV) so it opens instantly and works offline.
const VT = 'travelmesh-vt', MAXV = 3000;
let vtrim = false;
async function trimVT() { if (vtrim) return; vtrim = true; try { const c = await caches.open(VT), ks = await c.keys(); for (let i = 0; i < ks.length - MAXV; i++) await c.delete(ks[i]); } catch (e) {} vtrim = false; }
async function trimTiles() { if (trimming) return; trimming = true; try { const c = await caches.open(TILES), ks = await c.keys(); for (let i = 0; i < ks.length - MAXT; i++) await c.delete(ks[i]); } catch (e) {} trimming = false; }
const SHELL = ['./app/', './app/index.html', './manifest.webmanifest', './icon-192.png', './icon-512.png', './icon-maskable-512.png', './apple-touch-icon.png', './favicon.png', './board.html', './stations.json'];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE && k !== TILES && k !== VT).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  // The app page: try the network first so updates arrive, fall back to the cached copy offline.
  if (req.mode === 'navigate') {
    // only the app's own pages; downloads such as the Android app go straight to the network
    if (url.origin !== location.origin || !/^\/(app\/(index\.html)?|board\.html|index\.html)?$/.test(url.pathname)) return;
    const isApp = /^\/app\//.test(url.pathname), page = /\/board\.html$/.test(url.pathname) ? './board.html' : isApp ? './app/index.html' : './index.html';
    // If the app has moved to a new address, keep opening the saved copy here so it can offer to move your settings.
    e.respondWith(fetch(req, { redirect: 'manual' }).then(r => { if (r.type === 'opaqueredirect') return caches.match(page).then(h => h || fetch(req)); if (r.ok) { const c = r.clone(); caches.open(CACHE).then(x => x.put(page, c)); } return r; })
      .catch(() => caches.match(page)));
    return;
  }
  // Website pages' styles and pictures: network first, so changes to the website show straight away.
  if (url.origin === location.origin && url.pathname.startsWith('/site/')) {
    e.respondWith(fetch(req).then(r => { if (r.ok) { const c = r.clone(); caches.open(CACHE).then(x => x.put(req, c)); } return r; }).catch(() => caches.match(req)));
    return;
  }
  // Street map pieces: keyed by file and byte range (a file's name changes whenever its contents do).
  const rg = req.headers.get('Range');
  if (url.hostname === 'ai.travelmesh.co.uk' && url.pathname.startsWith('/tiles/') && rg && /^bytes=\d+-\d+$/.test(rg)) {
    const key = url.origin + url.pathname + '?r=' + rg.slice(6);
    e.respondWith(caches.open(VT).then(c => c.match(key).then(hit => {
      if (hit) return new Response(hit.body, { status: 206, headers: { 'Content-Type': 'application/octet-stream', 'Content-Range': hit.headers.get('X-Content-Range'), 'ETag': hit.headers.get('ETag') || '' } });
      return fetch(req).then(async r => {
        if (r.status === 206) { const b = await r.clone().arrayBuffer(); c.put(key, new Response(b, { headers: { 'X-Content-Range': r.headers.get('Content-Range') || '', 'ETag': r.headers.get('ETag') || '' } })).catch(() => {}); if (Math.random() < 0.02) trimVT(); }
        return r;
      });
    })));
    return;
  }
  // OpenStreetMap tiles: use the saved copy if there is one (no extra load on OpenStreetMap), else fetch and keep it.
  // The oldest are dropped once there are more than MAXT, so the map refreshes over time.
  if (url.hostname === 'tile.openstreetmap.org') {
    e.respondWith(caches.open(TILES).then(c => c.match(req).then(hit => hit || fetch(req).then(r => {
      if (r.ok || r.type === 'opaque') { c.put(req, r.clone()); if (Math.random() < 0.02) trimTiles(); }
      return r;
    }))));
    return;
  }
  // Everything else (icons, fonts): cache first, then network.
  if (url.origin === location.origin || /fonts\.(googleapis|gstatic)\.com$|(^|\.)wikipedia\.org$|(^|\.)wikimedia\.org$/.test(url.hostname)) {
    e.respondWith(caches.match(req).then(hit => hit || fetch(req).then(r => {
      if (r.ok || r.type === 'opaque') { const c = r.clone(); caches.open(CACHE).then(x => x.put(req, c)); }
      return r;
    })));
  }
});
