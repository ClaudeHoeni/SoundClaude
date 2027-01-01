// Welche Online-Spiele auf diesem Handy gerade laufen. Die Liste liegt nur im Browser, kein anderes Handy und kein Server bekommt sie zu sehen.
// Je Eintrag: h = Link der Runde (#m= als Spielmacher, #r= als Gast), n = eigener Name darin, d = letzter bekannter Stand.
const SPIELE = (() => {
  const ORT = 'silvester-spiele';
  const lies = () => { try { return JSON.parse(localStorage.getItem(ORT)).filter(x => /^#[mr]=[0-9a-f-]+$/.test(x.h)) } catch { return [] } };
  // Die Benachrichtigung (sw.js) kommt nicht an localStorage, darum liegt dort eine Kopie.
  const kopie = (was, x) => self.caches?.open('warteraum').then(c => c.put(was, new Response(JSON.stringify(x)))).catch(() => {});
  const schreib = L => { try { localStorage.setItem(ORT, JSON.stringify(L)) } catch {} kopie('spiele', L.map(({ h, n }) => ({ h, n }))) };
  const merke = (h, n) => { const L = lies(), x = L.find(x => x.h === h); if (x?.n === n) return; schreib([...L.filter(y => y.h !== h), { ...x, h, n }].slice(-20)) };
  const vergiss = h => { const L = lies(); if (L.some(x => x.h === h)) schreib(L.filter(x => x.h !== h)) };
  const und = L => L.length > 1 ? L.slice(0, -1).join(', ') + ' und ' + L.at(-1) : L[0] || '';
  const stand = ({ h, n, d }) => {
    if (!d) return { mit: '', text: 'Antippen zum Öffnen', dran: false };
    const m = h[1] === 'm', andere = (d.wer || []).filter(x => x !== n), mit = andere.length ? 'Mit ' + und(andere) : 'Noch ohne Mitspieler', A = (text, dran = false) => ({ mit, text, dran });
    if (d.raum) return m ? A(andere.length ? 'Warteraum, du kannst starten' : 'Warteraum', !!andere.length) : A('Warteraum, es geht bald los');
    if (d.view === 'tsieg') return A('Fertig, Ergebnis ansehen');
    const f = d.r ? `Frage ${d.r} von ${d.von}. ` : '';
    if (!d.fern) return A(f + (m ? 'Angehalten, tippe zum Weiterspielen' : 'Macht gerade Pause'), m);
    if (d.offen) return d.wahl === n ? A(f + 'Du darfst das nächste Spiel aussuchen', true) : m ? A(f + 'Die nächste Frage wartet auf dich', true) : A(f + 'Die Lösung ist da');
    if (d.dran) return A(f + (d.dran === n ? 'Du bist dran' : d.dran + ' ist dran'), d.dran === n);
    if (!d.da.includes(n)) return A(f + 'Du bist dran', true);
    const fehlt = (d.wer || []).filter(x => !d.da.includes(x));
    return fehlt.length ? A(f + 'Wartet auf ' + und(fehlt)) : A(f + 'Alle haben geantwortet', m);
  };
  // Fragt bei jeder Runde nach und streicht, was zu Ende ist.
  const frage = async () => {
    const N = await Promise.all(lies().map(async x => {
      try {
        const q = await fetch('api.php', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'blick', [x.h[1]]: x.h.slice(3), name: x.n }) });
        if (q.status === 403) return [x.h, null];
        if (!q.ok) return null;
        const d = await q.json();
        return [x.h, d.raum || d.r || d.fern || d.view === 'tsieg' ? d : null];
      } catch { return null }
    }));
    const E = new Map(N.filter(Boolean)), L = lies();
    if (E.size) schreib(L.filter(x => !E.has(x.h) || E.get(x.h)).map(x => E.has(x.h) ? { ...x, d: E.get(x.h) } : x));
    return lies();
  };
  const gesehen = async (h, z) => { try { const c = await caches.open('warteraum'), G = await (await c.match('gesehen'))?.json() || {}; G[h] = Math.max(G[h] || 0, z); await c.put('gesehen', new Response(JSON.stringify(G))) } catch {} };
  return { lies, merke, vergiss, frage, stand, gesehen };
})();
