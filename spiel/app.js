// Installieren als App. Android und Laptop fragen über den Browser nach, sonst steht da, wie es von Hand geht.
// In der installierten App selbst ist der Kasten ausgeblendet.
let appFrage = null;
addEventListener('beforeinstallprompt', e => { e.preventDefault(); appFrage = e });
document.head.insertAdjacentHTML('beforeend', '<style>@media(display-mode:standalone){.alsapp{display:none}}</style>');
const alsApp = '<section class="turn alsapp"><h2>Als App aufs Handy</h2><p>Mit eigenem Symbol auf dem Startbildschirm, ohne Adresszeile. Kostenlos, ohne Play Store.</p><p><button class="line" data-app>App installieren</button></p><p role="status"></p></section>';
document.addEventListener('click', async e => {
  const k = e.target.closest('[data-app]');
  if (!k) return;
  const sag = t => k.closest('section').querySelector('[role=status]').textContent = t;
  if (appFrage) {
    const f = appFrage;
    appFrage = null; // Chrome lässt jede Anfrage nur einmal zu.
    f.prompt();
    return sag((await f.userChoice).outcome === 'accepted' ? 'Die App wird installiert. Gleich liegt „Spieleabend“ bei deinen Apps.' : 'Nicht installiert. Du kannst hier weiterspielen wie bisher.');
  }
  const iphone = /iPhone|iPad/.test(navigator.userAgent) || /Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1;
  sag(iphone ? 'Tippe im Browser auf „Teilen“ und dann auf „Zum Home-Bildschirm“.' : 'Öffne das Menü deines Browsers und tippe auf „App installieren“ oder „Zum Startbildschirm“. Fehlt beides, ist die App vielleicht schon da, oder du öffnest diese Seite in Chrome.');
});
