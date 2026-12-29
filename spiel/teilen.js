// Öffnet das Teilen-Menü des Handys. Wo es fehlt, etwa in eingebauten Browsern, wird der Link kopiert oder zum Kopieren angezeigt.
async function teilen(text, url, meldung) {
  meldung.textContent = '';
  if (navigator.share) try { return await navigator.share({ text, url }) } catch (e) { if (e.name === 'AbortError') return }
  try { await navigator.clipboard.writeText(text + ' ' + url); meldung.textContent = 'Kopiert. Jetzt in eine Nachricht einfügen.' }
  catch {
    const f = document.createElement('input');
    f.readOnly = true; f.value = url; f.setAttribute('aria-label', 'Link zum Kopieren');
    meldung.textContent = 'Diesen Link markieren und kopieren:';
    meldung.append(f); f.focus(); f.select();
  }
}
const einladen = {
  gast: (basis, r, m) => teilen('Einladung zu unserem Silvester-Spieleabend: Du spielst in unserer Runde mit. Link öffnen, Namen eintragen, fertig:', basis + '#r=' + r, m),
  freunde: (basis, m) => teilen('Spieltipp für euren Silvesterabend: Damit spielt ihr unter euch. Link öffnen und auf „Runde einrichten“ tippen:', basis + 'start.php', m)
};
