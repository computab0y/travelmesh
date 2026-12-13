// TravelMesh widget for Scriptable (iPhone)
// Shows live departures from one station and opens TravelMesh when tapped.
// Set the station by long-pressing the widget → Edit Widget → Parameter (e.g. "Bank" or "Woking").
// Run this script once inside Scriptable to add your Rail Data key for live SWR trains (optional).
const APP = 'https://travelmesh.co.uk/';
const KEY_NAME = 'tube-routes-rdm-key';
const RDM = ['1010-live-departure-board-dep1_2', '1010-live-departure-board-dep'];
const DEFAULT_STATION = 'Woking';

const fm = FileManager.local();
const cachePath = fm.joinPath(fm.cacheDirectory(), 'tube-routes-stations.json');
const norm = s => (s || '').toLowerCase().replace(/&/g, 'and').replace(/[^a-z0-9]/g, '');
const two = n => String(n).padStart(2, '0');
const hm = d => two(d.getHours()) + ':' + two(d.getMinutes());

async function loadStations() {
  const fresh = fm.fileExists(cachePath) && Date.now() - fm.modificationDate(cachePath).getTime() < 7 * 864e5;
  if (fresh) return JSON.parse(fm.readString(cachePath));
  try {
    const j = await new Request(APP + 'stations.json').loadJSON();
    fm.writeString(cachePath, JSON.stringify(j));
    return j;
  } catch (e) {
    if (fm.fileExists(cachePath)) return JSON.parse(fm.readString(cachePath));
    throw e;
  }
}

function findStation(data, q) {
  const n = norm(q);
  return data.stations.find(s => norm(s.n) === n) || data.stations.find(s => norm(s.n).startsWith(n)) || data.stations.find(s => norm(s.n).includes(n));
}

function cleanDest(n) {
  return (n || '').replace(/ (Underground|DLR|Rail|London Overground)? ?Station.*$/i, '').replace(/ \(.*\)$/, '').trim();
}

function nrTime(hhmm, ref) {
  if (!/^\d\d:\d\d$/.test(hhmm || '')) return null;
  const [h, m] = hhmm.split(':').map(Number);
  const d = new Date(ref);
  d.setHours(h, m, 0, 0);
  if (d - ref < -6 * 3600e3) d.setDate(d.getDate() + 1);
  return d;
}

async function tflDepartures(data, st) {
  const rows = [];
  for (const id of st.t || []) {
    try {
      const a = await new Request('https://api.tfl.gov.uk/StopPoint/' + id + '/Arrivals').loadJSON();
      for (const p of a) {
        const line = data.lines[p.lineId];
        if (!line || norm(cleanDest(p.destinationName)) === norm(st.n)) continue;
        rows.push({ t: new Date(p.expectedArrival), dest: cleanDest(p.destinationName) || p.towards || '', line: line.n, colour: line.c, note: (p.platformName || '').replace(/^.*?- ?/, '') });
      }
    } catch (e) { /* skip this stop */ }
  }
  return rows;
}

async function railDepartures(data, st) {
  if (!st.c || !Keychain.contains(KEY_NAME)) return [];
  const key = Keychain.get(KEY_NAME);
  for (const base of RDM) {
    try {
      const r = new Request('https://api1.raildata.org.uk/' + base + '/LDBWS/api/20220120/GetDepBoardWithDetails/' + st.c + '?numRows=8');
      r.headers = { 'x-apikey': key };
      const j = await r.loadJSON();
      if (r.response && r.response.statusCode && r.response.statusCode >= 400) continue;
      const now = new Date();
      return (j.trainServices || []).map(s => {
        const sd = nrTime(s.std, now), ed = nrTime(s.etd, now) || sd;
        const late = s.etd && s.etd !== 'On time' && /\d/.test(s.etd);
        const note = /cancel/i.test(s.etd || '') ? 'Cancelled' : late ? 'was ' + s.std : (s.platform ? 'Platform ' + s.platform : '');
        return sd && { t: ed, dest: (s.destination && s.destination[0] && s.destination[0].locationName) || '', line: data.swr.n, colour: data.swr.c, note };
      }).filter(Boolean);
    } catch (e) { /* try the other product path */ }
  }
  return [];
}

async function setKey() {
  const a = new Alert();
  a.title = 'Rail Data key';
  a.message = 'Paste your Rail Data Marketplace Consumer key for live SWR trains. It is stored in Scriptable’s Keychain on this iPhone only.';
  a.addSecureTextField('Consumer key', '');
  a.addAction('Save');
  if (Keychain.contains(KEY_NAME)) a.addDestructiveAction('Remove key');
  a.addCancelAction('Cancel');
  const i = await a.presentAlert();
  if (i === 0 && a.textFieldValue(0).trim()) Keychain.set(KEY_NAME, a.textFieldValue(0).trim());
  if (i === 1 && Keychain.contains(KEY_NAME)) Keychain.remove(KEY_NAME);
}

async function build() {
  const family = config.widgetFamily || 'medium';
  const max = family === 'small' ? 3 : family === 'large' ? 9 : 4;
  const w = new ListWidget();
  w.backgroundColor = Color.white();
  w.setPadding(12, 14, 12, 14);
  const want = (args.widgetParameter || DEFAULT_STATION).trim();
  let data, st;
  try { data = await loadStations(); st = findStation(data, want); } catch (e) { /* offline */ }
  const title = w.addText(st ? st.n : want);
  title.font = Font.boldSystemFont(family === 'small' ? 14 : 16);
  title.textColor = new Color('#14171f');
  title.lineLimit = 1;
  w.addSpacer(6);
  if (!st) {
    const t = w.addText(data ? 'Station not found. Edit the widget and set its parameter to a station name.' : 'Can’t load stations. Check your connection.');
    t.font = Font.systemFont(12); t.textColor = new Color('#5e6370');
    return w;
  }
  w.url = APP + '?station=' + encodeURIComponent(st.n);
  const now = Date.now();
  const rows = (await tflDepartures(data, st)).concat(await railDepartures(data, st))
    .filter(r => r.t.getTime() > now - 30000).sort((a, b) => a.t - b.t).slice(0, max);
  if (!rows.length) {
    const t = w.addText(st.c && !Keychain.contains(KEY_NAME) && !(st.t || []).length ? 'Run this script in Scriptable to add your Rail Data key for live SWR trains.' : 'No live departures right now.');
    t.font = Font.systemFont(12); t.textColor = new Color('#5e6370');
  }
  for (const r of rows) {
    const row = w.addStack();
    row.layoutHorizontally();
    row.centerAlignContent();
    const bar = row.addStack();
    bar.size = new Size(4, family === 'small' ? 22 : 26);
    bar.cornerRadius = 2;
    bar.backgroundColor = new Color(r.colour);
    row.addSpacer(7);
    const m = Math.max(0, Math.round((r.t - now) / 60000));
    const mins = row.addText(m ? m + ' min' : 'due');
    mins.font = Font.boldSystemFont(13);
    mins.textColor = new Color('#14171f');
    if (family !== 'small') { mins.minimumScaleFactor = 0.8; }
    row.addSpacer(7);
    const col = row.addStack();
    col.layoutVertically();
    const d = col.addText(r.dest || r.line);
    d.font = Font.mediumSystemFont(12); d.lineLimit = 1; d.textColor = new Color('#14171f');
    if (family !== 'small') {
      const s = col.addText(r.line + (r.note ? ' · ' + r.note : ''));
      s.font = Font.systemFont(10); s.lineLimit = 1; s.textColor = new Color(/Cancel|was/.test(r.note || '') ? '#b3261e' : '#5e6370');
    }
    row.addSpacer();
    w.addSpacer(4);
  }
  w.addSpacer();
  const f = w.addText('Updated ' + hm(new Date()));
  f.font = Font.systemFont(9); f.textColor = new Color('#8a8f99');
  w.refreshAfterDate = new Date(Date.now() + 60 * 1000);
  return w;
}

if (config.runsInWidget) {
  Script.setWidget(await build());
} else {
  const a = new Alert();
  a.title = 'TravelMesh widget';
  a.message = 'Preview the widget, or add your Rail Data key for live SWR trains.';
  a.addAction('Preview widget');
  a.addAction(Keychain.contains(KEY_NAME) ? 'Change Rail Data key' : 'Add Rail Data key');
  a.addCancelAction('Close');
  const i = await a.presentAlert();
  if (i === 0) (await build()).presentMedium();
  if (i === 1) await setKey();
}
Script.complete();
