// SoundClaude Web: Klänge, Mixer, Effekte, Song-Format und Abgleich – gleiche Logik wie die Android-App (Mixer.kt, Drums.kt, Sync.kt).
export const RATE = 44100, STEPS = 16, TRACKS = 12, ROWS = 10, ALL = -1, NONE = -2;
export const DRUM_NAMES = ['Bassdrum', 'Snare', 'Hi-Hat zu', 'Hi-Hat auf', 'Klatschen', 'Tom'];

// ---------- Song-Modell (JSON identisch zur App) ----------
export function newTrack(name) {
  return { name, kind: 'EMPTY', vol: 0.8, pan: 0, mute: false, start: 0, cutStart: 0, cutEnd: 0, startBar: 0, bars: 8,
    file: '', instr: 0, echo: 0, hall: 0, holes: [], gains: [], eqs: [], fxr: [], collapsed: false, note: '', repeat: 1, fadeIn: 0, fadeOut: 0, clips: [], tone: {}, sample: '', sampleName: '', sampleRoot: 0, samples: [], steps: Array.from({ length: ROWS }, () => '.'.repeat(STEPS)) };
}
export function clearTrack(t) { const n = t.name; Object.assign(t, newTrack(n)); }
export function newSong(name) { return { name, bpm: 100, rev: 0, tracks: Array.from({ length: TRACKS }, (_, i) => newTrack(`Spur ${i + 1}`)) }; }
export function parseSong(text) {
  const o = JSON.parse(text), s = newSong(o.name || 'Song');
  s.bpm = o.bpm || 100; s.rev = o.rev || 0;
  (o.tracks || []).slice(0, TRACKS).forEach((j, i) => {
    const t = Object.assign(s.tracks[i], j);
    t.samples = j.samples || []; t.holes = j.holes || []; t.gains = j.gains || []; t.eqs = j.eqs || []; t.fxr = j.fxr || []; t.clips = (j.clips || []).map(c => ({ cutStart: 0, cutEnd: 0, repeat: 1, ...c })); // Zusatz-Clips
    const len = Math.min(MAX_PAT, Math.max(1, Math.ceil(Math.max(0, ...(j.steps || []).map(x => x.length)) / STEPS))) * STEPS; // mehrtaktige Muster
    t.steps = Array.from({ length: ROWS }, (_, r) => ((j.steps || [])[r] || '').padEnd(len, '.').slice(0, len));
    if (t.kind === 'AUDIO' && !t.file) t.file = `spur${i}.pcm`;
  });
  return s;
}
export const songJson = s => JSON.stringify(s);
export const stepOn = (t, r, k) => t.steps[r][k] === 'x';
export const MAX_PAT = 8; // Muster höchstens 8 Takte
export const patBars = t => t.steps[0].length / STEPS;
/** Muster auf n Takte bringen; Vorhandenes wird wiederholt. */
/** Leeren Takt hinter Takt `at` einfügen (höchstens MAX_PAT). */
export function addBar(t, at) { if (patBars(t) >= MAX_PAT) return false; const p = (at + 1) * STEPS; t.steps = t.steps.map(row => row.slice(0, p) + '.'.repeat(STEPS) + row.slice(p)); return true; }
/** Takt `at` entfernen (mindestens einer bleibt). */
export function removeBar(t, at) { if (patBars(t) <= 1) return false; t.steps = t.steps.map(row => row.slice(0, at * STEPS) + row.slice((at + 1) * STEPS)); return true; }
export function setPatBars(t, n) { const len = Math.min(MAX_PAT, Math.max(1, n)) * STEPS; t.steps = t.steps.map(row => Array.from({ length: len }, (_, k) => row[k % row.length]).join('')); }
export function setStep(t, r, k, on) { const row = t.steps[r]; t.steps[r] = row.slice(0, k) + (on ? 'x' : '.') + row.slice(k + 1); }
export const stepFrames = s => RATE * 60 / s.bpm / 4;
export const rowsOf = t => t.kind === 'MELODY' ? ROWS : DRUM_NAMES.length;

// ---------- Klänge ----------
let seed = 1;
const noise = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 1073741824 - 1; };
const buf = (sec, f) => { const a = new Float32Array(Math.floor(sec * RATE)); for (let i = 0; i < a.length; i++) a[i] = f(i / RATE); return a; };
function kick() { let ph = 0; return buf(0.5, t => { ph += 2 * Math.PI * (50 + 100 * Math.exp(-t * 30)) / RATE; return Math.sin(ph) * Math.exp(-t * 8); }); }
const snare = () => buf(0.25, t => (noise() * 0.6 + Math.sin(2 * Math.PI * 185 * t) * 0.4) * Math.exp(-t * 18));
function hat(len) { let prev = 0; return buf(len, t => { const n = noise(), hp = n - prev; prev = n; return hp * 0.3 * Math.exp(-t * 4 / len); }); }
const clap = () => buf(0.3, t => noise() * 0.6 * (t < 0.03 ? Math.exp(-(t % 0.01) * 300) : Math.exp(-(t - 0.03) * 25)));
function tom() { let ph = 0; return buf(0.4, t => { ph += 2 * Math.PI * (90 + 60 * Math.exp(-t * 20)) / RATE; return Math.sin(ph) * 0.8 * Math.exp(-t * 9); }); }
export const DRUMS = [kick(), snare(), hat(0.06), hat(0.35), clap(), tom()];
export const CLICK_HI = buf(0.03, t => Math.sin(2 * Math.PI * 1500 * t) * 0.6 * Math.exp(-t * 100));
export const CLICK_LO = buf(0.03, t => Math.sin(2 * Math.PI * 1000 * t) * 0.5 * Math.exp(-t * 100));

// ---------- Instrumente (gleiche Rechnung wie Synth in Drums.kt) ----------
// Nummern 0–3 wie bisher (alte Songs klingen weiter passend), dazu neue. Klang ohne Samples: Zupf-Saiten-Modell (Karplus-Strong),
// FM für E-Piano/Glocke, Teiltöne mit eigener Abklingzeit für Klavier/Marimba, Filter-Hüllkurven für Synth/Blech/Streicher.
export const INSTR = ['Klavier', 'Bass', 'Synthesizer', 'Glocke', 'Gitarre', 'E-Piano', 'Orgel', 'Streicher', 'Flöte', 'Marimba', 'Harfe', 'Trompete'];
const SCALE = [0, 2, 4, 7, 9], noteCache = {};
const BASE = [261.63, 65.41, 261.63, 523.25, 130.81, 261.63, 261.63, 261.63, 523.25, 261.63, 261.63, 261.63];
const TWO_PI = 2 * Math.PI;
/** Zupfsaite: Rauschen in einer Verzögerung, die bei jedem Umlauf leicht gedämpft wird; Bruchteil der Länge per Allpass (stimmt genau). */
function pluck(f, n, decay, soft, rnd) {
  const P = RATE / f, N = Math.max(2, Math.floor(P - 0.5)), frac = P - 0.5 - N, c = (1 - frac) / (1 + frac);
  const line = new Float64Array(N); let lp = 0;
  for (let k = 0; k < N; k++) { lp += (rnd() - lp) * soft; line[k] = lp; } // weicheres Anzupfen = gefiltertes Rauschen
  const out = new Float64Array(n); let k = 0, prev = 0, ax = 0, ay = 0;
  for (let i = 0; i < n; i++) {
    const x = line[k]; out[i] = x;
    const avg = decay * 0.5 * (x + prev); prev = x;
    const ap = c * avg + ax - c * ay; ax = avg; ay = ap; line[k] = ap; k = (k + 1) % N;
  }
  return out;
}
function tone(instr, f, len = 1) {
  const n = Math.round(len * RATE), v = new Float64Array(n); // Tonlänge in s
  let seed = 12345 + Math.round(f * 10);
  const rnd = () => { seed = (Math.imul(seed, 1103515245) + 12345) & 0x7fffffff; return seed / 0x7fffffff * 2 - 1; };
  const harm = (i, t, ph, maxN, amp) => { let s = 0; for (let h = 1; h <= maxN && h * f < 16000; h++) s += Math.sin(h * ph) * amp(h); return s; };
  let ph = 0, gain = 0.45;
  for (let i = 0; i < n && instr !== 1 && instr !== 4 && instr !== 10; i++) {
    const t = i / RATE;
    switch (instr) {
      case 0: { // Klavier: leicht gestreckte Teiltöne, hohe klingen schneller ab, kurzer Hammer-Anschlag
        let s = 0;
        for (let h = 1; h <= 8; h++) { const fh = f * h * Math.sqrt(1 + 0.0004 * h * h); if (fh > 16000) break; s += Math.sin(TWO_PI * fh * t) * Math.exp(-t * (2 + h * 1.3)) / h ** 1.1; }
        v[i] = s + (i < 220 ? rnd() * 0.25 * (1 - i / 220) : 0); break;
      }
      case 2: { // Analog-Synth: Sägezahn, Filter öffnet und schließt sich
        ph += TWO_PI * f / RATE; const fc = 500 + 5000 * Math.exp(-t * 7);
        v[i] = harm(i, t, ph, 40, h => 1 / h / (1 + (h * f / fc) ** 2)) * Math.exp(-t * 1.5); break;
      }
      case 3: { const w = TWO_PI * f * t; v[i] = Math.sin(w + 2 * Math.exp(-t * 3) * Math.sin(3.5 * w)) * Math.exp(-t * 2.5); break; } // Glocke (FM)
      case 5: { // E-Piano (FM wie ein Rhodes) mit hellem „Tine“-Anschlag
        const w = TWO_PI * f * t;
        v[i] = (Math.sin(w + (1.4 * Math.exp(-t * 8) + 0.25) * Math.sin(w)) + 0.15 * Math.sin(14 * w) * Math.exp(-t * 30)) * Math.exp(-t * 2.2); break;
      }
      case 6: { // Orgel: Zugriegel-Teiltöne, leichtes Leslie-Vibrato, hält den Ton
        ph += TWO_PI * f * (1 + 0.003 * Math.sin(TWO_PI * 6 * t)) / RATE;
        v[i] = (Math.sin(ph) + 0.7 * Math.sin(2 * ph) + 0.5 * Math.sin(3 * ph) + 0.35 * Math.sin(4 * ph) + 0.22 * Math.sin(6 * ph) + 0.18 * Math.sin(8 * ph)) * Math.min(1, t * 80); break;
      }
      case 7: { // Streicher: drei leicht verstimmte Sägezähne, weicher Einsatz, Vibrato setzt später ein
        const vib = 1 + 0.004 * Math.sin(TWO_PI * 5.5 * t) * Math.min(1, t * 4); let s = 0;
        for (const d of [-0.0035, 0, 0.0035]) { const p = TWO_PI * f * (1 + d) * t * vib; for (let h = 1; h <= 14 && h * f < 12000; h++) s += Math.sin(h * p) / h / (1 + (h * f / 2500) ** 2); }
        v[i] = s * Math.min(1, t / 0.18); break;
      }
      case 8: { // Flöte: fast reiner Ton, Vibrato, etwas Atemrauschen
        ph += TWO_PI * f * (1 + 0.005 * Math.sin(TWO_PI * 5 * t) * Math.min(1, t * 3)) / RATE; const env = Math.min(1, t / 0.07);
        v[i] = (Math.sin(ph) + 0.25 * Math.sin(2 * ph) + 0.08 * Math.sin(3 * ph) + rnd() * 0.06) * env; break;
      }
      case 9: { // Marimba: Holzstab-Teiltöne (1 : 3,9 : 9,2), schnell abklingend, Schlägel-Klick
        const w = TWO_PI * f * t;
        v[i] = Math.sin(w) * Math.exp(-t * 3.5) + 0.35 * Math.sin(3.93 * w) * Math.exp(-t * 10) + 0.12 * Math.sin(9.2 * w) * Math.exp(-t * 25) + (i < 90 ? rnd() * 0.2 * (1 - i / 90) : 0); break;
      }
      case 11: { // Trompete: Blech wird mit dem Anblasen heller
        ph += TWO_PI * f * (1 + 0.003 * Math.sin(TWO_PI * 5.5 * t) * Math.min(1, t * 2)) / RATE; const env = Math.min(1, t / 0.04), fc = 600 + 3500 * env;
        v[i] = harm(i, t, ph, 30, h => 1 / h ** 0.8 / (1 + (h * f / fc) ** 2)) * env; break;
      }
    }
  }
  if (instr === 1) { const p = pluck(f, n, 0.998, 0.25, rnd); p.forEach((x, i) => { v[i] = x; }); gain = 0.6; } // Bass: weich gezupft
  if (instr === 4) { const p = pluck(f, n, 0.996, 0.7, rnd); p.forEach((x, i) => { v[i] = x; }); }               // Gitarre
  if (instr === 10) { const p = pluck(f, n, 0.999, 0.45, rnd); p.forEach((x, i) => { v[i] = x; }); }             // Harfe: klingt lang
  let peak = 1e-9; for (let i = 0; i < n; i++) peak = Math.max(peak, Math.abs(v[i]));
  const out = new Float32Array(n);
  for (let i = 0; i < n; i++) out[i] = v[i] / peak * gain * Math.min(1, i / RATE * 200) * Math.min(1, (n - i) / RATE * 20); // gleich laut, ohne Knacken
  return out;
}
/** Tonleitern für die 10 Zeilen (Halbtöne über dem Grundton). */
export const SCALES = { 'Dur-Pentatonik': [0, 2, 4, 7, 9], 'Moll-Pentatonik': [0, 3, 5, 7, 10], 'Dur': [0, 2, 4, 5, 7, 9, 11], 'Moll': [0, 2, 3, 5, 7, 8, 10], 'Blues': [0, 3, 5, 6, 7, 10] };
/** Klang-Einstellungen einer Melodie-Spur (fehlende Werte = Standard). */
export const TONE = { oct: 0, scale: 'Dur-Pentatonik', len: 10, attack: 0, bright: 100 };
export const toneOf = t => ({ ...TONE, ...(t.tone || {}) });
/**
 * Die 10 Töne einer Melodie-Spur, Zeile 0 = höchster. Gestaltbar: Oktave (−2…+2), Tonleiter, Länge (Zehntelsekunden),
 * weicher Anschlag (ms), Helligkeit (100 = unverändert, kleiner = dumpfer).
 */
export function notes(instr, cfg = TONE) {
  const c = { ...TONE, ...cfg }, key = instr + '|' + JSON.stringify(c), sc = SCALES[c.scale] || SCALE;
  return noteCache[key] ||= Array.from({ length: ROWS }, (_, r) => {
    const idx = ROWS - 1 - r, a = tone(instr, BASE[instr] * 2 ** (c.oct + (sc[idx % sc.length] + 12 * Math.floor(idx / sc.length)) / 12), Math.max(0.1, c.len / 10));
    if (c.attack > 0) { const n = Math.round(c.attack / 1000 * RATE); for (let i = 0; i < Math.min(n, a.length); i++) a[i] *= i / n; }
    if (c.bright < 100) { // einpoliger Tiefpass: 0 → ca. 300 Hz, 99 → fast offen
      const fc = 300 * 2 ** (c.bright / 100 * 6), k = 1 - Math.exp(-TWO_PI * fc / RATE); let y = 0, peakIn = 0, peakOut = 1e-9;
      for (let i = 0; i < a.length; i++) { peakIn = Math.max(peakIn, Math.abs(a[i])); y += (a[i] - y) * k; a[i] = y; peakOut = Math.max(peakOut, Math.abs(y)); }
      for (let i = 0; i < a.length; i++) a[i] *= Math.min(3, peakIn / peakOut); // Lautstärke ungefähr halten
    }
    return a;
  });
}
/** Echtes Instrument: aufgenommener Einzelton (Grundton root Hz) wird für jede Zeile höher/tiefer abgespielt. */
const sampleCache = new Map();
export const sampledNotes = (src, root, cfg, key) => sampledMulti([{ src, root, key }], cfg);
/** Eigenes Instrument aus mehreren Einzeltönen: jede Zeile nimmt den Ton mit dem nächsten Grundton – so wird keiner weit verbogen. */
export function sampledMulti(list, cfg) {
  const c = { ...TONE, ...cfg }, k = list.map(x => x.key + '@' + x.root).join(',') + '|' + JSON.stringify(c), sc = SCALES[c.scale] || SCALE;
  if (sampleCache.has(k)) return sampleCache.get(k);
  const res = Array.from({ length: ROWS }, (_, r) => {
    const idx = ROWS - 1 - r, f = 261.63 * 2 ** (c.oct + (sc[idx % sc.length] + 12 * Math.floor(idx / sc.length)) / 12);
    const near = list.reduce((best, x) => Math.abs(Math.log(f / Math.max(20, x.root || 261.63))) < Math.abs(Math.log(f / Math.max(20, best.root || 261.63))) ? x : best);
    const src = near.src, ratio = f / Math.max(20, near.root || 261.63);
    const n = Math.max(1, Math.floor(Math.min(src.length / ratio, c.len / 10 * RATE))), a = new Float32Array(n);
    for (let j = 0; j < n; j++) { const x = j * ratio, i = Math.floor(x), fr = x - i; a[j] = ((src[i] ?? 0) * (1 - fr) + (src[i + 1] ?? 0) * fr) / 32768; }
    if (c.attack > 0) { const m = Math.round(c.attack / 1000 * RATE); for (let i = 0; i < Math.min(m, n); i++) a[i] *= i / m; }
    if (c.bright < 100) { const fc = 300 * 2 ** (c.bright / 100 * 6), q = 1 - Math.exp(-TWO_PI * fc / RATE); let y = 0; for (let i = 0; i < n; i++) { y += (a[i] - y) * q; a[i] = y; } }
    let peak = 1e-9; for (let i = 0; i < n; i++) peak = Math.max(peak, Math.abs(a[i]));
    const fade = Math.min(n, Math.round(0.05 * RATE));
    for (let i = 0; i < n; i++) a[i] = a[i] / peak * 0.45 * Math.min(1, i / RATE * 400) * Math.min(1, (n - i) / fade); // gleich laut, ohne Knacken
    return a;
  });
  sampleCache.set(k, res); return res;
}
/** Notenname zu einer Frequenz, z. B. 261.6 → „C4“ (international: B = H). */
export function noteName(f) {
  const n = Math.round(12 * Math.log2(Math.max(20, f) / 440) + 69);
  return ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'][(n % 12 + 12) % 12] + (Math.floor(n / 12) - 1);
}
/** Grundton aus dem Namen („Flügel Cis4“, „Harfe A3“), sonst aus dem Klang; sonst C4. */
export function rootOf(name, pcm) {
  const m = /(?:^|[^A-Za-z])([A-G])(is|es|#|b)?(\d)(?!\d)/.exec(name.split('/').pop().replace(/\.[a-z0-9]+$/i, ''));
  if (m) { const semi = { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 }[m[1]] + (m[2] === 'is' || m[2] === '#' ? 1 : m[2] ? -1 : 0); return +(440 * 2 ** ((12 * (+m[3] + 1) + semi - 69) / 12)).toFixed(2); }
  for (const at of [0.1, 0.25, 0.5]) { const f = pitchOf(pcm, Math.floor(at * RATE), 2048); if (f) return +f.toFixed(2); }
  return 261.63;
}
const multiOf = (t, pcm) => (t.samples || []).filter(x => pcm?.get(x.file)).map(x => ({ src: pcm.get(x.file), root: x.root, key: x.file }));
export const soundsOf = (t, pcm) => t.kind !== 'MELODY' ? DRUMS
  : multiOf(t, pcm).length ? sampledMulti(multiOf(t, pcm), toneOf(t))
  : t.sample && pcm?.get(t.sample) ? sampledNotes(pcm.get(t.sample), t.sampleRoot || 261.63, toneOf(t), t.sample) : notes(t.instr, toneOf(t));

export const DRUM_PRESETS = {
  'Rock': ['x.......x.x.....', '....x.......x...', 'x.x.x.x.x.x.x.x.'],
  'Pop / Disco': ['x...x...x...x...', '', '', '..x...x...x...x.', '....x.......x...'],
  'Hip-Hop': ['x......x..x.....', '....x.......x...', 'x.x.x.x.x.x.x.x.'],
  'Reggae': ['........x.......', '........x.......', 'x.x.x.x.x.x.x.x.'],
  'Ballade (langsam)': ['x.........x.....', '........x.......', 'x...x...x...x...'],
  'Leer': [],
};
export const MELODY_PRESETS = {
  'Treppe hoch': ['', '', '', '', '', '', '............x...', '........x.......', '....x...........', 'x...............'],
  'Bass-Linie': ['', '', '', '', '', '', '', '......x.....x...', '', 'x.x.....x.x.....'],
  'Kleine Melodie': ['', '', '', '', '....x...........', '..x...x.....x...', 'x.......x.......', '..........x.....', '', '..............x.'],
  'Leer': [],
};
export function preset(t, name) {
  const rows = (t.kind === 'MELODY' ? MELODY_PRESETS : DRUM_PRESETS)[name];
  if (rows) t.steps = Array.from({ length: ROWS }, (_, r) => (rows[r] || '').padEnd(STEPS, '.'));
}

// ---------- Mixer ----------
class TrackFx {
  constructor(sf) {
    this.echo = new Float32Array(Math.max(2, Math.floor(3 * sf) * 2)); this.ep = 0;
    this.combs = [1116, 1188, 1277, 1356].map(n => new Float32Array(n)); this.ci = [0, 0, 0, 0];
    this.aps = [556, 441].map(n => new Float32Array(n)); this.ai = [0, 0];
  }
  process(t, b, n) {
    if (t.echo > 0) for (let k = 0; k < n; k++) {
      for (let c = 0; c < 2; c++) { const d = this.echo[this.ep + c]; this.echo[this.ep + c] = b[2 * k + c] + d * 0.45; b[2 * k + c] += d * t.echo; }
      this.ep = (this.ep + 2) % this.echo.length;
    }
    if (t.hall > 0) for (let k = 0; k < n; k++) {
      const x = (b[2 * k] + b[2 * k + 1]) * 0.5; let s = 0;
      for (let c = 0; c < 4; c++) { const d = this.combs[c], y = d[this.ci[c]]; d[this.ci[c]] = x + y * 0.82; this.ci[c] = (this.ci[c] + 1) % d.length; s += y; }
      s *= 0.25;
      for (let a = 0; a < 2; a++) { const d = this.aps[a], y = d[this.ai[a]]; d[this.ai[a]] = s + y * 0.5; this.ai[a] = (this.ai[a] + 1) % d.length; s = y - s; }
      b[2 * k] += s * t.hall; b[2 * k + 1] += s * t.hall;
    }
  }
}

/** pcm: Map Dateiname -> Int16Array (mono, RATE). Optionen wie in der App. */
export class Mixer {
  constructor(song, pcm, { skip = -1, countIn = 0, only = ALL, metronome = false } = {}) {
    Object.assign(this, { song, countIn, only, metronome, pcm });
    this.data = song.tracks.map((t, i) => (i !== skip && t.kind === 'AUDIO' && t.file && pcm.get(t.file)) || null);
    this.clipData = song.tracks.map((t, i) => (i !== skip && t.kind === 'AUDIO' ? (t.clips || []).map(c => pcm.get(c.file) || null) : []));
    this.fx = song.tracks.map(() => null);
    this.tmp = new Float32Array(0);
    this.master = 1; this.limit = false; // Export: Lautstärke-Ausgleich + weicher Begrenzer
  }
  /**
   * Höhen/Tiefen für einen Bereich [a, b, Tiefen dB, Höhen dB]: Bänder per einpoligem Filter abtrennen und anheben/absenken,
   * mit 10 ms Übergang an den Rändern; Filter läuft 2048 Samples vorher an.
   */
  eq(i, n, [a0, b0, bass, treb], pos, tmp, frames) {
    const from = Math.max(pos, a0 - 2048), to = Math.min(pos + frames, b0 + 441); if (from >= to) return;
    this.eqState ||= new Map(); const key = i + '|' + n; let s = this.eqState.get(key);
    if (!s || s.at !== from) s = { lo: [0, 0], hi: [0, 0] }; // nach einem Sprung neu anlaufen
    const kL = 1 - Math.exp(-2 * Math.PI * 200 / RATE), kH = 1 - Math.exp(-2 * Math.PI * 3000 / RATE), gB = 10 ** (bass / 20) - 1, gT = 10 ** (treb / 20) - 1;
    for (let x = from; x < to; x++) {
      const w = x < a0 ? 0 : x < a0 + 441 ? (x - a0) / 441 : x < b0 ? 1 : Math.max(0, 1 - (x - b0) / 441);
      for (let c = 0; c < 2; c++) {
        const k = 2 * (x - pos) + c, v = tmp[k]; s.lo[c] += (v - s.lo[c]) * kL; s.hi[c] += (v - s.hi[c]) * kH;
        if (w) tmp[k] = v + w * (gB * s.lo[c] + gT * (v - s.hi[c]));
      }
    }
    s.at = to; this.eqState.set(key, s);
  }
  /**
   * Effekt nur im Bereich [a, b, Art, Stärke 0–1]. Arten (FX_NAMES): 1 Echo, 2 Hall, 3 Telefon/Radio, 4 Verzerrung, 5 Roboter (Bitcrusher), 6 Tremolo.
   * Weicher Rand (10 ms); Echo und Hall klingen nach dem Bereich natürlich aus; Filter laufen vorher an. Gleiche Rechnung wie Mixer.kt.
   */
  rangeFx(i, n, [a0, b0, type, amt], pos, tmp, frames) {
    const D = Math.max(2, Math.floor(3 * stepFrames(this.song)));
    const tail = type === 1 ? 14 * D : type === 2 ? 2 * RATE : 0, pre = type === 3 ? 2048 : 0;
    const from = Math.max(pos, a0 - pre), to = Math.min(pos + frames, b0 + tail + 441); if (from >= to) return;
    this.fxState ||= new Map(); const key = i + '|' + n; let s = this.fxState.get(key);
    if (!s || s.at !== from) s = { buf: new Float32Array(2 * D), p: 0, combs: [1116, 1188, 1277, 1356].map(m => new Float32Array(m)), ci: [0, 0, 0, 0],
      aps: [556, 441].map(m => new Float32Array(m)), ai: [0, 0], lp: [0, 0], hp: [0, 0], hold: [0, 0] }; // nach einem Sprung neu
    const kLp = 1 - Math.exp(-2 * Math.PI * 3400 / RATE), kHp = 1 - Math.exp(-2 * Math.PI * 300 / RATE), drive = 1 + amt * 12;
    const step = 1 + Math.round(amt * 10), levels = 2 ** Math.round(8 - amt * 5);
    for (let x = from; x < to; x++) {
      const w = x < a0 || x >= b0 ? 0 : Math.min(1, (x - a0) / 441, (b0 - x) / 441); // weicher Rand
      const k0 = 2 * (x - pos);
      if (type === 1) { // Echo
        for (let c = 0; c < 2; c++) { const k = k0 + c, d = s.buf[s.p + c]; s.buf[s.p + c] = tmp[k] * w + d * 0.45; tmp[k] += d * amt; }
        s.p = (s.p + 2) % s.buf.length;
      } else if (type === 2) { // Hall
        const xin = (tmp[k0] + tmp[k0 + 1]) * 0.5 * w; let y = 0;
        for (let c = 0; c < 4; c++) { const d = s.combs[c], v = d[s.ci[c]]; d[s.ci[c]] = xin + v * 0.84; s.ci[c] = (s.ci[c] + 1) % d.length; y += v; }
        y *= 0.25;
        for (let a = 0; a < 2; a++) { const d = s.aps[a], v = d[s.ai[a]]; d[s.ai[a]] = y + v * 0.5; s.ai[a] = (s.ai[a] + 1) % d.length; y = v - y; }
        tmp[k0] += y * amt * 1.5; tmp[k0 + 1] += y * amt * 1.5;
      } else for (let c = 0; c < 2; c++) {
        const k = k0 + c, v = tmp[k]; let y = v;
        if (type === 3) { s.lp[c] += (v - s.lp[c]) * kLp; s.hp[c] += (s.lp[c] - s.hp[c]) * kHp; y = (s.lp[c] - s.hp[c]) * (1 + amt * 1.5); } // Telefon: nur Mitten
        else if (type === 4) y = Math.tanh(v * drive) / Math.tanh(0.3 * drive) * 0.3; // Verzerrung; bei üblicher Lautstärke (0,3) gleich laut
        else if (type === 5) { if ((x - a0) % step === 0) s.hold[c] = Math.round(v * levels) / levels; y = s.hold[c]; } // Roboter: grob abgetastet
        else if (type === 6) y = v * (1 - amt * 0.5 * (1 + Math.sin(2 * Math.PI * 6 * x / RATE))); // Tremolo: 6 Hz
        if (w) tmp[k] = v + (y - v) * w;
      }
    }
    s.at = to; this.fxState.set(key, s);
  }
  span(i) {
    const t = this.song.tracks[i];
    if (t.kind !== 'AUDIO') return [this.patStart(t), this.patStart(t) + Math.floor(t.bars * STEPS * stepFrames(this.song))];
    const r = [...(this.data[i] ? [[t.start, t.start + this.audioLen(i)]] : []), ...this.clipRanges(i)];
    return r.length ? [Math.min(...r.map(x => x[0])), Math.max(...r.map(x => x[1]))] : [0, 0];
  }
  clipLen(i, k) { const c = this.song.tracks[i].clips[k], d = this.clipData[i][k]; return d ? Math.max(0, d.length - c.cutStart - c.cutEnd) : 0; }
  /** Anfang und Ende jedes Zusatz-Clips. */
  clipRanges(i) { return (this.song.tracks[i].clips || []).map((c, k) => [c.start, c.start + this.clipLen(i, k) * Math.max(1, c.repeat || 1)]); }
  /** Verstärkung, damit der Song etwa gleich laut klingt (Ziel-Effektivwert, höchstens +12 dB). */
  normalize() {
    const len = this.length(); this.master = 1; this.limit = false; if (len <= 0) return;
    const n = 8192, f = new Float32Array(n * 2); let sum = 0;
    for (let p = 0; p < len; p += n) { const c = Math.min(n, len - p); this.render(p, f, c); for (let k = 0; k < c * 2; k++) sum += f[k] * f[k]; }
    const rms = Math.sqrt(sum / (len * 2)); if (rms < 1e-5) return;
    this.master = Math.min(TARGET_RMS / rms, 4); this.limit = true;
  }
  loopLen(i) { const t = this.song.tracks[i], d = this.data[i]; return d ? Math.max(0, d.length - t.cutStart - t.cutEnd) : 0; }
  audioLen(i) { return this.loopLen(i) * Math.max(1, this.song.tracks[i].repeat || 1); } // Loop: Clip wird repeat-mal hintereinander gespielt
  patStart(t) { return Math.floor(t.startBar * STEPS * stepFrames(this.song)); }
  end(i) {
    const t = this.song.tracks[i]; let e;
    if (t.kind === 'AUDIO' && (this.data[i] || (t.clips || []).length)) e = this.span(i)[1];
    else if (t.kind === 'DRUMS' || t.kind === 'MELODY') e = this.patStart(t) + Math.floor(t.bars * STEPS * stepFrames(this.song));
    else return 0;
    return t.echo > 0 || t.hall > 0 ? e + 2 * RATE : e;
  }
  length() { return Math.max(0, ...this.song.tracks.map((_, i) => this.end(i))); }
  render(pos, out, frames) {
    out.fill(0, 0, frames * 2);
    if (this.tmp.length < frames * 2) this.tmp = new Float32Array(frames * 2);
    const tmp = this.tmp;
    this.song.tracks.forEach((t, i) => {
      if (t.kind === 'EMPTY' || (this.only !== ALL && i !== this.only) || (t.mute && this.only === ALL)) return;
      tmp.fill(0, 0, frames * 2);
      if (t.kind === 'AUDIO') this.audio(i, t, pos, tmp, frames); else this.pattern(t, pos, tmp, frames);
      for (const [a0, b0] of t.holes) { const a = Math.max(pos, a0), b = Math.min(pos + frames, b0); if (a < b) tmp.fill(0, (a - pos) * 2, (b - pos) * 2); }
      for (const [a0, b0, g0, g1] of t.gains || []) { // Bereich lauter/leiser; mit 4. Wert: Verlauf (Ein-/Ausblenden)
        const a = Math.max(pos, a0), b = Math.min(pos + frames, b0);
        for (let x = a; x < b; x++) { const g = g1 === undefined ? g0 : g0 + (g1 - g0) * (x - a0) / Math.max(1, b0 - a0); tmp[2 * (x - pos)] *= g; tmp[2 * (x - pos) + 1] *= g; }
      }
      (t.eqs || []).forEach((q, n) => this.eq(i, n, q, pos, tmp, frames)); // Höhen/Tiefen im Bereich
      (t.fxr || []).forEach((q, n) => this.rangeFx(i, n, q, pos, tmp, frames)); // Effekt nur im Bereich
      if (t.fadeIn > 0 || t.fadeOut > 0) { const [s, e] = this.span(i);
        for (let k = 0; k < frames; k++) { const x = pos + k; let g = 1;
          if (t.fadeIn > 0 && x < s + t.fadeIn) g = Math.max(0, Math.min(1, (x - s) / t.fadeIn));
          if (t.fadeOut > 0 && x > e - t.fadeOut) g = Math.min(g, Math.max(0, Math.min(1, (e - x) / t.fadeOut)));
          tmp[2 * k] *= g; tmp[2 * k + 1] *= g; } }
      if (t.echo > 0 || t.hall > 0) (this.fx[i] ||= new TrackFx(stepFrames(this.song))).process(t, tmp, frames);
      const l = t.vol * Math.min(1, 1 - t.pan), r = t.vol * Math.min(1, 1 + t.pan);
      for (let k = 0; k < frames; k++) { out[2 * k] += tmp[2 * k] * l; out[2 * k + 1] += tmp[2 * k + 1] * r; }
    });
    if (pos < 0 || this.metronome) this.clicks(pos, out, frames);
    if (this.master !== 1 || this.limit) for (let k = 0; k < frames * 2; k++) out[k] = this.limit ? softLimit(out[k] * this.master) : out[k] * this.master;
  }
  clicks(pos, out, frames) {
    const beat = 4 * stepFrames(this.song);
    let b = pos < 0 ? -Math.floor(this.countIn / beat) : Math.max(0, Math.floor((pos - CLICK_HI.length) / beat));
    for (; ; b++) {
      const at = Math.trunc(b * beat);
      if (at >= pos + frames || (!this.metronome && at >= 0)) break;
      if (at >= -this.countIn) add(((b % 4) + 4) % 4 === 0 ? CLICK_HI : CLICK_LO, at, pos, out, frames);
    }
  }
  audio(i, t, pos, out, frames) {
    if (this.data[i]) this.read(this.data[i], t.start, t.cutStart, this.loopLen(i), t.repeat, pos, out, frames);
    (t.clips || []).forEach((c, k) => { if (this.clipData[i][k]) this.read(this.clipData[i][k], c.start, c.cutStart, this.clipLen(i, k), c.repeat, pos, out, frames); });
  }
  read(d, start, cutStart, L, repeat, pos, out, frames) {
    if (L <= 0) return;
    const from = Math.max(pos, start), to = Math.min(pos + frames, start + L * Math.max(1, repeat || 1));
    for (let x = from; x < to; x++) { const s = d[cutStart + (x - start) % L] / 32768, o = x - pos; out[2 * o] += s; out[2 * o + 1] += s; }
  }
  pattern(t, pos, out, frames) {
    const sf = stepFrames(this.song), st = this.patStart(t), sounds = soundsOf(t, this.pcm);
    const maxLen = Math.max(...sounds.map(s => s.length));
    const k0 = Math.max(0, Math.floor((pos - st - maxLen) / sf)), k1 = Math.min(t.bars * STEPS - 1, Math.floor((pos + frames - 1 - st) / sf));
    for (let k = k0; k <= k1; k++) {
      const at = st + Math.trunc(k * sf);
      for (let d = 0; d < rowsOf(t); d++) if (stepOn(t, d, k % t.steps[d].length)) add(sounds[d], at, pos, out, frames);
    }
  }
}
/** Effekte für „Effekt nur in diesem Bereich“ (Index = Art). */
export const FX_NAMES = [null, '🔁 Echo', '🏛 Hall (Raumklang)', '📞 Telefon / altes Radio', '🎸 Verzerrung', '🤖 Roboter', '〰 Tremolo (Wabern)'];
export const TARGET_RMS = 0.15; // etwa -16 dBFS
/** Weicher Begrenzer: bis 0,8 unverändert, darüber sanft gegen 1. */
export function softLimit(x) { const a = Math.abs(x); return a <= 0.8 ? x : Math.sign(x) * (0.8 + 0.2 * Math.tanh((a - 0.8) / 0.2)); }
function add(s, at, pos, out, frames) {
  const a = Math.max(pos, at), b = Math.min(pos + frames, at + s.length);
  for (let x = a; x < b; x++) { const v = s[x - at], o = x - pos; out[2 * o] += v; out[2 * o + 1] += v; }
}

/** Ganzen Bereich [from, from+len) als Stereo-Float rendern. */
export function renderAll(mixer, from, len) {
  const out = new Float32Array(len * 2), blk = new Float32Array(8192 * 2);
  for (let p = 0; p < len; p += 8192) {
    const c = Math.min(8192, len - p);
    mixer.render(from + p, blk, c); out.set(blk.subarray(0, c * 2), p * 2);
  }
  return out;
}

/** Lautstärke-Umriss von Spur i im Bereich [from, from+len), Werte 0..1. */
export function trackPeaks(song, pcm, i, from, len, buckets) {
  const res = new Float32Array(buckets);
  if (len <= 0) return res;
  const m = new Mixer(song, pcm, { only: i }), n = 8192, f = new Float32Array(n * 2);
  for (let p = 0; p < len; p += n) {
    const c = Math.min(n, len - p); m.render(from + p, f, c);
    for (let k = 0; k < c; k++) { const v = Math.max(Math.abs(f[2 * k]), Math.abs(f[2 * k + 1])), b = Math.min(buckets - 1, Math.floor((p + k) * buckets / len)); if (v > res[b]) res[b] = v; }
  }
  return res;
}

/** Wo liegt der Clip einer Spur auf der Zeitachse? [Anfang, Ende) in Frames, inkl. Effekt-Nachklang. */
export function clipRange(song, pcm, t) {
  const sf = stepFrames(song), fx = t.echo > 0 || t.hall > 0 ? 2 * RATE : 0;
  if (t.kind === 'AUDIO') { const L = Math.max(0, (pcm.get(t.file)?.length ?? 0) - t.cutStart - t.cutEnd) * Math.max(1, t.repeat || 1); return [t.start, t.start + L, fx]; } // nur Hauptaufnahme
  const a = Math.trunc(t.startBar * STEPS * sf); return [a, a + Math.trunc(t.bars * STEPS * sf), fx];
}

export function resample(src, from) {
  if (from === RATE || !src.length) return src;
  const n = Math.floor(src.length * RATE / from), out = new Int16Array(n);
  for (let j = 0; j < n; j++) { const x = j * from / RATE, k = Math.floor(x), f = x - k; out[j] = k + 1 < src.length ? Math.trunc(src[k] * (1 - f) + src[k + 1] * f) : src[Math.min(k, src.length - 1)]; }
  return out;
}
export const toInt16 = f => { const o = new Int16Array(f.length); for (let i = 0; i < f.length; i++) o[i] = Math.trunc(Math.max(-1, Math.min(1, f[i])) * 32767); return o; };
export const half = (a, b, sign) => { const n = Math.min(a.length, b.length), o = new Int16Array(n); for (let i = 0; i < n; i++) o[i] = Math.trunc((a[i] + sign * b[i]) / 2); return o; };

export function wav(stereo) {
  const frames = stereo.length / 2, data = frames * 4, b = new DataView(new ArrayBuffer(44 + data));
  const str = (o, s) => [...s].forEach((c, i) => b.setUint8(o + i, c.charCodeAt(0)));
  str(0, 'RIFF'); b.setUint32(4, 36 + data, true); str(8, 'WAVE'); str(12, 'fmt ');
  b.setUint32(16, 16, true); b.setUint16(20, 1, true); b.setUint16(22, 2, true); b.setUint32(24, RATE, true);
  b.setUint32(28, RATE * 4, true); b.setUint16(32, 4, true); b.setUint16(34, 16, true); str(36, 'data'); b.setUint32(40, data, true);
  for (let i = 0; i < stereo.length; i++) b.setInt16(44 + 2 * i, Math.trunc(Math.max(-1, Math.min(1, stereo[i])) * 32767), true);
  return new Blob([b.buffer], { type: 'audio/wav' });
}

// ---------- Abgleich (wie Sync.kt): index.json, <id>/song.json, <id>/*.pcm ----------
/** Zugriff über dav.php auf derselben Domain (Browser darf nicht direkt zur Nextcloud-Domain). */
export class Nextcloud {
  constructor(user, pass) {
    this.auth = 'Basic ' + btoa(unescape(encodeURIComponent(`${user}:${pass}`)));
    this.base = null;
  }
  async raw(p, method, body) {
    const r = await fetch('dav.php?p=' + encodeURIComponent(p), { method, body, headers: { 'X-SC-Auth': this.auth } });
    if (r.status === 401) throw new Error('Nextcloud: Benutzer oder App-Passwort falsch');
    return r;
  }
  /** Echte Benutzer-ID holen: Anmeldename kann z. B. die E-Mail sein, der Ordnerpfad braucht die ID. */
  async init() {
    if (this.base) return;
    const r = await this.raw('ocs/v2.php/cloud/user?format=json', 'GET');
    if (!r.ok) throw new Error('Nextcloud antwortet ' + r.status);
    this.base = 'remote.php/dav/files/' + encodeURIComponent((await r.json()).ocs.data.id) + '/SoundClaude/';
  }
  async req(path, method, body) {
    await this.init();
    return this.raw(this.base + path.split('/').map(encodeURIComponent).join('/'), method, body);
  }
  async get(path) { const r = await this.req(path, 'GET'); if (r.status === 404) return null; if (!r.ok) throw new Error('Nextcloud antwortet ' + r.status); return new Uint8Array(await r.arrayBuffer()); }
  async put(path, bytes) {
    let r = await this.req(path, 'PUT', bytes);
    if (r.status === 404 || r.status === 409) { // Ordner fehlen: anlegen, nochmal
      await this.raw(this.base, 'MKCOL');
      const dir = path.split('/').slice(0, -1).join('/');
      if (dir) await this.req(dir + '/', 'MKCOL');
      r = await this.req(path, 'PUT', bytes);
    }
    if (!r.ok) throw new Error('Nextcloud antwortet ' + r.status);
  }
  async delete(path) { await this.req(path, 'DELETE'); }
  /** Öffentlicher Nur-Lesen-Link (Nextcloud-Freigabe) für eine Datei im SoundClaude-Ordner. */
  async share(path) {
    const r = await fetch('dav.php?share=' + encodeURIComponent(path), { method: 'POST', headers: { 'X-SC-Auth': this.auth } });
    if (!r.ok) throw new Error('Freigabe fehlgeschlagen (' + r.status + ')');
    return (await r.json()).ocs.data.url;
  }
}

/** Alle Dateien eines Songs (Hauptaufnahmen + Zusatz-Clips). */
export const files = song => new Set(song.tracks.flatMap(t => [t.file, t.sample, ...(t.samples || []).map(x => x.file), ...(t.clips || []).map(c => c.file)]).filter(Boolean));
const dec = b => new TextDecoder().decode(b), encTxt = s => new TextEncoder().encode(s);

/** Browser arbeitet direkt in der Cloud: Song laden / speichern / löschen und index.json pflegen. */
export class CloudSongs {
  constructor(remote) { this.r = remote; this.pcm = new Map(); }
  async index() { const b = await this.r.get('index.json'); return b ? JSON.parse(dec(b)) : {}; }
  async list() {
    const idx = await this.index(), out = [];
    for (const [id, e] of Object.entries(idx)) {
      if (e.deleted) continue;
      const b = await this.r.get(`${id}/song.json`);
      if (b) out.push({ id, name: JSON.parse(dec(b)).name || id, rev: e.rev });
    }
    return out.sort((a, b) => b.rev - a.rev);
  }
  async load(id) {
    const b = await this.r.get(`${id}/song.json`);
    if (!b) throw new Error('Song nicht gefunden');
    const s = parseSong(dec(b));
    for (const f of files(s)) if (!this.pcm.has(f)) {
      const p = await this.r.get(`${id}/${f}`);
      if (p) this.pcm.set(f, new Int16Array(p.buffer, p.byteOffset, Math.floor(p.byteLength / 2)));
    }
    return s;
  }
  /** Neue Aufnahmen zuerst, dann song.json, zuletzt index.json (wie die App). */
  async save(id, song, uploaded) {
    for (const f of files(song)) if (!uploaded.has(f) && this.pcm.has(f)) {
      const d = this.pcm.get(f); await this.r.put(`${id}/${f}`, new Uint8Array(d.buffer, d.byteOffset, d.byteLength)); uploaded.add(f);
    }
    await this.r.put(`${id}/song.json`, encTxt(songJson(song)));
    const idx = await this.index(); idx[id] = { rev: song.rev }; await this.r.put('index.json', encTxt(JSON.stringify(idx)));
  }
  async remove(id) {
    const idx = await this.index(); idx[id] = { rev: Date.now(), deleted: true };
    await this.r.delete(`${id}/`); await this.r.put('index.json', encTxt(JSON.stringify(idx)));
  }
  /** rev der Cloud – um Änderungen vom Handy zu erkennen. */
  async revOf(id) { return (await this.index())[id]?.rev ?? -1; }
}

// ---------- Bibliothek ----------
/** Sound `sound` bei Songzeit `at` in die Aufnahme von Spur t mischen. Ergebnis: neue Datei ab `start`, ohne Schnitte. */
export function overlay(old, t, sound, at) {
  const S = t.start, L = old ? Math.max(0, old.length - t.cutStart - t.cutEnd) : 0;
  const A = Math.min(S, at), B = Math.max(S + L, at + sound.length), out = new Int16Array(B - A);
  for (let k = 0; k < L; k++) out[S - A + k] = old[t.cutStart + k];
  for (let k = 0; k < sound.length; k++) { const j = at - A + k; out[j] = Math.max(-32768, Math.min(32767, out[j] + sound[k])); }
  return { pcm: out, start: A };
}

/** Sounds im Ordner „bibliothek“ auf dem Webspace, Zugriff über lib.php mit Nextcloud-Login. */
export class Library {
  constructor(auth) { this.auth = auth; }
  async req(q, method = 'GET', body) {
    const r = await fetch('lib.php' + q, { method, body, headers: { 'X-SC-Auth': this.auth } });
    if (!r.ok) throw new Error((await r.text()) || 'Bibliothek antwortet ' + r.status);
    return r;
  }
  async list() { return (await this.req('')).json(); }
  async get(name) { return (await this.req('?f=' + encodeURIComponent(name))).arrayBuffer(); } // name = „Kategorie/Datei“
  async put(name, file) { await this.req('?f=' + encodeURIComponent(name), 'PUT', file); }
  async remove(name) { await this.req('?f=' + encodeURIComponent(name), 'DELETE'); }
  async meta() { return (await this.req('?meta')).json(); }
  async links() { return (await this.req('?links')).json(); }
  async setLinks(list) { return (await this.req('?links', 'POST', JSON.stringify(list))).json(); }
  async setMeta(name, tags, note) { await this.req('?meta&f=' + encodeURIComponent(name), 'POST', JSON.stringify({ tags, note })); }
  async move(name, cat) { return (await (await this.req('?f=' + encodeURIComponent(name) + '&move=' + encodeURIComponent(cat), 'POST')).json()).name; }
}

/** KI-Trennung über sep.php (rechnet als GitHub-Aktion mit Demucs). */
export class Separator {
  constructor(auth) { this.auth = auth; }
  async req(q, method = 'GET', body) {
    const r = await fetch('sep.php' + q, { method, body, headers: { 'X-SC-Auth': this.auth } });
    if (!r.ok) throw new Error((await r.text()) || 'KI-Trennung antwortet ' + r.status);
    return r;
  }
  /** mode: 'htdemucs' (4), 'htdemucs_6s' (6), 'fein' (7), 'fein6' (9 Spuren) */
  async start(file, mode = 'htdemucs') { return (await (await this.req('?ext=' + encodeURIComponent(file.name.split('.').pop().toLowerCase()) + '&model=' + mode, 'PUT', file)).json()).job; }
  async state(job) { return (await this.req('?job=' + job)).json(); }
  async get(job, f) { return (await this.req(`?job=${job}&f=${f}`)).arrayBuffer(); }
  async remove(job) { await this.req('?job=' + job, 'DELETE'); }
}
// Reihenfolge der Spuren nach der Trennung; geliefert wird je nach Modus nur ein Teil davon
export const STEMS = [['vocals', 'Gesang'], ['drums', 'Schlagzeug'], ['kick', 'Kick (Bassdrum)'], ['snare', 'Snare & Toms'], ['cymbals', 'Becken & Hi-Hat'],
  ['bass', 'Bass'], ['guitar', 'Gitarre'], ['piano', 'Klavier'], ['other', 'Rest'], ['tonal', 'Begleitung (Töne)'], ['noise', 'Geräusche & Effekte']];
export const SEP_MODES = [['htdemucs', 4, '4 Spuren: Gesang, Schlagzeug, Bass, Rest – schnell'], ['htdemucs_6s', 6, '6 Spuren: + Gitarre, Klavier'],
  ['fein', 7, 'Fein, 7 Spuren: genaueres Modell; Schlagzeug in Kick / Snare / Becken; Rest in Töne / Geräusche – ca. 4× länger'],
  ['fein6', 9, 'Fein, 9 Spuren: wie Fein, dazu Gitarre und Klavier – ca. 2× länger']];

// ---------- Automatisch einsortieren ----------
/** Stichwörter je Kategorie (deutsch + englisch). Reihenfolge = Vorrang. */
export const CAT_WORDS = [
  ['Loops', ['loop', 'bpm', 'groove', 'beat']],
  ['Drums & Percussion', ['kick', 'snare', 'hihat', 'hi-hat', 'hat', 'clap', 'tom', 'cymbal', 'crash', 'ride', 'perc', 'drum', 'conga', 'bongo', 'shaker', 'rim', 'cowbell', 'tamb', 'cajon', 'schlagzeug', 'trommel', 'becken', 'klatsch']],
  ['Nature', ['rain', 'regen', 'wind', 'water', 'wasser', 'sea', 'meer', 'ocean', 'wave', 'welle', 'bird', 'vogel', 'forest', 'wald', 'thunder', 'donner', 'storm', 'sturm', 'river', 'fluss', 'bach', 'insect', 'insekt', 'animal', 'tier', 'dog', 'hund', 'cat', 'katze', 'frog', 'frosch', 'cow', 'kuh', 'horse', 'pferd', 'nature', 'natur']],
  ['Cinematic', ['riser', 'impact', 'whoosh', 'swoosh', 'boom', 'braam', 'trailer', 'cinematic', 'tension', 'spannung', 'transition', 'übergang', 'sweep', 'downlifter', 'stinger', 'hit']],
  ['SFX', ['door', 'tür', 'step', 'schritt', 'foot', 'click', 'klick', 'machine', 'maschine', 'glass', 'glas', 'break', 'notification', 'alarm', 'phone', 'telefon', 'car', 'auto', 'engine', 'motor', 'gun', 'explosion', 'coin', 'laser', 'sfx', 'fx', 'foley', 'beep', 'piep']],
  ['Ambient', ['ambient', 'ambience', 'atmo', 'atmosphere', 'pad', 'drone', 'texture', 'textur', 'space', 'weltraum', 'city', 'stadt', 'roomtone', 'soundscape', 'murmur']],
  ['Electronic', ['synth', '808', '909', '303', 'acid', 'lead', 'arp', 'fm', 'chip', '8bit', 'wobble', 'techno', 'edm', 'house', 'bass']],
  ['Instruments', ['piano', 'klavier', 'flügel', 'guitar', 'gitarre', 'violin', 'geige', 'cello', 'string', 'streicher', 'flute', 'flöte', 'sax', 'trumpet', 'trompete', 'brass', 'bläser', 'organ', 'orgel', 'harp', 'harfe', 'marimba', 'vibra', 'bell', 'glocke', 'choir', 'chor', 'voice', 'stimme', 'ukulele', 'banjo', 'kalimba', 'note']],
];

/** Kategorie aus Dateiname, sonst aus dem Klang. pcm: Mono-Int16 mit RATE. Rückgabe {cat, why}. */
export function classify(name, pcm) {
  const n = name.toLowerCase().replace(/\.[^.]+$/, '').replace(/[_\-.]+/g, ' ');
  if (/\b\d{2,3}\s?bpm\b/.test(n)) return { cat: 'Loops', why: 'Tempo im Namen' };
  const words = n.split(/[^\p{L}\p{N}]+/u);
  for (const [cat, keys] of CAT_WORDS)
    for (const k of keys) if (words.includes(k) || (k.length > 3 && n.includes(k))) return { cat, why: `Stichwort „${k}“` };
  const dur = pcm.length / RATE;
  let peak = 0, sum = 0;
  for (let i = 0; i < pcm.length; i++) { const a = Math.abs(pcm[i]); sum += a * a; if (i < RATE * 0.05) peak = Math.max(peak, a); }
  const rms = Math.sqrt(sum / Math.max(1, pcm.length));
  if (dur < 2 && peak > 4 * rms) return { cat: 'Drums & Percussion', why: 'kurz mit hartem Anschlag' };
  if (dur >= 8) return { cat: 'Ambient', why: 'lang' };
  if (dur < 8 && tonal(pcm)) return { cat: 'Instruments', why: 'gestimmter Ton' };
  return { cat: 'SFX', why: 'Geräusch' };
}

/** Klar gestimmter Ton? Autokorrelation nach dem Anschlag, 60–1000 Hz. */
export function tonal(pcm) {
  const start = Math.min(pcm.length, Math.floor(RATE * 0.08)), N = Math.min(4096, pcm.length - start);
  if (N < 2048) return false;
  const x = new Float32Array(N); let e = 0;
  for (let i = 0; i < N; i++) { x[i] = pcm[start + i]; e += x[i] * x[i]; }
  if (e === 0) return false;
  let best = 0;
  for (let lag = Math.floor(RATE / 1000); lag <= Math.floor(RATE / 60) && lag < N / 2; lag++) {
    let c = 0; for (let i = 0; i + lag < N; i++) c += x[i] * x[i + lag];
    best = Math.max(best, c / e);
  }
  return best > 0.6;
}

/** Tags aus dem Namen: Tempo und Tonart (z. B. „124 BPM - Am“). */
export function nameTags(name) {
  const tags = [], n = name.replace(/[_]+/g, ' ');
  const bpm = n.match(/(\d{2,3})\s?bpm/i); if (bpm) tags.push(`${bpm[1]} BPM`);
  const key = n.match(/(?:^|[\s\-(])([A-G][b#]?m?)(?=[\s).]|$)/); if (key && bpm) tags.push(key[1]);
  return tags;
}

// ---------- Bereich herausschneiden / Lücke einfügen / Spuren zusammenfassen ----------
/** Aufnahme-Spur ändern: mode 'cut' = [a,b) entfernen, Rest rückt nach vorne; 'gap' = (b-a) Stille bei a, Rest rückt nach hinten.
 *  Rückgabe: { pcm, start, holes } – neue Datei ohne Schnitte (cutStart/cutEnd = 0). */
export function rippleEdit(old, t, a, b, mode) {
  const S = t.start, L = old ? Math.max(0, old.length - t.cutStart - t.cutEnd) : 0, d = b - a;
  const aud = old ? old.subarray(t.cutStart, t.cutStart + L) : new Int16Array(0);
  let pcm, start, holes = [];
  if (mode === 'cut') {
    const keep = Math.max(0, Math.min(L, a - S)), from = Math.max(0, Math.min(L, b - S));
    pcm = new Int16Array(keep + L - from); pcm.set(aud.subarray(0, keep)); pcm.set(aud.subarray(from), keep);
    start = S >= b ? S - d : S > a ? a : S;
    for (const [h0, h1] of t.holes) {
      if (h1 <= a) holes.push([h0, h1]);
      else if (h0 >= b) holes.push([h0 - d, h1 - d]);
      else { if (h0 < a) holes.push([h0, a]); if (h1 > b) holes.push([a, h1 - d]); }
    }
  } else {
    if (a <= S) { pcm = aud.slice(); start = S + d; }
    else if (a >= S + L) { pcm = aud.slice(); start = S; }
    else { pcm = new Int16Array(L + d); pcm.set(aud.subarray(0, a - S)); pcm.set(aud.subarray(a - S), a - S + d); start = S; }
    for (const [h0, h1] of t.holes) {
      if (h1 <= a) holes.push([h0, h1]);
      else if (h0 >= a) holes.push([h0 + d, h1 + d]);
      else holes.push([h0, a], [a + d, h1 + d]);
    }
  }
  return { pcm, start, holes };
}

/** Spuren idx zu einer Aufnahme mischen (Lautstärke, Effekte, Löschbereiche eingerechnet). Rückgabe { pcm (mono), start }. */
export function bounce(song, pcm, idx) {
  const tmp = parseSong(songJson(song));
  tmp.tracks.forEach((t, i) => { if (!idx.includes(i)) t.kind = 'EMPTY'; else t.mute = false; });
  const m = new Mixer(tmp, pcm);
  const starts = idx.map(i => { const t = tmp.tracks[i]; return t.kind === 'AUDIO' ? t.start : m.patStart(t); });
  const A = Math.max(0, Math.min(...starts)), B = Math.max(...idx.map(i => m.end(i)));
  const st = renderAll(m, A, Math.max(0, B - A)), out = new Int16Array(st.length / 2);
  for (let k = 0; k < out.length; k++) out[k] = Math.trunc(Math.max(-1, Math.min(1, (st[2 * k] + st[2 * k + 1]) / 2)) * 32767);
  return { pcm: out, start: A };
}

/** Bereich [a,b) von Spur i als Mono-Aufnahme (für Kopieren/Einfügen), mit Lautstärke und Effekten. */
/** Bereich [a,b) von Spur i als Mono-PCM, so wie er klingt; raw = ohne Lautstärke/Effekte der Spur (zum Wiedereinsetzen in dieselbe Spur). */
export function copyRange(song, pcm, i, a, b, raw = false) {
  const tmp = parseSong(songJson(song)); tmp.tracks[i].mute = false;
  if (raw) Object.assign(tmp.tracks[i], { vol: 1, pan: 0, echo: 0, hall: 0, fadeIn: 0, fadeOut: 0 });
  const st = renderAll(new Mixer(tmp, pcm, { only: i }), a, Math.max(0, b - a)), out = new Int16Array(st.length / 2);
  for (let k = 0; k < out.length; k++) out[k] = Math.trunc(Math.max(-1, Math.min(1, (st[2 * k] + st[2 * k + 1]) / 2)) * 32767);
  return out;
}

/** Loop „ausrollen“: hörbarer Teil repeat-mal hintereinander, als eine Datei (für Schneiden/Einfügen). */
export function expandRepeat(old, t) {
  const L = Math.max(0, old.length - t.cutStart - t.cutEnd), n = Math.max(1, t.repeat || 1), out = new Int16Array(L * n);
  for (let r = 0; r < n; r++) out.set(old.subarray(t.cutStart, t.cutStart + L), r * L);
  return out;
}

// ---------- Tempo erkennen, Länge/Tonhöhe ändern (gleiche Rechnung wie Dsp.kt) ----------
/** Tempo in BPM (70–180) aus den ersten 60 s schätzen; null, wenn kein klarer Takt. */
export function detectBpm(pcm) {
  const hop = 512, n = Math.floor(Math.min(pcm.length, 60 * RATE) / hop);
  if (n < 200) return null;
  const env = new Float64Array(n); let prev = 0;
  for (let b = 0; b < n; b++) {
    let e = 0; for (let k = b * hop; k < (b + 1) * hop; k++) e += pcm[k] * pcm[k];
    const l = Math.log(1e-9 + e / hop); env[b] = Math.max(0, l - prev); prev = l;
  }
  const mean = env.reduce((a, b) => a + b, 0) / n; for (let b = 0; b < n; b++) env[b] -= mean;
  let c0 = 0; for (let b = 0; b < n; b++) c0 += env[b] * env[b]; c0 /= n;
  const fps = RATE / hop; let best = 0, bestBpm = 0, bestC = 0;
  for (let bpm10 = 700; bpm10 <= 1800; bpm10++) {
    const lag = fps * 60 / (bpm10 / 10), l0 = Math.floor(lag), fr = lag - l0; let c = 0;
    for (let b = 0; b < n - l0 - 1; b++) c += env[b] * (env[b + l0] * (1 - fr) + env[b + l0 + 1] * fr);
    c /= n - l0;
    const w = c * Math.exp(-0.5 * (Math.log2(bpm10 / 1200) / 0.9) ** 2); // leichte Vorliebe um 120
    if (w > best) { best = w; bestBpm = bpm10 / 10; bestC = c; }
  }
  if (bestC < 0.15 * c0) return null; // Ähnlichkeit nach einem Schlag zu schwach: kein klarer Takt
  return Math.round(bestBpm);
}
export function resampleTo(src, n) {
  if (n <= 0 || !src.length) return new Int16Array(0);
  const r = src.length / n, out = new Int16Array(n);
  for (let j = 0; j < n; j++) { const x = j * r, i = Math.floor(x), f = x - i, a = src[Math.min(i, src.length - 1)], b = src[Math.min(i + 1, src.length - 1)]; out[j] = Math.round(a + (b - a) * f); }
  return out;
}
/** Länge auf factor × ändern, Tonhöhe bleibt (WSOLA). */
export function stretch(src, factor) {
  if (Math.abs(factor - 1) < 1e-3) return src.slice();
  if (src.length < 4096) return resampleTo(src, Math.floor(src.length * factor));
  const N = 2048, hs = N / 2, ha = hs / factor, tol = 256, outLen = Math.floor(src.length * factor);
  const out = new Float32Array(outLen + N), norm = new Float32Array(outLen + N);
  const win = Float32Array.from({ length: N }, (_, i) => 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
  const at = i => (i >= 0 && i < src.length ? src[i] : 0);
  let prevEnd = 0;
  for (let o = 0, k = 0; o < outLen; o += hs, k++) {
    const nominal = Math.floor(k * ha); let pos = nominal;
    if (k > 0) {
      let bestC = -Infinity;
      for (let d = -tol; d <= tol; d += 2) {
        const p = nominal + d; if (p < 0) continue;
        let c = 0; for (let j = 0; j < hs; j += 4) c += at(p + j) * at(prevEnd + j);
        if (c > bestC) { bestC = c; pos = p; }
      }
    }
    for (let j = 0; j < N; j++) { out[o + j] += at(pos + j) * win[j]; norm[o + j] += win[j]; }
    prevEnd = pos + hs;
  }
  const r = new Int16Array(outLen);
  for (let i = 0; i < outLen; i++) r[i] = Math.max(-32768, Math.min(32767, Math.round(out[i] / Math.max(norm[i], 1e-3))));
  return r;
}
/** Tempo (1 = gleich, 1.25 = schneller) und Tonhöhe in Halbtönen ändern. */
export function tempoPitch(src, tempo, semis) {
  const q = 2 ** (semis / 12), shifted = semis ? resampleTo(src, Math.floor(src.length / q)) : src;
  return stretch(shifted, Math.floor(src.length / tempo) / Math.max(1, shifted.length));
}

// ---------- Summen → Melodie (gleiche Rechnung wie Hum.kt) ----------
/** Grundton eines Ausschnitts (YIN, 70–1000 Hz); null, wenn nicht klar tonal. */
export function pitchOf(pcm, from, n) {
  const W = Math.min(n, 2048), maxLag = Math.floor(RATE / 70), minLag = Math.floor(RATE / 1000);
  if (from < 0 || from + W + maxLag > pcm.length || W < maxLag) return null;
  const d = new Float64Array(maxLag + 1);
  for (let lag = minLag; lag <= maxLag; lag++) { let s = 0; for (let i = 0; i < W - maxLag; i += 2) { const x = pcm[from + i] - pcm[from + i + lag]; s += x * x; } d[lag] = s; }
  let run = 0, best = -1;
  for (let lag = 1; lag <= maxLag; lag++) { if (lag < minLag) { d[lag] = Infinity; continue; } run += d[lag]; const v = d[lag] * lag / (run || 1); d[lag] = v; } // normiert (YIN)
  for (let lag = minLag + 1; lag < maxLag; lag++) if (d[lag] < 0.2 && d[lag] <= d[lag + 1]) { best = lag; break; }
  if (best < 0) return null;
  const a = d[best - 1], b = d[best], c = d[best + 1], sh = (a - c) / (2 * (a - 2 * b + c) || 1); // genauer zwischen zwei Abständen
  return RATE / (best + (Math.abs(sh) < 1 ? sh : 0));
}
/** Melodie-Zeile (0 = höchster Ton) für alle Tonhöhen in Halbtönen über C4, auf die 10 Töne der Tonleiter. */
const ROW_SEMI = Array.from({ length: ROWS }, (_, r) => { const idx = ROWS - 1 - r; return SCALE[idx % 5] + 12 * Math.floor(idx / 5); });
/**
 * Gesummte Aufnahme in Rasterzeilen umrechnen. grid0 = Index in pcm, an dem Takt 1 beginnt (darf negativ sein), sf = Frames je Sechzehntel.
 * Rückgabe: Zeilen als 'x.'-Strings (mehrere Takte), oder null wenn nichts Tonales erkannt.
 */
export function humToSteps(pcm, grid0, sf) {
  const nSteps = Math.min(MAX_PAT * STEPS, Math.ceil((pcm.length - grid0) / sf));
  const semis = [], energy = [];
  for (let k = 0; k < nSteps; k++) {
    const a = Math.floor(grid0 + k * sf), n = Math.floor(sf);
    let e = 0; for (let i = Math.max(0, a); i < Math.min(pcm.length, a + n); i++) e += pcm[i] * pcm[i];
    energy.push(Math.sqrt(e / Math.max(1, n)));
    const f = pitchOf(pcm, a + Math.floor(n / 4), n);
    semis.push(f ? 12 * Math.log2(f / 261.63) : null);
  }
  const loud = Math.max(...energy), voiced = semis.map((s, k) => s !== null && energy[k] > 0.15 * loud);
  const sung = semis.filter((s, k) => voiced[k]).sort((a, b) => a - b);
  if (sung.length < 2) return null;
  const shift = 12 * Math.round((sung[Math.floor(sung.length / 2)] - 9) / 12); // Oktave so wählen, dass die Mitte der Melodie in die Mitte des Rasters fällt
  const rowOf = s => ROW_SEMI.reduce((best, v, r) => Math.abs(v - (s - shift)) < Math.abs(ROW_SEMI[best] - (s - shift)) ? r : best, 0);
  const bars = Math.max(1, Math.min(MAX_PAT, 2 ** Math.ceil(Math.log2(Math.ceil(nSteps / STEPS))))), len = bars * STEPS;
  const rows = Array.from({ length: ROWS }, () => Array(len).fill('.'));
  let prev = -1;
  for (let k = 0; k < nSteps; k++) {
    if (!voiced[k]) { prev = -1; continue; }
    const r = rowOf(semis[k]);
    if (r !== prev) rows[r][k] = 'x'; // neuer Ton: anschlagen; gleich bleibender Ton klingt weiter
    prev = r;
  }
  return rows.map(r => r.join(''));
}

// ---------- Begleitung auf Knopfdruck (gleich wie Accomp.kt) ----------
// Akkorde aus Tönen der Tonleiter C D E G A (idx 0 = tiefstes C … 9 = höchstes A); je Takt einer.
const CHORDS = { C: [0, 2, 3, 5], Am: [4, 5, 7], G: [3, 6, 8], Em: [2, 3, 7], Dm: [1, 4, 6] };
const ROOT = { C: 0, Am: 4, G: 3, Em: 2, Dm: 1 };
export const STYLES = {
  'Fröhlich': { prog: ['C', 'G', 'Am', 'Em'], chord: [0, 6, 8, 14], bass: [0, 8, 10] },
  'Traurig': { prog: ['Am', 'Dm', 'Em', 'Am'], chord: [0, 8], bass: [0, 8] },
  'Ruhig / Ballade': { prog: ['C', 'Am', 'Dm', 'G'], chord: [0], bass: [0, 12] },
  'Rockig': { prog: ['C', 'C', 'G', 'Am'], chord: [0, 4, 8, 12], bass: [0, 2, 4, 6, 8, 10, 12, 14] },
};
/** 4-taktige Muster für Akkorde und Bass: { chords, bass } als Zeilen-Strings. */
export function accompaniment(style) {
  const s = STYLES[style], len = 4 * STEPS, row = idx => ROWS - 1 - idx;
  const chords = Array.from({ length: ROWS }, () => Array(len).fill('.')), bass = Array.from({ length: ROWS }, () => Array(len).fill('.'));
  s.prog.forEach((c, bar) => {
    for (const k of s.chord) for (const idx of CHORDS[c]) chords[row(idx)][bar * STEPS + k] = 'x';
    for (const k of s.bass) bass[row(ROOT[c] + (k % 8 === 4 ? 5 : 0))][bar * STEPS + k] = 'x'; // Bass: Grundton, auf „und“ eine Oktave höher
  });
  return { chords: chords.map(r => r.join('')), bass: bass.map(r => r.join('')) };
}

// ---------- KI-Arrangement (gleiche Regeln wie Arrange.kt) ----------
/** Ablauf in Takten: Name, Länge, welche Rollen spielen. */
export const SECTIONS = [
  ['Intro', 4, ['harmony', 'texture']],
  ['Strophe', 8, ['drums', 'bass', 'lead', 'texture']],
  ['Refrain', 8, ['drums', 'bass', 'lead', 'harmony', 'texture']],
  ['Strophe', 8, ['drums', 'bass', 'lead', 'texture']],
  ['Refrain', 8, ['drums', 'bass', 'lead', 'harmony', 'texture']],
  ['Zwischenteil', 4, ['bass', 'harmony']],
  ['Refrain', 8, ['drums', 'bass', 'lead', 'harmony', 'texture']],
  ['Schluss', 4, ['drums', 'harmony', 'bass']],
];
/** Rolle einer Spur aus Art, Instrument und Name. */
export function roleOf(t) {
  const n = t.name.toLowerCase();
  if (t.kind === 'DRUMS' || /schlagzeug|drum|beat|perc/.test(n)) return 'drums';
  if ((t.kind === 'MELODY' && t.instr === 1) || /bass/.test(n)) return 'bass';
  if (/gesang|vocal|stimme|gesummt|melodie|lead|voice/.test(n)) return 'lead';
  return t.kind === 'MELODY' ? 'harmony' : 'texture';
}
/**
 * Aus den aktiven Spuren einen Song mit Intro, Strophen, Refrains, Zwischenteil und Schluss bauen.
 * loopLen(i) = Länge der Aufnahme von Spur i in Frames. Lange Aufnahmen (> 8 Takte) bleiben am Stück, kurze werden geloopt.
 * Rückgabe: neuer Song (das Original bleibt unverändert) + Ablauf für die Anzeige.
 */
export function arrange(song, loopLen) {
  const out = parseSong(songJson(song)), bar = STEPS * stepFrames(song);
  out.name = song.name + ' – Arrangement';
  const plan = []; let at = 0;
  for (const [name, bars, roles] of SECTIONS) { plan.push({ name, from: at, to: at + bars, roles }); at += bars; }
  const total = at, F = b => Math.round(b * bar);
  const active = out.tracks.map((t, i) => i).filter(i => out.tracks[i].kind !== 'EMPTY' && !out.tracks[i].mute);
  const roles = new Set(active.map(i => roleOf(out.tracks[i])));
  for (const i of active) {
    const t = out.tracks[i]; let role = roleOf(t);
    if (role === 'harmony' && !roles.has('lead') && !roles.has('texture')) role = 'lead'; // nur Melodien: eine davon führt
    const plays = s => s.roles.includes(role) || (s.name === 'Intro' && roles.size === 1); // einzige Rolle: immer
    t.holes = []; t.gains = []; t.eqs = []; t.fxr = []; t.fadeIn = 0; t.fadeOut = 0;
    if (t.kind === 'AUDIO' && t.clips?.length) { // Spur mit Clips: so lassen, nur hinter das Intro
      const d = F(4) - Math.min(t.start, ...t.clips.map(c => c.start)); t.start += d; t.clips.forEach(c => { c.start += d; }); continue;
    }
    if (t.kind === 'AUDIO') {
      const L = loopLen(i);
      if (L > F(8)) { t.start = F(4); t.repeat = 1; continue; } // lange Aufnahme: am Stück ab Strophe 1
      t.start = 0; t.repeat = Math.max(1, Math.ceil(F(total) / Math.max(1, L)));
    } else { t.startBar = 0; t.bars = total; }
    for (const s of plan) if (!plays(s)) t.holes.push([F(s.from), F(s.to)]);
    if (role === 'lead' || role === 'harmony') for (const s of plan) if (s.name === 'Refrain') t.gains.push([F(s.from), F(s.to), 1.26]); // Refrain etwas lauter
    if (plays(plan[0])) t.fadeIn = F(2);
    if (plays(plan[plan.length - 1])) t.fadeOut = F(4);
    if (t.kind === 'AUDIO') { // Loop über das Songende hinaus kappen
      const over = t.repeat * Math.max(1, loopLen(i)) - F(total); if (over > 0) t.holes.push([F(total), F(total) + over]);
      if (t.fadeOut) t.fadeOut += Math.max(0, over); // Ausblenden endet am Songende
    }
  }
  return { song: out, plan, bars: total };
}
