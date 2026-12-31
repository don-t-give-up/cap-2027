// Cap 2027 service worker: works offline and sends the morning and evening reminders.
const CACHE = 'cap2027-v52';
const FILES = ['./', './index.html', './manifest.json', './icon-192.png', './icon-512.png', './icon-maskable.png', './apple-touch-icon.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(k => Promise.all(k.filter(x => x !== CACHE).map(x => caches.delete(x)))).then(() => self.clients.claim()));
});
// Network first (so updates arrive), cache when offline.
// A bad answer from the site (404, 5xx, for example for a few seconds during an update) is never shown or kept:
// the saved copy of the app opens instead.
const fromCache = req => caches.match(req, { ignoreSearch: true }).then(r => r || (req.mode === 'navigate' ? caches.match('./index.html').then(x => x || caches.match('./')) : null));
self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET' || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith(fetch(e.request).then(r => {
    if (!r.ok) return fromCache(e.request).then(c => c || r);
    const copy = r.clone();
    caches.open(CACHE).then(c => c.put(e.request, copy));
    return r;
  }).catch(() => fromCache(e.request).then(r => r || Response.error())));
});

const pad = n => String(n).padStart(2, '0');
const ymd = d => d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());
const dowOf = s => { const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d).getDay(); };
const rec = t => t.repeat && t.repeat !== 'none';
function occurs(t, d) {
  if (!rec(t)) return t.due === d;
  if (d < t.created) return false;
  if (t.repeat === 'daily') return true;
  if (t.repeat === 'weekdays') { const w = dowOf(d); return w > 0 && w < 6; }
  if (t.repeat === 'weekly') return dowOf(d) === dowOf(t.due || t.created);
  return false;
}
function readKV(key, fallback) {
  return new Promise(res => {
    const r = indexedDB.open('cap2027', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => res(fallback);
    r.onsuccess = () => {
      try {
        const g = r.result.transaction('kv').objectStore('kv').get(key);
        g.onsuccess = () => res(g.result || fallback);
        g.onerror = () => res(fallback);
      } catch (e) { res(fallback); }
    };
  });
}
// Résolutions : même règle que dans l'appli. Un jour sans en tenir aucune, l'appli se fissure ; au bout de 4, elle craque.
const addDays = (s, n) => { const [y, m, d] = s.split('-').map(Number); return ymd(new Date(y, m - 1, d + n)); };
function rHeld(r, d, today) {
  if (d < (r.start || today)) return false;
  const v = (r.log || {})[d];
  if (r.k === 'qte') return (+v || 0) >= r.n;
  if (r.k === 'arret') return d < today && !(r.rel || {})[d];
  return !!v;
}
function crackOf(prof, d) {
  const L = prof.resos || [];
  if (!L.length) return { lvl: 0, today: false, n: 0 };
  const held = L.some(r => r.k !== 'arret' && rHeld(r, d, d));
  if (held) return { lvl: 0, today: true, n: L.length };
  const st = L.map(r => r.start || d).sort()[0];
  let miss = 0;
  for (let x = addDays(d, -1), i = 0; i < 10 && x >= st && !L.some(r => rHeld(r, x, d)); i++) { miss++; x = addDays(x, -1); }
  return { lvl: Math.min(4, miss), today: false, n: L.length, names: L.filter(r => r.k !== 'arret').map(r => r.t) };
}
async function badge(lvl) {
  try { if (lvl > 0) await self.navigator.setAppBadge(lvl); else await self.navigator.clearAppBadge(); } catch (e) {}
}
const toMin = s => { const [h, m] = String(s || '').split(':').map(Number); return (h || 0) * 60 + (m || 0); };
async function remind(push) {
  const now = new Date(), d = ymd(now), nm = now.getHours() * 60 + now.getMinutes();
  const prof = await readKV('profile', {});
  const n = Object.assign({ m: true, mt: '08:30', s: true, st: '20:30' }, prof.notif || {});
  let slot = n.m && nm >= toMin(n.mt) && nm < toMin(n.mt) + 180 ? 'm' : n.s && nm >= toMin(n.st) && nm < 23 * 60 + 30 ? 's' : '';
  if (push && !slot) slot = nm < 14 * 60 ? 'm' : 's';
  if (!slot) return;
  const c = await caches.open(CACHE), key = new Request('./__last-reminder');
  const last = await c.match(key).then(r => r ? r.text() : '');
  if (last === d + slot && !push) return;
  const tasks = await readKV('tasks', []);
  const open = tasks.filter(t => occurs(t, d) && !(rec(t) ? t.log && t.log[d] : t.done));
  const late = tasks.filter(t => !rec(t) && !t.done && t.due && t.due < d);
  let title, body;
  const ck = crackOf(prof, d);
  await badge(ck.lvl);
  const nm1 = ck.names && ck.names.length ? ck.names.slice(0, 2).join(', ') + (ck.names.length > 2 ? '…' : '') : '';
  if (ck.lvl >= 4) {
    title = '💔 Ton appli a craqué';
    body = 'Ça fait plusieurs jours sans tes résolutions. Ouvre Cap 2027 et tiens-en une aujourd’hui pour la réparer' + (nm1 ? ' : ' + nm1 + '.' : '.');
  } else if (ck.lvl === 3) {
    title = '⚠️ Ton appli va craquer !';
    body = '3 jours sans tes résolutions. Tiens-en une aujourd’hui avant qu’elle casse' + (nm1 ? ' : ' + nm1 + '.' : '.');
  } else if (ck.lvl >= 1) {
    title = '⚠️ Ton appli se fissure';
    body = (ck.lvl === 1 ? 'Aucune résolution tenue hier.' : '2 jours sans tes résolutions.') + ' Répare-la en tenant une résolution aujourd’hui' + (nm1 ? ' : ' + nm1 + '.' : '.');
  } else if (slot === 's' && ck.n && !ck.today && nm1) {
    title = 'Tes résolutions t’attendent';
    body = 'Tu n’as pas encore tenu tes résolutions aujourd’hui (' + nm1 + '). Sinon, demain, ton appli se fissure.';
  } else if (slot === 'm' && now.getDay() === 1) {
    title = 'Nouvelle semaine' + (prof.name ? ', ' + prof.name : '') + ' !';
    body = 'Ouvre Cap 2027 pour voir le bilan de ta semaine et ta place au classement. Ne lâche rien.';
  } else if (slot === 'm') {
    title = 'Bonne journée' + (prof.name ? ' ' + prof.name : '') + ' !';
    body = 'Reste concentré sur cette journée. N’oublie pas de faire ce que tu dois faire' + (open.length ? ` : ${open.length} chose${open.length > 1 ? 's' : ''} t’attend${open.length > 1 ? 'ent' : ''}.` : '.') + ' Ne lâche rien.';
  } else {
    const f = [...open, ...late];
    if (!f.length) {
      if (!push) return;
      title = 'Journée bouclée !';
      body = 'Tout ce que tu avais prévu est fait. Bravo, repose-toi.';
    } else {
    title = 'Attention, tu as oublié certaines choses';
    body = 'Il reste : ' + f.slice(0, 3).map(t => t.title).join(', ') + (f.length > 3 ? '…' : '') + '. Ne casse pas ta série !';
    }
  }
  await c.put(key, new Response(d + slot));
  await self.registration.showNotification(title, { body, icon: 'icon-192.png', badge: 'icon-192.png', tag: 'cap2027' });
}
// Une invitation dans une ligue ? Le service nous réveille sans contenu : on lui demande ce qu'il y a de neuf.
const API = 'https://cap2027.cap2027-resolution.workers.dev';
async function invitePush() {
  try {
    const dev = await readKV('dev', '');
    if (!/^[a-z0-9]{16,40}$/.test(dev || '')) return false;
    const ac = new AbortController(), tm = setTimeout(() => ac.abort(), 5000);
    const j = await (await fetch(API + '/inv?id=' + dev, { signal: ac.signal, cache: 'no-store' })).json();
    clearTimeout(tm);
    const l = (j && j.list) || [];
    if (!l.length) return false;
    const more = l.length > 1 ? ' Et ' + (l.length - 1) + ' autre' + (l.length > 2 ? 's' : '') + ' invitation' + (l.length > 2 ? 's' : '') + '.' : '';
    await self.registration.showNotification('👥 ' + l[0].p + ' t’invite dans sa ligue', { body: '« ' + l[0].n + ' » : un classement rien qu’entre vous. Ouvre Cap 2027 pour rejoindre.' + more, icon: 'icon-192.png', badge: 'icon-192.png', tag: 'cap2027-inv' });
    return true;
  } catch (e) { return false; }
}
async function onPush() {
  const t = await readKV('pushTest', 0);
  if (t && Date.now() - t < 5 * 60 * 1000) {
    await new Promise(res => { const r = indexedDB.open('cap2027', 1); r.onsuccess = () => { try { r.result.transaction('kv', 'readwrite').objectStore('kv').delete('pushTest'); } catch (e) {} res(); }; r.onerror = res; });
    return self.registration.showNotification('Les rappels sont activés', { body: 'Tu recevras ton message du matin, et un rappel le soir s’il reste des choses à faire.', icon: 'icon-192.png', badge: 'icon-192.png', tag: 'cap2027' });
  }
  if (await invitePush()) return;
  return remind(true);
}
self.addEventListener('push', e => e.waitUntil(onPush()));
self.addEventListener('periodicsync', e => { if (e.tag === 'rappel') e.waitUntil(remind()); });
self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil(self.clients.matchAll({ type: 'window' }).then(l => l.length ? l[0].focus() : self.clients.openWindow('./#aujourdhui')));
});
