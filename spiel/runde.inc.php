<?php
// Gemeinsames für api.php und start.php. Alles liegt in daten/, eine Datenbank ist nicht nötig.
// Jede Runde hat zwei eigene Dateien: <Kennung>-schluessel.php und <Kennung>-stand.php.
// Die Kennung steht vorn in den Links. Die allererste Runde hat keine, ihre Links gelten weiter.
const DATEN = __DIR__ . '/daten';
const HOECHSTENS = 200, RUHE = 14 * 86400;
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
// Runden, die 14 Tage lang niemand benutzt hat, machen Platz. Ihre Zahlen für die Statistik bleiben in archiv.php. Die allererste Runde bleibt immer.
function aufraeumen(): int {
    $n = 0;
    foreach (glob(DATEN . '/????????-schluessel.php') ?: [] as $f) {
        $stand = datei(substr(basename($f), 0, 8), 'stand');
        if (max((int)@filemtime($f), (int)@filemtime($stand)) < time() - RUHE) {
            $z = zahlen(substr(basename($f), 0, 8));
            if ($z['abende']) @file_put_contents(DATEN . '/archiv.php', (is_file(DATEN . '/archiv.php') ? '' : SCHUTZ) . json_encode($z, JSON_UNESCAPED_UNICODE) . "\n", FILE_APPEND | LOCK_EX);
            @unlink($f); @unlink($stand);
        }
        else $n++;
    }
    return $n;
}
// Richtet eine Runde ein. Liefert ihre beiden Codes oder den Grund, warum es nicht ging.
function anlegen() {
    if (!is_dir(DATEN)) @mkdir(DATEN, 0755);
    $id = bin2hex(random_bytes(4));
    $neu = ['m' => $id . '-' . bin2hex(random_bytes(16)), 'r' => $id . '-' . bin2hex(random_bytes(8))];
    if (aufraeumen() >= HOECHSTENS) return 'Im Moment laufen zu viele Runden. Bitte später noch einmal versuchen.';
    // "x" legt die Datei nur an, wenn es sie noch nicht gibt. So überschreibt keine Runde eine andere.
    if (($f = @fopen(datei($id, 'schluessel'), 'x')) && fwrite($f, SCHUTZ . json_encode($neu)) && fclose($f)) return $neu;
    return 'Der Server darf hier keine Dateien anlegen. Bitte im Dateimanager oder FTP-Programm einen Unterordner „daten“ anlegen und ihm Schreibrechte geben.';
}
// Gibt der Runde einen neuen Master-Link, der alte gilt ab sofort nicht mehr.
function neuerMaster(string $id): bool {
    if (!($s = schluessel($id))) return false;
    $s['m'] = ($id === '' ? '' : $id . '-') . bin2hex(random_bytes(16));
    return @file_put_contents(datei($id, 'schluessel'), SCHUTZ . json_encode($s), LOCK_EX) !== false;
}
// Damit start.php in diesem Browser die Codes der Runde zeigt.
function merken(string $m): void {
    $https = ($_SERVER['HTTPS'] ?? 'off') !== 'off' || ($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https';
    setcookie('silvester_' . kennung($m), $m, ['expires' => time() + 30 * 86400, 'path' => rtrim(dirname($_SERVER['SCRIPT_NAME']), '/') . '/', 'secure' => $https, 'httponly' => true, 'samesite' => 'Lax']);
}
