// Meldet sich, wenn im Warteraum jemand dazukommt, jemand schreibt oder auf eine Antwort gewartet wird, auch wenn das Handy gerade in einer anderen App ist.
// Der Anstoß vom Server ist leer. Was los ist, holt sich das Handy selbst, so gehen Namen und Texte an keinen fremden Dienst.
const link = async () => (await (await caches.open('warteraum')).match('link'))?.text();
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil(clients.claim()));
self.addEventListener('push', e => e.waitUntil((async () => {
  const offen = await clients.matchAll({ type: 'window', includeUncontrolled: true });
  if (offen.some(c => c.focused)) return; // Dann zeigt es die Seite selbst.
  let titel = 'Spieleabend', text = 'Es gibt etwas Neues.';
  try {
    const p = new URLSearchParams(new URL(await link()).hash.slice(1)), m = p.get('m');
    const d = await (await fetch('api.php', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'info', ...(m ? { m } : { r: p.get('r') }) }) })).json(), x = d.chat?.[0];
    if (x && Date.now() / 1000 - x.z < 45) { titel = `${x.n} schreibt`; text = x.t; }
    else if (d.raum && d.phones?.length) { titel = 'Neu im Warteraum'; text = `Gerade da: ${d.phones.join(', ')}. Antippen, um zurückzukommen.`; }
  } catch {}
  await registration.showNotification(titel, { body: text, tag: 'spieleabend', renotify: true, vibrate: [200, 100, 200], lang: 'de' });
})()));
self.addEventListener('notificationclick', e => { e.notification.close(); e.waitUntil((async () => {
  const ziel = await link(), offen = await clients.matchAll({ type: 'window', includeUncontrolled: true });
  const c = offen.find(c => c.url === ziel);
  return c ? c.focus() : clients.openWindow(ziel || './');
})()); });
