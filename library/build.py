"""Baut die erste Ausgabe der SoundClaude-Bibliothek nach out/<Kategorie>/*.mp3 und out/QUELLEN.txt.

Quellen: sources.json (geprüfte CC0-/Public-Domain-Sammlungen) + selbst erzeugte Sounds (Eigenproduktion, CC0).
Läuft in GitHub Actions (braucht git, ffmpeg, numpy, scipy). Aufruf: python library/build.py
"""
import io, json, pathlib, re, subprocess, sys, urllib.request, zipfile
import numpy as np
from scipy.signal import butter, lfilter

R = 44100
HERE = pathlib.Path(__file__).parent
OUT = pathlib.Path('out')
WORK = pathlib.Path('work')
credits = []  # (Datei, Lizenz/Quelle)


def run(*a, **k):
    return subprocess.run(a, check=True, capture_output=True, **k)


def safe(name):
    return re.sub(r'[\\/:*?"<>|]', '_', name.replace('#', 'is')).strip()


def to_mp3(src, cat, label, lic, maxsec=12):
    """Datei kürzen, weich ausblenden, als MP3 ablegen."""
    dst = OUT / cat / (safe(label) + '.mp3')
    if dst.exists():
        return
    dst.parent.mkdir(parents=True, exist_ok=True)
    af = f'atrim=0:{maxsec},afade=t=out:st={maxsec - 0.3}:d=0.3,aformat=channel_layouts=stereo'
    run('ffmpeg', '-y', '-loglevel', 'error', '-i', str(src), '-af', af, '-ar', str(R), '-b:a', '192k', str(dst))
    credits.append((f'{cat}/{dst.name}', lic))


def decode(path):
    """Beliebige Datei -> Mono-float32 mit R Hz."""
    raw = run('ffmpeg', '-loglevel', 'error', '-i', str(path), '-f', 'f32le', '-ac', '1', '-ar', str(R), '-').stdout
    return np.frombuffer(raw, dtype=np.float32).copy()


def write(arr, cat, label, lic='Eigenproduktion SoundClaude – CC0 1.0 (frei verwendbar)'):
    """Erzeugten Klang (mono oder [n,2]) normalisieren und als MP3 ablegen."""
    a = np.asarray(arr, dtype=np.float32)
    assert np.isfinite(a).all(), label
    a = a / max(1e-9, np.abs(a).max()) * 0.89
    tmp = WORK / 'tmp.wav'
    ch = 1 if a.ndim == 1 else 2
    import wave
    with wave.open(str(tmp), 'wb') as w:
        w.setnchannels(ch); w.setsampwidth(2); w.setframerate(R)
        w.writeframes((a * 32767).astype('<i2').tobytes())
    to_mp3(tmp, cat, label, lic, maxsec=len(a) / R + 1)


# ---------- 1. Git-Quellen ----------
def git_sources(cfg):
    kits = {}
    for src in cfg['git']:
        d = WORK / pathlib.Path(src['repo']).name
        if not d.exists():
            run('git', 'clone', '-q', '--depth', '1', '--filter=blob:none', '--sparse', src['repo'], str(d))
        dirs = sorted({p['dir'] for p in src['picks']})
        run('git', '-C', str(d), 'sparse-checkout', 'set', '--no-cone', *[f'/{x}/' for x in dirs])
        for p in src['picks']:
            base = d / p['dir']
            files = sorted(f for f in base.rglob('*') if f.is_file() and re.fullmatch(p['match'], f.relative_to(base).as_posix()))
            if not files:
                print('WARNUNG: nichts gefunden für', p['dir'], p['match'], file=sys.stderr)
            for n, f in enumerate(files[:p['max']]):
                m = re.fullmatch(p['match'], f.relative_to(base).as_posix())
                label = p['label'].replace('{1}', m.group(m.lastindex) if m.lastindex else '')
                if '{1}' not in p['label']:
                    label += f' {n + 1}'
                to_mp3(f, p['cat'], label, src['license'])
            if 'drum-machines' in src['repo']:
                kits[p['dir']] = {f.stem: f for f in files}
    return kits


# ---------- 2. Kenney (Download-Link steht auf der Paketseite) ----------
def kenney(cfg):
    for k in cfg['kenney']:
        try:
            html = urllib.request.urlopen(urllib.request.Request(k['page'], headers={'User-Agent': 'Mozilla/5.0'}), timeout=60).read().decode('utf-8', 'replace')
            url = re.search(r'href="([^"]+\.zip)"', html).group(1)
            if url.startswith('/'):
                url = 'https://kenney.nl' + url
            z = zipfile.ZipFile(io.BytesIO(urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'}), timeout=120).read()))
            for name in sorted(z.namelist()):
                if name.lower().endswith('.ogg'):
                    f = WORK / 'k.ogg'
                    f.write_bytes(z.read(name))
                    stem = pathlib.Path(name).stem.replace('_', ' ')
                    to_mp3(f, k['cat'], f"{k['prefix']} {stem}", k['license'])
        except Exception as e:  # eine fehlende Quelle soll den Rest nicht verhindern
            print('WARNUNG Kenney', k['page'], e, file=sys.stderr)


# ---------- SFX Free (CC0, Aufnahmen von Freesound): Themen-Seiten durchgehen, MP3 unter /audio/fs-<id> ----------
def sfxfree(cfg):
    import time
    sf = cfg.get('sfxfree')
    if not sf:
        return
    seen = set()
    get = lambda u: urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'Mozilla/5.0 SoundClaude-Bibliothek'}), timeout=60).read()
    for p in sf['pages']:
        try:
            got, page = 0, 1
            while got < p['max'] and page <= 5:
                html = get(p['url'] + (f'?page={page}' if page > 1 else '')).decode('utf-8', 'replace')
                found = list(dict.fromkeys(re.findall(r'/sound/fs-(\d+)-([a-z0-9-]+)', html)))
                if not found:
                    break
                for sid, slug in found:
                    if got >= p['max']:
                        break
                    if sid in seen:
                        continue
                    seen.add(sid)
                    f = WORK / 'sf.mp3'
                    f.write_bytes(get(f'https://sfxfree.com/audio/fs-{sid}'))
                    to_mp3(f, p['cat'], slug.replace('-', ' ').capitalize(), sf['license'].replace('{id}', sid), 30)
                    got += 1
                    time.sleep(0.3)  # Server schonen
                page += 1
        except Exception as e:
            print('WARNUNG SFX Free', p['url'], e, file=sys.stderr)


# ---------- 3. ZIP-Pakete (Audio Tools: Ordner OneShots, Loops, Fx_Wet) ----------
def zips(cfg):
    for z in cfg.get('zips', []):
        try:
            path = WORK / (z['prefix'] + '.zip')
            if not path.exists():
                req = urllib.request.Request(z['url'], headers={'User-Agent': 'Mozilla/5.0'})
                with urllib.request.urlopen(req, timeout=600) as r, path.open('wb') as f:
                    while chunk := r.read(1 << 20):
                        f.write(chunk)
            with zipfile.ZipFile(path) as zf:
                for name in sorted(zf.namelist()):
                    if not name.lower().endswith('.wav'):
                        continue
                    low = name.lower()
                    stem = pathlib.Path(name).stem.replace('_', ' ')
                    if 'fx_wet' in low or 'fx wet' in low:
                        cat, maxsec, label = ('Ambient' if 'murmur' in low else 'Loops'), 30, f"{z['prefix']} {stem} (Effekt)"
                    elif '/loops/' in low or low.startswith('loops/'):
                        cat, maxsec, label = 'Loops', 30, f"{z['prefix']} {stem}"
                    elif 'demo' in low:
                        continue  # Website-Demos sind keine Bausteine
                    else:
                        cat, maxsec, label = z['oneshots'], 12, f"{z['prefix']} {stem}"
                    f = WORK / 'z.wav'
                    f.write_bytes(zf.read(name))
                    to_mp3(f, cat, label, z['license'], maxsec)
            path.unlink()  # Platz sparen
        except Exception as e:  # eine fehlende Quelle soll den Rest nicht verhindern
            print('WARNUNG ZIP', z['url'], e, file=sys.stderr)


# ---------- 4. Eigenproduktion ----------
rng = np.random.default_rng(7)
t_ = lambda sec: np.arange(int(sec * R)) / R
def lp(x, f):
    """Tiefpass; f fest (Butterworth) oder als Verlauf je Sample (einfacher 2-facher Ein-Pol-Filter)."""
    if np.ndim(f) == 0:
        return lfilter(*butter(2, f / (R / 2), 'low'), x)
    a = 1 - np.exp(-2 * np.pi * np.asarray(f) / R)
    y = np.empty(len(x)); s1 = s2 = 0.0
    for i in range(len(x)):
        s1 += a[i] * (x[i] - s1); s2 += a[i] * (s1 - s2); y[i] = s2
    return y
hp = lambda x, f: lfilter(*butter(2, f / (R / 2), 'high'), x)
bp = lambda x, lo, hi: lfilter(*butter(2, [lo / (R / 2), hi / (R / 2)], 'band'), x)
noise = lambda sec: rng.standard_normal(int(sec * R))
saw = lambda f, t: 2 * ((f * t) % 1) - 1
note = lambda n: 440 * 2 ** ((n - 69) / 12)  # MIDI-Nummer -> Hz
fade = lambda x, a=0.02, b=0.3: x * np.minimum(1, np.minimum(np.arange(len(x)) / (a * R + 1), (len(x) - np.arange(len(x))) / (b * R + 1)))
stereo = lambda l, r: np.stack([l, r], axis=1)


def pink(sec):
    w = np.fft.rfft(noise(sec)); f = np.arange(len(w)); f[0] = 1
    return np.fft.irfft(w / np.sqrt(f), int(sec * R))


def synth_bass(n, sec=1.5):
    t = t_(sec); f = note(n)
    x = saw(f, t) + 0.5 * np.sin(2 * np.pi * f / 2 * t)
    return fade(lp(x, 300 + 1500 * np.exp(-t * 6)) * np.exp(-t * 1.5), 0.005, 0.1)


def pluck(n, sec=0.6):
    t = t_(sec); f = note(n)
    return fade(lp(saw(f, t) + saw(f * 1.005, t), 800 + 4000 * np.exp(-t * 12)) * np.exp(-t * 6), 0.002, 0.05)


def pad(ns, sec=8):
    t = t_(sec); x = sum(saw(note(n) * d, t) for n in ns for d in (0.995, 1, 1.006))
    env = np.minimum(1, t / 1.5) * np.minimum(1, (sec - t) / 2)
    return lp(x, 1200) * env


def generated(kits):
    # Electronic
    for n, name in ((28, 'E1'), (31, 'G1'), (33, 'A1'), (36, 'C2'), (40, 'E2')):
        write(synth_bass(n), 'Electronic', f'Synth-Bass {name}')
    for n, name in ((60, 'C4'), (64, 'E4'), (67, 'G4'), (72, 'C5')):
        write(pluck(n), 'Electronic', f'Synth-Pluck {name}')
    write(pad([48, 55, 60, 64]), 'Electronic', 'Synth-Fläche C-Dur')
    write(pad([45, 52, 57, 60]), 'Electronic', 'Synth-Fläche a-Moll')
    t = t_(10); write(fade(lp(saw(note(36), t) + saw(note(36) * 1.003, t) + saw(note(43), t), 400 + 300 * np.sin(2 * np.pi * 0.1 * t)), 1, 2), 'Electronic', 'Drone tief')
    t = t_(2); write(fade(np.sin(2 * np.pi * note(24) * t) * np.exp(-t * 1.2), 0.005, 0.2), 'Electronic', 'Sub-Bass C1')
    t = t_(1); write(fade(np.sign(np.sin(2 * np.pi * note(72) * t)) * 0.5 * (1 + 0.3 * np.sin(2 * np.pi * 6 * t)), 0.01, 0.2), 'Electronic', 'Lead Rechteck C5')

    # Ambient
    t = t_(20)
    space = sum(np.sin(2 * np.pi * f * t + 3 * np.sin(2 * np.pi * 0.07 * k * t)) for k, f in enumerate((55, 82.4, 110.3, 164.8, 220.6), 1))
    write(stereo(fade(space + 0.2 * lp(noise(20), 300), 3, 4), fade(space + 0.2 * lp(noise(20), 300), 3, 4)), 'Ambient', 'Weltraum')
    write(fade(pad([36, 43, 48, 51], 20), 3, 4), 'Ambient', 'Dunkle Atmosphäre')
    write(fade(pad([72, 76, 79, 83], 20) * (1 + 0.3 * np.sin(2 * np.pi * 0.25 * t)), 3, 4), 'Ambient', 'Helle Atmosphäre (Shimmer)')
    write(stereo(fade(bp(pink(20), 200, 1200) * (0.6 + 0.4 * np.sin(2 * np.pi * 0.05 * t)), 2, 3), fade(bp(pink(20), 200, 1200) * (0.6 + 0.4 * np.cos(2 * np.pi * 0.05 * t)), 2, 3)), 'Ambient', 'Ferne Stadt (Rauschen)')

    # Nature (synthetisch)
    rain = hp(pink(20), 800) * 0.4
    for _ in range(1500):  # einzelne Tropfen
        p = rng.integers(0, len(rain) - 2000); d = np.exp(-np.arange(2000) / 120) * rng.uniform(0.2, 1)
        rain[p:p + 2000] += d * np.sin(2 * np.pi * rng.uniform(1500, 4000) * np.arange(2000) / R)
    write(fade(rain, 2, 2), 'Nature', 'Regen')
    write(fade(hp(pink(20), 400) * 1.0 + lp(noise(20), 200) * 0.3, 2, 2), 'Nature', 'Starkregen')
    wind = bp(pink(20), 150, 900) * (0.5 + 0.5 * np.sin(2 * np.pi * 0.08 * t) ** 2 + 0.2 * np.sin(2 * np.pi * 0.23 * t))
    write(fade(wind, 2, 2), 'Nature', 'Wind')
    waves = lp(pink(20), 1500) * (0.15 + np.maximum(0, np.sin(2 * np.pi * t / 7)) ** 3)
    write(stereo(fade(waves, 2, 2), fade(np.roll(waves, 4000), 2, 2)), 'Nature', 'Meeresrauschen')
    brook = bp(noise(20), 800, 3000) * 0.3
    for _ in range(900):  # Blubbern
        p = rng.integers(0, len(brook) - 3000); k = np.arange(3000)
        brook[p:p + 3000] += 0.3 * np.sin(2 * np.pi * (rng.uniform(300, 900) + k * rng.uniform(0.05, 0.2)) * k / R) * np.exp(-k / 600)
    write(fade(brook, 2, 2), 'Nature', 'Bach')
    tt = t_(8); write(fade(lp(noise(8), 120) * np.exp(-tt * 0.6) * (1 + np.sin(2 * np.pi * 0.7 * tt)), 0.05, 2), 'Nature', 'Donner')

    # Cinematic
    tt = t_(6)
    write(fade(bp(noise(6), 300, 6000) * (tt / 6) ** 2 + 0.3 * np.sin(2 * np.pi * (100 + 400 * (tt / 6) ** 2) * tt) * tt / 6, 0.5, 0.05), 'Cinematic', 'Riser (Anstieg)')
    write(fade((bp(noise(6), 300, 6000) * (1 - tt / 6) ** 2), 0.02, 0.5), 'Cinematic', 'Downlifter (Abfall)')
    tt = t_(4); boom = np.sin(2 * np.pi * (40 + 60 * np.exp(-tt * 8)) * tt) * np.exp(-tt * 1.5) + lp(noise(4), 800) * np.exp(-tt * 6) * 0.5
    write(fade(boom, 0.001, 0.5), 'Cinematic', 'Impact (Einschlag)')
    braam = sum(saw(note(n) * d, tt) for n in (28, 40, 47) for d in (0.99, 1, 1.01))
    write(fade(lp(braam, 600 + 1500 * np.exp(-tt * 2)) * np.exp(-tt * 0.7), 0.01, 0.6), 'Cinematic', 'Hit (Braam)')
    tt = t_(1.5); write(fade(bp(noise(1.5), 400, 4000) * np.sin(np.pi * tt / 1.5) ** 2, 0.01, 0.05), 'Cinematic', 'Whoosh')
    tt = t_(15); tens = sum(np.sin(2 * np.pi * f * tt) for f in (110, 116.5, 164.8)) * (0.7 + 0.3 * np.sin(2 * np.pi * 7 * tt))
    write(fade(tens * np.minimum(1, tt / 5), 1, 2), 'Cinematic', 'Spannung')
    tt = t_(3); write(fade(hp(noise(3), 3000) * np.exp(-(3 - tt) * 2.5), 0.1, 0.01), 'Cinematic', 'Übergang (Rückwärts-Becken)')
    tt = t_(2); write(fade(np.sin(2 * np.pi * (60 * np.exp(-tt * 3) + 30) * tt) * np.exp(-tt * 2) + 0.4 * hp(noise(2), 2000) * np.exp(-tt * 10), 0.001, 0.3), 'Cinematic', 'Schlag tief')

    # Loops aus den Drum-Computer-Samples (Muster wie im SoundClaude-Raster)
    patterns = {
        'Rock': {'kick': 'x.......x.x.....', 'snare': '....x.......x...', 'hh': 'x.x.x.x.x.x.x.x.'},
        'Pop': {'kick': 'x...x...x...x...', 'snare': '....x.......x...', 'hh': '..x...x...x...x.'},
        'Hip-Hop': {'kick': 'x......x..x.....', 'snare': '....x.......x...', 'hh': 'x.x.x.x.x.x.x.x.'},
        'Reggae': {'kick': '........x.......', 'snare': '........x.......', 'hh': 'x.x.x.x.x.x.x.x.'},
    }
    names = {'808-mini': {'kick': 'kick', 'snare': 'snare-1', 'hh': 'hhclosed-1'}, 'LM-2': {'kick': 'kick', 'snare': 'snare-m', 'hh': 'hhclosed'}}
    for kit, files in kits.items():
        if kit not in names:
            continue
        smp = {}
        for role, stem in names[kit].items():
            f = files.get(stem) or next((v for k, v in files.items() if k.startswith(stem.split('-')[0])), None)
            if f:
                smp[role] = decode(f)
        if len(smp) < 3:
            print('WARNUNG: Kit unvollständig', kit, file=sys.stderr); continue
        for style, pat in patterns.items():
            for bpm in (90, 120):
                step = int(R * 60 / bpm / 4); out = np.zeros(step * 16 * 4 + R)
                for bar in range(4):
                    for role, row in pat.items():
                        for k, c in enumerate(row):
                            if c == 'x':
                                p = (bar * 16 + k) * step; s = smp[role][:R]
                                out[p:p + len(s)] += s
                write(out[:step * 64], 'Loops', f'Beat {style} {bpm} BPM ({kit.replace("-mini", "")})')
    for bpm in (90, 120):  # Melodie- und Bass-Loops (Pentatonik)
        step = int(R * 60 / bpm / 4); out = np.zeros(step * 64 + R)
        for k, n in enumerate([60, 64, 67, 72, 67, 64, 62, 67] * 4):
            p = k * step * 2; s = pluck(n, 0.5); out[p:p + len(s)] += s
        write(out[:step * 64], 'Loops', f'Melodie Arpeggio {bpm} BPM')
        out = np.zeros(step * 64 + R)
        for k, n in enumerate([36, 36, 43, 36, 45, 43, 40, 43] * 4):
            p = k * step * 2; s = synth_bass(n, 0.4); out[p:p + len(s)] += s
        write(out[:step * 64], 'Loops', f'Bass-Linie {bpm} BPM')


def main():
    cfg = json.loads((HERE / 'sources.json').read_text())
    WORK.mkdir(exist_ok=True); OUT.mkdir(exist_ok=True)
    kits = git_sources(cfg)
    kenney(cfg)
    zips(cfg)
    sfxfree(cfg)
    generated(kits)
    lines = ['SoundClaude-Bibliothek – Herkunft und Lizenzen', '', 'Alle Sounds: CC0 oder Public Domain (frei verwendbar, auch kommerziell, ohne Namensnennung).', '']
    lines += [f'{f}\t{lic}' for f, lic in sorted(credits)]
    (OUT / 'QUELLEN.txt').write_text('\n'.join(lines) + '\n', encoding='utf-8')
    by = {}
    for f, _ in credits:
        by[f.split('/')[0]] = by.get(f.split('/')[0], 0) + 1
    print('Fertig:', len(credits), 'Sounds', by)


if __name__ == '__main__':
    main()
