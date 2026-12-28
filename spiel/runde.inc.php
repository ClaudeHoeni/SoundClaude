<?php
// Gemeinsames für api.php und start.php. Alles liegt in daten/, eine Datenbank ist nicht nötig.
// Jede Runde hat zwei eigene Dateien: <Kennung>-schluessel.php und <Kennung>-stand.php.
// Die Kennung steht vorn in den Links. Die allererste Runde hat keine, ihre Links gelten weiter.
const DATEN = __DIR__ . '/daten';
const SCHUTZ = "<?php exit; ?>\n"; // Direkt aufgerufen liefern die Datendateien nichts.

function kennung($link): string {
    return is_string($link) && preg_match('/^([0-9a-f]{8})-/', $link, $t) ? $t[1] : '';
}
function datei(string $id, string $was): string {
    return DATEN . '/' . ($id === '' ? '' : $id . '-') . $was . '.php';
}
function schluessel(string $id = ''): ?array {
    $t = @file_get_contents(datei($id, 'schluessel'));
    $j = $t === false ? null : json_decode(substr($t, strlen(SCHUTZ)), true);
    return isset($j['m'], $j['r']) ? $j : null;
}
function passt(?string $soll, $ist): bool {
    return is_string($soll) && is_string($ist) && $ist !== '' && hash_equals($soll, $ist);
}
function kopf(string $typ): void {
    header('Content-Type: ' . $typ . '; charset=utf-8');
    header('Cache-Control: no-store');
    header('Referrer-Policy: no-referrer');
    header('X-Robots-Tag: noindex, nofollow');
    header('X-Content-Type-Options: nosniff');
}
