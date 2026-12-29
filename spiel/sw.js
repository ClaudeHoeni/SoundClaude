// Meldet dem Master-Handy, dass im Warteraum jemand dazugekommen ist, auch wenn es gerade in einer anderen App ist.
// Der Anstoß vom Server ist leer. Die Namen holt sich das Handy selbst, so gehen sie an keinen fremden Dienst.
const link = async () => (await (await caches.open('warteraum')).match('link'))?.text();
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil(clients.claim()));
self.addEventListener('push', e => e.waitUntil((async () => {
  const offen = await clients.matchAll({ type: 'window', includeUncontrolled: true });
  if (offen.some(c => c.focused)) return; // Dann zeigt es die Seite selbst.
  let wer = [];
  try {
    const m = new URLSearchParams(new URL(await link()).hash.slice(1)).get('m');
    wer = (await (await fetch('api.php', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ do: 'info', m }) })).json()).phones || [];
  } catch {}
  await registration.showNotification('Neu im Warteraum', { body: wer.length ? `Gerade da: ${wer.join(', ')}. Antippen, um zurückzukommen.` : 'Jemand ist dazugekommen. Antippen, um zurückzukommen.', tag: 'warteraum', renotify: true, vibrate: [200, 100, 200], lang: 'de' });
})()));
self.addEventListener('notificationclick', e => { e.notification.close(); e.waitUntil((async () => {
  const ziel = await link(), offen = await clients.matchAll({ type: 'window', includeUncontrolled: true });
  const c = offen.find(c => c.url === ziel) || offen.find(c => c.url.includes('#m='));
  return c ? c.focus() : clients.openWindow(ziel || './');
})()); });
