// Meldet sich, wenn im Warteraum jemand dazukommt, jemand schreibt oder antwortet, auch wenn das Handy gerade in einer anderen App ist.
// Der Anstoß vom Server ist leer. Was los ist, holt sich das Handy selbst, so gehen Namen und Texte an keinen fremden Dienst.
// Ein Handy kann in mehreren Spielen stecken. Gefragt wird darum bei allen, gemeldet wird je Spiel, was seit dem letzten Mal passiert ist.
const lies = async was => { try { return await (await (await caches.open('warteraum')).match(was)).json() } catch { return null } };
const seiten = async () => (await clients.matchAll({ type: 'window', includeUncontrolled: true })).filter(c => !c.url.includes('start.php'));
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil(clients.claim()));
self.addEventListener('push', e => e.waitUntil((async () => {
  const offen = (await seiten()).filter(c => c.focused).map(c => new URL(c.url).hash), gesehen = await lies('gesehen') || {};
  const spiele = await lies('spiele') || [];
  const familien = await lies('familien') || [];
  let fehler = !spiele.length && !familien.length;
  const alle = (await Promise.all(spiele.map(async ({ h, n }) => {
    try {
      const d = await (await fetch('api.php', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'info', [h[1]]: h.slice(3), name: n }) })).json(), x = d.chat?.[0];
      if (x && x.z >= (d.neu?.[2] || 0)) return { h, titel: /^Ich mache Pause, /.test(x.t) ? `${x.n} macht Pause` : `${x.n} schreibt`, text: x.t, z: x.z, jetzt: d.jetzt };
      return d.neu ? { h, titel: d.neu[0], text: d.neu[1], z: d.neu[2], jetzt: d.jetzt } : null;
    } catch { fehler = true; return null }
  }).concat(familien.map(async x => {
    try {
      const d = await (await fetch('familie.php', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'info', f: x.f, k: x.k }) })).json();
      return d.neu ? { h: 'familie.html#f=' + x.f, titel: d.neu[0], text: d.neu[1], z: d.neu[2], jetzt: d.jetzt } : null;
    } catch { fehler = true; return null }
  })))).filter(Boolean);
  // Das Spiel, das gerade offen ist, zeigt es selbst.
  let zeigen = alle.filter(x => x.z > (gesehen[x.h] ?? x.jetzt - 180) && !offen.includes(x.h));
  for (const x of alle) gesehen[x.h] = Math.max(gesehen[x.h] || 0, x.z);
  await (await caches.open('warteraum')).put('gesehen', new Response(JSON.stringify(gesehen)));
  if (!zeigen.length) {
    if (offen.length) return;
    // Nichts Neues: Altes nicht noch einmal melden. Der Browser verlangt trotzdem eine Meldung, sie ist stumm und gleich wieder weg.
    if (!fehler) {
      await registration.showNotification('Spieleabend', { tag: 'still', silent: true });
      return (await registration.getNotifications({ tag: 'still' })).forEach(n => n.close());
    }
    zeigen = [{ titel: 'Spieleabend', text: 'Es gibt etwas Neues.' }];
  }
  for (const x of zeigen) await registration.showNotification(x.titel, { body: x.text, tag: 'spiel' + (x.h || ''), data: x.h, renotify: true, vibrate: [200, 100, 200], lang: 'de' });
})()));
self.addEventListener('notificationclick', e => { e.notification.close(); e.waitUntil((async () => {
  const h = e.notification.data, alle = await seiten(), fam = h?.startsWith('familie.html'), hier = x => x.url.includes('familie.html');
  // Die Familienrunde hat eine eigene Seite, ein laufendes Spiel bleibt daneben offen.
  const L = alle.filter(x => hier(x) === !!fam), c = L.find(c => c.url.endsWith(h)) || L[0];
  if (!c) return clients.openWindow('./' + (h || ''));
  if (h) c.postMessage({ geh: h }); // Die Seite wechselt selbst, damit das Spiel, das dort offen ist, für die anderen weiterläuft.
  return c.focus();
})()); });
