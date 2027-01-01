# Spieleabend

Liegt unter https://spiel.3dib.de/Spieleabend/ (früher /Silvester2026/, gilt weiter) und https://musik.3dib.de/silvester/. Unabhängig von SoundClaude, dieser Zweig wird nicht mit `main` zusammengeführt.

- **Aktualisieren:** Dateien in `spiel/` ändern und pushen.
- **Runden:** Jede Gruppe richtet unter `start.php` ihre eigene Runde ein. Höchstens 200, nach 14 Tagen ohne Nutzung wird eine Runde beim nächsten Einrichten gelöscht.
- **Version:** Nummer und Änderungsliste stehen in `spiel/index.html` (`STAND`). Zu jeder Version gehört ein Commit, siehe Tabelle. Neue Version: `STAND` ergänzen, pushen, Zeile hier nachtragen.
- **Zurück zu einem früheren Stand:** `git checkout 4be094b -- spiel`, committen, pushen. Vor 1.6.0 kennt das Spiel nur die allererste Runde, Links weiterer Runden ruhen dann.
- **Statistik:** Sichtbar nur auf dem Master-Handy der allerersten Runde. Der ungefähre Ort wird einmal pro Runde beim ersten Spiel in `spiel/orte/` nachgeschlagen, die IP-Adresse wird nicht gespeichert.
- **Ortsdaten:** `spiel/orte/` ist aus [IP Geolocation by DB-IP](https://db-ip.com) (City Lite, Juni 2026) gekürzt und ins Deutsche übertragen, Schreibweisen aus [GeoNames](https://www.geonames.org). Beide [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/deed.de).
- **Entfernen:** in `modus.txt` das Wort `hochladen` durch `entfernen` ersetzen und speichern. Der Ordner `silvester` verschwindet vom Webspace, danach kann der Zweig gelöscht werden.

| Version | Commit |
|---|---|
| 1.58.0 | 882c68f |
| 1.57.7 | d46c813 |
| 1.57.6 | e472a85 |
| 1.57.5 | b81f07f |
| 1.57.4 | eb50c55 |
| 1.57.3 | 1787ee2 |
| 1.57.2 | 23363c3 |
| 1.57.1 | cffc35e |
| 1.57.0 | 27f7079 |
| 1.56.2 | 051b2fd |
| 1.56.1 | 1ba2ffe |
| 1.56.0 | bf6006c |
| 1.55.2 | 3c4260b |
| 1.55.1 | a284b11 |
| 1.55.0 | 1e70625 |
| 1.54.1 | 4437f08 |
| 1.54.0 | 9f8db0a |
| 1.53.2 | f3c7684 |
| 1.53.1 | 475c1ed |
| 1.53.0 | 0abf16e |
| 1.52.0 | 39fef0d |
| 1.51.0 | da79f8e |
| 1.50.0 | a44ac3a |
| 1.49.0 | bf00a68 |
| 1.48.0 | 851ae7c |
| 1.47.0 | b98ba4e |
| 1.46.1 | 7edc560 |
| 1.46.0 | 1bdfd6f |
| 1.45.1 | cb3f440 |
| 1.45.0 | 5e24129 |
| 1.44.0 | 8925dcb |
| 1.43.0 | ef6e0cb |
| 1.42.1 | 4751b97 |
| 1.42.0 | d56bd65 |
| 1.41.0 | 7c0fbc6 |
| 1.40.0 | c9952ac |
| 1.39.0 | 7140ada |
| 1.38.3 | cde11d7 |
| 1.38.2 | 0114f2e |
| 1.38.1 | e76eb1e |
| 1.38.0 | 6cc46b2 |
| 1.37.1 | e6b6f0e |
| 1.37.0 | 8c493f8 |
| 1.36.3 | f61b4e1 |
| 1.36.2 | 985583c |
| 1.36.1 | d6c9ddf |
| 1.36.0 | fc0c197 |
| 1.35.1 | 987c183 |
| 1.35.0 | 341d8e0 |
| 1.34.0 | d3fea45 |
| 1.33.0 | d469746 |
| 1.32.0 | b4eb38c |
| 1.31.1 | 986a658 |
| 1.31.0 | 82f4222 |
| 1.30.1 | 13d0f10 |
| 1.30.0 | 1025be2 |
| 1.29.0 | a54b059 |
| 1.28.0 | 3fb6fff |
| 1.27.0 | e183c6e |
| 1.26.1 | d0f02d5 |
| 1.26.0 | 099bb2e |
| 1.25.0 | 93ab296 |
| 1.24.0 | e690db7 |
| 1.23.0 | 831790b |
| 1.22.4 | fd4f343 |
| 1.22.3 | 65a8ebb |
| 1.22.2 | d133549 |
| 1.22.1 | 0d7fef5 |
| 1.22.0 | 72867c4 |
| 1.21.0 | 1560500 |
| 1.20.0 | fe036e7 |
| 1.19.1 | 5968a6b |
| 1.19.0 | c49601f |
| 1.18.1 | 22ff1ee |
| 1.18.0 | 4697d49 |
| 1.17.0 | 39fda7c |
| 1.16.1 | 59133b5 |
| 1.16.0 | e0a3f63 |
| 1.15.0 | a109545 |
| 1.14.0 | f60a658 |
| 1.13.0 | 62b31c3 |
| 1.12.0 | 9378757 |
| 1.11.0 | f11d76b |
| 1.10.0 | 4039006 |
| 1.9.0 | 19eacfa |
| 1.8.0 | f0a5963 |
| 1.7.0 | 377525f |
| 1.6.0 | 177310d |
| 1.5.0 | 4be094b |
| 1.4.1 | 7f44cb2 |
| 1.4.0 | 141d53f |
| 1.3.1 | 5c5b134 |
| 1.3.0 | e55aaa1 |
| 1.2.0 | 685fac1 |
| 1.1.0 | e077d3a |
| 1.0.0 | 1d1588f |
