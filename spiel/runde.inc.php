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
// Liest den Stand einer Runde, ohne mitten in ein Schreiben zu geraten.
function stand(string $id): array {
    if (!($f = @fopen(datei($id, 'stand'), 'r'))) return [];
    flock($f, LOCK_SH);
    $d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
    fclose($f);
    return is_array($d) ? $d : [];
}
// Was die Statistik über eine Runde zeigt: Einrichtung, ungefährer Ort und je Abend [Beginn, Ende, Handys, Spiele].
function zahlen(string $id): array {
    $d = stand($id);
    return ['seit' => (int)@filemtime(datei($id, 'schluessel')), 'ort' => $d['ort'] ?? null, 'abende' => $d['abende'] ?? []];
}
// Schlägt den ungefähren Ort in der eigenen Datenbank nach (orte/, DB-IP City Lite). Die Adresse geht an niemanden und wird nicht gespeichert.
function ort(): string {
    $ip = $_SERVER['REMOTE_ADDR'] ?? '';
    if (!filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) $ip = trim(explode(',', $_SERVER['HTTP_X_FORWARDED_FOR'] ?? '')[0]);
    $b = @inet_pton($_SERVER['HTTP_CF_CONNECTING_IP'] ?? $ip);
    if (!$b) return '';
    if (strlen($b) === 16 && strncmp($b, str_repeat("\0", 10) . "\xff\xff", 12) === 0) $b = substr($b, 12);
    [$datei, $n] = strlen($b) === 4 ? ['v4', 4] : ['v6', 8];
    if (!($f = @fopen(__DIR__ . "/orte/$datei.bin", 'rb'))) return '';
    // Je Eintrag Bereichsanfang und Namensnummer, aufsteigend sortiert.
    $b = substr($b, 0, $n);
    $von = 0;
    $bis = intdiv(fstat($f)['size'], $n + 2) - 1;
    while ($von < $bis) {
        $m = intdiv($von + $bis + 1, 2);
        fseek($f, $m * ($n + 2));
        if (strcmp(fread($f, $n), $b) <= 0) $von = $m; else $bis = $m - 1;
    }
    fseek($f, $von * ($n + 2) + $n);
    $nr = unpack('n', fread($f, 2))[1];
    fclose($f);
    return (@file(__DIR__ . '/orte/namen.txt', FILE_IGNORE_NEW_LINES) ?: [])[$nr] ?? '';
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
