// TravelMesh service worker: keeps the app working offline.
const CACHE = 'travelmesh-v89';
const SHELL = ['./', './index.html', './manifest.webmanifest', './icon-192.png', './icon-512.png', './icon-maskable-512.png', './apple-touch-icon.png', './favicon.png', './board.html', './stations.json'];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  // The app page: try the network first so updates arrive, fall back to the cached copy offline.
  if (req.mode === 'navigate') {
    // only the app's own pages; downloads such as the Android app go straight to the network
    if (url.origin !== location.origin || !/\/(index\.html|board\.html)?$/.test(url.pathname)) return;
    const page = /\/board\.html$/.test(url.pathname) ? './board.html' : './index.html';
    // If the app has moved to a new address, keep opening the saved copy here so it can offer to move your settings.
    e.respondWith(fetch(req, { redirect: 'manual' }).then(r => { if (r.type === 'opaqueredirect') return caches.match(page).then(h => h || fetch(req)); if (r.ok) { const c = r.clone(); caches.open(CACHE).then(x => x.put(page, c)); } return r; })
      .catch(() => caches.match(page)));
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
