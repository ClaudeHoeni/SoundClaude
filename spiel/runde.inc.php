<?php
// Gemeinsames für api.php und start.php. Alles liegt in daten/, eine Datenbank ist nicht nötig.
const DATEN = __DIR__ . '/daten';
const SCHUTZ = "<?php exit; ?>\n"; // Direkt aufgerufen liefern die Datendateien nichts.

function schluessel(): ?array {
    $t = @file_get_contents(DATEN . '/schluessel.php');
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
