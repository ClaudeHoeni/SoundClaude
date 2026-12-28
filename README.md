# Silvester-Spieleabend

Liegt unter https://musik.3dib.de/silvester/. Unabhängig von SoundClaude, dieser Zweig wird nicht mit `main` zusammengeführt.

- **Aktualisieren:** Dateien in `spiel/` ändern und pushen.
- **Runden:** Jede Gruppe richtet unter `start.php` ihre eigene Runde ein. Höchstens 200, nach 14 Tagen ohne Nutzung wird eine Runde beim nächsten Einrichten gelöscht.
- **Version:** Nummer und Änderungsliste stehen in `spiel/index.html` (`STAND`). Zu jeder Version gehört ein Tag `silvester-x.y.z`.
- **Zurück zu einem früheren Stand:** `git checkout silvester-1.5.0 -- spiel`, committen, pushen. Vor 1.6.0 kennt das Spiel nur die allererste Runde, Links weiterer Runden ruhen dann.
- **Entfernen:** in `modus.txt` das Wort `hochladen` durch `entfernen` ersetzen und speichern. Der Ordner `silvester` verschwindet vom Webspace, danach kann der Zweig gelöscht werden.
