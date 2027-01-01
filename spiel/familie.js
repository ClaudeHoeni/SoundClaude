// Familienrunden, zu denen dieses Gerät gehört. Je Eintrag: f = Kennung, k = Schlüssel dieses Geräts, n = Name der Gruppe.
const FAM = (() => {
  const ORT = 'silvester-familien';
  const lies = () => { try { return JSON.parse(localStorage.getItem(ORT)).filter(x => /^[0-9a-f]{8}$/.test(x.f) && /^[0-9a-f]{32}$/.test(x.k)) } catch { return [] } };
  // Die Benachrichtigung (sw.js) kommt nicht an localStorage, darum liegt dort eine Kopie.
  const schreib = L => { try { localStorage.setItem(ORT, JSON.stringify(L)) } catch {} self.caches?.open('warteraum').then(c => c.put('familien', new Response(JSON.stringify(L)))).catch(() => {}) };
  const merke = x => schreib([...lies().filter(y => y.f !== x.f), x]);
  const vergiss = f => schreib(lies().filter(x => x.f !== f));
  const frag = async (x, o) => {
    const q = await fetch('familie.php', { method: 'POST', signal: AbortSignal.timeout?.(20000), headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ f: x.f, k: x.k, ...o }) });
    const d = await q.json();
    if ((q.status === 403 || q.status === 404) && o.do === 'stand') vergiss(x.f);
    if (!q.ok) throw Object.assign(Error(d.error), { code: q.status });
    return d;
  };
  // Der Name aus der Familienrunde gilt gleich im Spiel, niemand muss ihn noch einmal eintippen.
  // Einladung an einen Spieltisch (tisch.html): tisch:<Kennung>:<Spiel> statt des Codes einer Runde.
  const BRETT = { stall: 'Ab in den Stall!', reihe: 'Rummeln', paar: 'Pärchen finden' };
  const brett = r => BRETT[/^tisch:[0-9a-f]{16}:(\w+)$/.exec(r)?.[1]];
  const antisch = (x, t, name) => { location.href = `tisch.html#t=${t}&zur=${encodeURIComponent('f=' + x.f)}&n=${encodeURIComponent(name)}` };
  const spieltisch = async (x, spiel, name) => {
    let g = localStorage.getItem('tisch-geraet');
    if (!/^[0-9a-f]{32}$/.test(g || '')) { g = [...crypto.getRandomValues(new Uint8Array(16))].map(y => y.toString(16).padStart(2, '0')).join(''); localStorage.setItem('tisch-geraet', g) }
    const q = await fetch('tisch.php', { method: 'POST', signal: AbortSignal.timeout?.(8000), headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'neu', spiel, g }) }), { t, fehler } = await q.json();
    if (!t) throw Object.assign(Error(fehler), { code: q.status });
    await frag(x, { do: 'tisch', t, spiel });
    antisch(x, t, name);
  };
  const folgen = (x, r, name) => brett(r) ? antisch(x, r.split(':')[1], name) : spiele('r', r, name);
  const spiele = (art, link, name, fam) => {
    const ort = 'silvester-' + (art === 'm' ? 'master' : 'gast') + '-' + link.slice(0, 8);
    try { if (!localStorage.getItem(ort)) localStorage.setItem(ort, JSON.stringify(art === 'm' ? { onl: { ich: name, fam } } : { me: name })) } catch {}
    location.href = './#' + art + '=' + link + (art === 'm' ? '&art=online' : '');
  };
  const KANN = 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
  const melden = async x => {
    if (await Notification.requestPermission() !== 'granted') return false;
    const w = await navigator.serviceWorker.register('sw.js');
    await navigator.serviceWorker.ready;
    const { k } = await frag(x, { do: 'push' }), b = Uint8Array.from(atob(k.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0)), o = { userVisibleOnly: true, applicationServerKey: b };
    let a;
    try { a = await w.pushManager.subscribe(o) } catch { await (await w.pushManager.getSubscription())?.unsubscribe(); a = await w.pushManager.subscribe(o) }
    await frag(x, { do: 'push', ziel: a.endpoint, probe: true });
    return true;
  };
  const esc = s => String(s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';');
  // Kasten für start.php: offene Einladungen zuerst, sonst der Weg in die Gruppe.
  const kasten = async (el, oben) => {
    const ruf = D => oben.innerHTML = D.map(({ x, d }) => { const e = d?.einl.filter(e => !e.selbst).at(-1); return e ? `<button class="karte" data-r="${esc(e.r)}" data-f="${esc(x.f)}" data-n="${esc(d.m[d.ich])}"><strong>${esc(e.w)} lädt dich ${brett(e.r) ? `zu „${brett(e.r)}“ ` : ''}ein</strong><span>Familienrunde „${esc(x.n)}“</span><b>Mitspielen</b></button>` : '' }).join('');
    const malen = D => { ruf(D); el.innerHTML = '<h2>Familienrunde</h2>' + (D.length ? '<div class="two">' + D.map(({ x, d }) =>
        `<a class="karte" href="familie.html#f=${x.f}"><strong>${esc(x.n)}</strong><span>${d ? esc(Object.values(d.m).join(', ')) : 'Eure Familienrunde'}</span><b>${d?.tage[0] && !d.tage[0].z && d.tage[0].ich == null ? 'Frage des Tages beantworten' : 'Öffnen'}</b></a>`).join('') + '</div>' : '<div class="two"><a class="karte" href="familie.html"><strong>Einmal anlegen, immer einladen</strong><span>Trag deine Familie oder Freunde einmal ein. Danach lädst du alle mit einem Tipp ein, ohne Link.</span><b>Familienrunde anlegen</b></a></div>') };
    const hol = async () => { if (document.hidden) return; const D = await Promise.all(lies().map(async x => ({ x, d: await frag(x, { do: 'stand' }).catch(() => null) }))); malen(D.filter(({ x }) => lies().some(y => y.f === x.f))) };
    malen(lies().map(x => ({ x })));
    oben.addEventListener('click', e => { const b = e.target.closest('[data-r]'); if (b) folgen({ f: b.dataset.f }, b.dataset.r, b.dataset.n) });
    if (lies().length) { hol(); setInterval(hol, 15000); document.addEventListener('visibilitychange', hol) }
  };
  return { lies, merke, vergiss, frag, spiele, spieltisch, folgen, brett, BRETT, melden, kasten, KANN, esc };
})();
