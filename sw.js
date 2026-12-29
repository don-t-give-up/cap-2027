// Cap 2027 service worker: works offline and sends the morning and evening reminders.
const CACHE = 'cap2027-v17';
const FILES = ['./', './index.html', './manifest.json', './icon-192.png', './icon-512.png', './icon-maskable.png', './apple-touch-icon.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(k => Promise.all(k.filter(x => x !== CACHE).map(x => caches.delete(x)))).then(() => self.clients.claim()));
});
// Network first (so updates arrive), cache when offline.
self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET' || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith(fetch(e.request).then(r => {
    const copy = r.clone();
    caches.open(CACHE).then(c => c.put(e.request, copy));
    return r;
  }).catch(() => caches.match(e.request, { ignoreSearch: true }).then(r => r || caches.match('./index.html'))));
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
  if (slot === 'm' && now.getDay() === 1) {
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
async function onPush() {
  const t = await readKV('pushTest', 0);
  if (t && Date.now() - t < 5 * 60 * 1000) {
    await new Promise(res => { const r = indexedDB.open('cap2027', 1); r.onsuccess = () => { try { r.result.transaction('kv', 'readwrite').objectStore('kv').delete('pushTest'); } catch (e) {} res(); }; r.onerror = res; });
    return self.registration.showNotification('Les rappels sont activés', { body: 'Tu recevras ton message du matin, et un rappel le soir s’il reste des choses à faire.', icon: 'icon-192.png', badge: 'icon-192.png', tag: 'cap2027' });
  }
  return remind(true);
}
self.addEventListener('push', e => e.waitUntil(onPush()));
self.addEventListener('periodicsync', e => { if (e.tag === 'rappel') e.waitUntil(remind()); });
self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil(self.clients.matchAll({ type: 'window' }).then(l => l.length ? l[0].focus() : self.clients.openWindow('./#aujourdhui')));
});
