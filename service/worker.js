// Cap 2027 : service des rappels (Web Push), du classement et de Strava.
// Il ne stocke que : l'adresse technique d'envoi de chaque téléphone, ses heures de rappel,
// son fuseau horaire, le nombre de choses restantes aujourd'hui, le pseudo choisi et les points
// de la semaine (pour le classement), et l'accès Strava s'il est relié.
// Aucune tâche, aucune humeur, aucun sommeil n'arrive ici.
import { DurableObject } from 'cloudflare:workers';

const CORS = {
  'access-control-allow-origin': '*',
  'access-control-allow-headers': 'content-type',
  'access-control-allow-methods': 'GET,POST,OPTIONS',
};
const json = (o, s = 200) => new Response(JSON.stringify(o), { status: s, headers: { 'content-type': 'application/json', ...CORS } });
const LG_IN = 20, LG_OWN = 10; // ligues : 20 en tout par personne, dont 10 créées (garde-fou contre les abus)
const ADMIN = `<!doctype html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>Cap 2027 · Mes joueurs</title>
<style>body{margin:0;font:15px system-ui,sans-serif;background:#f2f5ff;color:#0b1633}header{background:linear-gradient(135deg,#2563eb,#7c3aed);color:#fff;padding:22px 18px}h1{margin:0;font-size:24px}header p{margin:4px 0 0;opacity:.85}
.k{display:grid;grid-template-columns:repeat(auto-fit,minmax(140px,1fr));gap:10px;padding:14px}.k div{background:#fff;border-radius:16px;padding:12px 14px}.k b{display:block;font-size:26px}.k small{color:#5b6684}
table{width:calc(100% - 28px);margin:0 14px 24px;border-collapse:collapse;background:#fff;border-radius:16px;overflow:hidden}th,td{padding:10px 12px;text-align:left;border-bottom:1px solid #e8ecf7}th{font-size:13px;color:#5b6684;background:#f7f9ff}td.n{text-align:right;font-variant-numeric:tabular-nums}.no{color:#9aa3bd;font-style:italic}
#q{margin:0 14px 10px;width:calc(100% - 28px);box-sizing:border-box;height:44px;border:0;border-radius:12px;padding:0 14px;font-size:16px}</style></head><body>
<header><h1>Mes joueurs</h1><p>Page privée du créateur de Cap 2027. Ne partage pas ce lien.</p></header>
<div class="k" id="k"></div><input id="q" placeholder="Chercher un pseudo ou un prénom"><table><thead><tr><th>N°</th><th>Pseudo</th><th>Prénom</th><th>Arrivé le</th><th>Points 2027</th><th>Série</th><th>Ligues</th></tr></thead><tbody id="t"></tbody></table>
<script>const k=new URLSearchParams(location.search).get('k');const el=(t,x,c)=>{const e=document.createElement(t);if(x!=null)e.textContent=x;if(c)e.className=c;return e};
const day=ms=>ms?new Date(ms).toLocaleDateString('fr-FR',{day:'numeric',month:'short'})+' '+new Date(ms).toLocaleTimeString('fr-FR',{hour:'2-digit',minute:'2-digit'}):'—';
Promise.all([fetch('/stats?k='+encodeURIComponent(k)).then(r=>r.json()),fetch('/players?k='+encodeURIComponent(k)).then(r=>r.json())]).then(([s,p])=>{
 const K=document.getElementById('k');[[s.appli_android_telechargee,'téléchargements Android'],[p.length,'joueurs'],[p.filter(x=>x.fname).length,'prénoms partagés'],[s.actifs_24h,'appareils actifs 24 h'],[s.ligues,'ligues']].forEach(([v,l])=>{const d=el('div');d.append(el('b',v==null?'—':v),el('small',l));K.append(d)});
 const ord=[...p].sort((a,b)=>(a.first||9e15)-(b.first||9e15));ord.forEach((x,i)=>x.no=i+1);
 const T=document.getElementById('t'),draw=q=>{T.textContent='';p.filter(x=>!q||((x.pseudo||'')+' '+(x.fname||'')).toLowerCase().includes(q)).forEach(x=>{const r=el('tr');r.append(el('td','#'+x.no,'n'),el('td',x.pseudo||'—'),el('td',x.fname||'non partagé',x.fname?'':'no'),el('td',day(x.first)),el('td',x.ypts||0,'n'),el('td',x.streak?x.streak+' j':'—','n'),el('td',x.lg||0,'n'));T.append(r)})};
 draw('');document.getElementById('q').oninput=e=>draw(e.target.value.trim().toLowerCase());
}).catch(()=>{document.body.append(el('p','Lien invalide.'))});</script></body></html>`;
const okId = id => typeof id === 'string' && /^[a-z0-9]{16,40}$/.test(id);
const toMin = s => { const [h, m] = String(s || '').split(':').map(Number); return (h || 0) * 60 + (m || 0); };
const b64u = buf => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const b64uStr = s => b64u(new TextEncoder().encode(s));
// « Je ne suis pas un robot » : le téléphone doit faire un petit calcul (environ une seconde) que le service vérifie.
// Un robot qui voudrait créer des milliers de joueurs devrait le refaire à chaque fois.
// Emblème, succès et émoticônes affichés au classement : seulement des identifiants courts.
const deco = t => {
  let o; try { o = JSON.parse(t || 'null'); } catch (e) { return null; }
  if (!o || typeof o !== 'object') return null;
  const ok = x => typeof x === 'string' && /^[a-z0-9]{2,12}$/.test(x);
  const ls = a => Array.isArray(a) ? [...new Set(a.filter(ok))].slice(0, 40) : [];
  const r = { e: ok(o.e) ? o.e : '', b: ls(o.b), k: ls(o.k) };
  return r.e || r.b.length || r.k.length ? r : null;
};
const POW_BITS = 16;
async function powSig(env, ts) {
  const k = await crypto.subtle.importKey('raw', new TextEncoder().encode('pow:' + (env.STATS_KEY || env.VAPID_PUB || 'cap2027')), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return b64u(await crypto.subtle.sign('HMAC', k, new TextEncoder().encode(String(ts)))).slice(0, 22);
}
const zeroBits = h => { let n = 0; for (const x of h) { if (x === 0) { n += 8; continue; } n += Math.clz32(x) - 24; break; } return n; };
const SEASON = { from: '2026-12-01', label: '2027' };
const COLORS = ['#2563eb', '#e11d74', '#f97316', '#0d9488', '#7c3aed', '#16a34a', '#dc2626', '#0891b2'];
const BAD = ['con', 'pute', 'putain', 'merde', 'salop', 'nique', 'encul', 'bite', 'couill', 'nazi', 'hitler', 'pd', 'fdp', 'ntm', 'batard', 'connard', 'conne', 'sexe', 'porn', 'fuck', 'shit', 'bitch'];

function localNow(tz) {
  let p;
  try { p = new Intl.DateTimeFormat('en-CA', { timeZone: tz || 'Europe/Paris', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23', weekday: 'short' }).formatToParts(new Date()); }
  catch (e) { return localNow('Europe/Paris'); }
  const g = t => p.find(x => x.type === t).value;
  return { day: `${g('year')}-${g('month')}-${g('day')}`, min: +g('hour') * 60 + +g('minute'), wd: g('weekday') };
}
function weekOf(tz) {
  const n = localNow(tz), w = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'].indexOf(n.wd);
  const d = new Date(n.day + 'T12:00:00Z'); d.setUTCDate(d.getUTCDate() - Math.max(0, w));
  return d.toISOString().slice(0, 10);
}
function cleanNotif(n) {
  n = n && typeof n === 'object' ? n : {};
  const t = v => (/^\d{2}:\d{2}$/.test(v || '') ? v : null);
  return { m: n.m !== false, mt: t(n.mt) || '08:30', s: n.s !== false, st: t(n.st) || '20:30' };
}
function cleanPseudo(p) {
  p = String(p || '').trim().replace(/\s+/g, ' ');
  if (!/^[\p{L}\p{N}_ .-]{3,16}$/u.test(p)) return { err: 'Ton pseudo doit faire 3 à 16 caractères : lettres, chiffres, espace, point ou tiret.' };
  const n = p.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^a-z0-9]/g, '');
  const words = p.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').split(/[^a-z0-9]+/);
  if (BAD.some(b => (b.length <= 3 ? words.includes(b) : n.includes(b)))) return { err: 'Ce pseudo n’est pas accepté. Choisis-en un autre.' };
  return { p, key: n || p.toLowerCase() };
}

async function vapidHeader(env, endpoint) {
  const aud = new URL(endpoint).origin;
  const head = b64uStr(JSON.stringify({ typ: 'JWT', alg: 'ES256' }));
  const body = b64uStr(JSON.stringify({ aud, exp: Math.floor(Date.now() / 1000) + 12 * 3600, sub: env.APP_URL }));
  const key = await crypto.subtle.importKey('jwk', JSON.parse(env.VAPID_PRIV), { name: 'ECDSA', namedCurve: 'P-256' }, false, ['sign']);
  const sig = await crypto.subtle.sign({ name: 'ECDSA', hash: 'SHA-256' }, key, new TextEncoder().encode(head + '.' + body));
  return `vapid t=${head}.${body}.${b64u(sig)}, k=${env.VAPID_PUB}`;
}
async function sendPush(env, endpoint) {
  const r = await fetch(endpoint, { method: 'POST', headers: { Authorization: await vapidHeader(env, endpoint), TTL: '7200', Urgency: 'high', 'Content-Length': '0' } });
  return r.status;
}
const page = (title, text, app) => new Response(`<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title><body style="font:17px system-ui;margin:0;display:grid;place-items:center;min-height:100vh;background:#f2f5ff;color:#0b1633;text-align:center;padding:24px"><div><h1 style="font-size:26px">${title}</h1><p>${text}</p><p><a href="${app}" style="display:inline-block;background:#2563eb;color:#fff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:700">Revenir à Cap 2027</a></p></div>`, { headers: { 'content-type': 'text/html; charset=utf-8' } });

// Jour local d'une date ISO : si elle porte un décalage (+01:00), on garde sa date ; si elle est en UTC, on la convertit au fuseau de la personne.
function hday(iso, tz) {
  if (typeof iso !== 'string' || iso.length < 10) return null;
  if (/[+-]\d{2}:?\d{2}$/.test(iso)) return iso.slice(0, 10);
  const d = new Date(iso); if (isNaN(d)) return null;
  try { return new Intl.DateTimeFormat('en-CA', { timeZone: tz || 'Europe/Paris' }).format(d); } catch (e) { return iso.slice(0, 10); }
}
const SPORTS = { running: 'Course', running_treadmill: 'Course sur tapis', walking: 'Marche', hiking: 'Randonnée', biking: 'Vélo', biking_stationary: 'Vélo d’appartement', cycling: 'Vélo', swimming_pool: 'Natation', swimming_open_water: 'Natation', swimming: 'Natation', strength_training: 'Musculation', weightlifting: 'Musculation', yoga: 'Yoga', pilates: 'Pilates', dancing: 'Danse', football_american: 'Football américain', soccer: 'Foot', football: 'Foot', basketball: 'Basket', tennis: 'Tennis', badminton: 'Badminton', boxing: 'Boxe', martial_arts: 'Arts martiaux', rowing: 'Aviron', rowing_machine: 'Rameur', elliptical: 'Elliptique', stair_climbing: 'Escaliers', high_intensity_interval_training: 'HIIT', calisthenics: 'Renforcement', stretching: 'Étirements', skiing: 'Ski', snowboarding: 'Snowboard', skating: 'Patin', volleyball: 'Volley', handball: 'Hand', rugby: 'Rugby', golf: 'Golf', climbing: 'Escalade', rock_climbing: 'Escalade', other_workout: 'Séance de sport' };
function sportName(t) {
  const k = String(t || '').toLowerCase().replace(/^exercise_type_/, '').replace(/^hkworkoutactivitytype/, '').replace(/[^a-z_]/g, '');
  return SPORTS[k] || (k ? k.charAt(0).toUpperCase() + k.slice(1).replace(/_/g, ' ') : 'Séance de sport');
}

export class Hub extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY, sub TEXT, tz TEXT, notif TEXT, day TEXT, lft INTEGER DEFAULT 0, sent TEXT,
      strava TEXT, pseudo TEXT, pkey TEXT, color TEXT, wk TEXT, wpts INTEGER DEFAULT 0, total INTEGER DEFAULT 0,
      streak INTEGER DEFAULT 0, upd INTEGER DEFAULT 0)`);
    this.sql.exec('CREATE UNIQUE INDEX IF NOT EXISTS users_pkey ON users(pkey) WHERE pkey IS NOT NULL');
    this.sql.exec('CREATE INDEX IF NOT EXISTS users_wk ON users(wk, wpts)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT)');
    for (const c of ['avatar TEXT', 'deco TEXT', 'ypts INTEGER DEFAULT 0', 'yupd INTEGER DEFAULT 0', 'gdays INTEGER DEFAULT 0']) { try { this.sql.exec('ALTER TABLE users ADD COLUMN ' + c); } catch (e) {} }
    this.sql.exec('CREATE INDEX IF NOT EXISTS users_y ON users(ypts)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, first INTEGER, last INTEGER)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS snap (wk TEXT, id TEXT, rank INTEGER, PRIMARY KEY (wk, id))');
    this.sql.exec('CREATE TABLE IF NOT EXISTS champs (wk TEXT, pos INTEGER, id TEXT, pseudo TEXT, pts INTEGER, PRIMARY KEY (wk, pos))');
    this.sql.exec('CREATE TABLE IF NOT EXISTS feed (ts INTEGER, a TEXT, b TEXT)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS hrec (id TEXT, kind TEXT, rid TEXT, day TEXT, val INTEGER, info TEXT, PRIMARY KEY (id, kind, rid))');
    this.sql.exec('CREATE INDEX IF NOT EXISTS hrec_day ON hrec(id, day)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS xfer (code TEXT PRIMARY KEY, data TEXT, exp INTEGER)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS photos (k TEXT PRIMARY KEY, id TEXT UNIQUE, img BLOB, ts INTEGER)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS leagues (code TEXT PRIMARY KEY, name TEXT, owner TEXT, ts INTEGER)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS lmem (code TEXT, id TEXT, ts INTEGER, PRIMARY KEY (code, id))');
    // Invitations dans une ligue, d'un joueur à un autre (par pseudo). st : 0 en attente, 1 « Non merci ». pushed : notification déjà montrée.
    this.sql.exec('CREATE TABLE IF NOT EXISTS inv (code TEXT, too TEXT, frm TEXT, ts INTEGER, st INTEGER DEFAULT 0, pushed INTEGER DEFAULT 0, PRIMARY KEY (code, too))');
    this.sql.exec('CREATE INDEX IF NOT EXISTS lmem_id ON lmem(id)');
    try { this.sql.exec('ALTER TABLE users ADD COLUMN photo TEXT'); } catch (e) {}
    try { this.sql.exec('ALTER TABLE users ADD COLUMN hlast INTEGER DEFAULT 0'); } catch (e) {}
    // Prénom, seulement si la personne a accepté de le partager avec le créateur de l'appli (jamais montré aux autres joueurs).
    try { this.sql.exec('ALTER TABLE users ADD COLUMN fname TEXT'); } catch (e) {}
    try { this.sql.exec('ALTER TABLE users ADD COLUMN human INTEGER DEFAULT 0'); } catch (e) {}
    // Les joueurs déjà là avant la vérification « pas un robot » sont validés d'office : aucun souci pour eux.
    if (!this.sql.exec("SELECT v FROM meta WHERE k='human_mig'").toArray().length) {
      this.sql.exec('UPDATE users SET human=1 WHERE pseudo IS NOT NULL OR fname IS NOT NULL OR photo IS NOT NULL OR sub IS NOT NULL');
      this.sql.exec("INSERT INTO meta VALUES ('human_mig', '1')");
    }
    ctx.blockConcurrencyWhile(() => this.migrate());
  }
  async migrate() {
    if (this.sql.exec("SELECT v FROM meta WHERE k='kv'").toArray().length || !this.env.KV) return;
    const l = await this.env.KV.list({ prefix: 'u:' });
    for (const k of l.keys) {
      const u = await this.env.KV.get(k.name, 'json');
      if (!u) continue;
      this.sql.exec('INSERT OR IGNORE INTO users (id, sub, tz, notif, day, lft, sent, strava) VALUES (?,?,?,?,?,?,?,?)',
        k.name.slice(2), u.sub ? u.sub.endpoint : null, u.tz || null, JSON.stringify(cleanNotif(u.notif)), u.day || null, u.left || 0, u.sent || null, u.strava ? JSON.stringify(u.strava) : null);
    }
    this.sql.exec("INSERT INTO meta VALUES ('kv','1')");
  }
  get(id) { return this.sql.exec('SELECT * FROM users WHERE id=?', id).toArray()[0] || null; }
  ensure(id) { this.sql.exec('INSERT OR IGNORE INTO users (id, upd) VALUES (?, ?)', id, Date.now()); return this.get(id); }
  tidy(id) { this.sql.exec('DELETE FROM users WHERE id=? AND sub IS NULL AND strava IS NULL AND pseudo IS NULL AND photo IS NULL AND fname IS NULL AND (hlast IS NULL OR hlast=0)', id); }

  async tick() {
    const env = this.env;
    for (const u of this.sql.exec('SELECT id, sub, tz, notif, day, lft, sent FROM users WHERE sub IS NOT NULL').toArray()) {
      const n = cleanNotif(JSON.parse(u.notif || '{}')), now = localNow(u.tz);
      let slot = '';
      if (n.m && now.min >= toMin(n.mt) && now.min < toMin(n.mt) + 60) slot = 'm';
      else if (n.s && now.min >= toMin(n.st) && now.min < toMin(n.st) + 90 && (u.day !== now.day || u.lft > 0)) slot = 's';
      if (!slot || u.sent === now.day + slot) continue;
      let st = 0;
      try { st = await sendPush(env, u.sub); } catch (e) { st = 0; }
      if (st === 404 || st === 410) { this.sql.exec('UPDATE users SET sub=NULL WHERE id=?', u.id); this.tidy(u.id); }
      else if (st >= 200 && st < 300) this.sql.exec('UPDATE users SET sent=? WHERE id=?', now.day + slot, u.id);
    }
  }

  async stravaToken(u) {
    const env = this.env, s = JSON.parse(u.strava);
    if (s.exp > Date.now() / 1000 + 120) return [s.access, s];
    const r = await fetch('https://www.strava.com/oauth/token', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ client_id: env.STRAVA_ID, client_secret: env.STRAVA_SECRET, grant_type: 'refresh_token', refresh_token: s.refresh }) });
    if (!r.ok) return [null, s];
    const t = await r.json(), ns = { ...s, access: t.access_token, refresh: t.refresh_token, exp: t.expires_at };
    this.sql.exec('UPDATE users SET strava=? WHERE id=?', JSON.stringify(ns), u.id);
    return [t.access_token, ns];
  }

  yrank(id) {
    const u = this.get(id);
    if (!u || !u.pseudo || !(u.ypts > 0)) return null;
    return this.sql.exec('SELECT COUNT(*) AS n FROM users WHERE pseudo IS NOT NULL AND ypts>0 AND (ypts>? OR (ypts=? AND yupd<?))', u.ypts, u.ypts, u.yupd).one().n + 1;
  }
  rollWeek() {
    const wk = weekOf('Europe/Paris'), cur = (this.sql.exec("SELECT v FROM meta WHERE k='wk'").toArray()[0] || {}).v;
    if (cur === wk) return wk;
    if (cur) {
      const top = this.sql.exec('SELECT id, pseudo, wpts FROM users WHERE wk=? AND pseudo IS NOT NULL AND wpts>0 ORDER BY wpts DESC, upd ASC LIMIT 3', cur).toArray();
      top.forEach((t, i) => this.sql.exec('INSERT OR REPLACE INTO champs VALUES (?,?,?,?,?)', cur, i + 1, t.id, t.pseudo, t.wpts));
    }
    const rows = this.sql.exec('SELECT id FROM users WHERE pseudo IS NOT NULL AND ypts>0 ORDER BY ypts DESC, yupd ASC').toArray();
    rows.forEach((r, i) => this.sql.exec('INSERT OR REPLACE INTO snap VALUES (?,?,?)', wk, r.id, i + 1));
    this.sql.exec("INSERT OR REPLACE INTO meta VALUES ('wk', ?)", wk);
    this.sql.exec('DELETE FROM snap WHERE wk < ?', wk);
    this.sql.exec('DELETE FROM feed WHERE ts < ?', Date.now() - 14 * 86400000);
    return wk;
  }
  board(id, league) {
    const wk = this.rollWeek();
    const L = league ? this.sql.exec('SELECT code, name FROM leagues WHERE code=?', league).toArray()[0] : null;
    if (league && !L) return { error: 'ligue' };
    const last = (this.sql.exec('SELECT wk FROM champs ORDER BY wk DESC LIMIT 1').toArray()[0] || {}).wk;
    const champs = last ? this.sql.exec('SELECT pos, id, pseudo, pts FROM champs WHERE wk=? ORDER BY pos', last).toArray() : [];
    const champOf = {}; champs.forEach(c => { champOf[c.id] = c.pos; });
    const wins = {}; this.sql.exec('SELECT id, COUNT(*) AS n FROM champs WHERE pos=1 GROUP BY id').toArray().forEach(r => { wins[r.id] = r.n; });
    const snap = {}; this.sql.exec('SELECT id, rank FROM snap WHERE wk=?', wk).toArray().forEach(r => { snap[r.id] = r.rank; });
    const cols = 'id, pseudo, color, avatar, photo, ypts, wpts, wk, streak, gdays, hlast, yupd, deco';
    const rows = L ? this.sql.exec(`SELECT ${cols} FROM users WHERE pseudo IS NOT NULL AND id IN (SELECT id FROM lmem WHERE code=?) ORDER BY ypts DESC, yupd ASC LIMIT 200`, L.code).toArray()
      : this.sql.exec(`SELECT ${cols} FROM users WHERE pseudo IS NOT NULL AND ypts>0 ORDER BY ypts DESC, yupd ASC LIMIT 50`).toArray();
    const view = (r, rank) => ({ r: rank, p: r.pseudo, c: r.color, a: r.photo ? 'ph:' + r.photo : r.avatar, pts: r.ypts, wpts: r.wk === wk ? r.wpts : 0, s: r.streak,
      move: !L && snap[r.id] ? snap[r.id] - rank : 0, isnew: !L && !snap[r.id], crown: r.streak >= 7, champ: champOf[r.id] === 1, wins: wins[r.id] || 0, v: (r.hlast || 0) > Date.now() - 3 * 86400000, me: r.id === id, d: deco(r.deco) });
    const list = rows.map((r, i) => view(r, i + 1));
    let me = null;
    const u = id ? this.get(id) : null;
    if (u && u.pseudo && L) {
      const i = rows.findIndex(r => r.id === id);
      if (i >= 0) me = { ...view(rows[i], i + 1), players: rows.length, next: i > 0 ? { p: rows[i - 1].pseudo, gap: rows[i - 1].ypts - rows[i].ypts + 1 } : null, awards: [] };
    } else if (u && u.pseudo) {
      const rank = this.yrank(id);
      const players = this.sql.exec('SELECT COUNT(*) AS n FROM users WHERE pseudo IS NOT NULL AND ypts>0').one().n;
      const above = u.ypts > 0 ? this.sql.exec('SELECT pseudo, ypts FROM users WHERE pseudo IS NOT NULL AND ypts>? ORDER BY ypts ASC LIMIT 1', u.ypts).toArray()[0] : null;
      const awards = this.sql.exec('SELECT wk, pos FROM champs WHERE id=?', id).toArray().map(c => ({ wk: c.wk, pos: c.pos, bonus: [0, 100, 60, 30][c.pos] }));
      me = { ...view(u, rank || 0), r: rank || 0, players, next: above ? { p: above.pseudo, gap: above.ypts - u.ypts + 1 } : null, awards };
    }
    let feed = this.sql.exec('SELECT ts, a, b FROM feed ORDER BY ts DESC LIMIT 60').toArray();
    if (L) { const names = new Set(rows.map(r => r.pseudo)); feed = feed.filter(f => names.has(f.a) && names.has(f.b)); }
    feed = feed.slice(0, 6);
    const leagues = id ? this.myLeagues(id) : [];
    const inv = id ? this.myInvites(id) : [];
    return { season: SEASON.label, wk, list, me, feed, leagues, inv, league: L ? { code: L.code, n: L.name } : null, champs: champs.map(c => ({ pos: c.pos, p: c.pseudo, pts: c.pts })) };
  }

  myInvites(id) {
    return this.sql.exec(`SELECT i.code, l.name, u.pseudo AS p, (SELECT COUNT(*) FROM lmem m WHERE m.code=i.code) AS n FROM inv i JOIN leagues l ON l.code=i.code JOIN users u ON u.id=i.frm
      WHERE i.too=? AND i.st=0 AND u.pseudo IS NOT NULL AND i.code NOT IN (SELECT code FROM lmem WHERE id=?) ORDER BY i.ts DESC LIMIT 5`, id, id).toArray()
      .map(r => ({ code: r.code, n: r.name, p: r.p, size: r.n }));
  }

  myLeagues(id) {
    return this.sql.exec('SELECT l.code, l.name, l.owner, (SELECT COUNT(*) FROM lmem m WHERE m.code=l.code) AS n FROM leagues l JOIN lmem x ON x.code=l.code WHERE x.id=? ORDER BY x.ts', id).toArray()
      .map(l => ({ code: l.code, n: l.name, mine: l.owner === id, size: l.n }));
  }

  ingest(id, b) {
    const u = this.ensure(id), tz = (b && typeof b.timezone === 'string' && b.timezone !== 'UTC' ? b.timezone : null) || u.tz || 'Europe/Paris';
    const put = (kind, rid, day, val, info) => { if (day && rid) this.sql.exec('INSERT OR REPLACE INTO hrec VALUES (?,?,?,?,?,?)', id, kind, String(rid).slice(0, 120), day, Math.max(0, Math.round(val || 0)), info ? JSON.stringify(info).slice(0, 400) : null); };
    let n = 0;
    const num = v => { const x = parseFloat(String(v == null ? '' : v).replace(/[\s\u202f\u00a0]/g, '').replace(',', '.')); return isFinite(x) && x >= 0 ? x : null; };
    if (b.pas !== undefined || b.sport !== undefined || b.sommeil !== undefined) {
      // Format du Raccourci iPhone : {"pas": 8123, "sport": 32, "sommeil": 7.5}, totaux du jour déjà calculés par Apple Santé.
      let day; try { day = new Intl.DateTimeFormat('en-CA', { timeZone: tz }).format(new Date()); } catch (e) { day = new Date().toISOString().slice(0, 10); }
      const pas = num(b.pas), sport = num(b.sport), som = num(b.sommeil);
      if (pas !== null) { put('steps', 'ios-' + day, day, Math.min(pas, 100000)); n++; }
      if (sport !== null && sport >= 5) { put('ex', 'ios-' + day, day, Math.min(sport, 600), { n: 'Sport (Apple Santé)' }); n++; }
      if (som !== null && som > 0) { put('sleep', 'ios-' + day, day, Math.min(som > 24 ? som : som * 60, 24 * 60)); n++; }
    }
    for (const r of Array.isArray(b.steps) ? b.steps.slice(0, 20000) : []) { put('steps', (r.metadata && r.metadata.id) || r.start_time, hday(r.start_time, tz), Math.min(+r.count || 0, 100000)); n++; }
    for (const r of Array.isArray(b.sleep) ? b.sleep.slice(0, 200) : []) {
      let sec = +r.duration_seconds || 0;
      if (Array.isArray(r.stages)) { const aw = r.stages.filter(x => /awake|out_of_bed/i.test(String(x.stage))).reduce((a, x) => a + (+x.duration_seconds || 0), 0); if (aw < sec) sec -= aw; }
      put('sleep', (r.metadata && r.metadata.id) || r.session_end_time, hday(r.session_end_time, tz), Math.min(sec / 60, 24 * 60)); n++;
    }
    for (const r of Array.isArray(b.exercise) ? b.exercise.slice(0, 500) : []) {
      const min = Math.round((+r.duration_seconds || 0) / 60);
      if (min < 5) continue;
      put('ex', (r.metadata && r.metadata.id) || r.start_time, hday(r.start_time, tz), min, { n: sportName(r.type), t: String(r.start_time || '').slice(11, 16), km: r.distance_meters ? Math.round(r.distance_meters / 100) / 10 : undefined }); n++;
    }
    for (const d of Array.isArray(b.deleted) ? b.deleted.slice(0, 2000) : []) {
      const kind = d.type === 'exercise' ? 'ex' : d.type;
      if (['steps', 'sleep', 'ex'].includes(kind) && d.id) this.sql.exec('DELETE FROM hrec WHERE id=? AND kind=? AND rid=?', id, kind, String(d.id));
    }
    this.sql.exec('UPDATE users SET hlast=? WHERE id=?', Date.now(), id);
    this.sql.exec('DELETE FROM hrec WHERE id=? AND day < ?', id, new Date(Date.now() - 60 * 86400000).toISOString().slice(0, 10));
    return n;
  }
  hdays(id, from) {
    const out = {};
    for (const r of this.sql.exec('SELECT kind, rid, day, val, info FROM hrec WHERE id=? AND day>=? ORDER BY day', id, from).toArray()) {
      const d = out[r.day] || (out[r.day] = { steps: 0, sleep: 0, ex: [] });
      if (r.kind === 'steps') d.steps += r.val;
      else if (r.kind === 'sleep') d.sleep += r.val;
      else if (r.kind === 'ex') d.ex.push({ id: r.rid, min: r.val, ...(r.info ? JSON.parse(r.info) : {}) });
    }
    return out;
  }

  async fetch(req) {
    const env = this.env, url = new URL(req.url), path = url.pathname;
    const hm = path.match(/^\/h\/([a-z0-9]{16,40})$/);
    if (hm) {
      if (req.method !== 'POST') return page('Adresse Cap 2027', 'Cette adresse se colle dans l’appli passerelle (HC Webhook ou Health Webhook), pas dans le navigateur.', env.APP_URL);
      const len = +(req.headers.get('content-length') || 0);
      if (len > 8 * 1024 * 1024) return json({ error: 'trop gros' }, 413);
      let b; try { b = await req.json(); } catch (e) { return json({ error: 'json' }, 400); }
      return json({ ok: true, records: this.ingest(hm[1], b || {}) });
    }
    if (path === '/xfer' && req.method === 'POST') {
      const t = await req.text();
      if (t.length > 1500000) return json({ error: 'trop gros' }, 413);
      this.sql.exec('DELETE FROM xfer WHERE exp < ?', Date.now());
      let code; do { code = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000)); } while (this.sql.exec('SELECT code FROM xfer WHERE code=?', code).toArray().length);
      this.sql.exec('INSERT INTO xfer VALUES (?,?,?)', code, t, Date.now() + 24 * 3600000);
      return json({ ok: true, code });
    }
    if (path === '/xfer') {
      const code = url.searchParams.get('c') || '';
      const r = this.sql.exec('SELECT data FROM xfer WHERE code=? AND exp > ?', code, Date.now()).toArray()[0];
      if (!r) return json({ error: 'code' }, 404);
      this.sql.exec('DELETE FROM xfer WHERE code=?', code);
      return new Response(r.data, { headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' } });
    }
    if (path === '/apk') {
      const k = 'apk_dl', cur = this.sql.exec('SELECT v FROM meta WHERE k=?', k).toArray()[0];
      this.sql.exec('INSERT OR REPLACE INTO meta VALUES (?,?)', k, String((cur ? +cur.v : 0) + 1));
      return Response.redirect((env.APP_URL || 'https://don-t-give-up.github.io/cap-2027/') + 'cap2027.apk', 302);
    }
    if (path === '/health') {
      const id = url.searchParams.get('id');
      if (!okId(id)) return json({ error: 'id' }, 400);
      const u = this.get(id), from = /^\d{4}-\d{2}-\d{2}$/.test(url.searchParams.get('from') || '') ? url.searchParams.get('from') : new Date(Date.now() - 14 * 86400000).toISOString().slice(0, 10);
      return json({ last: u ? u.hlast || 0 : 0, days: u ? this.hdays(id, from) : {} });
    }
    const strava = !!(env.STRAVA_ID && env.STRAVA_SECRET);
    if (path === '/tick' && req.headers.get('x-cron') === '1') { await this.tick(); return json({ ok: true }); }
    if (path === '/cfg') return json({ push: true, strava, board: true, key: env.VAPID_PUB });
    if (path === '/pow') { const ts = Date.now(); return json({ c: ts + '.' + await powSig(env, ts), bits: POW_BITS }); }
    if (path === '/unpseudo' && req.method === 'POST') {
      // Retirer un pseudo du classement : seulement le créateur de l'appli, avec la clé.
      if (!env.STATS_KEY || url.searchParams.get('k') !== env.STATS_KEY) return json({ error: 'clé' }, 403);
      const c = cleanPseudo(String(url.searchParams.get('p') || ''));
      const u = c ? this.sql.exec('SELECT id FROM users WHERE pkey=?', c.key).toArray()[0] : null;
      if (!u) return json({ error: 'Pseudo introuvable.' }, 404);
      this.sql.exec('UPDATE users SET pseudo=NULL, pkey=NULL, ypts=0, wpts=0, total=0, deco=NULL WHERE id=?', u.id);
      this.sql.exec('DELETE FROM lmem WHERE id=?', u.id);
      this.sql.exec('DELETE FROM inv WHERE too=? OR frm=?', u.id, u.id);
      return json({ ok: true });
    }
    if (path === '/admin' || path === '/players') {
      // Page du créateur de l'appli : protégée par la clé, jamais visible des joueurs.
      if (!env.STATS_KEY || url.searchParams.get('k') !== env.STATS_KEY) return json({ error: 'clé' }, 403);
      if (path === '/players') return json(this.sql.exec(`SELECT u.pseudo, u.fname, u.ypts, u.streak, u.yupd, u.upd, u.photo IS NOT NULL AS ph, d.first, d.last,
        (SELECT COUNT(*) FROM lmem m WHERE m.id=u.id) AS lg FROM users u LEFT JOIN devices d ON d.id=u.id
        WHERE u.pseudo IS NOT NULL OR u.fname IS NOT NULL ORDER BY COALESCE(d.first, u.upd) DESC LIMIT 2000`).toArray());
      return new Response(ADMIN, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store', 'x-robots-tag': 'noindex', 'referrer-policy': 'no-referrer' } });
    }
    if (path === '/stats') {
      if (!env.STATS_KEY || url.searchParams.get('k') !== env.STATS_KEY) return json({ error: 'clé' }, 403);
      const now = Date.now(), c = (q, ...a) => this.sql.exec(q, ...a).one().n;
      const days = this.sql.exec("SELECT date(first/1000,'unixepoch') AS d, COUNT(*) AS n FROM devices WHERE first > ? GROUP BY d ORDER BY d", now - 30 * 86400000).toArray();
      return json({
        installations: c('SELECT COUNT(*) AS n FROM devices'),
        revenus_un_autre_jour: c("SELECT COUNT(*) AS n FROM devices WHERE date(last/1000,'unixepoch') > date(first/1000,'unixepoch')"),
        appareils_avec_joueur: c('SELECT COUNT(*) AS n FROM devices d JOIN users u ON u.id=d.id WHERE u.pseudo IS NOT NULL OR u.fname IS NOT NULL OR u.sub IS NOT NULL OR u.human=1'),
        actifs_24h: c('SELECT COUNT(*) AS n FROM devices WHERE last > ?', now - 86400000),
        actifs_7j: c('SELECT COUNT(*) AS n FROM devices WHERE last > ?', now - 7 * 86400000),
        actifs_30j: c('SELECT COUNT(*) AS n FROM devices WHERE last > ?', now - 30 * 86400000),
        pseudos: c('SELECT COUNT(*) AS n FROM users WHERE pseudo IS NOT NULL'),
        rappels_actifs: c('SELECT COUNT(*) AS n FROM users WHERE sub IS NOT NULL'),
        appli_android_telechargee: +((this.sql.exec("SELECT v FROM meta WHERE k='apk_dl'").toArray()[0] || {}).v || 0),
        sante_reliee: c('SELECT COUNT(*) AS n FROM users WHERE hlast > ?', now - 7 * 86400000),
        photos: c('SELECT COUNT(*) AS n FROM photos'),
        ligues: c('SELECT COUNT(*) AS n FROM leagues'),
        invitations: c('SELECT COUNT(*) AS n FROM inv'),
        nouveaux_par_jour: days,
      });
    }

    if (req.method === 'POST') {
      let b; try { b = await req.json(); } catch (e) { return json({ error: 'json' }, 400); }
      if (!okId(b.id)) return json({ error: 'id' }, 400);
      const id = b.id;

      if (path === '/sub' || path === '/state') {
        if (path === '/state' && !this.get(id)) return json({ ok: true });
        this.ensure(id);
        if (path === '/sub') {
          const s = b.sub;
          if (!s || typeof s.endpoint !== 'string' || !s.endpoint.startsWith('https://') || s.endpoint.length > 1000) return json({ error: 'sub' }, 400);
          this.sql.exec('UPDATE users SET sub=? WHERE id=?', s.endpoint, id);
        }
        if (typeof b.tz === 'string' && b.tz.length < 60) this.sql.exec('UPDATE users SET tz=? WHERE id=?', b.tz, id);
        if (b.notif) this.sql.exec('UPDATE users SET notif=? WHERE id=?', JSON.stringify(cleanNotif(b.notif)), id);
        if (typeof b.day === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(b.day)) this.sql.exec('UPDATE users SET day=?, lft=? WHERE id=?', b.day, Math.max(0, Math.min(999, +b.left || 0)), id);
        let test;
        if (path === '/sub' && b.test) { try { test = await sendPush(env, b.sub.endpoint); } catch (e) { test = 0; } }
        return json({ ok: true, test });
      }
      if (path === '/ping') {
        this.sql.exec('INSERT INTO devices (id, first, last) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET last=excluded.last', id, Date.now(), Date.now());
        return json({ ok: true });
      }
      if (path === '/photo') {
        const old = this.sql.exec('SELECT k FROM photos WHERE id=?', id).toArray()[0];
        if (b.img === null) {
          this.sql.exec('DELETE FROM photos WHERE id=?', id); this.sql.exec('UPDATE users SET photo=NULL WHERE id=?', id); this.tidy(id);
          return json({ ok: true });
        }
        const m = typeof b.img === 'string' && b.img.match(/^data:image\/jpeg;base64,([A-Za-z0-9+/=]+)$/);
        if (!m || m[1].length > 80000) return json({ error: 'Photo trop grande ou invalide' }, 400);
        const bytes = Uint8Array.from(atob(m[1]), c => c.charCodeAt(0));
        if (bytes[0] !== 0xff || bytes[1] !== 0xd8) return json({ error: 'Photo invalide' }, 400);
        const k = Array.from(crypto.getRandomValues(new Uint8Array(15)), x => (x % 36).toString(36)).join('').padEnd(20, '0').slice(0, 20);
        this.ensure(id);
        if (old) this.sql.exec('DELETE FROM photos WHERE id=?', id);
        this.sql.exec('INSERT INTO photos VALUES (?,?,?,?)', k, id, bytes.buffer, Date.now());
        this.sql.exec('UPDATE users SET photo=? WHERE id=?', k, id);
        return json({ ok: true, k });
      }
      if (path === '/league') {
        const u = this.get(id);
        if (!u || !u.pseudo) return json({ error: 'Choisis d’abord ton pseudo pour entrer dans le classement.' }, 400);
        const mine = this.myLeagues(id);
        if (b.op === 'create') {
          const name = String(b.name || '').replace(/[<>"'`\\]/g, '').replace(/\s+/g, ' ').trim().slice(0, 30);
          if (name.length < 2) return json({ error: 'Donne un nom à ta ligue (2 lettres minimum).' }, 400);
          if (mine.length >= LG_IN) return json({ error: `Tu es déjà dans ${LG_IN} ligues, c’est le maximum.` }, 400);
          if (this.sql.exec('SELECT COUNT(*) AS n FROM leagues WHERE owner=?', id).one().n >= LG_OWN) return json({ error: `Tu as déjà créé ${LG_OWN} ligues, c’est le maximum.` }, 400);
          const A = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; let code;
          do { code = Array.from(crypto.getRandomValues(new Uint8Array(6)), x => A[x % A.length]).join(''); } while (this.sql.exec('SELECT code FROM leagues WHERE code=?', code).toArray().length);
          this.sql.exec('INSERT INTO leagues VALUES (?,?,?,?)', code, name, id, Date.now());
          this.sql.exec('INSERT INTO lmem VALUES (?,?,?)', code, id, Date.now());
          return json({ ok: true, code, leagues: this.myLeagues(id) });
        }
        const code = String(b.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
        const L = this.sql.exec('SELECT code, name FROM leagues WHERE code=?', code).toArray()[0];
        if (!L) return json({ error: 'Code de ligue inconnu. Vérifie les 6 caractères.' }, 404);
        if (b.op === 'join') {
          if (mine.some(l => l.code === code)) return json({ ok: true, code, leagues: mine });
          if (mine.length >= LG_IN) return json({ error: `Tu es déjà dans ${LG_IN} ligues, c’est le maximum.` }, 400);
          if (this.sql.exec('SELECT COUNT(*) AS n FROM lmem WHERE code=?', code).one().n >= 200) return json({ error: 'Cette ligue est complète (200 personnes).' }, 400);
          this.sql.exec('INSERT INTO lmem VALUES (?,?,?)', code, id, Date.now());
          this.sql.exec('DELETE FROM inv WHERE code=? AND too=?', code, id);
          return json({ ok: true, code, name: L.name, leagues: this.myLeagues(id) });
        }
        if (b.op === 'leave') {
          this.sql.exec('DELETE FROM lmem WHERE code=? AND id=?', code, id);
          if (!this.sql.exec('SELECT COUNT(*) AS n FROM lmem WHERE code=?', code).one().n) { this.sql.exec('DELETE FROM leagues WHERE code=?', code); this.sql.exec('DELETE FROM inv WHERE code=?', code); }
          return json({ ok: true, leagues: this.myLeagues(id) });
        }
        return json({ error: 'op' }, 400);
      }
      if (path === '/invite') {
        const u = this.get(id);
        if (!u || !u.pseudo) return json({ error: 'Choisis d’abord ton pseudo pour entrer dans le classement.' }, 400);
        const code = String(b.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6);
        if (b.op === 'no') { this.sql.exec('UPDATE inv SET st=1 WHERE code=? AND too=?', code, id); return json({ ok: true, inv: this.myInvites(id) }); }
        if (!this.myLeagues(id).some(l => l.code === code)) return json({ error: 'Choisis une de tes ligues.' }, 400);
        const now = Date.now();
        this.sql.exec('DELETE FROM inv WHERE ts<?', now - 30 * 86400000);
        let left = 20 - this.sql.exec('SELECT COUNT(*) AS n FROM inv WHERE frm=? AND ts>?', id, now - 86400000).one().n;
        const sent = [], skip = [], ring = [];
        for (const raw of (Array.isArray(b.to) ? b.to : [b.to]).slice(0, 10)) {
          const c = cleanPseudo(raw), shown = String(raw || '').trim().slice(0, 16);
          const t = c.err ? null : this.sql.exec('SELECT id, pseudo, sub FROM users WHERE pkey=?', c.key).toArray()[0];
          if (!t) { skip.push({ p: shown, why: 'pseudo introuvable' }); continue; }
          if (t.id === id) { skip.push({ p: t.pseudo, why: 'c’est toi' }); continue; }
          if (this.sql.exec('SELECT 1 FROM lmem WHERE code=? AND id=?', code, t.id).toArray().length) { skip.push({ p: t.pseudo, why: 'déjà dans la ligue' }); continue; }
          if (this.sql.exec('SELECT 1 FROM inv WHERE code=? AND too=?', code, t.id).toArray().length) { sent.push(t.pseudo); continue; }
          if (left <= 0) { skip.push({ p: t.pseudo, why: '20 invitations par jour, c’est le maximum' }); continue; }
          if (this.sql.exec('SELECT COUNT(*) AS n FROM inv WHERE too=? AND st=0', t.id).one().n >= 10) { skip.push({ p: t.pseudo, why: 'trop d’invitations en attente' }); continue; }
          this.sql.exec('INSERT INTO inv (code, too, frm, ts) VALUES (?,?,?,?)', code, t.id, id, now);
          left--; sent.push(t.pseudo); if (t.sub) ring.push(t);
        }
        for (const t of ring) {
          let st = 0; try { st = await sendPush(env, t.sub); } catch (e) { st = 0; }
          if (st === 404 || st === 410) this.sql.exec('UPDATE users SET sub=NULL WHERE id=?', t.id);
        }
        return json({ ok: true, sent, skip, left: Math.max(0, left) });
      }
      if (path === '/human') {
        const [ts, sig] = String(b.c || '').split('.'), t = +ts;
        if (!t || Math.abs(Date.now() - t) > 15 * 60000 || sig !== await powSig(env, t)) return json({ error: 'Vérification expirée, réessaie.' }, 400);
        const h = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(b.c + ':' + id + ':' + (+b.n || 0))));
        if (zeroBits(h) < POW_BITS) return json({ error: 'Vérification ratée, réessaie.' }, 400);
        this.ensure(id); this.sql.exec('UPDATE users SET human=1 WHERE id=?', id);
        return json({ ok: true });
      }
      const robot = () => { const u = this.get(id); return !(u && u.human); };
      if ((path === '/pseudo' && b.pseudo !== null) || (path === '/league' && b.op !== 'leave') || (path === '/invite' && b.op !== 'no')) {
        if (robot()) return json({ error: 'Confirme d’abord que tu n’es pas un robot.', robot: true }, 403);
      }
      if (path === '/name') {
        const f = b.fname == null ? null : String(b.fname).replace(/[<>"'`\\]/g, '').replace(/\s+/g, ' ').trim().slice(0, 30) || null;
        if (f) { this.ensure(id); this.sql.exec('UPDATE users SET fname=? WHERE id=?', f, id); }
        else { this.sql.exec('UPDATE users SET fname=NULL WHERE id=?', id); this.tidy(id); }
        return json({ ok: true });
      }
      if (path === '/unsub') { this.sql.exec('UPDATE users SET sub=NULL WHERE id=?', id); this.tidy(id); return json({ ok: true }); }

      if (path === '/pseudo') {
        if (b.pseudo === null) { this.sql.exec('UPDATE users SET pseudo=NULL, pkey=NULL WHERE id=?', id); this.sql.exec('DELETE FROM inv WHERE too=? OR frm=?', id, id); this.tidy(id); return json({ ok: true }); }
        const c = cleanPseudo(b.pseudo);
        if (c.err) return json({ error: c.err }, 400);
        const taken = this.sql.exec('SELECT id FROM users WHERE pkey=? AND id<>?', c.key, id).toArray().length;
        if (taken) return json({ error: 'Ce pseudo est déjà pris. Essaie une variante.' }, 409);
        this.ensure(id);
        const color = COLORS.includes(b.color) ? b.color : COLORS[0];
        const wins = this.sql.exec('SELECT COUNT(*) AS n FROM champs WHERE id=? AND pos=1', id).one().n;
        let avatar = null;
        if (typeof b.avatar === 'string' && /^(\d{1,2}\.){10,13}\d{1,2}$/.test(b.avatar)) {
          const parts = b.avatar.split('.').map(Number);
          if (parts[10] >= 8 && !wins) parts[10] = parts[10] % 8;
          avatar = parts.join('.');
        }
        this.sql.exec('UPDATE users SET pseudo=?, pkey=?, color=?, avatar=? WHERE id=?', c.p, c.key, color, avatar, id);
        return json({ ok: true, pseudo: c.p });
      }
      if (path === '/score') {
        const u = this.get(id);
        if (!u || !u.pseudo) return json({ ok: true });
        const wk = weekOf(u.tz || (typeof b.tz === 'string' ? b.tz : 'Europe/Paris'));
        const wpts = b.wk === wk ? Math.max(0, Math.min(2500, Math.round(+b.wpts || 0))) : 0;
        const total = Math.max(0, Math.min(1e6, Math.round(+b.total || 0))), streak = Math.max(0, Math.min(3650, Math.round(+b.streak || 0)));
        const upd = (u.wk !== wk || u.wpts !== wpts) ? Date.now() : u.upd;
        const ypts = Math.max(0, Math.min(150000, Math.round(+b.ypts || 0))), gdays = Math.max(0, Math.min(7, Math.round(+b.gdays || 0)));
        this.rollWeek();
        const before = this.yrank(id);
        const passed = before ? this.sql.exec('SELECT pseudo, ypts FROM users WHERE pseudo IS NOT NULL AND id<>? AND ypts>=? AND ypts<? ORDER BY ypts DESC LIMIT 1', id, u.ypts, ypts).toArray()[0] : null;
        const yupd = ypts !== u.ypts ? Date.now() : u.yupd;
        this.sql.exec('UPDATE users SET wk=?, wpts=?, total=?, streak=?, upd=?, ypts=?, yupd=?, gdays=? WHERE id=?', wk, wpts, total, streak, upd, ypts, yupd, gdays, id);
        if (b.deco && typeof b.deco === 'object') { const d = deco(JSON.stringify(b.deco)); this.sql.exec('UPDATE users SET deco=? WHERE id=?', d ? JSON.stringify(d) : null, id); }
        if (passed && ypts > passed.ypts) {
          const recent = this.sql.exec('SELECT COUNT(*) AS n FROM feed WHERE a=? AND b=? AND ts>?', u.pseudo, passed.pseudo, Date.now() - 6 * 3600000).one().n;
          if (!recent) this.sql.exec('INSERT INTO feed VALUES (?,?,?)', Date.now(), u.pseudo, passed.pseudo);
        }
        return json({ ok: true });
      }
      if (path === '/strava/off') {
        const u = this.get(id);
        if (u && u.strava) {
          try { await fetch('https://www.strava.com/oauth/deauthorize', { method: 'POST', headers: { Authorization: 'Bearer ' + JSON.parse(u.strava).access } }); } catch (e) {}
          this.sql.exec('UPDATE users SET strava=NULL WHERE id=?', id); this.tidy(id);
        }
        return json({ ok: true });
      }
      return json({ error: 'route' }, 404);
    }

    if (path === '/inv') {
      // Pour la notification : les invitations pas encore montrées, puis on les marque comme montrées.
      const id = url.searchParams.get('id');
      if (!okId(id)) return json({ error: 'id' }, 400);
      const l = this.sql.exec('SELECT l.name, u.pseudo AS p FROM inv i JOIN leagues l ON l.code=i.code JOIN users u ON u.id=i.frm WHERE i.too=? AND i.st=0 AND i.pushed=0 AND u.pseudo IS NOT NULL ORDER BY i.ts DESC LIMIT 3', id).toArray();
      if (l.length) this.sql.exec('UPDATE inv SET pushed=1 WHERE too=? AND pushed=0', id);
      return json({ list: l.map(r => ({ p: r.p, n: r.name })) });
    }
    if (path === '/board') { const id = url.searchParams.get('id'), lg = (url.searchParams.get('league') || '').toUpperCase(); return json(this.board(okId(id) ? id : null, /^[A-Z0-9]{6}$/.test(lg) ? lg : null)); }
    const pm = path.match(/^\/p\/([a-z0-9]{20})\.jpg$/);
    if (pm) {
      const r = this.sql.exec('SELECT img FROM photos WHERE k=?', pm[1]).toArray()[0];
      if (!r) return new Response('', { status: 404, headers: CORS });
      return new Response(r.img, { headers: { 'content-type': 'image/jpeg', 'cache-control': 'public, max-age=31536000, immutable', 'access-control-allow-origin': '*' } });
    }

    if (path === '/strava/start') {
      const id = url.searchParams.get('id');
      if (!strava) return page('Strava pas encore prêt', 'La connexion à Strava sera bientôt disponible.', env.APP_URL);
      if (!okId(id)) return page('Lien invalide', 'Ouvre ce lien depuis l’appli Cap 2027.', env.APP_URL);
      const q = new URLSearchParams({ client_id: env.STRAVA_ID, response_type: 'code', redirect_uri: url.origin + '/strava/cb', approval_prompt: 'auto', scope: 'activity:read', state: id });
      return Response.redirect('https://www.strava.com/oauth/mobile/authorize?' + q, 302);
    }
    if (path === '/strava/cb') {
      const id = url.searchParams.get('state'), code = url.searchParams.get('code');
      if (!strava || !okId(id) || !code) return page('Connexion annulée', 'Strava n’a pas été relié.', env.APP_URL);
      if (!(url.searchParams.get('scope') || '').includes('activity:read')) return page('Autorisation manquante', 'Coche « voir tes activités » pour que Cap 2027 puisse les compter.', env.APP_URL);
      const r = await fetch('https://www.strava.com/oauth/token', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ client_id: env.STRAVA_ID, client_secret: env.STRAVA_SECRET, code, grant_type: 'authorization_code' }) });
      if (!r.ok) return page('Connexion impossible', 'Strava a refusé la connexion. Réessaie depuis l’appli.', env.APP_URL);
      const t = await r.json();
      this.ensure(id);
      this.sql.exec('UPDATE users SET strava=? WHERE id=?', JSON.stringify({ access: t.access_token, refresh: t.refresh_token, exp: t.expires_at, since: Math.floor(Date.now() / 1000) - 3 * 86400 }), id);
      return Response.redirect(env.APP_URL + '?strava=ok#reglages', 302);
    }
    if (path === '/strava/acts') {
      const id = url.searchParams.get('id');
      if (!okId(id)) return json({ error: 'id' }, 400);
      const u = this.get(id);
      if (!u || !u.strava || !strava) return json({ linked: false, acts: [] });
      const [tok, s] = await this.stravaToken(u);
      if (!tok) { this.sql.exec('UPDATE users SET strava=NULL WHERE id=?', id); return json({ linked: false, acts: [] }); }
      const r = await fetch(`https://www.strava.com/api/v3/athlete/activities?after=${s.since}&per_page=50`, { headers: { Authorization: 'Bearer ' + tok } });
      if (r.status === 401) return json({ linked: false, acts: [] });
      if (!r.ok) return json({ linked: true, acts: [] });
      const acts = (await r.json()).map(a => ({ id: String(a.id), name: String(a.name || a.sport_type || 'Séance').slice(0, 80), type: a.sport_type || a.type || '', min: Math.round((a.moving_time || 0) / 60), date: String(a.start_date_local || '').slice(0, 10), time: String(a.start_date_local || '').slice(11, 16) }));
      return json({ linked: true, acts });
    }
    return json({ name: 'Cap 2027' });
  }
}

const hub = env => env.HUB.get(env.HUB.idFromName('main'));
export default {
  async fetch(req, env) {
    if (req.method === 'OPTIONS') return new Response(null, { headers: CORS });
    if (new URL(req.url).pathname === '/tick') return json({ error: 'route' }, 404);
    const h = new Headers(req.headers); h.delete('x-cron');
    try { return await hub(env).fetch(new Request(req, { headers: h })); }
    catch (e) { return json({ error: 'Service indisponible', detail: String(e && e.message || e).slice(0, 200) }, 503); }
  },
  async scheduled(ev, env, ctx) {
    ctx.waitUntil(hub(env).fetch('https://hub/tick', { method: 'POST', headers: { 'x-cron': '1' } }));
  },
};
