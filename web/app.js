import * as E from './engine.js';
const { RATE, STEPS, ROWS } = E;
const VERSION = '__VERSION__'; // vom Build ersetzt
const NEXTCLOUD = 'https://nextcloudy.3dib.de'; // wie in dav.php
document.body.append(Object.assign(document.createElement('div'), { id: 'version', textContent: VERSION.startsWith('__') ? 'dev' : 'v' + VERSION }));

// ---------- Zustand ----------
const LS = localStorage;
const pref = (k, d) => { try { const v = LS.getItem('sc.' + k); return v === null ? d : JSON.parse(v); } catch { return d; } };
const setPref = (k, v) => { try { LS.setItem('sc.' + k, JSON.stringify(v)); } catch {} };

let cloud = null, songId = null, song = null, baseRev = 0, uploaded = new Set();
let undo = [], redo = [], seekPos = 0, songLength = 0;
let player = null, rec = null, recTrack = -1, recFrom = 0, recCount = 0, humTrack = -1, recTab = false;
const peaks = new Map(); // Schlüssel aus Spurzustand -> Float32Array
let metronome = pref('metronome', false);
let lib = null, libList = [];
const sounds = new Map(); // Bibliotheks-Sound -> Mono-PCM
const ctx = new AudioContext({ sampleRate: RATE });
const app = document.getElementById('app');

const h = (tag, props = {}, ...kids) => {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) if (k.startsWith('on')) el.addEventListener(k.slice(2), v); else if (k === 'class') el.className = v; else if (k.startsWith('data-')) el.setAttribute(k, v); else el[k] = v;
  for (const c of kids.flat()) if (c != null) el.append(c);
  return el;
};
const btn = (text, cls, fn) => h('button', { class: cls, onclick: fn }, text);
const time = f => { const s = Math.floor(Math.max(0, f) / RATE); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
const status = t => { document.getElementById('status').textContent = t; };

function dialog(title, body, buttons) {
  const d = h('dialog', {}, h('h3', {}, title), body, h('div', { class: 'row' }, buttons.map(([t, cls, fn]) => btn(t, cls, e => { if (fn?.(e.currentTarget) !== false) d.close(); }))));
  d.addEventListener('close', () => { probeSrc?.stop(); d.remove(); });
  document.body.append(d); d.showModal(); return d;
}
let probeSrc = null;
/** „▶ Probe“: Stereo-Ausschnitt spielen; nochmal drücken = Stopp. Der Balken zeigt, wie weit und wie lang. */
function probe(b, bar, render) {
  if (probeSrc) { probeSrc.stop(); return; }
  const st = render(), n = st.length / 2, buf = ctx.createBuffer(2, n, RATE), l = new Float32Array(n), rr = new Float32Array(n);
  for (let k = 0; k < n; k++) { l[k] = st[2 * k]; rr[k] = st[2 * k + 1]; }
  buf.copyToChannel(l, 0); buf.copyToChannel(rr, 1);
  const src = ctx.createBufferSource(), label = b.textContent, dur = n / RATE, [pg, txt] = bar.children;
  src.buffer = buf; src.connect(ctx.destination); probeSrc = src; b.textContent = '■ Stopp';
  src.onended = () => { probeSrc = null; b.textContent = label; pg.value = 0; txt.textContent = `Probe: ${dur.toFixed(1)} s`; };
  ctx.resume(); src.start(); const t0 = ctx.currentTime;
  const tick = () => { if (probeSrc !== src) return; const t = Math.min(dur, ctx.currentTime - t0); pg.value = t / dur; txt.textContent = `${t.toFixed(1)} / ${dur.toFixed(1)} s`; requestAnimationFrame(tick); };
  tick();
}
const probeBar = () => h('div', { class: 'probebar' }, h('progress', { max: 1, value: 0 }), h('small', {}, ''));
const ask = (msg, ok) => dialog(msg, '', [['Ja', 'main', ok], ['Nein', '', null]]);
function slider(box, label, lo, hi, v, fmt) {
  const l = h('label', { class: 'f' }), r = h('input', { type: 'range', min: lo, max: Math.max(lo + 1, hi), value: Math.min(Math.max(v, lo), hi) });
  const upd = () => { l.textContent = `${label}: ${fmt(+r.value)}`; };
  r.oninput = upd; upd(); box.append(l, r); return r;
}

// ---------- Anmeldung / Songs ----------
function login() {
  const done = async (user, pass) => {
    const c = new E.CloudSongs(new E.Nextcloud(user, pass));
    try { await c.r.init(); await c.index(); } catch (e) { alert('Anmeldung fehlgeschlagen: ' + e.message); return; }
    setPref('user', user);
    // shortcut: App-Passwort im Browser gespeichert (nur dieses Gerät); „Abmelden“ löscht es
    setPref('pass', pass);
    start(c);
  };
  // Anmeldung auf der echten Nextcloud-Seite; die Nextcloud gibt SoundClaude dann selbst ein App-Passwort (Login Flow v2)
  const flowHint = h('p', { class: 'hint' });
  const flow = async () => {
    const w = open('', '_blank'); // sofort öffnen, sonst blockt der Browser das Fenster
    try {
      const r = await fetch('dav.php?flow=start', { method: 'POST' }), j = await r.json();
      if (!r.ok || !j.login) throw new Error('Nextcloud antwortet ' + r.status);
      if (w) w.location = j.login; else flowHint.append(h('a', { href: j.login, target: '_blank', rel: 'noopener' }, ' → Anmeldeseite öffnen'));
      flowHint.textContent = 'Bitte im neuen Fenster bei der Nextcloud anmelden und „Zugriff gewähren“ klicken …';
      for (let t = 0; t < 600; t++) { // bis zu 20 Minuten warten
        await new Promise(ok => setTimeout(ok, 2000));
        const p = await fetch('dav.php?flow=poll', { method: 'POST', body: new URLSearchParams({ token: j.token }) });
        if (p.status === 200) { const a = await p.json(); w?.close(); flowHint.textContent = 'Angemeldet ✓'; return done(a.loginName, a.appPassword); }
      }
      flowHint.textContent = 'Zeit abgelaufen – bitte noch einmal.';
    } catch (e) { w?.close(); flowHint.textContent = 'Anmeldung fehlgeschlagen: ' + e.message; }
  };
  const box = h('details', {}, h('summary', {}, 'Oder mit App-Passwort anmelden'),
    h('p', { class: 'hint' }, 'App-Passwort: Nextcloud → Einstellungen → Sicherheit → „Neues App-Passwort erstellen“.'));
  const f = (t, type, v) => { const i = h('input', { type, value: v || '', placeholder: t }); box.append(h('label', { class: 'f' }, t, i)); return i; };
  const usr = f('Nextcloud-Benutzername', 'text', pref('user', '')), pw = f('App-Passwort', 'password', '');
  box.append(btn('Anmelden', '', () => done(usr.value.trim(), pw.value.trim())));
  app.replaceChildren(h('h2', {}, 'Anmelden'),
    h('p', { class: 'hint' }, 'SoundClaude im Browser nutzt deine Nextcloud – gleiche Songs wie in der Handy-App (Ordner „SoundClaude“). Du meldest dich auf der Nextcloud-Seite mit deinem normalen Passwort an; SoundClaude bekommt dann ein eigenes App-Passwort, das du in der Nextcloud jederzeit sperren kannst.'),
    btn('☁  Mit Nextcloud anmelden', 'main', flow), flowHint, box,
    h('p', {}, h('a', { href: '#', onclick: e => { e.preventDefault(); forgotPassword(); } }, 'Passwort vergessen?')));
}

function forgotPassword() {
  dialog('Passwort vergessen?', h('div', {},
    h('p', {}, h('b', {}, 'App-Passwort vergessen: '), 'Es lässt sich nicht anzeigen – einfach ein neues erstellen und das alte dort löschen.'),
    h('p', {}, h('a', { href: NEXTCLOUD + '/settings/user/security', target: '_blank', rel: 'noopener' }, '→ Nextcloud: Einstellungen → Sicherheit → „Neues App-Passwort erstellen“')),
    h('p', {}, h('b', {}, 'Nextcloud-Passwort vergessen: '), 'auf der Nextcloud-Anmeldeseite „Passwort vergessen?“ wählen; der Link zum Zurücksetzen kommt per E-Mail.'),
    h('p', {}, h('a', { href: NEXTCLOUD + '/login', target: '_blank', rel: 'noopener' }, '→ Nextcloud-Anmeldeseite'))), [['OK', 'main', null]]);
}

async function start(c) {
  cloud = c;
  lib = new E.Library(cloud.r.auth);
  loadLib();
  const list = await cloud.list();
  const last = pref('song', null);
  await openSong(list.find(s => s.id === last)?.id ?? list[0]?.id ?? null);
  setInterval(checkRemote, 20000);
}

async function openSong(id) {
  stopAll();
  status('lädt …');
  if (id) song = await cloud.load(id);
  else { id = 'song' + Date.now(); song = E.newSong('Song ' + new Date().toLocaleString('de-DE', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' })); song.rev = Date.now(); }
  songId = id; baseRev = song.rev; uploaded = new Set(song.tracks.map(t => t.file).filter(Boolean));
  undo = []; redo = []; seekPos = 0; setPref('song', id);
  if (!song.tracks.some(t => t.file || t.kind !== 'EMPTY')) await persist();
  status(''); refresh();
}

let saveTimer = null, dirty = false;
function changed() { song.rev = Date.now(); dirty = true; clearTimeout(saveTimer); saveTimer = setTimeout(persist, 800); }
async function persist() {
  clearTimeout(saveTimer);
  try {
    const remoteRev = await cloud.revOf(songId);
    if (remoteRev > baseRev && !confirm('Dieser Song wurde inzwischen auf einem anderen Gerät geändert.\nOK = deine Version speichern (überschreibt), Abbrechen = andere Version laden.')) { dirty = false; return openSong(songId); }
    status('speichert …');
    await cloud.save(songId, song, uploaded);
    baseRev = song.rev; dirty = false; status('gespeichert ✓');
  } catch (e) { status('nicht gespeichert!'); alert('Speichern fehlgeschlagen: ' + e.message); }
}
/** Änderungen vom Handy übernehmen, solange hier nichts offen ist. */
async function checkRemote() {
  if (!songId || dirty || busy() || document.querySelector('dialog')) return;
  try { if (await cloud.revOf(songId) > baseRev) { await openSong(songId); status('vom Handy aktualisiert ✓'); } } catch {}
}

function snapshot() { undo.push(E.songJson(song)); if (undo.length > 30) undo.shift(); redo = []; }
function change(fn) {
  snapshot();
  fn(); changed(); refresh();
  // Wiedergabe ist vorgerechnet: bei Änderungen (z. B. Stumm) an gleicher Stelle neu starten, damit es sofort hörbar ist
  if (player && !rec) { const p = seekPos; stopAll(); seekPos = p; play(); }
}
function undoLast() { stopAll(); const s = undo.pop(); if (!s) return alert('Nichts zum Rückgängigmachen'); redo.push(E.songJson(song)); song = E.parseSong(s); changed(); refresh(); }
function redoLast() { stopAll(); const s = redo.pop(); if (!s) return alert('Nichts zum Wiederholen'); undo.push(E.songJson(song)); song = E.parseSong(s); changed(); refresh(); }

// ---------- Anzeige ----------
const mixer = (o = {}) => new E.Mixer(song, cloud.pcm, o);
const busy = () => !!(player || rec);
let ui = {};

function refresh() {
  songLength = mixer().length();
  const seek = h('input', { type: 'range', min: 0, max: Math.max(1, songLength), value: seekPos, oninput: e => { if (!busy()) { seekPos = +e.target.value; showTime(); moveHead(); } } });
  const timeEl = h('div', { class: 'hint', style: 'text-align:center' });
  const tracks = h('div');
  ui = { seek, timeEl, waves: [] };
  // leere Spur mit eigenem Namen (z. B. „Leere Spur“) bleibt sichtbar – Platzhalter, den man gezielt angelegt hat
  song.tracks.forEach(t => { if (t.kind !== 'EMPTY' && t.name === 'Leere Spur') t.name = { DRUMS: 'Schlagzeug', MELODY: 'Melodie' }[t.kind] || 'Aufnahme'; });
  const lastUsed = song.tracks.findLastIndex(t => t.kind !== 'EMPTY' || !/^Spur( \d+)?$/.test(t.name));
  const fillMenu = target => h('div', { class: 'menu', hidden: true },
      btn('▭  Leere Spur (Platzhalter, später füllen)', '', () => change(() => { song.tracks[target].name = 'Leere Spur'; })),
      btn('🎤  Mit Mikrofon aufnehmen', 'red', () => record(target)),
      btn('📻  Radio aufnehmen (laut.fm)', 'red', () => radioDialog(target)),
      btn('📂  Datei importieren (Audio oder Video)', '', () => pickImport(target)),
      btn('🥁  Schlagzeug programmieren', 'main', () => newPattern(target, 'DRUMS', 'Rock')),
      btn('🎹  Melodie programmieren', 'main', () => newPattern(target, 'MELODY', 'Kleine Melodie')),
      btn('🎵  Melodie summen (wird zu Tönen im Raster)', 'red', () => hum(target)),
      btn('🎸  Begleitung erzeugen (Akkorde + Bass)', 'main', accompanimentDialog));
  song.tracks.forEach((t, i) => {
    if (t.kind !== 'EMPTY' || recTrack === i) return tracks.append(card(i, t));
    if (i > lastUsed) return; // leere Lücke zwischen belegten Spuren: als Platzhalter zeigen
    const m = fillMenu(i);
    tracks.append(h('div', { class: 'trow' }, h('div', { class: 'th', style: 'background:var(--slate)' }, h('b', { title: 'Antippen zum Beschriften', onclick: () => labelTrack(i) }, `${i + 1} ${/^Spur( \d+)?$/.test(t.name) ? 'leer' : t.name}`),
      h('div', { class: 'hb' }, h('button', { onclick: () => { m.hidden = !m.hidden; } }, '＋ Füllen'), h('button', { onclick: () => deleteTrack(i) }, '🗑'))), m));
  });
  if (song.tracks.some(t => t.kind !== 'EMPTY')) tracks.prepend(h('div', { class: 'trow' }, h('div'), ruler()));
  const free = song.tracks.findIndex((t, i) => t.kind === 'EMPTY' && i !== recTrack), nFree = song.tracks.filter((t, i) => t.kind === 'EMPTY' && i !== recTrack).length;
  if (free >= 0) {
    const menu = fillMenu(free);
    const nb = btn(`＋  Neue Spur  (${nFree} frei)  ▾`, 'main', () => { menu.hidden = !menu.hidden; });
    dropSound(nb, () => seekPos, -1);
    tracks.append(nb, menu);
  }
  if (song.tracks.filter(t => t.kind !== 'EMPTY').length >= 2) tracks.append(btn('⧉  Spuren zusammenfassen', '', mergeDialog));
  if (song.tracks.some(t => t.kind !== 'EMPTY' && !t.mute)) tracks.append(btn('✨  KI-Arrangement: fertiger Song aus meinen Spuren', 'main', arrangeDialog));
  const side = (key, title, body) => h('details', { class: 'side', open: pref('open.' + key, true), ontoggle: e => setPref('open.' + key, e.target.open) }, h('summary', {}, title), body);
  const dock = pref('dock', true) && song.tracks.some(t => t.kind !== 'EMPTY');
  document.body.classList.toggle('dock', dock); if (!dock) { document.body.classList.remove('dockfold'); document.documentElement.style.setProperty('--dockh', '0px'); }
  app.replaceChildren(h('div', { class: 'cols' }, h('aside', {}, side('lib', 'Bibliothek', libPanel()), side('instr', 'Instrumenten-Bibliothek', instrPanel()), side('links', 'Link-Bibliothek', linksPanel())), h('div', { class: 'mainc' },
    h('h2', { onclick: renameSong }, song.name + '  ✎'),
    h('div', { class: 'row' }, btn('↶  Zurück', '', undoLast), btn('↷  Wiederholen', '', redoLast)),
    seek, timeEl,
    h('div', { class: 'row' }, btn(`Tempo: ${song.bpm} BPM`, '', tempoDialog), btn(`🎛  Mischpult ${pref('dock', true) ? 'ausblenden' : 'zeigen'}`, '', () => { setPref('dock', !pref('dock', true)); refresh(); }), btn('Songs', '', songsDialog)),
    h('h3', {}, 'Spuren'), tracks,
    h('p', { class: 'hint' }, 'Zeitleiste unter den Spuren: klicken oder ziehen = rote Linie setzen. Wellenform: Klick = blauer Strich + Position, rote Linie + blauer Strich + Rechtsklick = Bereich dazwischen, Shift-Klick = Bereich markieren, Rechtsklick = Menü (Kopieren, Einfügen, Lauter/Leiser, Löschen …), Clip greifen und ziehen = verschieben, Rand ziehen = kürzen (Loop/Raster: verlängern), lange drücken und ziehen = markieren. Tasten: Leertaste = Abspielen/Stopp, Entf = Auswahl löschen, Strg+C/X/V (Strg+Shift+V = ohne Effekte), Strg+A = ganze Spur, Strg+Z/Y, Strg-Klick = Bereich bis hier, Esc.'))), dock ? mixDock() : null);
  showTime();
  document.getElementById('metro').textContent = `♩ Metronom: ${metronome ? 'an' : 'aus'}`;
  const pb = document.getElementById('playbtn'); // ein Knopf, immer sichtbar in der Kopfzeile
  pb.textContent = busy() ? '■ Stopp' : '▶ Abspielen'; pb.className = busy() ? 'red' : 'green';
}

// ---------- Kopfzeile: Abspielen/Stopp, Einstellungen, Export ----------
function popup(anchor, items) {
  closeMenu();
  const m = h('div', { class: 'ctx' }, items.map(([text, fn]) => fn ? h('button', { onclick: () => { closeMenu(); fn(); } }, text) : h('div', { class: 'ctxhead' }, text)));
  document.body.append(m);
  const r = anchor.getBoundingClientRect(), mr = m.getBoundingClientRect();
  m.style.left = Math.max(8, Math.min(r.right - mr.width, innerWidth - mr.width - 8)) + 'px';
  m.style.top = Math.max(8, r.bottom + 6 + mr.height <= innerHeight - 8 ? r.bottom + 6 : Math.max(r.top - 6 - mr.height, innerHeight - 8 - mr.height)) + 'px'; // unten kein Platz: nach oben
}
document.getElementById('playbtn').onclick = () => { if (!song) return; busy() ? stopAll() : play(); };
document.getElementById('settings').onclick = e => popup(e.currentTarget, [
  ['Einstellungen', null],
  ['🎨  Darstellung', null], // direkt wählen statt durchschalten
  ...[['system', 'Systemfarben (wie Gerät)'], ['light', 'Hell'], ['dark', 'Dunkel']].map(([k, n]) =>
    [`${pref('theme', 'system') === k ? '✓' : '　'}  ${n}`, () => { setPref('theme', k); applyTheme(); refresh(); }]),
  ['Weitere Einstellungen', null],
  [`☁  Nextcloud-Zugang: ${pref('user', '')}  → abmelden`, () => { setPref('pass', ''); location.reload(); }],
  ['🔑  Passwort vergessen / neues App-Passwort', forgotPassword],
  [`🎙  Aufnahme-Ausgleich: ${pref('latency', 120)} ms`, latencyDialog],
  [`⏱  Vorzähler: ${pref('countIn', true) ? 'an' : 'aus'}`, () => { setPref('countIn', !pref('countIn', true)); refresh(); }],
  [`🎧  Song beim Aufnehmen mitspielen: ${pref('playAlong', false) ? 'an' : 'aus'} (nur mit Kopfhörer)`, () => { setPref('playAlong', !pref('playAlong', false)); refresh(); }],
  [`ℹ  Version ${VERSION.startsWith('__') ? 'dev' : VERSION} – App-Update-Token gibt es nur in der Handy-App`, null],
]);
document.getElementById('export').onclick = e => popup(e.currentTarget, [
  ['Export & Speichern', null],
  ['💾  Jetzt in der Nextcloud speichern', () => persist()],
  ['⬇  Als WAV herunterladen', exportWav],
  ['🔗  Anhör-Link teilen (über Nextcloud)', shareLink],
  [`🔊  Gleiche Lautstärke beim Export: ${pref('normalize', true) ? 'an' : 'aus'}`, () => setPref('normalize', !pref('normalize', true))],
  ['📂  Anderen Song öffnen / neuer Song', songsDialog],
]);

function showTime() { ui.timeEl.textContent = `${time(seekPos)} / ${time(Math.max(songLength, seekPos))}`; ui.seek.value = seekPos; }
const viewLen = () => songLength + Math.max(4 * STEPS * E.stepFrames(song), songLength / 8); // Platz hinter dem Ende zum Ziehen
const head = () => songLength > 0 ? seekPos / viewLen() : 0;
function moveHead() { ui.waves.forEach(w => w.draw()); }

// Spurfarben wie in einer DAW: Kopf, Clip und Mischpult-Kanal tragen dieselbe Farbe
const COLORS = ['#E5484D', '#F76B15', '#E5A000', '#46A758', '#12A594', '#00A2C7', '#3E63DD', '#8E4EC6', '#D6409F', '#A18072', '#6E56CF', '#30A46C'];
const colorOf = i => COLORS[i % COLORS.length];

function card(i, t) {
  const fx = (t.echo > 0 ? ' · Echo' : '') + (t.hall > 0 ? ' · Hall' : '');
  const one = (cloud.pcm.get(t.file)?.length ?? 0) - t.cutStart - t.cutEnd, rep = t.repeat || 1;
  const info = (t.kind === 'AUDIO' ? 'Aufnahme · ' + time(one * rep) + (rep > 1 ? ` · Loop ${rep}×` : '') + (t.clips?.length ? ` · +${t.clips.length} Clip${t.clips.length > 1 ? 's' : ''}` : '')
    : t.kind === 'DRUMS' ? `Schlagzeug · ${t.bars} Takte` : t.kind === 'MELODY' ? `Melodie · ${t.sample ? '🎻 ' + t.sampleName : E.INSTR[t.instr]} · ${t.bars} Takte` : 'nimmt auf …') + fx;
  const more = e => popup(e.currentTarget, [[`${i + 1}. ${t.name}`, null],
    t.kind === 'AUDIO' ? ['●  Neu aufnehmen', () => record(i)] : ['▦  Raster bearbeiten', () => patternEditor(i)],
    ['🛠  Bearbeiten (Schnitt, Effekte, Tempo …)', () => editDialog(i)],
    ...(t.kind === 'MELODY' ? [['🎻  Eigenes Instrument aus Einzeltönen …', () => instrumentDialog(i)]] : []),
    ['✎  Beschriften', () => labelTrack(i)],
    [t.collapsed ? '▸  Größer zeigen' : '▾  Schmal zeigen', () => change(() => { t.collapsed = !t.collapsed; })],
    ['＋  Leere Spur darüber einfügen', () => insertTrack(i)],
    ['🗑  Spur löschen', () => ask(`Spur ${i + 1} „${t.name}“ löschen?`, () => deleteTrack(i))]]);
  const head = h('div', { class: 'th', style: `background:${colorOf(i)}`, title: info + (t.note ? '\n' + t.note : ''), oncontextmenu: e => { e.preventDefault(); more(e); } },
    h('b', { title: 'Antippen zum Beschriften', onclick: () => labelTrack(i) }, `${i + 1} ${t.name}`),
    t.collapsed ? null : h('small', {}, t.note || info),
    recTrack === i ? h('div', { class: 'hb' }, h('button', { class: 'on', onclick: stopAll }, '■ Stopp')) : h('div', { class: 'hb' },
      h('button', { class: t.mute ? 'on' : '', title: 'Stumm an/aus', onclick: () => change(() => { t.mute = !t.mute; }) }, 'M'),
      h('button', { title: 'Nur diese Spur ab der roten Linie abspielen', onclick: () => playSolo(i) }, soloTrack === i ? '■' : '▶'),
      h('button', { title: 'Mehr …', onclick: more }, '⋯')));
  return h('div', { class: 'trow' + (t.mute ? ' muted' : '') }, head, t.kind !== 'EMPTY' ? wave(i, t) : h('div', { class: 'hint' }, ' nimmt auf …'));
}

/** Spur beschriften: Name und Notiz. */
function labelTrack(i) {
  const t = song.tracks[i];
  const name = h('input', { type: 'text', value: t.name }), note = h('textarea', { rows: 3, style: 'width:100%;font:inherit', value: t.note || '', placeholder: 'z. B. Strophe 2, Gitarre leiser' });
  dialog(`Spur ${i + 1} beschriften`, h('div', {}, h('label', { class: 'f' }, 'Name', name), h('label', { class: 'f' }, 'Notiz', note)), [
    ['Speichern', 'main', () => change(() => { t.name = name.value.trim() || `Spur ${i + 1}`; t.note = note.value.trim(); })], ['Abbrechen', '', null]]);
}

const css = v => getComputedStyle(document.documentElement).getPropertyValue(v).trim();

/** Wellenform wie in Audacity: gemeinsame Zeitachse, rote Linie = Position.
 *  Antippen = Position, Clip greifen + ziehen = verschieben, Rand ziehen = kürzen, lange drücken + ziehen = Bereich markieren. */
function wave(i, t) {
  const cv = h('canvas', { class: 'wave' + (t.collapsed ? ' small' : '') }), col = colorOf(i);
  const [c0, c1, tail] = E.clipRange(song, cloud.pcm, t), audio = t.kind === 'AUDIO', alen = c1 - c0;
  // Umriss nur über den Clip berechnen – unabhängig von Lage und Songlänge, damit Verschieben nichts neu rechnen muss
  const { start, startBar, clips, collapsed, note, ...content } = t, key = i + '|' + JSON.stringify(content) + '|' + song.bpm;
  const span = c1 - c0 + tail, buckets = Math.max(8, Math.min(3000, Math.floor(span / RATE * 60)));
  const solo = (tr) => ({ ...song, tracks: song.tracks.map((x, j) => (j === i ? tr : x)) }); // Song, in dem Spur i ersetzt ist
  if (!peaks.has(key)) { peaks.set(key, null); setTimeout(() => { peaks.set(key, E.trackPeaks(solo({ ...t, clips: [] }), cloud.pcm, i, c0, span, buckets)); cv.draw(); }, 0); }
  // Zusatz-Clips: Lage + eigene Wellenform (unabhängig von der Lage gerechnet)
  const clipInfo = () => (t.clips || []).map(c => {
    const L = Math.max(0, (cloud.pcm.get(c.file)?.length ?? 0) - c.cutStart - c.cutEnd) * Math.max(1, c.repeat || 1);
    const k = `clip|${c.file}|${c.cutStart}|${c.cutEnd}|${c.repeat}|${t.vol}|${t.pan}`;
    if (!peaks.has(k)) { peaks.set(k, null); setTimeout(() => {
      peaks.set(k, E.trackPeaks(solo({ ...t, file: c.file, start: 0, cutStart: c.cutStart, cutEnd: c.cutEnd, repeat: c.repeat, clips: [], holes: [], gains: [], eqs: [], fadeIn: 0, fadeOut: 0, echo: 0, hall: 0, mute: false }), cloud.pcm, i, 0, Math.max(1, L), Math.max(8, Math.min(3000, Math.floor(L / RATE * 60)))));
      cv.draw(); }, 0); }
    return { a: c.start, b: c.start + L, p: peaks.get(k) };
  });
  let sel = null, timer = null, downX = 0, drag = null;
  const len = () => Math.max(viewLen(), 1);
  const shift = () => !drag ? [0, 0] : drag.mode === 'move' ? [drag.by, drag.by] : drag.mode === 'left' ? [drag.by, 0] : [0, drag.by];
  cv.draw = () => {
    const w = cv.width = cv.clientWidth * devicePixelRatio, hh = cv.height = cv.clientHeight * devicePixelRatio, mid = hh / 2, g = cv.getContext('2d');
    g.fillStyle = css('--wave-bg'); g.fillRect(0, 0, w, hh); g.fillStyle = css('--wave-line'); g.fillRect(0, mid - 0.5, w, 1);
    const p = peaks.get(key), [dl, dr] = shift(), X = f => f / len() * w;
    const barF = STEPS * E.stepFrames(song); // Taktlinien, wenn sie nicht zu dicht stehen
    if (X(barF) > 8 * devicePixelRatio) { g.fillStyle = css('--wave-line'); g.globalAlpha = .35; for (let f = 0; f < len(); f += barF) g.fillRect(X(f), 0, 1, hh); g.globalAlpha = 1; }
    g.fillStyle = col; g.globalAlpha = drag ? .35 : .2; g.fillRect(X(c0 + dl), 1, X(c1 + dr) - X(c0 + dl), hh - 2); g.globalAlpha = 1; // Clip-Block
    g.fillRect(X(c0 + dl), 0, Math.max(1, X(c1 + dr) - X(c0 + dl)), 3 * devicePixelRatio); // Clip-Kopfleiste
    g.fillStyle = col;
    if (p) p.forEach((v, k) => {
      const f = c0 + k * span / p.length; // Frame dieses Balkens im Clip
      if (drag?.mode === 'left' && f < c0 + dl) return;
      if (drag?.mode === 'right' && f > c1 + dr) return;
      const y = Math.min(1, v) * (mid - 2); if (y >= 0.5) g.fillRect(X(f + (drag?.mode === 'move' ? dl : 0)), mid - y, Math.max(1, X(span / p.length)), 2 * y);
    });
    else { g.fillStyle = css('--slate'); g.font = `${12 * devicePixelRatio}px system-ui`; g.fillText('Wellenform wird berechnet …', X(c0) + 6, mid + 4); }
    clipInfo().forEach(({ a, b, p: cp }, k) => { // Zusatz-Clips
      const d = drag?.mode === 'clip' && drag.k === k ? drag.by : 0;
      g.fillStyle = col; g.globalAlpha = d ? .35 : .2; g.fillRect(X(a + d), 1, X(b) - X(a), hh - 2); g.globalAlpha = 1;
      g.fillRect(X(a + d), 0, X(b) - X(a), 3 * devicePixelRatio);
      if (cp) cp.forEach((v, j) => { const y = Math.min(1, v) * (mid - 2); if (y >= 0.5) g.fillRect(X(a + d + j * (b - a) / cp.length), mid - y, Math.max(1, X((b - a) / cp.length)), 2 * y); });
      g.fillStyle = css('--slate'); g.fillRect(X(a + d), 0, 2, hh);
    });
    if (sel) { g.fillStyle = 'rgba(217,83,79,.35)'; g.fillRect(Math.min(...sel) * w, 0, Math.abs(sel[1] - sel[0]) * w, hh); }
    if (selection?.i === i) { // Auswahl (Klick + Shift-Klick)
      g.fillStyle = 'rgba(33,150,243,.28)'; g.fillRect(X(selection.a), 0, X(selection.b) - X(selection.a), hh);
      g.fillStyle = 'rgba(33,150,243,.9)'; g.fillRect(X(selection.a), 0, 2, hh); g.fillRect(X(selection.b) - 2, 0, 2, hh);
    }
    if (anchor?.i === i && !selection) { g.fillStyle = 'rgba(33,150,243,.9)'; g.fillRect(X(anchor.at) - 1, 0, 2, hh); }
    const gh = cv.ghost && ghostCache.get(cv.ghost.name);
    if (cv.ghost) { // Vorschau: hier landet der gezogene Sound
      const x0 = X(cv.ghost.at);
      g.globalAlpha = 0.45; g.fillStyle = css('--green');
      if (gh) gh.peaks.forEach((v, k) => { const y = Math.min(1, v) * (mid - 2); g.fillRect(x0 + X(k * gh.len / gh.peaks.length), mid - Math.max(1, y), Math.max(1, X(gh.len / gh.peaks.length)), 2 * Math.max(1, y)); });
      g.globalAlpha = 1; g.fillRect(x0 - 1, 0, 2 * devicePixelRatio, hh);
      g.font = `${11 * devicePixelRatio}px system-ui`; g.fillText((audio ? 'als Clip in diese Spur ab ' : 'neue Spur ab ') + fmtS(cv.ghost.at / RATE), x0 + 5, 13 * devicePixelRatio);
    }
    g.fillStyle = css('--red'); g.fillRect(head() * w - 1, 0, 2 * devicePixelRatio, hh);
  };
  const frac = e => Math.min(1, Math.max(0, (e.clientX - cv.getBoundingClientRect().left) / cv.clientWidth));
  cv.onpointerdown = e => {
    if (e.button === 2 || busy()) return; // Rechtsklick: Menü
    downX = e.clientX; sel = null; drag = null; cv.setPointerCapture(e.pointerId);
    timer = setTimeout(() => { sel = [frac(e), frac(e)]; navigator.vibrate?.(30); cv.draw(); }, 450);
  };
  cv.onpointermove = e => {
    if (sel) { sel[1] = frac(e); cv.draw(); return; }
    if (!drag && timer && Math.abs(e.clientX - downX) > 6) {
      clearTimeout(timer); timer = null;
      const x0 = (downX - cv.getBoundingClientRect().left) / cv.clientWidth * len(), edge = 12 / cv.clientWidth * len();
      // Ränder nur bei breiten Clips greifbar; sonst (auch daneben) = ganzen Clip verschieben
      const wide = c1 - c0 > 4 * edge; // Ränder: Aufnahme kürzen, Loop/Raster verlängern
      const hit = clipInfo().findLastIndex(({ a, b }) => x0 >= a - edge / 2 && x0 <= b + edge / 2); // Zusatz-Clip unter der Maus?
      if (hit >= 0) drag = { mode: 'clip', k: hit, from: x0, by: 0 }; else
      drag = { mode: wide && Math.abs(x0 - c0) < edge ? 'left' : wide && Math.abs(x0 - c1) < edge ? 'right' : 'move', from: x0, by: 0 };
    }
    if (drag) {
      let by = Math.trunc(frac(e) * len() - drag.from);
      if (!audio) { const bar = STEPS * E.stepFrames(song); by = Math.max(-c0, Math.round(by / bar) * bar); } // Raster rastet auf Takte ein
      else if (drag.mode === 'clip') by = Math.max(-t.clips[drag.k].start, by);
      else if (drag.mode !== 'right') by = Math.max(-c0, by);
      drag.by = by; cv.draw();
      cv.title = (by >= 0 ? '+' : '−') + (Math.abs(by) / RATE).toFixed(2) + ' s';
    }
  };
  cv.onpointerup = e => {
    if (e.button === 2) return; // Rechtsklick: nur Menü, Auswahl behalten
    clearTimeout(timer); timer = null;
    if (sel) { // lange gedrückt + gezogen: Auswahl setzen und Menü zeigen
      const [a, b] = [Math.min(...sel), Math.max(...sel)]; sel = null;
      if ((b - a) * len() < RATE / 50) { cv.draw(); return; }
      selection = { i, a: Math.floor(a * len()), b: Math.floor(b * len()) }; redrawWaves(); openMenu(i, selection.a, e.clientX, e.clientY);
    }
    else if (drag) { const d = drag; drag = null; applyDrag(t, d, alen); }
    else if ((e.shiftKey || e.ctrlKey || e.metaKey) && anchor?.i === i) { // Klick, dann Shift- oder Strg-Klick: Bereich vom Anker bis hier
      const at = Math.floor(frac(e) * len()); selection = { i, a: Math.min(anchor.at, at), b: Math.max(anchor.at, at) }; redrawWaves();
    }
    else if (!busy()) { anchor = { i, at: Math.floor(frac(e) * len()) }; selection = null; seekPos = Math.floor(frac(e) * len()); showTime(); moveHead(); redrawWaves(); }
  };
  cv.onpointercancel = () => { clearTimeout(timer); timer = null; sel = null; drag = null; cv.draw(); };
  // Doppelklick auf einen Loop/Clip: markieren und kopieren – Rechtsklick auf eine freie Stelle → „Einfügen hier“
  cv.ondblclick = e => {
    if (busy()) return;
    const x = frac(e) * len(), hit = clipInfo().findLast(({ a, b }) => x >= a && x <= b), [a, b] = hit ? [hit.a, hit.b] : x >= c0 && x <= c1 ? [c0, c1] : [];
    if (a === undefined) return;
    selection = { i, a: Math.floor(a), b: Math.floor(b) }; redrawWaves();
    clip = E.copyRange(song, cloud.pcm, i, selection.a, selection.b); clipRaw = E.copyRange(song, cloud.pcm, i, selection.a, selection.b, true); clipFrom = i;
    status('Loop markiert und kopiert – Rechtsklick auf eine freie Stelle → „Einfügen hier“');
  };
  cv.oncontextmenu = e => { e.preventDefault(); clearTimeout(timer); timer = null; openMenu(i, Math.floor(frac(e) * len()), e.clientX, e.clientY); };
  dropSound(cv, e => Math.floor(frac(e) * len()), i);
  ui.waves.push(cv); requestAnimationFrame(cv.draw);
  return cv;
}

/** Zeitleiste unter den Spuren: Sekunden-Marken, rote Linie, Antippen = Position. */
function ruler() {
  const cv = h('canvas', { class: 'ruler' });
  cv.draw = () => {
    const w = cv.width = cv.clientWidth * devicePixelRatio, hh = cv.height = cv.clientHeight * devicePixelRatio, g = cv.getContext('2d'), L = Math.max(viewLen(), RATE);
    g.clearRect(0, 0, w, hh);
    const sec = L / RATE, step = [1, 2, 5, 10, 15, 30, 60, 120, 300].find(s => sec / s <= cv.clientWidth / 70) || 600;
    g.fillStyle = css('--slate'); g.font = `${11 * devicePixelRatio}px system-ui`;
    for (let s = 0; s <= sec; s += step / (step >= 10 ? 5 : step >= 2 ? 2 : 4)) {
      const x = s * RATE / L * w, major = Math.abs(s / step - Math.round(s / step)) < 1e-6;
      g.fillRect(x, 0, 1, major ? hh * 0.45 : hh * 0.22);
      if (major) g.fillText(`${Math.floor(s / 60)}:${String(Math.round(s % 60)).padStart(2, '0')}`, x + 3 * devicePixelRatio, hh - 3 * devicePixelRatio);
    }
    g.fillStyle = css('--red'); g.fillRect(head() * w - 1, 0, 2 * devicePixelRatio, hh);
    const x = head() * w, gs = hh * 0.35; g.beginPath(); g.moveTo(x - gs, 0); g.lineTo(x + gs, 0); g.lineTo(x, gs * 1.2); g.fill(); // Griff
  };
  // Klicken oder ziehen = rote Linie setzen/bewegen
  const set = e => { seekPos = Math.floor(Math.min(1, Math.max(0, (e.clientX - cv.getBoundingClientRect().left) / cv.clientWidth)) * viewLen()); showTime(); moveHead(); };
  cv.onpointerdown = e => { if (busy()) return; cv.setPointerCapture(e.pointerId); cv.dragging = true; set(e); };
  cv.onpointermove = e => { if (cv.dragging) set(e); };
  cv.onpointerup = cv.onpointercancel = () => { cv.dragging = false; };
  cv.title = 'Klicken oder ziehen: rote Linie setzen';
  ui.waves.push(cv); requestAnimationFrame(cv.draw);
  return h('div', { class: 'rulerbox' }, cv);
}

// ---------- Auswahl, Zwischenablage, Rechtsklick-Menü, Tasten ----------
/** Für Schnitte: Loop zu einer Datei ausrollen. Rückgabe [pcm, Spur-Werte]. */
const unroll = t => (t.repeat || 1) > 1 ? [E.expandRepeat(cloud.pcm.get(t.file), t), { ...t, cutStart: 0, cutEnd: 0 }] : [cloud.pcm.get(t.file), t];
let clipFrom = null; // Spur, aus der kopiert wurde – Einfügen landet wieder dort
let selection = null, anchor = null, clip = null, clipRaw = null, lastSound = null; // clip: Mono-PCM aus „Kopieren“ (clipRaw: ohne Lautstärke/Echo/Hall/Blenden)
const redrawWaves = () => ui.waves?.forEach(w => w.draw());
const tFmt = f => fmtS(f / RATE);

function selOps(i) {
  const s = selection?.i === i ? selection : null, t = song.tracks[i];
  if (!s) return [];
  const gain = g => change(() => { t.gains = [...(t.gains || []), [s.a, s.b, g]]; });
  return [
    [`Auswahl ${tFmt(s.a)} – ${tFmt(s.b)}`, null],
    ['⧉  Kopieren', () => { clip = E.copyRange(song, cloud.pcm, i, s.a, s.b); clipRaw = E.copyRange(song, cloud.pcm, i, s.a, s.b, true); clipFrom = i; status('kopiert ✓'); }],
    ['✂  Ausschneiden (Stelle wird still)', () => { clip = E.copyRange(song, cloud.pcm, i, s.a, s.b); clipRaw = E.copyRange(song, cloud.pcm, i, s.a, s.b, true); clipFrom = i; change(() => t.holes.push([s.a, s.b])); }],
    ['🔇  Löschen (still)', () => change(() => t.holes.push([s.a, s.b]))],
    ...(t.kind === 'AUDIO' ? [['✋  Verschieben (wird ein Clip, den du ziehen kannst)', () => { // Bereich herauslösen, Stelle bleibt still
      const pcm = E.copyRange(song, cloud.pcm, i, s.a, s.b, true), f = `a${Date.now()}.pcm`; cloud.pcm.set(f, pcm); selection = null;
      change(() => { t.holes.push([s.a, s.b]); t.clips.push({ file: f, start: s.a, cutStart: 0, cutEnd: 0, repeat: 1 }); });
      status('Bereich ist jetzt ein Clip – anfassen und ziehen'); }]] : []),
    ...(t.kind === 'AUDIO' ? [['⇤  Herausschneiden (Rest rückt vor)', () => ripple(i, s, 'cut')], ['⇥  Lücke einfügen (Rest rückt nach hinten)', () => ripple(i, s, 'gap')]] : []),
    ['🔊  Lauter (+3 dB)', () => gain(1.4125)],
    ['🔉  Leiser (−3 dB)', () => gain(0.7079)],
    ['🎚  Bereich bearbeiten (Lautstärke, Höhen, Tiefen) …', () => rangeDialog(i, s)],
    ['✨  Effekt nur in diesem Bereich …', () => fxDialog(i, s)],
    ...(t.kind === 'AUDIO' ? [['⏪  Rückwärts abspielen (Bereich umdrehen)', () => { // Bereich umgedreht als Clip an dieselbe Stelle, Original dort still
      const pcm = E.copyRange(song, cloud.pcm, i, s.a, s.b, true).reverse(), f = `a${Date.now()}.pcm`; cloud.pcm.set(f, pcm); selection = null;
      change(() => { t.holes.push([s.a, s.b]); t.clips.push({ file: f, start: s.a, cutStart: 0, cutEnd: 0, repeat: 1 }); }); }]] : []),
    ['✂  Als Schnipsel speichern (Bibliothek → Eigene) …', () => saveSnippet(i, s)],
    ['↗  Einblenden im Bereich', () => change(() => t.gains.push([s.a, s.b, 0, 1]))],
    ['↘  Ausblenden im Bereich', () => change(() => t.gains.push([s.a, s.b, 1, 0]))],
    ...(hasEdits(t, s) ? [['↺  Bearbeitungen im Bereich entfernen', () => change(() => { const keep = r => r[1] <= s.a || r[0] >= s.b; t.gains = t.gains.filter(keep); t.eqs = (t.eqs || []).filter(keep); t.fxr = (t.fxr || []).filter(keep); })]] : []),
    ['✕  Auswahl aufheben', () => { selection = null; redrawWaves(); }],
  ];
}

const hasEdits = (t, s) => [...(t.gains || []), ...(t.eqs || []), ...(t.fxr || [])].some(r => r[1] > s.a && r[0] < s.b);

/** Effekt für einen Bereich wählen, Stärke wählen, mit „▶ Probe“ anhören, dann anwenden. */
function fxDialog(i, s) {
  const t = song.tracks[i]; let type = 1, amt = 0.5;
  const pick = h('div', { class: 'menu' }), str = h('div', { class: 'row' });
  const paint = () => {
    pick.replaceChildren(...E.FX_NAMES.map((n, k) => n && btn((k === type ? '✓ ' : '') + n, k === type ? 'main' : '', () => { type = k; paint(); })).filter(Boolean));
    str.replaceChildren(...[['leicht', 0.3], ['mittel', 0.5], ['stark', 0.8]].map(([n, v]) => btn((v === amt ? '✓ ' : '') + n, v === amt ? 'main' : '', () => { amt = v; paint(); })));
  };
  paint();
  const bar = probeBar();
  dialog(`✨ Effekt ${tFmt(s.a)} – ${tFmt(s.b)}`, h('div', {}, pick, h('p', { class: 'hint' }, 'Stärke:'), str, bar), [
    ['▶ Probe', '', b => { probe(b, bar, () => { const tmp = E.parseSong(E.songJson(song)); (tmp.tracks[i].fxr ||= []).push([s.a, s.b, type, amt]);
      return E.renderAll(new E.Mixer(tmp, cloud.pcm, { only: i }), s.a, Math.min(s.b - s.a + RATE, 15 * RATE)); }); return false; }],
    ['Anwenden', 'main', () => change(() => (t.fxr ||= []).push([s.a, s.b, type, amt]))], ['Abbrechen', '', null]]);
}

// ---------- Radio: laut.fm, Radio-Browser (weltweit), eigene Adresse ----------
const LAUT = 'https://api.laut.fm', RB = 'https://de1.api.radio-browser.info/json';
// Musikrichtungen: Beschriftung, Suchwort für laut.fm, Stichwort (tag) für Radio-Browser
const GENRES = [['Hits', 'hits', 'hits'], ['Pop', 'pop', 'pop'], ['Rock', 'rock', 'rock'], ['NDW', 'ndw', 'ndw'], ['Schlager', 'schlager', 'schlager'],
  ['70er', '70er', '70s'], ['80er', '80er', '80s'], ['90er', '90er', '90s'], ['2000er', '2000er', '2000s'], ['Oldies', 'oldies', 'oldies'],
  ['Dance', 'dance', 'dance'], ['House', 'house', 'house'], ['Techno', 'techno', 'techno'], ['Trance', 'trance', 'trance'], ['Electro', 'electro', 'electronic'],
  ['Hip-Hop', 'hiphop', 'hiphop'], ['Rap', 'rap', 'rap'], ['R&B / Soul', 'soul', 'soul'], ['Funk', 'funk', 'funk'], ['Reggae', 'reggae', 'reggae'],
  ['Metal', 'metal', 'metal'], ['Punk', 'punk', 'punk'], ['Indie', 'indie', 'indie'], ['Blues', 'blues', 'blues'], ['Jazz', 'jazz', 'jazz'],
  ['Country', 'country', 'country'], ['Latin', 'latin', 'latin'], ['Chill', 'chillout', 'chillout'], ['Lounge', 'lounge', 'lounge'], ['Ambient', 'ambient', 'ambient'],
  ['Klassik', 'klassik', 'classical'], ['Filmmusik', 'soundtrack', 'soundtrack'], ['Deutsch', 'deutsch', 'deutsch'], ['Kinder', 'kinder', 'kids'], ['Weihnachten', 'weihnachten', 'christmas']];

/** Einheitliche Senderdaten: { src, id, name, info, url }. */
const fromLaut = s => ({ src: 'laut', id: s.name, name: s.display_name, info: (s.genres || []).join(', ') + (s.format ? ' – ' + s.format : ''), url: s.stream_url });
async function rbSearch(term, tag) {
  const q = tag ? `tag=${encodeURIComponent(tag)}&tagExact=true` : `name=${encodeURIComponent(term)}`; // exakt: sonst trifft „ndw“ auch „low bandwidth“
  const r = await (await fetch(`${RB}/stations/search?${q}&limit=60&hidebroken=true&order=clickcount&reverse=true`)).json();
  return r.filter(s => !s.hls && /^(MP3|AAC\+?)$/i.test(s.codec) && s.url_resolved) // HLS (Stückchen-Streams) lässt sich so nicht mitschneiden
    .slice(0, 40).map(s => ({ src: 'rb', id: s.stationuuid, name: s.name.trim(), info: [s.country, s.tags.split(',').slice(0, 4).join(', '), `${s.codec} ${s.bitrate || '?'} kbit/s`].filter(Boolean).join(' – '), url: s.url_resolved }));
}

/** Sender suchen, anhören und aufnehmen. Die Aufnahme landet als Aufnahme-Spur an der roten Linie – dann schneiden, trennen, Schnipsel speichern. */
function radioDialog(i) {
  let src = pref('radioSrc', 'laut');
  const list = h('div', { class: 'menu', style: 'max-height:42vh;overflow:auto' }), audio = new Audio();
  const q = h('input', { type: 'search', placeholder: 'Sender oder Musikrichtung suchen …', style: 'width:100%' });
  const show = st => {
    list.replaceChildren(...(st.length ? st.map(s => { const pl = btn('▶', '', () => {
        if (audio.src === s.url && !audio.paused) { audio.pause(); pl.textContent = '▶'; return; }
        list.querySelectorAll('button.pl').forEach(b => { b.textContent = '▶'; }); audio.src = s.url; audio.play().catch(() => alert('Dieser Sender spielt im Browser nicht – Aufnehmen kann trotzdem gehen.')); pl.textContent = '■'; });
      pl.classList.add('pl');
      return h('div', { class: 'row', style: 'align-items:center' }, h('span', { style: 'flex:1' }, h('b', {}, s.name), h('br'), h('span', { class: 'hint' }, s.info)),
        pl, btn('● Aufnehmen', 'red', () => { audio.pause(); d.close(); radioRecord(i, s); })); }) : [h('p', { class: 'hint' }, 'Nichts gefunden.')]));
  };
  const search = async (term, g) => {
    if (src === 'url') return;
    list.replaceChildren(h('p', { class: 'hint' }, 'sucht …'));
    try { show(src === 'laut' ? (await lautSearch(g ? g[1] : term)).map(fromLaut) : await rbSearch(term, g?.[2])); }
    catch (e) { list.replaceChildren(h('p', { class: 'hint' }, 'Quelle nicht erreichbar: ' + e.message)); }
  };
  q.onkeydown = e => { if (e.key === 'Enter') search(q.value || 'hits'); };
  // gleich große Knöpfe im Raster
  const genres = h('div', { style: 'display:grid;grid-template-columns:repeat(auto-fill,minmax(104px,1fr));gap:6px;max-height:22vh;overflow:auto;margin:6px 0' },
    GENRES.map(g => { const b = btn(g[0], '', () => { q.value = g[0]; search(g[0], g); }); b.style.cssText = 'margin:0;width:100%'; return b; }));
  const url = h('input', { type: 'url', placeholder: 'https://… Adresse eines MP3- oder AAC-Streams', style: 'width:100%' });
  const own = h('div', { hidden: true }, url, h('div', { class: 'row' },
    btn('▶ Anhören', '', () => { audio.src = url.value; audio.play().catch(() => alert('Spielt im Browser nicht – Aufnehmen kann trotzdem gehen.')); }),
    btn('● Aufnehmen', 'red', () => { if (!/^https?:\/\//.test(url.value)) return alert('Bitte eine Adresse mit http:// oder https:// eingeben'); audio.pause(); d.close(); radioRecord(i, { src: 'url', name: 'Radio', info: '', url: url.value }); })),
    h('p', { class: 'hint' }, 'Stream-Adressen findest du oft auf der Webseite des Senders („Webradio“, „Stream“, „.mp3“, „.m3u“ – bei .m3u die Adresse darin nehmen).'));
  const tabs = h('div', { class: 'row' });
  const setSrc = v => { src = v; setPref('radioSrc', v);
    tabs.replaceChildren(...[['laut', 'laut.fm'], ['rb', 'Radio-Browser (weltweit)'], ['url', 'Eigene Adresse']].map(([k, n]) => btn((k === src ? '✓ ' : '') + n, k === src ? 'main' : '', () => setSrc(k))));
    const isUrl = src === 'url'; own.hidden = !isUrl; q.hidden = genres.hidden = list.hidden = isUrl; if (!isUrl) search(q.value || 'hits', GENRES.find(g => g[0] === q.value)); };
  const d = dialog('📻 Radio aufnehmen', h('div', {}, tabs, q, genres, list, own,
    h('p', { class: 'hint' }, 'Aufnahmen nur für dich privat verwenden – nicht veröffentlichen oder per Anhör-Link weitergeben.')), [['Schließen', '', null]]);
  d.style.maxWidth = '900px';
  d.addEventListener('close', () => audio.pause());
  setSrc(src);
}

/**
 * laut.fm-Suche findet nur ganze Wörter, und bei mehreren Wörtern oft nichts („thebristolsoundweb Radio“ → 0).
 * Darum zusätzlich: jedes Wort einzeln und der Sendername direkt (klein, ohne Leerzeichen); Treffer mit mehr passenden Wörtern zuerst.
 */
async function lautSearch(term) {
  const words = term.toLowerCase().split(/\s+/).filter(w => w.length >= 2), seen = new Map();
  const add = list => list.forEach(s => { if (s?.name && !seen.has(s.name)) seen.set(s.name, s); });
  const find = async q => { try { const r = await (await fetch(`${LAUT}/search/stations?query=${encodeURIComponent(q)}&limit=30`)).json(); return (r.results || []).flatMap(x => x.items || []).map(x => x.station); } catch { return []; } };
  const direct = async n => { try { const r = await fetch(`${LAUT}/station/${encodeURIComponent(n)}`); return r.ok ? [await r.json()] : []; } catch { return []; } };
  add(await find(term));
  const joined = words.join('').replace(/[^a-z0-9_]/g, '');
  if (joined) add(await direct(joined));
  if (words.length > 1) for (const w of [...words].sort((a, b) => b.length - a.length)) add(await find(w));
  const score = s => words.filter(w => (s.name + ' ' + s.display_name).toLowerCase().includes(w)).length;
  return [...seen.values()].sort((a, b) => score(b) - score(a)).slice(0, 40);
}

/** Stream mitschneiden (Bytes sammeln), beim Stopp dekodieren und als Aufnahme-Spur einsetzen. */
async function radioRecord(i, st) {
  const ctl = new AbortController(), parts = [], at = seekPos, t0 = Date.now(), listen = new Audio();
  let bytes = 0, title = st.name, stopped = false;
  const info = h('p', {}, 'verbindet …'), d = dialog('● Radio-Aufnahme: ' + st.name, info, [
    ['🔊 Mithören an', '', b => { listen.muted = !listen.muted; b.textContent = listen.muted ? '🔇 Mithören aus' : '🔊 Mithören an'; return false; }], ['■ Stopp', 'red', null]]);
  d.addEventListener('close', () => { stopped = true; ctl.abort(); listen.pause(); URL.revokeObjectURL(listen.src); });
  // Mithören: dieselben Bytes, die aufgenommen werden, abspielen (geht auch über radio.php und bei http-Sendern); sonst direkt
  const monitor = r => {
    const ct = (r.headers.get('content-type') || '').toLowerCase(), type = /aac/.test(ct) ? 'audio/aac' : /mpeg|mp3/.test(ct) ? 'audio/mpeg' : '';
    if (!type || !window.MediaSource?.isTypeSupported(type)) { listen.src = st.url; listen.play().catch(() => {}); return () => {}; }
    const ms = new MediaSource(), q = []; let sb = null;
    const pump = () => {
      if (!sb || sb.updating || ms.readyState !== 'open') return;
      const b = sb.buffered; if (b.length && listen.currentTime - b.start(0) > 60) { sb.remove(0, listen.currentTime - 30); return; } // Speicher klein halten
      if (q.length) try { sb.appendBuffer(q.shift()); } catch { q.length = 0; }
    };
    ms.addEventListener('sourceopen', () => { try { sb = ms.addSourceBuffer(type); sb.mode = 'sequence'; sb.addEventListener('updateend', pump); pump(); } catch { } });
    listen.src = URL.createObjectURL(ms); listen.play().catch(() => {});
    return chunk => { q.push(chunk); pump(); };
  };
  if (st.src === 'laut') fetch(`${LAUT}/station/${st.id}/current_song`).then(r => r.json()).then(s => { if (s?.title) title = `${s.artist?.name ? s.artist.name + ' – ' : ''}${s.title}`; }).catch(() => {});
  const timer = setInterval(() => { info.textContent = `${title} · ${fmtS((Date.now() - t0) / 1000)} · ${(bytes / 1e6).toFixed(1)} MB (mit „Stopp“ beenden)`; }, 500);
  try {
    // viele Sender erlauben keinen direkten Abruf aus dem Browser (oder senden nur http) – dann über radio.php auf dem Webspace
    let r; try { r = await fetch(st.url, { signal: ctl.signal }); } catch (e) { if (stopped) throw e; r = await fetch('radio.php?u=' + encodeURIComponent(st.url), { signal: ctl.signal, headers: { 'X-SC-Auth': cloud.r.auth } }); }
    if (!r.ok) throw new Error(r.status === 415 ? 'kein Audio-Stream' : 'Sender antwortet ' + r.status);
    const rd = r.body.getReader(), hear = monitor(r);
    for (;;) { const x = await rd.read(); if (x.done) break; parts.push(x.value); hear(x.value); bytes += x.value.length; if (bytes > 120e6) { d.close(); break; } } // max. ca. 2 Stunden
  } catch (e) { if (!stopped) { clearInterval(timer); return alert('Radio-Aufnahme abgebrochen: ' + e.message); } }
  clearInterval(timer);
  if (bytes < 20000) return alert('Zu kurz aufgenommen.');
  status('wandelt Radio-Aufnahme um …');
  try {
    const buf = new Uint8Array(bytes); let o = 0; for (const p of parts) { buf.set(p, o); o += p.length; }
    const ab = await ctx.decodeAudioData(buf.buffer), l = E.toInt16(ab.getChannelData(0)), r = ab.numberOfChannels > 1 ? E.toInt16(ab.getChannelData(1)) : l;
    const pcm = E.half(l, r, 1), file = `a${Date.now()}.pcm`; cloud.pcm.set(file, pcm); status('');
    change(() => Object.assign(song.tracks[i], E.newTrack(title.slice(0, 60)), { kind: 'AUDIO', file, start: at }));
    status('Radio-Aufnahme da ✓ – jetzt Bereiche markieren, schneiden oder als Schnipsel speichern');
    ask('Radio-Aufnahme da ✓\n\nJetzt per KI in einzelne Instrumente trennen (Gesang, Schlagzeug, Bass … je eine Spur)?', () => separateTrack(i));
  } catch (e) { status(''); alert('Umwandeln fehlgeschlagen: ' + e.message); }
}

/** Bereich so, wie er klingt, als WAV in die Bibliothek (Eigene/Schnipsel …) – danach überall einfügbar. */
async function saveSnippet(i, s) {
  const name = prompt('Name des Schnipsels:', 'Refrain'); if (!name) return;
  const mono = E.copyRange(song, cloud.pcm, i, s.a, s.b, true), st = new Float32Array(mono.length * 2);
  for (let k = 0; k < mono.length; k++) st[2 * k] = st[2 * k + 1] = mono[k] / 32768;
  const file = 'Eigene/Schnipsel ' + name.replace(/[^\p{L}\p{N} ._-]/gu, '').trim() + '.wav';
  try { status('speichert Schnipsel …'); await lib.put(file, E.wav(st)); await loadLib(); status(`Schnipsel gespeichert ✓ – lange drücken/Rechtsklick → „Schnipsel hier einfügen“`); }
  catch (e) { status(''); alert('Speichern fehlgeschlagen: ' + e.message); }
}
/** Liste der gespeicherten Schnipsel; gewählter kommt an die Stelle `at` (in Aufnahme-Spuren als Clip). */
function snippetDialog(i, at) {
  const list = libList.filter(x => x.cat === 'Eigene' && /^Schnipsel /.test(label(x.name)));
  if (!list.length) return alert('Noch keine Schnipsel. Bereich markieren → „Als Schnipsel speichern“.');
  const d = dialog('✂ Schnipsel einfügen', h('div', { class: 'menu' }, list.map(x => btn(label(x.name).replace(/^Schnipsel /, ''), '', () => { d.close(); insertSound(i, x.name, at); }))), [['Abbrechen', '', null]]);
}

/** Bereich gezielt bearbeiten: Lautstärke in dB, Tiefen und Höhen anheben/absenken. „▶ Probe“ spielt den Bereich solo. */
function rangeDialog(i, s) {
  const t = song.tracks[i], box = h('div'), dbf = v => (v > 0 ? '+' : '') + v + ' dB';
  const vol = slider(box, 'Lautstärke', -24, 12, 0, v => v ? dbf(v) : 'unverändert');
  const bass = slider(box, 'Tiefen (Bass, Wärme)', -12, 12, 0, v => v ? dbf(v) : 'unverändert');
  const treb = slider(box, 'Höhen (Klarheit, Zischen)', -12, 12, 0, v => v ? dbf(v) : 'unverändert');
  box.append(h('p', { class: 'hint' }, 'Höhen runter = weniger Zischen/Rauschen, Tiefen runter = weniger Brummen/Dröhnen. Mehrfach anwendbar, „Zurück“ macht es rückgängig.'));
  const apply = tr => { if (+vol.value) tr.gains.push([s.a, s.b, 10 ** (vol.value / 20)]); if (+bass.value || +treb.value) (tr.eqs ||= []).push([s.a, s.b, +bass.value, +treb.value]); };
  const bar = probeBar(); box.append(bar);
  dialog(`🎚 Bereich ${tFmt(s.a)} – ${tFmt(s.b)}`, box, [
    ['▶ Probe', '', b => { probe(b, bar, () => { const tmp = E.parseSong(E.songJson(song)); apply(tmp.tracks[i]);
      return E.renderAll(new E.Mixer(tmp, cloud.pcm, { only: i }), s.a, Math.min(s.b - s.a, 15 * RATE)); }); return false; }],
    ['Anwenden', 'main', () => change(() => apply(t))], ['Abbrechen', '', null]]);
}

/** Herausschneiden/Lücke; Spuren mit Clips werden vorher zu einer Aufnahme zusammengelegt. */
function ripple(i, s, mode) {
  const t = song.tracks[i]; selection = null;
  change(() => {
    if (t.clips?.length) flatten(i);
    const r = E.rippleEdit(...unroll(t), s.a, s.b, mode), f = `a${Date.now()}.pcm`; cloud.pcm.set(f, r.pcm);
    Object.assign(t, { file: f, start: r.start, cutStart: 0, cutEnd: 0, repeat: 1, holes: r.holes });
  });
}

/** Hauptaufnahme + Clips von Spur i zu einer Datei zusammenlegen (so, wie sie klingt, ohne Effekte/Lautstärke). Ohne Rückgängig-Punkt. */
function flatten(i) {
  const t = song.tracks[i], tmp = E.parseSong(E.songJson(song));
  Object.assign(tmp.tracks[i], { mute: false, vol: 1, pan: 0, echo: 0, hall: 0, fadeIn: 0, fadeOut: 0 });
  const m = new E.Mixer(tmp, cloud.pcm, { only: i }), [a, b] = m.span(i), st = E.renderAll(m, a, b - a), pcm = new Int16Array(b - a);
  for (let k = 0; k < pcm.length; k++) pcm[k] = Math.max(-32768, Math.min(32767, Math.round((st[2 * k] + st[2 * k + 1]) / 2 * 32767)));
  const f = `a${Date.now()}f.pcm`; cloud.pcm.set(f, pcm);
  Object.assign(t, { file: f, start: a, cutStart: 0, cutEnd: 0, repeat: 1, holes: [], gains: [], eqs: [], clips: [] });
}

/** Clip aus der Zwischenablage bei `at` einfügen: in eine Aufnahme-Spur als Zusatz-Clip, sonst als neue Spur. */
function pasteClip(i, at) {
  if (!clip) return;
  if (song.tracks[clipFrom]?.kind === 'AUDIO') i = clipFrom; // zurück in die Quellspur (Raster-Spuren können kein Audio aufnehmen → neue Spur)
  if (song.tracks[i]?.kind === 'AUDIO') { const f = `a${Date.now()}.pcm`; cloud.pcm.set(f, clip); return change(() => song.tracks[i].clips.push({ file: f, start: at, cutStart: 0, cutEnd: 0, repeat: 1 })); }
  const f = `a${Date.now()}.pcm`, free = song.tracks.findIndex(x => x.kind === 'EMPTY'); // eigene Spur: einzeln verschiebbar
  if (free < 0) return alert('Alle 12 Spuren sind belegt');
  cloud.pcm.set(f, clip); change(() => Object.assign(song.tracks[free], E.newTrack('Eingefügt'), { kind: 'AUDIO', file: f, start: at }));
}

function closeMenu() { document.querySelector('.ctx')?.remove(); }
function openMenu(i, at, x, y) {
  closeMenu();
  const t = song.tracks[i];
  // Ohne Auswahl: Bereich zwischen blauem Strich (Klick) und roter Linie nehmen
  if (selection?.i !== i && anchor?.i === i && Math.abs(anchor.at - seekPos) > RATE / 50) { selection = { i, a: Math.min(anchor.at, seekPos), b: Math.max(anchor.at, seekPos) }; redrawWaves(); }
  const ci = t.kind === 'AUDIO' ? (t.clips || []).findLastIndex(c => at >= c.start && at <= c.start + Math.max(0, (cloud.pcm.get(c.file)?.length ?? 0) - c.cutStart - c.cutEnd) * Math.max(1, c.repeat || 1)) : -1;
  const c = t.clips?.[ci], cLen = c ? Math.max(0, (cloud.pcm.get(c.file)?.length ?? 0) - c.cutStart - c.cutEnd) * Math.max(1, c.repeat || 1) : 0;
  const items = [
    ...(c ? [['Clip', null],
      ['🗑  Diesen Clip löschen', () => change(() => t.clips.splice(ci, 1))],
      ['⧉  Clip dahinter wiederholen', () => change(() => t.clips.push({ ...c, start: c.start + cLen }))],
      ['📍  Clip an die rote Linie setzen', () => change(() => { c.start = seekPos; })],
      [`🔁  Wiederholungen: ${c.repeat || 1}× → doppelt`, () => change(() => { c.repeat = Math.min(64, (c.repeat || 1) * 2); })]] : []),
    ...selOps(i),
    ['▶  Ab hier abspielen', () => { stopAll(); seekPos = at; play(); }],
    ['📍  Rote Linie hierher', () => { seekPos = at; showTime(); moveHead(); }],
    ...(lastSound ? [[`🎵  „${label(lastSound)}“ hier einfügen`, () => insertSound(i, lastSound, at)]] : []),
    ['✂  Schnipsel hier einfügen …', () => snippetDialog(i, at)],
    ...(clip ? [[`📋  Einfügen hier${song.tracks[clipFrom]?.kind === 'AUDIO' && clipFrom !== i ? ` (in Spur ${clipFrom + 1})` : ''} (${fmtS(clip.length / RATE)})`, () => pasteClip(i, at)], [`📋  Einfügen an der roten Linie`, () => pasteClip(i, seekPos)]] : []),
    [t.mute ? '🔈  Ton an' : '🔇  Spur stumm', () => change(() => { t.mute = !t.mute; })],
    ...(t.kind === 'AUDIO' ? [['🤖  KI-Trennung dieser Spur', () => separateTrack(i)]] : []),
    ['✎  Spur bearbeiten …', () => editDialog(i)],
    ['＋  Leere Spur darüber einfügen', () => insertTrack(i)],
    ['🗑  Spur löschen (rest rückt nach oben)', () => deleteTrack(i)],
  ];
  const m = h('div', { class: 'ctx' }, items.map(([text, fn]) => fn ? h('button', { onclick: () => { closeMenu(); fn(); } }, text) : h('div', { class: 'ctxhead' }, text)));
  document.body.append(m);
  const r = m.getBoundingClientRect();
  m.style.left = Math.max(8, Math.min(x, innerWidth - r.width - 8)) + 'px'; m.style.top = Math.max(8, Math.min(y, innerHeight - r.height - 8)) + 'px';
}
addEventListener('pointerdown', e => { if (!e.target.closest('.ctx')) closeMenu(); }, true);

addEventListener('keydown', e => {
  if (!song || e.target.closest('input, textarea, select, dialog')) return; // beim Tippen nichts abfangen
  const i = selection?.i ?? anchor?.i;
  if (e.code === 'Space') { e.preventDefault(); busy() ? stopAll() : play(); } // Abspielen ab roter Linie / Stopp
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z') { e.preventDefault(); e.shiftKey ? redoLast() : undoLast(); }
  else if ((e.ctrlKey || e.metaKey) && e.key === 'y') { e.preventDefault(); redoLast(); }
  else if (e.key === 'Escape') { closeMenu(); selection = null; anchor = null; redrawWaves(); }
  else if ((e.key === 'Delete' || e.key === 'Backspace') && selection) { e.preventDefault(); const s = selection; change(() => song.tracks[s.i].holes.push([s.a, s.b])); }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'a' && i != null) { e.preventDefault(); selection = { i, a: 0, b: songLength }; redrawWaves(); status(`Spur ${i + 1} ganz markiert`); }
  else if ((e.ctrlKey || e.metaKey) && 'cx'.includes(e.key.toLowerCase()) && selection) {
    const s = selection; e.preventDefault();
    clip = E.copyRange(song, cloud.pcm, s.i, s.a, s.b); clipRaw = E.copyRange(song, cloud.pcm, s.i, s.a, s.b, true); clipFrom = s.i;
    if (e.key.toLowerCase() === 'x') change(() => song.tracks[s.i].holes.push([s.a, s.b])); else status('kopiert ✓');
  }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'v' && clip && i != null) { // Strg+Shift+V: ohne Effekte (Lautstärke, Echo, Hall, Blenden) einfügen
    e.preventDefault(); const c = clip; if (e.shiftKey && clipRaw) clip = clipRaw; pasteClip(i, seekPos); clip = c; }
});

/** Ergebnis eines Zieh-Vorgangs übernehmen. */
function applyDrag(t, d, alen) {
  if (d.by === 0 || Math.abs(d.by) < RATE / 200) return refresh();
  change(() => {
    if (t.kind !== 'AUDIO') { // Raster rastet auf Takte ein; Ränder ziehen = Takte dazu/weg (Muster wiederholt sich)
      const n = Math.round(d.by / (STEPS * E.stepFrames(song)));
      if (d.mode === 'right') t.bars = Math.max(1, Math.min(64, t.bars + n));
      else if (d.mode === 'left') { const k = Math.max(-t.startBar, Math.min(t.bars - 1, n), t.bars - 64); t.startBar += k; t.bars -= k; }
      else t.startBar = Math.max(0, t.startBar + n);
    } else if ((t.repeat || 1) > 1 && d.mode !== 'move' && d.mode !== 'clip') { // Loop: Ränder ziehen = Wiederholungen dazu/weg
      const one = alen / t.repeat, n = Math.round(d.by / one);
      if (d.mode === 'right') t.repeat = Math.max(1, t.repeat + n);
      else { const k = Math.max(-Math.floor(t.start / one), Math.min(t.repeat - 1, n)); t.repeat -= k; t.start += k * one; }
    } else if (d.mode === 'clip') {
      const c = t.clips[d.k]; c.start = Math.max(0, c.start + d.by);
    } else if (d.mode === 'move') {
      const by = Math.max(-t.start, d.by); t.start += by; t.holes = t.holes.map(([a, b]) => [a + by, b + by]);
    } else if (d.mode === 'left') { // Anfang kürzen (oder wieder verlängern), Rest bleibt stehen
      const by = Math.max(-t.cutStart, Math.min(alen - RATE / 10, d.by), -t.start); t.cutStart += by; t.start += by;
    } else {
      t.cutEnd = Math.max(0, Math.min(t.cutEnd - d.by, t.cutEnd + alen - RATE / 10));
    }
  });
}

function deleteRange(i, a, b) {
  if (busy() || b - a < RATE / 50) return refresh();
  const t = f => `${Math.floor(f / RATE / 60)}:${(f % (60 * RATE) / RATE).toFixed(1).padStart(4, '0')}`;
  const tr = song.tracks[i], audio = tr.kind === 'AUDIO';
  const ripple = mode => {
    const r = E.rippleEdit(...unroll(tr), a, b, mode), file = `a${Date.now()}.pcm`;
    cloud.pcm.set(file, r.pcm);
    change(() => Object.assign(tr, { file, start: r.start, cutStart: 0, cutEnd: 0, repeat: 1, holes: r.holes }));
  };
  dialog(`Bereich ${t(a)} – ${t(b)} in Spur ${i + 1}`, h('p', { class: 'hint' }, audio
    ? 'Still machen: Rest bleibt an seinem Platz. Herausschneiden: Rest rückt nach vorne. Lücke einfügen: Rest rückt um die Länge nach hinten.'
    : 'Der Bereich wird still, alles andere bleibt an seinem Platz.'),
    [['Still machen', 'red', () => change(() => tr.holes.push([a, b]))],
      ...(audio ? [['Herausschneiden ⇤', 'red', () => ripple('cut')], ['Lücke einfügen ⇥', '', () => ripple('gap')]] : []),
      ['Abbrechen', '', () => refresh()]]);
}

/** Mehrere Spuren zu einer Aufnahme mischen; die übrigen werden geleert. */
function mergeDialog() {
  stopAll();
  const used = song.tracks.map((t, i) => i).filter(i => song.tracks[i].kind !== 'EMPTY');
  const boxes = used.map(i => h('input', { type: 'checkbox', checked: true, value: i }));
  dialog('Spuren zusammenfassen', h('div', {},
    h('p', { class: 'hint' }, 'Die gewählten Spuren werden zu einer Aufnahme gemischt – mit Lautstärke, Effekten und Löschbereichen. Links/Rechts geht dabei verloren (eine Mono-Spur). Rückgängig geht.'),
    used.map((i, k) => h('label', { class: 'f' }, boxes[k], ` ${i + 1}. ${song.tracks[i].name}`))), [
    ['Zusammenfassen', 'main', () => {
      const idx = boxes.filter(b => b.checked).map(b => +b.value);
      if (idx.length < 2) { alert('Mindestens 2 Spuren wählen'); return false; }
      status('mischt …');
      setTimeout(() => {
        const r = E.bounce(song, cloud.pcm, idx), file = `a${Date.now()}.pcm`;
        cloud.pcm.set(file, r.pcm);
        change(() => {
          idx.slice(1).forEach(i => E.clearTrack(song.tracks[i]));
          Object.assign(song.tracks[idx[0]], E.newTrack('Zusammengefasst'), { kind: 'AUDIO', file, start: r.start, vol: 1 });
        });
        status('');
      }, 20);
    }], ['Abbrechen', '', null]]);
}

// ---------- Bibliothek ----------
// Beim Ziehen aus der Bibliothek: Wellenform des Sounds halbtransparent an der Ablegestelle zeigen
let dragSound = null;
const ghostCache = new Map(); // Name -> { peaks, len }
async function ghostPeaks(name) {
  if (ghostCache.has(name)) return;
  ghostCache.set(name, null);
  try {
    const p = await soundPcm(name), n = 300, pk = new Float32Array(n);
    for (let k = 0; k < p.length; k++) { const b = Math.floor(k * n / p.length), v = Math.abs(p[k]) / 32768; if (v > pk[b]) pk[b] = v; }
    ghostCache.set(name, { peaks: pk, len: p.length });
  } catch { ghostCache.delete(name); }
}

/** Element nimmt Sounds aus der Bibliothek an; pos(e) = Songzeit an der Ablegestelle. */
function dropSound(el, pos, i) {
  el.addEventListener('dragover', e => {
    if (e.dataTransfer.types.includes('text/sc-instr')) { e.preventDefault(); el.classList.add('over'); return; }
    if (!e.dataTransfer.types.includes('text/sc-sound')) return;
    e.preventDefault(); el.classList.add('over');
    if (el.draw && dragSound) { el.ghost = { name: dragSound, at: pos(e) }; el.draw(); }
  });
  el.addEventListener('dragleave', () => { el.classList.remove('over'); if (el.ghost) { el.ghost = null; el.draw(); } });
  el.addEventListener('drop', e => {
    const inst = e.dataTransfer.getData('text/sc-instr'); // Instrument aus der Instrumenten-Bibliothek
    if (inst) { e.preventDefault(); el.classList.remove('over'); return useInstrument(i, inst); }
    const name = e.dataTransfer.getData('text/sc-sound');
    el.classList.remove('over'); if (el.ghost) { el.ghost = null; el.draw(); }
    if (name) { e.preventDefault(); song.tracks[i]?.kind === 'MELODY' ? addTone(i, name) : insertSound(i, name, pos(e)); }
  });
}

const CATS = ['Instruments', 'Drums & Percussion', 'Loops', 'Nature', 'Ambient', 'Cinematic', 'SFX', 'Electronic', 'Eigene', 'Instrumente'];
const openCats = new Set();
const label = n => n.split('/').pop().replace(/\.[^.]+$/, '');
let libMeta = {}, libSearch = '';
const metaOf = n => { const m = libMeta[n] || {}; return { tags: Array.isArray(m.tags) ? m.tags : Object.values(m.tags || {}), note: m.note || '' }; };

function libPanel() {
  const list = h('div');
  const target = h('select', { onchange: () => setPref('libCat', target.value) },
    [['auto', 'Automatisch einsortieren'], ...CATS.filter(c => c !== 'Instrumente').map(c => [c, c])].map(([v, t]) => h('option', { value: v, selected: v === pref('libCat', 'auto') }, t)));
  const fileIn = h('input', { type: 'file', accept: 'audio/*,video/*', multiple: true, hidden: true, onchange: () => upload([...fileIn.files], target.value) });
  const search = h('input', { type: 'text', placeholder: '🔍 Suchen: Name, Tag oder Notiz', value: libSearch,
    oninput: () => { libSearch = search.value; fill(); } });
  const zone = h('div', { class: 'drop' },
    h('p', { class: 'hint' }, 'Sounds hierher ziehen oder per Knopf hinzufügen. Dann einen Sound auf eine Spur ziehen: auf eine Aufnahme = hineinmischen, sonst neue Spur. ＋ = an der roten Linie als neue Spur, ✎ = Tags, Notiz, Kategorie.'),
    h('div', { class: 'row' }, btn('＋ Sounds importieren', '', () => fileIn.click()), h('label', {}, 'nach: ', target)), fileIn, search, list,
    h('p', { class: 'hint' }, h('a', { href: '#', onclick: async e => { e.preventDefault(); const r = await lib.req('?quellen'); dialog('Quellen & Lizenzen', h('pre', { style: 'white-space:pre-wrap;font-size:12px;max-height:60vh;overflow:auto' }, await r.text()), [['Schließen', '', null]]); } }, 'Quellen & Lizenzen der Sounds')));
  zone.ondragover = e => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); zone.classList.add('over'); } };
  zone.ondragleave = () => zone.classList.remove('over');
  zone.ondrop = e => { if (!e.dataTransfer.files.length) return; e.preventDefault(); zone.classList.remove('over'); upload([...e.dataTransfer.files], target.value); };
  // Liste neu füllen, ohne das Suchfeld zu ersetzen (sonst verliert es beim Tippen den Fokus)
  function fill() {
    const q = libSearch.trim().toLowerCase();
    const hits = libList.filter(s => s.cat !== 'Instrumente' && (!q || [s.name, ...metaOf(s.name).tags, metaOf(s.name).note].join(' ').toLowerCase().includes(q))); // eigene Instrumente: eigene Instrumenten-Bibliothek
    list.replaceChildren();
    if (!libList.length) list.append(h('p', { class: 'hint' }, 'Noch keine Sounds in der Bibliothek.'));
    else if (!hits.length) list.append(h('p', { class: 'hint' }, 'Nichts gefunden.'));
    const cats = [...new Set([...CATS, ...hits.map(s => s.cat)])].filter(c => hits.some(s => s.cat === c));
    for (const cat of cats) {
      const items = hits.filter(s => s.cat === cat);
      const box = h('details', { open: !!q || openCats.has(cat), ontoggle: e => { if (!q) e.target.open ? openCats.add(cat) : openCats.delete(cat); } }, h('summary', {}, `${cat} (${items.length})`));
      for (const s of items) box.append(chip(s));
      list.append(box);
    }
  }
  fill();
  return zone;
}

function chip(s) {
  const m = metaOf(s.name);
  const c = h('div', { class: 'chip', draggable: true, title: m.note || s.name },
    h('span', {}, '🎵 ' + label(s.name), ...m.tags.map(t => h('small', { class: 'tag' }, t)), m.note ? ' 📝' : ''),
    h('small', { class: 'dur', 'data-sound': s.name }, durText(s.name)),
    h('button', { class: 'mini play', 'data-sound': s.name, onclick: () => previewSound(s.name) }, preview?.name === s.name ? '■' : '▶'),
    btn('＋', 'mini main', () => insertSound(-1, s.name, seekPos)),
    btn('✎', 'mini', () => editSound(s)),
    btn('🗑', 'mini red', () => ask(`„${label(s.name)}“ aus der Bibliothek löschen?`, async () => { await lib.remove(s.name); sounds.delete(s.name); loadLib(); })));
  c.ondragstart = e => {
    e.dataTransfer.setData('text/sc-sound', s.name); e.dataTransfer.effectAllowed = 'copy';
    dragSound = s.name; ghostPeaks(s.name); // Wellenform schon mal vorbereiten
  };
  c.ondragend = () => { dragSound = null; ui.waves.forEach(w => { if (w.ghost) { w.ghost = null; w.draw(); } }); };
  return c;
}

/** Tags, Notiz und Kategorie eines Sounds bearbeiten. */
function editSound(s) {
  const m = metaOf(s.name);
  const tags = h('input', { type: 'text', value: m.tags.join(', '), placeholder: 'z. B. warm, Refrain, 120 BPM' });
  const all = [...new Set(Object.values(libMeta).flatMap(x => x.tags))].filter(t => !m.tags.includes(t)).sort();
  const sugg = h('div', {}, all.slice(0, 30).map(t => h('button', { class: 'mini', style: 'margin:2px', onclick: () => { tags.value = (tags.value.trim() ? tags.value.replace(/,?\s*$/, ', ') : '') + t; } }, '+ ' + t)));
  const note = h('textarea', { rows: 4, style: 'width:100%;font:inherit;margin-top:4px', value: m.note, placeholder: 'Notiz, z. B. wofür der Sound passt' });
  const cat = h('select', {}, [...new Set([...CATS, s.cat])].map(c => h('option', { value: c, selected: c === s.cat }, c)));
  dialog(label(s.name), h('div', {},
    h('label', { class: 'f' }, 'Tags (mit Komma trennen)', tags), all.length ? sugg : '',
    h('label', { class: 'f' }, 'Notiz', note), h('label', { class: 'f' }, 'Kategorie ', cat)), [
    ['Speichern', 'main', async () => {
      try {
        let name = s.name;
        if (cat.value !== s.cat) name = await lib.move(name, cat.value);
        await lib.setMeta(name, tags.value.split(',').map(t => t.trim()).filter(Boolean), note.value.trim());
        loadLib();
      } catch (e) { alert('Speichern fehlgeschlagen: ' + e.message); }
    }],
    ['Abbrechen', '', null]]);
}

// ---------- Link-Bibliothek: externe Quellen, gemeinsam für alle Geräte ----------
let links = [];
function linksPanel() {
  const box = h('div', { class: 'drop' }, h('p', { class: 'hint' }, 'Seiten mit weiteren Sounds. Lizenz vor dem Benutzen prüfen; Sounds von dort per Import in die Bibliothek holen.'));
  links.forEach((l, k) => box.append(h('div', { class: 'chip', title: l.url },
    h('span', {}, h('a', { href: l.url, target: '_blank', rel: 'noopener' }, '🔗 ' + l.name), l.note ? h('small', { class: 'hint', style: 'display:block;white-space:normal' }, l.note) : ''),
    btn('✎', 'mini', () => editLink(k)),
    btn('🗑', 'mini red', () => ask(`Link „${l.name}“ entfernen?`, () => saveLinks(links.filter((_, j) => j !== k)))))));
  box.append(btn('＋ Link hinzufügen', '', () => editLink(-1)));
  return box;
}
function editLink(k) {
  const l = links[k] || { name: '', url: 'https://', note: '' };
  const name = h('input', { type: 'text', value: l.name, placeholder: 'Name' }), url = h('input', { type: 'url', value: l.url }), note = h('textarea', { rows: 3, style: 'width:100%;font:inherit', value: l.note, placeholder: 'Notiz, z. B. Lizenz' });
  dialog(k < 0 ? 'Link hinzufügen' : 'Link bearbeiten', h('div', {}, h('label', { class: 'f' }, 'Name', name), h('label', { class: 'f' }, 'Adresse', url), h('label', { class: 'f' }, 'Notiz', note)), [
    ['Speichern', 'main', () => {
      if (!/^https?:\/\//i.test(url.value.trim())) { alert('Adresse muss mit http:// oder https:// beginnen'); return false; }
      const n = { name: name.value.trim() || url.value.trim(), url: url.value.trim(), note: note.value.trim() };
      saveLinks(k < 0 ? [...links, n] : links.map((x, j) => j === k ? n : x));
    }], ['Abbrechen', '', null]]);
}
async function saveLinks(list) { try { links = await lib.setLinks(list); refresh(); } catch (e) { alert('Speichern fehlgeschlagen: ' + e.message); } }

async function loadLib() {
  try { [libList, libMeta, links] = await Promise.all([lib.list(), lib.meta(), lib.links()]); } catch (e) { libList = []; status('Bibliothek: ' + e.message); }
  if (song) refresh();
}

/** Hochladen; bei „auto“ wird jeder Sound per Name und Klang einsortiert. */
async function upload(files, cat) {
  const report = [];
  const have = new Map(libList.map(s => [s.name.split('/').pop().toLowerCase(), s.cat]));
  for (const f of files) {
    status(`importiert: ${f.name}`);
    const dup = have.get(f.name.toLowerCase());
    if (dup) { report.push(`${f.name}: schon in der Bibliothek (${dup}) – übersprungen`); continue; }
    try {
      let c = cat, why = '', tags = E.nameTags(f.name);
      if (cat === 'auto') {
        let pcm = new Int16Array(0);
        try { const ab = await ctx.decodeAudioData(await f.arrayBuffer()); pcm = E.toInt16(ab.getChannelData(0)); } catch {}
        ({ cat: c, why } = E.classify(f.name, pcm));
      }
      await lib.put(`${c}/${f.name}`, f);
      if (tags.length) await lib.setMeta(`${c}/${f.name}`, tags, '');
      report.push(`${f.name} → ${c}${why ? ` (${why})` : ''}`);
      have.set(f.name.toLowerCase(), c);
    } catch (e) { report.push(`${f.name}: Fehler – ${e.message}`); }
  }
  status(''); await loadLib();
  if (cat === 'auto' || report.some(r => r.includes('übersprungen'))) dialog('Importiert', h('pre', { style: 'white-space:pre-wrap;font-size:13px' }, report.join('\n') + '\n\nFalsch einsortiert? Mit ✎ am Sound verschieben.'), [['OK', 'main', null]]);
}

async function soundPcm(name) {
  if (!sounds.has(name)) {
    const ab = await ctx.decodeAudioData(await lib.get(name));
    const l = E.toInt16(ab.getChannelData(0)), r = ab.numberOfChannels > 1 ? E.toInt16(ab.getChannelData(1)) : l;
    sounds.set(name, E.half(l, r, 1));
  }
  return sounds.get(name);
}

function playPcm(p) {
  const f = new Float32Array(p.length); for (let k = 0; k < p.length; k++) f[k] = p[k] / 32768;
  const b = ctx.createBuffer(1, f.length, RATE); b.copyToChannel(f, 0);
  const n = ctx.createBufferSource(); n.buffer = b; n.connect(ctx.destination); ctx.resume(); n.start();
  return n;
}

// Vorhören in der Bibliothek: ▶ startet, ■ stoppt; Position/Dauer stehen am Sound
let preview = null; // { name, src, t0, dur }
const fmtS = s => `${Math.floor(s / 60)}:${(s % 60).toFixed(1).padStart(4, '0')}`;
const durText = name => sounds.has(name) ? fmtS(sounds.get(name).length / RATE) : '';
function showPreview() {
  for (const el of document.querySelectorAll('[data-sound]')) {
    const on = preview && el.dataset.sound === preview.name;
    if (el.classList.contains('play')) { el.textContent = on ? '■' : '▶'; el.classList.toggle('green', on); }
    else el.textContent = on ? `${fmtS(Math.min(preview.dur, ctx.currentTime - preview.t0))} / ${fmtS(preview.dur)}` : durText(el.dataset.sound);
  }
  if (preview) requestAnimationFrame(showPreview);
}
function stopPreview() { if (preview) { try { preview.src.stop(); } catch {} preview = null; showPreview(); } }
async function previewSound(name) {
  lastSound = name;
  const again = preview?.name === name;
  stopPreview();
  if (again) return; // zweiter Druck = Stopp
  try {
    for (const el of document.querySelectorAll(`.play[data-sound="${CSS.escape(name)}"]`)) el.textContent = '…';
    const p = await soundPcm(name), src = playPcm(p);
    preview = { name, src, t0: ctx.currentTime, dur: p.length / RATE };
    src.onended = () => { if (preview?.src === src) { preview = null; showPreview(); } };
    showPreview();
  } catch (e) { alert('Abspielen fehlgeschlagen: ' + e.message); showPreview(); }
}

/** Auf Aufnahme-Spur i: hineinmischen. Sonst (i = -1, Schlagzeug, Melodie): neue Spur ab `at`. */
/** Sound als eigene Spur einfügen (einzeln greif- und verschiebbar); vorher fragen, wie oft er wiederholt wird.
 *  Nur wenn alle Spuren belegt sind: in die Aufnahme-Spur i hineinmischen. */
async function insertSound(i, name, at) {
  lastSound = name;
  if (busy()) return;
  let snd;
  try { status('lädt …'); snd = await soundPcm(name); status(''); } catch (e) { status(''); return alert('Einfügen fehlgeschlagen: ' + e.message); }
  // Loop-Tempo aus dem Namen („… 90 bpm …“) oder bei kurzen Sounds aus dem Klang; auf Wunsch ans Song-Tempo anpassen
  const bpm = +(E.nameTags(label(name)).find(x => x.endsWith('BPM')) || '').split(' ')[0] || (snd.length >= 2 * RATE && snd.length <= 30 * RATE ? E.detectBpm(snd) : null);
  if (bpm && Math.abs(bpm - song.bpm) >= 2 && await new Promise(ok => dialog('Tempo anpassen?', h('p', { class: 'hint' },
    `Der Sound hat etwa ${bpm} BPM, dein Song ${song.bpm} BPM. Anpassen, damit er im Takt bleibt? (Tonhöhe bleibt gleich)`),
    [['Anpassen', 'main', () => ok(true)], ['So lassen', '', () => ok(false)]]).addEventListener('cancel', () => ok(false)))) {
    status('rechnet …'); await new Promise(r => setTimeout(r, 20)); snd = E.stretch(snd, bpm / song.bpm); status('');
  }
  const len = snd.length / RATE, toEnd = Math.max(1, Math.ceil((songLength - at) / Math.max(1, snd.length)));
  const opts = [1, 2, 4, 8, 16].map(n => [`${n}×  (${fmtS(n * len)})`, () => place(n)]);
  if (songLength > at && toEnd > 1) opts.push([`bis Songende  (${toEnd}×)`, () => place(toEnd)]);
  const custom = h('input', { type: 'number', min: 1, max: 999, value: 4, style: 'width:90px;font:inherit;padding:6px' });
  const d = dialog(`„${label(name)}“ einfügen – wie oft wiederholen?`, h('div', {},
    h('p', { class: 'hint' }, `Ein Durchlauf dauert ${fmtS(len)}. Später unter „Bearbeiten“ änderbar.`),
    h('div', { class: 'menu' }, opts.map(([t, fn]) => btn(t, '', () => { d.close(); fn(); }))),
    h('label', { class: 'f' }, 'Andere Anzahl: ', custom, ' ', btn('Einfügen', 'main', () => { d.close(); place(Math.max(1, Math.min(999, +custom.value || 1))); }))), [['Abbrechen', '', null]]);
  function place(repeat) {
    const file = `a${Date.now()}.pcm`, t = song.tracks[i], free = song.tracks.findIndex(x => x.kind === 'EMPTY');
    if (t?.kind === 'AUDIO') { cloud.pcm.set(file, snd); return change(() => t.clips.push({ file, start: at, cutStart: 0, cutEnd: 0, repeat })); } // in eine Aufnahme-Spur: Zusatz-Clip
    if (free >= 0) {
      cloud.pcm.set(file, snd);
      return change(() => Object.assign(song.tracks[free], E.newTrack(label(name)), { kind: 'AUDIO', file, start: at, repeat }));
    }
    if (!(t && t.kind === 'AUDIO')) return alert('Alle 12 Spuren sind belegt. Sound auf eine Aufnahme ziehen, um ihn hineinzumischen.');
    if (!confirm('Alle 12 Spuren sind belegt. Sound in diese Aufnahme hineinmischen? (Dann ist er nicht mehr einzeln verschiebbar.)')) return;
    const full = new Int16Array(snd.length * repeat); for (let r = 0; r < repeat; r++) full.set(snd, r * snd.length);
    const base = (t.repeat || 1) > 1 ? E.expandRepeat(cloud.pcm.get(t.file), t) : cloud.pcm.get(t.file);
    const { pcm, start } = E.overlay(base, (t.repeat || 1) > 1 ? { ...t, cutStart: 0, cutEnd: 0 } : t, full, at);
    cloud.pcm.set(file, pcm);
    change(() => Object.assign(t, { file, start, cutStart: 0, cutEnd: 0, repeat: 1 }));
  }
}

// ---------- Abspielen / Aufnehmen ----------
/** Spielt [from, Ende) ab; Rückgabe-Objekt kennt die hörbare Position. */
function startPlayer(o, from, loop = false, onEnd = null) {
  const m = mixer({ ...o, metronome }), len = Math.max(1, (loop ? m.length() : m.length() - from));
  const data = E.renderAll(m, from, len), b = ctx.createBuffer(2, len, RATE);
  const l = new Float32Array(len), r = new Float32Array(len);
  for (let k = 0; k < len; k++) { l[k] = data[2 * k]; r[k] = data[2 * k + 1]; }
  b.copyToChannel(l, 0); b.copyToChannel(r, 1);
  const src = ctx.createBufferSource(); src.buffer = b; src.loop = loop; src.connect(ctx.destination);
  ctx.resume(); const t0 = ctx.currentTime + 0.05; src.start(t0);
  const lat = ctx.outputLatency || 0; // Zeit bis zum Lautsprecher, damit die rote Linie zum Hörbaren passt
  const p = { src, pos: () => from + Math.floor((ctx.currentTime - t0 - lat) * RATE), stop: () => { try { src.stop(); } catch {} } };
  if (onEnd) src.onended = () => { if (player === p) onEnd(); };
  return p;
}

let raf = 0;
function tick() {
  const p = rec ? recFrom - recCount + Math.floor(rec.frames()) : player?.pos();
  if (p == null) return;
  seekPos = Math.max(0, p); if (seekPos > songLength) { songLength = seekPos; ui.seek.max = seekPos; }
  showTime(); moveHead();
  if (p < 0) ui.timeEl.textContent = 'Vorzähler …';
  raf = requestAnimationFrame(tick);
}

let soloTrack = -1;
/** Nur Spur i ab der roten Linie hören (auch wenn sie stumm ist); nochmal = Stopp. */
function playSolo(i) {
  const was = soloTrack; if (busy()) stopAll(); if (was === i) return refresh();
  if (seekPos >= songLength) seekPos = 0;
  player = startPlayer({ only: i }, seekPos, false, () => { stopAll(); refresh(); });
  soloTrack = i; refresh(); tick();
}

/** Spur i entfernen, die folgenden rücken nach oben; unten kommt eine leere dazu. */
function deleteTrack(i) { stopAll(); change(() => { song.tracks.splice(i, 1); song.tracks.push(E.newTrack('Spur')); renumber(); }); }
/** Leere Spur an Stelle i einfügen (nur wenn die letzte frei ist), die folgenden rücken nach unten. */
function insertTrack(i) {
  if (song.tracks[song.tracks.length - 1].kind !== 'EMPTY') return alert('Die letzte Spur ist belegt – erst eine Spur löschen.');
  stopAll(); change(() => { song.tracks.pop(); song.tracks.splice(i, 0, E.newTrack('Spur')); renumber(); });
}
/** Leere Spuren mit Standardnamen nach ihrer Lage benennen. */
function renumber() { song.tracks.forEach((t, k) => { if (t.kind === 'EMPTY' && /^Spur( \d+)?$/.test(t.name)) t.name = `Spur ${k + 1}`; }); }

function play() {
  if (busy()) return;
  if (seekPos >= songLength) seekPos = 0;
  player = startPlayer({}, seekPos, false, () => { stopAll(); seekPos = 0; refresh(); });
  refresh(); tick();
}

async function record(i) {
  if (busy()) return;
  const go = () => { // Quelle wählen: Mikrofon oder Ton eines Browser-Tabs (z. B. Webradio)
    const d = dialog('Was aufnehmen?', h('div', { class: 'menu' },
      btn('🎤  Mikrofon', 'red', () => { d.close(); startRecording(i); }),
      btn('📻  Ton eines Browser-Tabs (z. B. Webradio)', '', () => { d.close(); startRecording(i, 'tab'); })),
      [['Abbrechen', '', null]]);
  };
  if (song.tracks[i].kind !== 'EMPTY') return ask(`Spur ${i + 1} wird durch die neue Aufnahme ersetzt (Rückgängig geht). Weiter?`, go);
  go();
}

async function startRecording(i, source = 'mic') {
  let stream;
  if (source === 'tab') {
    try { stream = await navigator.mediaDevices.getDisplayMedia({ video: true, audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } }); }
    catch { return alert('Kein Tab freigegeben.'); }
    if (!stream.getAudioTracks().length) { stream.getTracks().forEach(t => t.stop()); return alert('Kein Ton dabei: beim Freigeben den Tab wählen und „Tab-Audio teilen“ einschalten.'); }
  } else {
    try { stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } }); }
    catch { return alert('Kein Zugriff aufs Mikrofon. Bitte im Browser erlauben.'); }
  }
  recTab = source === 'tab';
  // eigener Kontext in Geräte-Abtastrate (Firefox mischt keine Raten), später auf RATE umrechnen
  const rctx = new AudioContext(), srcNode = rctx.createMediaStreamSource(stream), proc = rctx.createScriptProcessor(4096, 1, 1), chunks = [];
  let n = 0;
  proc.onaudioprocess = e => { const d = e.inputBuffer.getChannelData(0); chunks.push(new Float32Array(d)); n += d.length; };
  srcNode.connect(proc); proc.connect(rctx.destination);
  recTrack = i; recFrom = seekPos; recCount = pref('countIn', true) && !recTab ? Math.trunc(STEPS * E.stepFrames(song)) : 0; // Tab-Ton: kein Vorzähler
  rec = { frames: () => n * RATE / rctx.sampleRate, finish: () => { proc.disconnect(); srcNode.disconnect(); stream.getTracks().forEach(t => t.stop()); rctx.close(); return { chunks, rate: rctx.sampleRate }; } };
  if (pref('playAlong', false) || recCount > 0 || metronome)
    player = startPlayer({ skip: i, countIn: recCount, only: pref('playAlong', false) ? E.ALL : E.NONE }, recFrom - recCount);
  refresh(); tick();
}

function stopAll() {
  soloTrack = -1;
  cancelAnimationFrame(raf);
  player?.stop(); player = null;
  if (rec) {
    const { chunks, rate } = rec.finish(); rec = null;
    const i = recTrack, wasHum = humTrack === i; recTrack = -1; humTrack = -1;
    const all = new Float32Array(chunks.reduce((a, c) => a + c.length, 0)); let o = 0; for (const c of chunks) { all.set(c, o); o += c.length; }
    const pcm = E.resample(E.toInt16(all), rate);
    if (pcm.length > recCount + RATE / 10 && wasHum) return humToMelody(i, pcm, recCount + Math.trunc(pref('latency', 120) * RATE / 1000));
    if (pcm.length > recCount + RATE / 10) {
      const name = `a${Date.now()}.pcm`; cloud.pcm.set(name, pcm);
      change(() => Object.assign(song.tracks[i], { kind: 'AUDIO', file: name, start: recFrom, cutEnd: 0,
        cutStart: Math.min(recCount + (recTab ? 0 : Math.trunc(pref('latency', 120) * RATE / 1000)), pcm.length - 1) }));
      return;
    }
  }
  if (song) refresh();
}

/** Summen: Aufnahme mit Vorzähler, danach Melodie-Spur daraus. */
function hum(i) { if (busy()) return; humTrack = i; startRecording(i); status('Nach dem Vorzähler summen oder „da-da“ singen – dann Stopp (Leertaste)'); }
function humToMelody(i, pcm, cut) {
  status('');
  const sf = E.stepFrames(song), bar = STEPS * sf, startBar = Math.floor(recFrom / bar);
  const rows = E.humToSteps(pcm, Math.round(startBar * bar - recFrom + cut), sf);
  if (!rows) { refresh(); return alert('Keine Melodie erkannt – bitte lauter und deutlicher summen.'); }
  change(() => Object.assign(song.tracks[i], E.newTrack('Gesummte Melodie'), { kind: 'MELODY', instr: 0, steps: rows, startBar, bars: rows[0].length / STEPS }));
}

/** KI-Arrangement: Ablauf zeigen, dann als neuen Song anlegen (Original bleibt). */
function arrangeDialog() {
  stopAll();
  const len = i => { const t = song.tracks[i]; return Math.max(0, (cloud.pcm.get(t.file)?.length ?? 0) - t.cutStart - t.cutEnd); };
  const { song: arr, plan, bars } = E.arrange(song, len);
  const RN = { drums: 'Schlagzeug', bass: 'Bass', lead: 'Hauptstimme', harmony: 'Begleitung', texture: 'Klangteppich' };
  const body = h('div', {},
    h('p', {}, h('b', {}, 'Deine Spuren')), h('ul', {}, song.tracks.filter(t => t.kind !== 'EMPTY' && !t.mute).map(t => h('li', {}, `${t.name} → ${RN[E.roleOf(t)]}`))),
    h('p', {}, h('b', {}, `Ablauf (${bars} Takte, ca. ${time(Math.round(bars * STEPS * E.stepFrames(song)))})`)), h('p', {}, plan.map(s => s.name).join(' → ')),
    h('p', { class: 'hint' }, 'Intro ruhig, Refrains voller und etwas lauter, Schluss blendet aus. Kurze Aufnahmen werden geloopt, lange bleiben am Stück. Dein Song bleibt unverändert – das Arrangement wird ein neuer Song.'));
  dialog('✨  KI-Arrangement', body, [['Neuen Song erstellen', 'main', async () => {
    if (dirty) await persist();
    songId = 'song' + Date.now(); song = arr; song.rev = Date.now(); baseRev = 0; uploaded = new Set(); // alle Aufnahmen in den neuen Song-Ordner laden
    undo = []; redo = []; seekPos = 0; setPref('song', songId);
    await persist(); refresh(); status('Arrangement erstellt ✓ – zum Original über „Songs“');
  }], ['Abbrechen', '', null]]);
}

/** Begleitung: Stimmung wählen -> Akkorde + Bass als 2 neue Melodie-Spuren. */
function accompanimentDialog() {
  const free = song.tracks.map((t, i) => i).filter(i => song.tracks[i].kind === 'EMPTY');
  if (free.length < 2) return alert('Für die Begleitung müssen 2 Spuren frei sein');
  const d = dialog('Begleitung – welche Stimmung?', h('div', { class: 'menu' }, Object.keys(E.STYLES).map(st => btn(st, '', () => {
    d.close();
    const { chords, bass } = E.accompaniment(st), bar = STEPS * E.stepFrames(song), total = Math.max(8, Math.ceil(songLength / bar / 4) * 4);
    change(() => {
      Object.assign(song.tracks[free[0]], E.newTrack(`Akkorde (${st})`), { kind: 'MELODY', instr: st === 'Rockig' ? 2 : 0, steps: chords, bars: total, vol: 0.55 });
      Object.assign(song.tracks[free[1]], E.newTrack(`Bass (${st})`), { kind: 'MELODY', instr: 1, steps: bass, bars: total, vol: 0.8 });
    });
  }))), [['Abbrechen', '', null]]);
}

// ---------- Import ----------
function pickImport(i) {
  stopAll();
  const inp = h('input', { type: 'file', accept: 'audio/*,video/*' });
  inp.onchange = () => inp.files[0] && dialog('Wie importieren?', '', [
    ['Als eine Spur', 'main', () => doImport(i, inp.files[0], 0)],
    ['Links + rechts (2 Spuren)', '', () => doImport(i, inp.files[0], 1)],
    ['Gesang/Mitte + Begleitung (2 Spuren)', '', () => doImport(i, inp.files[0], 2)],
    ['🤖 KI: in Instrumente trennen (4 oder 6 Spuren, dauert ca. 5–15 min)', '', () => askSeparate(i, inp.files[0])]]);
  inp.click();
}

async function doImport(first, file, mode) {
  const free = song.tracks.map((t, i) => i).filter(i => i !== first && song.tracks[i].kind === 'EMPTY');
  if (mode > 0 && !free.length) return alert('Für 2 Spuren muss noch eine weitere Spur frei sein');
  status('lädt Datei …');
  try {
    const ab = await ctx.decodeAudioData(await file.arrayBuffer()); // Browser rechnet dabei auf RATE um
    const l = E.toInt16(ab.getChannelData(0)), r = ab.numberOfChannels > 1 ? E.toInt16(ab.getChannelData(1)) : l;
    // shortcut: Mitte/Seiten trennt nur, was im Stereo-Bild mittig liegt; echte Instrument-Trennung bräuchte ein KI-Modell
    const parts = mode === 0 ? [['Import', E.half(l, r, 1)]] : mode === 1 ? [['Links', l], ['Rechts', r]] : [['Mitte (Gesang)', E.half(l, r, 1)], ['Seiten (Begleitung)', E.half(l, r, -1)]];
    const targets = [first, ...free];
    change(() => parts.forEach(([label, pcm], k) => {
      const name = `a${Date.now()}_${k}.pcm`; cloud.pcm.set(name, pcm);
      Object.assign(song.tracks[targets[k]], { kind: 'AUDIO', file: name, start: seekPos, cutStart: 0, cutEnd: 0 }, mode > 0 ? { name: label } : {});
    }));
    status('');
    const bpm = parts[0][1].length > 8 * RATE ? E.detectBpm(parts[0][1]) : null;
    if (bpm && Math.abs(bpm - song.bpm) >= 2) ask(`Tempo erkannt: etwa ${bpm} BPM (Song: ${song.bpm}). Song-Tempo übernehmen? Dann passen Schlagzeug, Raster und Metronom.`, () => change(() => { song.bpm = bpm; }));
  } catch (e) { status(''); alert('Import fehlgeschlagen: ' + e.message); }
}

/** Vorhandene Aufnahme-Spur trennen: Spur wird zu „Gesang“, 3 freie Spuren bekommen den Rest (Rückgängig geht). */
function separateTrack(i) {
  const tmp = E.parseSong(E.songJson(song));
  Object.assign(tmp.tracks[i], { mute: false, vol: 1, pan: 0 });
  const [a, b] = new E.Mixer(tmp, cloud.pcm, { only: i }).span(i); // mit allen Clips
  const st = E.renderAll(new E.Mixer(tmp, cloud.pcm, { only: i }), a, b - a);
  askSeparate(i, new File([E.wav(st)], 'spur.wav'), a);
}

/** Fortschritt als Balken mit geschätzter Restzeit (aus % und bisheriger Rechenzeit). */
function sepText(st) {
  if (st.state !== 'laeuft') return 'KI-Trennung: Server startet … (ca. 1 min)';
  const p = st.pct || 0, bar = '█'.repeat(Math.round(p / 5)) + '░'.repeat(20 - Math.round(p / 5));
  const rest = p >= 3 && st.started ? Math.round((st.now - st.started) * (100 - p) / p) : null;
  return `KI-Trennung ${bar} ${p} %` + (rest == null ? '' : rest < 60 ? ' · noch < 1 min' : ` · noch ca. ${Math.round(rest / 60)} min`);
}

/** KI-Trennung: Datei zum Webspace, dort startet eine GitHub-Aktion (Demucs); danach 4 Spuren einfügen. */
/** Frage: 4 oder 6 Spuren? Dann trennen. */
function askSeparate(first, file, at = seekPos) {
  const d = dialog('🤖 KI-Trennung – wie fein?', h('div', { class: 'menu' },
    ...E.SEP_MODES.map(([m, n, label], k) => btn(label, k === 2 ? 'main' : '', () => { d.close(); separate(first, file, at, m, n); })),
    h('p', { class: 'hint' }, 'Läuft auf dem Server, je nach Länge einige Minuten. Kick/Snare/Becken und Töne/Geräusche teilt SoundClaude selbst nach Tonhöhe bzw. Klangart auf – wo die KI nicht weiter trennt.')),
    [['Abbrechen', '', null]]);
}

async function separate(first, file, at = seekPos, mode = 'htdemucs', need = 4) {
  const s0 = song, sep = new E.Separator(cloud.r.auth);
  const freeOf = () => [first, ...song.tracks.map((t, i) => i).filter(i => i !== first && song.tracks[i].kind === 'EMPTY')];
  if (freeOf().length < need) return alert(`Für die KI-Trennung müssen ${need} Spuren frei sein (die getrennte Spur zählt mit).`);
  try {
    status('KI-Trennung: lädt hoch …');
    let st = {};
    const job = await sep.start(file, mode), t0 = Date.now();
    while (st.state !== 'fertig') {
      if (Date.now() - t0 > 50 * 60000) throw new Error('dauert zu lange – bitte später nochmal');
      await new Promise(r => setTimeout(r, 10000));
      try { st = await sep.state(job); } catch { continue; } // kurzer Netzaussetzer: weiter warten
      if (st.state === 'fehler') throw new Error(st.msg || 'fehlgeschlagen');
      status(sepText(st));
    }
    status('KI-Trennung: lädt Spuren …');
    const parts = [];
    for (const [f, label] of E.STEMS.filter(([f]) => (st.stems || []).includes(f + '.mp3'))) {
      const ab = await ctx.decodeAudioData(await sep.get(job, f + '.mp3'));
      const l = E.toInt16(ab.getChannelData(0)), r = ab.numberOfChannels > 1 ? E.toInt16(ab.getChannelData(1)) : l;
      parts.push([label, E.half(l, r, 1)]);
    }
    sep.remove(job).catch(() => {});
    status('');
    if (song !== s0) return alert('KI-Trennung fertig, aber inzwischen ist ein anderer Song offen – bitte nochmal im richtigen Song starten.');
    const targets = freeOf();
    if (targets.length < parts.length) return alert(`KI-Trennung fertig, aber es sind keine ${parts.length} Spuren mehr frei.`);
    change(() => parts.forEach(([label, pcm], k) => {
      const name = `a${Date.now()}_${k}.pcm`; cloud.pcm.set(name, pcm);
      Object.assign(song.tracks[targets[k]], { kind: 'AUDIO', file: name, start: at, cutStart: 0, cutEnd: 0, repeat: 1, name: label });
    }));
  } catch (e) { status(''); alert('KI-Trennung: ' + e.message); }
}

// ---------- Raster ----------
function newPattern(i, kind, name) {
  change(() => { const t = song.tracks[i]; t.kind = kind; E.preset(t, name); });
  patternEditor(i, false);
}

// ---------- Eigenes Instrument aus mehreren Einzeltönen ----------
/** Töne setzen; der Ton nahe C4 bleibt zusätzlich als Einzelton eingetragen (ältere Versionen spielen damit). */
function setSamples(t, list, name) {
  t.samples = [...list].sort((a, b) => a.root - b.root);
  const mid = t.samples.reduce((b, x) => !b || Math.abs(Math.log(x.root / 261.63)) < Math.abs(Math.log(b.root / 261.63)) ? x : b, null);
  Object.assign(t, mid ? { sample: mid.file, sampleRoot: mid.root, sampleName: name || 'Eigenes Instrument' } : { sample: '', sampleName: '', sampleRoot: 0 });
}
let toneSeq = 0;
async function toneFromLib(name) {
  const pcm = await soundPcm(name), file = `smp${Date.now()}_${toneSeq++}.pcm`; cloud.pcm.set(file, pcm);
  const own = label(name).split(' – ')[1]; // gespeichertes Instrument: Ton steht vorn („Cis4 …“), nicht im Instrumentnamen suchen
  return { file, root: E.rootOf(own || name, pcm), name: own || label(name) };
}
// gespeichert in der Bibliothek als „Instrumente/<Name> – <Ton>.wav“
const savedInstruments = () => [...new Set(libList.filter(x => x.cat === 'Instrumente' && label(x.name).includes(' – ')).map(x => label(x.name).split(' – ')[0]))].sort((a, b) => a.localeCompare(b, 'de'));
const savedTones = n => libList.filter(x => x.cat === 'Instrumente' && label(x.name).startsWith(n + ' – ')).map(x => x.name);
/** Gespeichertes Instrument auf Spur i legen (leere oder Aufnahme-fremde Spur wird zur Melodie-Spur). */
async function useInstrument(i, n) {
  const t = song.tracks[i];
  if (t.kind === 'AUDIO' || t.kind === 'DRUMS') return alert('Instrumente gehen nur auf Melodie-Spuren – auf eine Melodie-Spur oder eine leere Spur ziehen, oder ＋ für eine neue.');
  try {
    status('lädt Instrument …'); const l = await Promise.all(savedTones(n).map(toneFromLib));
    change(() => { if (t.kind !== 'MELODY') { t.kind = 'MELODY'; E.preset(t, 'Kleine Melodie'); t.name = n; } setSamples(t, l, n); });
    status(`🎻 „${n}“ spielt jetzt auf Spur ${i + 1}`);
  } catch (e) { status(''); alert('Instrument laden fehlgeschlagen: ' + e.message); }
}
const freeTrack = () => { const i = song.tracks.findIndex(t => t.kind === 'EMPTY'); if (i < 0) alert('Alle 12 Spuren sind belegt'); return i; };
/** Instrumenten-Bibliothek (Seitenleiste): gespeicherte eigene Instrumente. */
function instrPanel() {
  const names = savedInstruments();
  return h('div', {},
    h('p', { class: 'hint' }, 'Eigene Instrumente aus Einzeltönen. Auf eine Melodie-Spur ziehen, ＋ = neue Melodie-Spur damit.'),
    btn('＋ Neues Instrument zusammenstellen', '', () => { const i = freeTrack(); if (i < 0) return;
      change(() => { const t = song.tracks[i]; t.kind = 'MELODY'; E.preset(t, 'Kleine Melodie'); t.name = 'Eigenes Instrument'; }); instrumentDialog(i); }),
    names.length ? names.map(n => h('div', { class: 'row', draggable: true, style: 'align-items:center;flex-wrap:nowrap;cursor:grab', title: 'Auf eine Melodie-Spur ziehen',
      ondragstart: e => { e.dataTransfer.setData('text/sc-instr', n); e.dataTransfer.effectAllowed = 'copy'; } },
      h('span', { style: 'flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, '🎻 ' + n), h('small', { class: 'hint', style: 'margin:0' }, savedTones(n).length + ' Töne'),
      btn('＋', 'main', () => { const i = freeTrack(); if (i >= 0) useInstrument(i, n); }),
      btn('🗑', 'red', () => ask(`„${n}“ aus der Instrumenten-Bibliothek löschen? (Songs, die es benutzen, behalten ihre Töne.)`, async () => {
        try { for (const f of savedTones(n)) await lib.remove(f); } catch (e) { alert('Löschen fehlgeschlagen: ' + e.message); } await loadLib(); }))))
      : h('p', { class: 'hint' }, 'Noch leer. Speichern: Melodie-Spur → ⋯ → „Eigenes Instrument“ → „In der Bibliothek speichern“.'));
}
/** Ton aus der Bibliothek auf eine Melodie-Spur gezogen: wird Teil ihres Instruments. */
async function addTone(i, name) {
  const t = song.tracks[i];
  try {
    status('lädt Ton …'); const x = await toneFromLib(name), old = t.samples || [];
    change(() => setSamples(t, [...old, x], old.length ? t.sampleName : x.name));
    status(`🎻 „${x.name}“ (${E.noteName(x.root)}) gehört jetzt zum Instrument von Spur ${i + 1} – ${t.samples.length} Ton/Töne`);
  } catch (e) { status(''); alert('Ton laden fehlgeschlagen: ' + e.message); }
}
/** Fenster neben der Bibliothek (nicht blockierend, damit man Töne hineinziehen kann). */
function instrumentDialog(i) {
  document.querySelector('dialog.panel')?.close();
  const t = song.tracks[i], list = h('div'), nameIn = h('input', { type: 'text', value: t.samples?.length ? t.sampleName : 'Mein Instrument' });
  const playMono = pcm => { if (!pcm) return; const b = ctx.createBuffer(1, pcm.length, RATE), f = new Float32Array(pcm.length); for (let k = 0; k < f.length; k++) f[k] = pcm[k] / 32768; b.copyToChannel(f, 0); const n = ctx.createBufferSource(); n.buffer = b; n.connect(ctx.destination); ctx.resume(); n.start(); };
  const paint = () => list.replaceChildren(...(t.samples?.length ? t.samples.map((x, k) => h('div', { class: 'row', style: 'align-items:center;flex-wrap:nowrap' },
    h('b', { style: 'min-width:3.2em' }, E.noteName(x.root)), h('span', { style: 'flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap', title: x.name }, x.name),
    btn('▶', '', () => playMono(cloud.pcm.get(x.file))), btn('🗑', '', () => { change(() => setSamples(t, t.samples.filter((_, j) => j !== k), nameIn.value)); paint(); })))
    : [h('p', { class: 'hint' }, 'Noch keine Töne – zieh Einzeltöne aus der Bibliothek (links) hierher.')]));
  const add = async name => { await addTone(i, name); nameIn.value = t.sampleName || nameIn.value; paint(); };
  const zone = h('div', { class: 'drop', style: 'padding:14px;text-align:center' }, '⬇ Einzeltöne hierher ziehen (am besten vom selben Instrument in verschiedenen Höhen)');
  zone.ondragover = e => { if (e.dataTransfer.types.includes('text/sc-sound')) { e.preventDefault(); zone.classList.add('over'); } };
  zone.ondragleave = () => zone.classList.remove('over');
  zone.ondrop = e => { const n = e.dataTransfer.getData('text/sc-sound'); zone.classList.remove('over'); if (n) { e.preventDefault(); add(n); } };
  const pick = h('select', { onchange: e => { if (e.target.value) add(e.target.value); e.target.value = ''; } }, h('option', { value: '' }, '＋ oder aus der Liste wählen …'),
    ['Instruments', 'Eigene'].map(c => h('optgroup', { label: c }, libList.filter(x => x.cat === c).map(x => h('option', { value: x.name }, label(x.name))))));
  const scale = () => { // alle Zeilen von tief nach hoch
    const s = E.soundsOf(t, cloud.pcm), step = Math.round(0.35 * RATE), out = new Int16Array(step * s.length + RATE);
    [...s].reverse().forEach((a, k) => { for (let j = 0; j < a.length && k * step + j < out.length; j++) out[k * step + j] = Math.max(-32768, Math.min(32767, out[k * step + j] + a[j] * 32767)); });
    playMono(out);
  };
  const saveB = btn('💾 In der Bibliothek speichern', '', async () => { // nur wenn gewünscht – sonst bleibt es nur in diesem Song
    const n = nameIn.value.replace(/[^\p{L}\p{N} ._-]/gu, '').trim(); if (!n || !t.samples?.length) return alert('Erst Töne hinzufügen und einen Namen eingeben');
    if (savedInstruments().includes(n) && !confirm(`„${n}“ gibt es schon – Töne dazulegen?`)) return;
    try {
      status('speichert Instrument …');
      for (const x of t.samples) { const p = cloud.pcm.get(x.file), st = new Float32Array(p.length * 2); for (let k = 0; k < p.length; k++) st[2 * k] = st[2 * k + 1] = p[k] / 32768;
        await lib.put(`Instrumente/${n} – ${E.noteName(x.root).replace('#', 'is')} ${x.name.slice(0, 40).replace(/[^\p{L}\p{N} ._-]/gu, '')}.wav`, E.wav(st)).catch(err => { if (!/schon/.test(err.message)) throw err; }); }
      change(() => { t.sampleName = n; }); await loadLib(); status(`🎻 „${n}“ gespeichert – steht jetzt in jeder Melodie-Spur unter „Eigene Instrumente“`);
    } catch (e) { status(''); alert('Speichern fehlgeschlagen: ' + e.message); }
  });
  const d = h('dialog', { class: 'panel' }, h('h3', {}, `🎻 Eigenes Instrument – Spur ${i + 1}`),
    h('p', { class: 'hint' }, 'Jede Taste nimmt den Ton mit der nächsten Höhe und stimmt ihn nur wenig um – das klingt natürlicher als ein einzelner, weit verbogener Ton. Die Tonhöhe wird aus dem Namen („C4“) oder dem Klang erkannt.'),
    zone, pick, list, h('label', { class: 'f' }, 'Name', nameIn),
    h('div', { class: 'row' }, btn('▶ Tonleiter anhören', 'green', scale), saveB, btn('▦ Raster', '', () => { d.close(); patternEditor(i); }), btn('Fertig', 'main', () => { if (t.samples?.length && nameIn.value.trim()) change(() => { t.sampleName = nameIn.value.trim(); }); d.close(); })));
  nameIn.onchange = () => { if (t.samples?.length && nameIn.value.trim()) change(() => { t.sampleName = nameIn.value.trim(); }); };
  d.addEventListener('close', () => d.remove());
  document.body.append(d); d.show(); paint();
}

function patternEditor(i, undoPoint = true) {
  stopAll();
  if (undoPoint) snapshot();
  const t = song.tracks[i], melody = t.kind === 'MELODY';
  const grid = h('div', { class: 'grid' }), headEl = h('div', { class: 'head' }), cells = [];
  let pg = 0; const pageLbl = h('span', { class: 'hint', style: 'align-self:center;text-align:center;flex:1' });
  const paint = () => { pg = Math.max(0, Math.min(E.patBars(t) - 1, pg)); pageLbl.textContent = `Takt ${pg + 1} / ${E.patBars(t)}`;
    cells.forEach(([el, r, k]) => { el.style.background = E.stepOn(t, r, pg * STEPS + k) ? 'var(--main)' : (Math.floor(k / 4) % 2 ? 'var(--b)' : 'var(--a)'); }); };
  const one = s => { const b = ctx.createBuffer(1, s.length, RATE); b.copyToChannel(s, 0); const n = ctx.createBufferSource(); n.buffer = b; n.connect(ctx.destination); ctx.resume(); n.start(); };
  let preview = null;
  const pv = () => { const s = E.newSong('v'); s.bpm = song.bpm; Object.assign(s.tracks[0], { kind: t.kind, bars: E.patBars(t), instr: t.instr, tone: t.tone, sample: t.sample, sampleRoot: t.sampleRoot, samples: t.samples, steps: t.steps, vol: 0.8 }); return s; };
  const restart = () => { if (!preview) return; preview.stop(); const s = pv(); preview = startPreview(s); };
  const startPreview = s => { const m = new E.Mixer(s, cloud.pcm), len = m.length(), d = E.renderAll(m, 0, len), b = ctx.createBuffer(2, len, RATE);
    const l = new Float32Array(len), r = new Float32Array(len); for (let k = 0; k < len; k++) { l[k] = d[2 * k]; r[k] = d[2 * k + 1]; }
    b.copyToChannel(l, 0); b.copyToChannel(r, 1); const src = ctx.createBufferSource(); src.buffer = b; src.loop = true; src.connect(ctx.destination);
    ctx.resume(); const t0 = ctx.currentTime + 0.03, off = preview ? preview.phase() : 0; src.start(t0, off / RATE);
    return { stop: () => { try { src.stop(); } catch {} }, phase: () => ((Math.floor((ctx.currentTime - t0) * RATE) + off) % len + len) % len, len }; };
  for (let r = 0; r < E.rowsOf(t); r++) {
    const lab = melody ? (r === 0 ? `▲ ${ROWS - r}` : r === ROWS - 1 ? `▼ ${ROWS - r}` : `${ROWS - r}`) : E.DRUM_NAMES[r];
    const line = h('div', { class: 'line' }, h('span', { class: 'lab', onclick: () => one(E.soundsOf(t, cloud.pcm)[r]) }, lab));
    for (let k = 0; k < STEPS; k++) {
      const c = h('div', { class: 'cell' + (k % 4 === 0 ? ' g' : ''), onclick: () => { const x = pg * STEPS + k; E.setStep(t, r, x, !E.stepOn(t, r, x)); paint(); restart(); } });
      cells.push([c, r, k]); line.append(c);
    }
    grid.append(line);
  }
  grid.append(headEl); paint();
  let rafP = 0;
  const follow = () => {
    if (!preview) { headEl.style.display = 'none'; return; }
    const all = preview.phase() / E.stepFrames(song);
    if (Math.floor(all / STEPS) !== pg) { headEl.style.display = 'none'; rafP = requestAnimationFrame(follow); return; }
    const x = all - pg * STEPS, k = Math.min(STEPS - 1, Math.floor(x)), c = cells[k][0];
    headEl.style.left = (c.offsetLeft + (x - k) * c.offsetWidth - 1) + 'px'; headEl.style.display = 'block';
    rafP = requestAnimationFrame(follow);
  };
  const playB = btn('▶ Anhören', 'green', () => {
    if (preview) { preview.stop(); preview = null; playB.textContent = '▶ Anhören'; return; }
    preview = startPreview(pv()); playB.textContent = '■ Stopp'; follow();
  });
  const presetB = btn('Vorlage', 'main', () => {
    const names = Object.keys(melody ? E.MELODY_PRESETS : E.DRUM_PRESETS);
    const d = dialog('Vorlage wählen', h('div', { class: 'menu' }, names.map(n => btn(n, '', () => { E.preset(t, n); paint(); restart(); d.close(); }))), [['Abbrechen', '', null]]);
  });
  // Takte: hinter dem angezeigten einen leeren einfügen / den angezeigten löschen
  const addB = btn('＋ Takt', '', () => { if (!E.addBar(t, pg)) return alert(`Höchstens ${E.MAX_PAT} Takte`); pg++; if (t.bars < E.patBars(t)) t.bars = E.patBars(t); paint(); restart(); });
  const delB = btn('− Takt', '', () => { if (!E.removeBar(t, pg)) return alert('Ein Takt muss bleiben'); paint(); restart(); });
  addB.title = 'Leeren Takt hinter diesem einfügen'; delB.title = 'Diesen Takt löschen';
  // Instrument: erzeugte Klänge oder echte Einzeltöne aus der Bibliothek (Kategorie Instruments), direkt in der Liste
  const real = libList.filter(s => s.cat === 'Instruments').map(s => s.name).sort((a, b) => a.localeCompare(b, 'de', { numeric: true }));
  const instrB = melody ? h('select', { title: 'Instrument', style: 'max-width:15em', onchange: async e => {
    const v = e.target.value;
    if (v === 'multi') { d.close(); return instrumentDialog(i); }
    if (v.startsWith('i:')) { // gespeichertes eigenes Instrument: alle seine Töne laden
      try { status('lädt Instrument …'); setSamples(t, await Promise.all(savedTones(v.slice(2)).map(toneFromLib)), v.slice(2)); status(''); restart(); one(E.soundsOf(t, cloud.pcm)[5]); }
      catch (err) { status(''); alert('Instrument laden fehlgeschlagen: ' + err.message); }
      return;
    }
    if (!v.startsWith('s:')) { t.instr = +v; setSamples(t, []); return restart(); }
    const name = v.slice(2);
    try {
      status('lädt Instrument …'); const x = await toneFromLib(name);
      setSamples(t, []); Object.assign(t, { sample: x.file, sampleName: x.name, sampleRoot: x.root }); status(''); restart(); one(E.soundsOf(t, cloud.pcm)[5]);
    } catch (err) { status(''); alert('Instrument laden fehlgeschlagen: ' + err.message); }
  } },
    h('optgroup', { label: 'Erzeugte Instrumente' }, E.INSTR.map((n, k) => h('option', { value: k, selected: !t.sample && k === t.instr }, '🎹 ' + n))),
    h('optgroup', { label: 'Eigene Instrumente (aus Einzeltönen)' },
      t.samples?.length ? h('option', { value: 'x', selected: true, disabled: true }, `🎻 ${t.sampleName} (${t.samples.length} Töne)`) : '',
      savedInstruments().map(n => h('option', { value: 'i:' + n }, '🎻 ' + n)),
      h('option', { value: 'multi' }, '＋ Eigenes Instrument zusammenstellen / ändern …')),
    h('optgroup', { label: real.length ? 'Echte Instrumente (Bibliothek)' : 'Echte Instrumente: Bibliothek leer' },
      t.sample && !t.samples?.length && !real.some(n => label(n) === t.sampleName) ? h('option', { value: 'x', selected: true, disabled: true }, '🎻 ' + t.sampleName) : '',
      real.map(n => h('option', { value: 's:' + n, selected: !!t.sample && !t.samples?.length && label(n) === t.sampleName }, '🎻 ' + label(n))))) : null;
  const toneB = melody ? btn('🎛 Klang', '', () => toneDialog(t, restart, () => one(E.soundsOf(t, cloud.pcm)[5]))) : null;
  const body = h('div', {}, h('p', { class: 'hint' }, melody
    ? 'Jede Zeile ist ein Ton: oben hoch, unten tief. Mit der Pentatonik (Standard) passen alle Töne zueinander. 16 Kästchen = 1 Takt. Auf die Zeilennummer klicken = Ton anhören.'
    : 'Jede Zeile ist ein Instrument, jedes Kästchen ein Schlag. 16 Kästchen = 1 Takt, die Farbgruppen sind die Zählzeiten 1-2-3-4. Auf den Namen klicken = Klang anhören.'),
    h('div', { class: 'row' }, btn('◀', '', () => { pg--; paint(); }), pageLbl, btn('▶', '', () => { pg++; paint(); }), addB, delB),
    grid, h('div', { class: 'row' }, playB, presetB, instrB, toneB));
  const d = dialog((melody ? 'Melodie – ' : 'Schlagzeug – ') + t.name, body, [['Fertig', 'main', null]]);
  d.addEventListener('close', () => { cancelAnimationFrame(rafP); preview?.stop(); preview = null; changed(); refresh(); });
}

/** Klang einer Melodie-Spur gestalten: Oktave, Tonleiter, Tonlänge, weicher Anschlag, Helligkeit. */
function toneDialog(t, onChange, probe) {
  const c = E.toneOf(t), box = h('div');
  const set = (k, v) => { t.tone = { ...E.toneOf(t), [k]: v }; onChange(); };
  const scale = h('select', { onchange: e => set('scale', e.target.value) }, Object.keys(E.SCALES).map(n => h('option', { selected: n === c.scale }, n)));
  box.append(h('label', { class: 'f' }, 'Tonleiter: ', scale), h('p', { class: 'hint' }, 'Pentatonik: alles passt zusammen. Dur/Moll: mehr Töne, mehr Möglichkeiten. Blues: rauer Klang.'));
  const add = (k, label, lo, hi, fmt) => slider(box, label, lo, hi, c[k], fmt).addEventListener('change', e => set(k, +e.target.value));
  add('oct', 'Oktave', -2, 2, v => v === 0 ? 'normal' : (v > 0 ? '+' : '') + v);
  add('len', 'Tonlänge', 2, 30, v => (v / 10).toFixed(1).replace('.', ',') + ' s');
  add('attack', 'Weicher Anschlag', 0, 500, v => v ? v + ' ms' : 'hart');
  add('bright', 'Helligkeit', 0, 100, v => v === 100 ? 'unverändert' : v + ' %');
  dialog('🎛 Klang – ' + (t.sample ? t.sampleName : E.INSTR[t.instr]), box, [['▶ Probe', '', () => { probe(); return false; }], ['Standard', '', () => { t.tone = {}; onChange(); }], ['Fertig', 'main', null]]);
}

// ---------- Bearbeiten / Einstellungen ----------
function editDialog(i) {
  stopAll();
  const t = song.tracks[i], cs = RATE / 100, box = h('div');
  const name = h('input', { type: 'text', value: t.name }); box.append(name);
  const sec = v => (v / 100).toFixed(2).replace('.', ',') + ' s';
  const vol = slider(box, 'Lautstärke', 0, 100, Math.round(t.vol * 100), v => v + ' %');
  const pan = slider(box, 'Links ↔ Rechts', 0, 200, Math.round((t.pan + 1) * 100), v => v < 98 ? `${100 - v} % links` : v > 102 ? `${v - 100} % rechts` : 'Mitte');
  const echo = slider(box, 'Echo', 0, 100, Math.round(t.echo * 100), v => v ? v + ' %' : 'aus');
  const hall = slider(box, 'Hall (Raumklang)', 0, 100, Math.round(t.hall * 100), v => v ? v + ' %' : 'aus');
  const tenth = v => v ? (v / 10).toFixed(1).replace('.', ',') + ' s' : 'aus';
  const fIn = slider(box, 'Einblenden', 0, 100, Math.round(t.fadeIn * 10 / RATE), tenth), fOut = slider(box, 'Ausblenden', 0, 100, Math.round(t.fadeOut * 10 / RATE), tenth);
  const audio = t.kind === 'AUDIO', alen = cloud.pcm.get(t.file)?.length ?? 0, len = Math.floor(alen / cs);
  const startS = audio && slider(box, 'Beginnt bei', 0, Math.floor(songLength / cs) + 3000, Math.floor(t.start / cs), sec);
  const cutA = audio && slider(box, 'Anfang abschneiden', 0, len, Math.floor(t.cutStart / cs), sec);
  const cutB = audio && slider(box, 'Ende abschneiden', 0, len, Math.floor(t.cutEnd / cs), sec);
  const rep = audio && slider(box, 'Wiederholungen (Loop)', 1, 64, t.repeat || 1, v => v === 1 ? 'einmal' : v + '×');
  const startBar = !audio && slider(box, 'Beginnt bei Takt', 0, 64, t.startBar, v => v + 1);
  const bars = !audio && slider(box, 'Anzahl Takte', 1, 64, t.bars, v => v);
  if (audio) box.append(btn('🎚  Tempo / Tonhöhe ändern …', 'main', () => { d.close(); tempoPitchDialog(i); }));
  if (t.holes.length) box.append(btn(`Gelöschte Bereiche wiederherstellen (${t.holes.length})`, '', () => { change(() => { t.holes = []; }); d.close(); }));
  const d = dialog(`Spur ${i + 1} bearbeiten`, box, [
    ['OK', 'main', () => change(() => {
      t.name = name.value.trim() || `Spur ${i + 1}`; t.vol = vol.value / 100; t.pan = pan.value / 100 - 1; t.echo = echo.value / 100; t.hall = hall.value / 100;
      t.fadeIn = Math.round(fIn.value * RATE / 10); t.fadeOut = Math.round(fOut.value * RATE / 10);
      if (audio) { t.repeat = +rep.value; t.start = startS.value * cs; t.cutStart = cutA.value * cs; t.cutEnd = Math.min(cutB.value * cs, Math.max(0, alen - t.cutStart - RATE / 10)); }
      else { t.startBar = +startBar.value; t.bars = +bars.value; }
    })],
    ['Spur leeren', 'red', () => change(() => E.clearTrack(t))],
    ['🗑 Spur löschen', 'red', () => deleteTrack(i)],
    ['＋ Leere Spur darüber', '', () => insertTrack(i)],
    ['Abbrechen', '', null]]);
}

/** Aufnahme schneller/langsamer (Tonhöhe bleibt) und/oder höher/tiefer – neue Datei, Rückgängig geht. */
function tempoPitchDialog(i) {
  const t = song.tracks[i]; if (t.clips?.length) { snapshot(); flatten(i); changed(); } // alle Clips der Spur gemeinsam ändern
  const raw = cloud.pcm.get(t.file); if (!raw) return;
  const pcm = raw.subarray(Math.min(t.cutStart, raw.length), Math.max(Math.min(t.cutStart, raw.length), raw.length - t.cutEnd));
  const bpm = E.detectBpm(pcm), box = h('div', {}, h('p', { class: 'hint' }, bpm ? `Erkannt: etwa ${bpm} BPM, Song: ${song.bpm} BPM` : 'Kein klarer Takt erkannt.'));
  const tempo = slider(box, 'Tempo', 50, 200, 100, v => v === 100 ? 'unverändert' : v + ' %');
  const pitch = slider(box, 'Tonhöhe', -12, 12, 0, v => v === 0 ? 'unverändert' : (v > 0 ? '+' : '') + v + ' Halbtöne');
  if (bpm) box.insertBefore(btn(`An Song-Tempo anpassen (${Math.round(song.bpm * 100 / bpm)} %)`, '', () => { tempo.value = Math.round(song.bpm * 100 / bpm); tempo.oninput(); }), box.children[1]);
  box.append(h('p', { class: 'hint' }, '12 Halbtöne = eine Oktave. Tempo 50 % = halb so schnell.'));
  dialog('Tempo / Tonhöhe', box, [['Anwenden', 'main', () => {
    if (+tempo.value === 100 && +pitch.value === 0) return;
    status('rechnet …');
    setTimeout(() => { const out = E.tempoPitch(pcm, tempo.value / 100, +pitch.value), file = `a${Date.now()}.pcm`; cloud.pcm.set(file, out);
      status(''); change(() => Object.assign(t, { file, cutStart: 0, cutEnd: 0, holes: [], gains: [], eqs: [] })); }, 20);
  }], ['Abbrechen', '', null]]);
}

function tempoDialog() {
  stopAll(); const box = h('div', {}, h('p', { class: 'hint' }, 'Ändert nur Schlagzeug und Melodie – Aufnahmen behalten ihr Tempo.'));
  const s = slider(box, 'Tempo', 50, 200, song.bpm, v => v + ' BPM');
  dialog('Tempo', box, [['OK', 'main', () => change(() => { song.bpm = +s.value; })], ['Abbrechen', '', null]]);
}
function latencyDialog() {
  const box = h('div', {}, h('p', { class: 'hint' }, 'Wird bei neuen Aufnahmen vorne abgeschnitten. Klingt die Aufnahme hinterher → erhöhen.'));
  const s = slider(box, 'Ausgleich', 0, 500, pref('latency', 120), v => v + ' ms');
  dialog('Aufnahme-Ausgleich', box, [['OK', 'main', () => { setPref('latency', +s.value); refresh(); }], ['Abbrechen', '', null]]);
}
function renameSong() {
  const i = h('input', { type: 'text', value: song.name });
  dialog('Song umbenennen', i, [['OK', 'main', () => { song.name = i.value.trim() || song.name; changed(); refresh(); }], ['Abbrechen', '', null]]);
}
async function songsDialog() {
  stopAll(); if (dirty) await persist();
  const list = await cloud.list();
  const d = dialog('Songs', h('div', { class: 'menu' }, list.map(s => btn(s.name, s.id === songId ? 'main' : '', () => { d.close(); openSong(s.id); }))), [
    ['+ Neuer Song', 'main', () => openSong(null)],
    ['Diesen löschen', 'red', () => { ask(`Song „${song.name}“ mit allen Aufnahmen löschen (auch auf dem Handy)?`, async () => { await cloud.remove(songId); const l = await cloud.list(); openSong(l[0]?.id ?? null); }); }],
    ['Schließen', '', null]]);
}

/** Fertiger Song als WAV, auf Wunsch mit Lautstärke-Ausgleich. */
function mixdown() { const m = mixer(); if (pref('normalize', true)) m.normalize(); return E.wav(E.renderAll(m, 0, songLength)); }

async function shareLink() {
  stopAll(); if (!songLength) return alert('Der Song ist noch leer');
  status('rechnet und lädt hoch …');
  try {
    const name = 'Export/' + (song.name.replace(/[^\p{L}\p{N} ._-]/gu, '') || 'Song') + '.wav';
    await cloud.r.put(name, new Uint8Array(await mixdown().arrayBuffer()));
    const url = await cloud.r.share(name);
    status('');
    try { await navigator.clipboard.writeText(url); } catch {}
    dialog('Anhör-Link', h('div', {}, h('p', { class: 'hint' }, 'In die Zwischenablage kopiert. Jeder mit dem Link kann den Song anhören und herunterladen.'),
      h('input', { type: 'text', value: url, readonly: true, onclick: e => e.target.select() })), [['OK', 'main', null]]);
  } catch (e) { status(''); alert('Teilen fehlgeschlagen: ' + e.message); }
}

/** Mischpult: Lautstärke, Links/Rechts, Stumm aller Spuren; wirkt beim nächsten Abspielen. */
/** Mischpult unten: je Spur ein Kanalzug in Spurfarbe – Links/Rechts, senkrechter Lautstärke-Regler, Stumm, Solo. */
function mixDock() {
  // Regler: live verstellen, beim Loslassen ein Rückgängig-Punkt und neu starten (Wiedergabe ist vorgerechnet)
  const fader = (t, key, lo, hi, fmt, cls) => {
    const old = t[key], o = h('small', {}, fmt(old));
    return [h('input', { type: 'range', class: cls, min: lo, max: hi, value: Math.round(old * 100),
      oninput: e => { t[key] = +e.target.value / 100; o.textContent = fmt(t[key]); },
      onchange: e => { const v = +e.target.value / 100; t[key] = old; change(() => { t[key] = v; }); } }), o];
  };
  // Kopfleiste: ziehen = Mischpult höher/flacher (Höhe der Regler), Knopf = zu-/aufklappen
  const open = pref('dockOpen', true), setH = v => document.documentElement.style.setProperty('--fader', v + 'px');
  setH(pref('dockH', 104)); document.body.classList.toggle('dockfold', !open);
  let y0 = null, h0 = 0;
  const bar = h('div', { class: 'dockbar', title: 'Ziehen: Mischpult größer/kleiner',
    onpointerdown: e => { if (e.target.closest('button') || !open) return; y0 = e.clientY; h0 = pref('dockH', 104); bar.setPointerCapture(e.pointerId); },
    onpointermove: e => { if (y0 !== null) setH(Math.max(40, Math.min(innerHeight - 260, h0 + y0 - e.clientY))); },
    onpointerup: () => { if (y0 === null) return; y0 = null; setPref('dockH', parseInt(document.documentElement.style.getPropertyValue('--fader'))); } },
    h('button', { onclick: () => { setPref('dockOpen', !open); refresh(); } }, open ? '▾ Mischpult zuklappen' : '▸ Mischpult aufklappen'), open ? h('span', { class: 'grip' }) : null);
  const el = h('div', { id: 'mixdock' }, bar, open ? h('div', { class: 'strips' }, song.tracks.map((t, i) => {
    if (t.kind === 'EMPTY') return null;
    const [pf, po] = fader(t, 'pan', -100, 100, v => Math.abs(v) < .005 ? 'Mitte' : (v < 0 ? 'L ' : 'R ') + Math.round(Math.abs(v) * 100), 'pan');
    const [vf, vo] = fader(t, 'vol', 0, 150, v => Math.round(v * 100) + ' %', 'fader');
    return h('div', { class: 'strip' + (t.mute ? ' muted' : ''), style: `border-top-color:${colorOf(i)};accent-color:${colorOf(i)}`, title: t.name },
      h('b', {}, i + 1), h('small', {}, t.name), pf, po, vf, vo,
      h('button', { class: t.mute ? 'red' : '', title: 'Stumm an/aus', onclick: () => change(() => { t.mute = !t.mute; }) }, 'M'),
      h('button', { title: 'Nur diese Spur abspielen', onclick: () => playSolo(i) }, soloTrack === i ? '■' : '▶'));
  })) : null);
  const measure = () => document.documentElement.style.setProperty('--dockh', el.offsetHeight + 'px');
  new ResizeObserver(measure).observe(el);
  return el;
}

function exportWav() {
  stopAll(); if (!songLength) return alert('Der Song ist noch leer');
  status('rechnet …');
  setTimeout(() => {
    const blob = mixdown();
    const a = h('a', { href: URL.createObjectURL(blob), download: song.name.replace(/[^\p{L}\p{N} ._-]/gu, '') + '.wav' });
    a.click(); status('');
  }, 30);
}

document.getElementById('metro').onclick = () => {
  metronome = !metronome; setPref('metronome', metronome);
  if (player && !rec) { const p = seekPos; player.stop(); player = null; seekPos = p; play(); } // neu starten, damit es sofort wirkt
  else refresh();
};
addEventListener('beforeunload', e => { if (dirty) { persist(); e.preventDefault(); } });

// ---------- Start ----------
if (pref('pass', '')) start(new E.CloudSongs(new E.Nextcloud(pref('user', ''), pref('pass', '')))).catch(e => { alert('Nextcloud: ' + e.message); login(); });
else login();
