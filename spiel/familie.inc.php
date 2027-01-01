<?php
// Familienrunden: feste Gruppen, die sich mit einem Tipp einladen. Je Gruppe eine Datei daten/familie-<Kennung>.php.
// c = Code im Einladungslink, chef = wer sie angelegt hat, m = Mitglieder {Nummer: n Name, g Hashes der Geräte, abo Ziele für Benachrichtigungen}.
function famdatei(string $id): string { return DATEN . '/familie-' . $id . '.php'; }
function famoffen(string $id) {
    return preg_match('/^[0-9a-f]{8}$/D', $id) && is_file(famdatei($id)) && ($f = @fopen(famdatei($id), 'r+')) && flock($f, LOCK_EX) ? $f : null;
}
function famlesen($f): array {
    $d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
    return is_array($d) ? $d : [];
}
function famschreiben($f, array $d): bool {
    $t = SCHUTZ . json_encode($d, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    rewind($f);
    return fwrite($f, $t) === strlen($t) && ftruncate($f, strlen($t)) && fflush($f);
}
// Legt für die genannten Mitglieder eine Nachricht bereit und liefert ihre Handys. Abgeholt wird sie in sw.js.
function famsagen(array &$d, array $wer, string $titel, string $text): array {
    $z = [];
    foreach ($wer as $k) if (isset($d['m'][$k])) {
        $d['m'][$k]['neu'] = [$titel, $text, time()];
        $z = [...$z, ...array_values($d['m'][$k]['abo'] ?? [])];
    }
    return $z;
}
function famloeschen(string $id, array $d): void {
    foreach ($d['quiz'] ?? [] as $q) if ($q['b']) @unlink(famfoto($id, $q['b']));
    @unlink(famdatei($id));
}
// Frage des Tages: ab 9 Uhr deutscher Zeit, ab 19 Uhr sehen alle die Antworten.
// tage = Liste der letzten 30 Tage {d Datum, q Frage, a Antworten {Nummer: [Name, Text]}, z gezeigt}, tn = Nummer der nächsten Frage.
const FRAGEAB = 9, LOESUNGAB = 19;
function famuhr(): DateTime { return new DateTime('now', new DateTimeZone('Europe/Berlin')); }
// Stellt die neue Frage und gibt abends die Antworten frei. Liefert die Handys, die Bescheid bekommen.
function famtag(array &$d, bool &$neu): array {
    $uhr = famuhr();
    $tag = $uhr->format('Y-m-d');
    $st = (int)$uhr->format('G');
    $d['tage'] ??= [];
    $n = count($d['tage']) - 1;
    $alle = array_keys(array_filter($d['m'], fn($x) => empty($x['still'])));
    if ($n >= 0 && !$d['tage'][$n]['z'] && ($d['tage'][$n]['d'] < $tag || $st >= LOESUNGAB)) {
        $d['tage'][$n]['z'] = $neu = true;
        $a = count($d['tage'][$n]['a']);
        if ($d['tage'][$n]['d'] === $tag && $a) return famsagen($d, $alle, 'Die Antworten sind da', ($a > 1 ? $a . ' haben' : 'Eine Person hat') . ' geantwortet: ' . $d['tage'][$n]['q']);
    }
    if ($st < FRAGEAB || $st >= LOESUNGAB || ($n >= 0 && $d['tage'][$n]['d'] >= $tag)) return [];
    $L = require __DIR__ . '/tagesfragen.php';
    $d['tn'] ??= random_int(0, count($L) - 1);
    $q = $L[$d['tn']++ % count($L)];
    $d['tage'] = array_slice([...$d['tage'], ['d' => $tag, 'q' => $q, 'a' => [], 'z' => false]], -30);
    $neu = true;
    return famsagen($d, $alle, 'Frage des Tages', $q);
}
// Für den Cronjob und nebenbei bei Spielbetrieb, siehe alleRunden().
function alleFamilien(): void {
    foreach (glob(DATEN . '/familie-????????.php') ?: [] as $x) {
        if (!($f = famoffen(substr(basename($x, '.php'), 8)))) continue;
        $d = famlesen($f);
        $neu = false;
        $z = isset($d['m']) ? famtag($d, $neu) : [];
        if ($neu && !famschreiben($f, $d)) $z = [];
        fclose($f);
        if ($z) anstossen(array_slice($z, 0, 100));
    }
}
// Fotos zum Familienquiz. Als PHP-Datei abgelegt, die beim direkten Aufruf sofort endet: Zu sehen sind sie nur über familie.php und nur für Mitglieder.
const FOTOKOPF = "<?php exit; __halt_compiler();";
function famfoto(string $id, string $b): string { return DATEN . '/familie-' . $id . '-' . $b . '.php'; }
// Nimmt nur JPEG an. Das Handy hat es vorher verkleinert und dabei Ort und Kameradaten entfernt.
function famfotoneu(string $id, $b64): ?string {
    $x = is_string($b64) ? base64_decode($b64, true) : false;
    if ($x === false || strlen($x) > 1500000 || !($g = @getimagesizefromstring($x)) || $g[2] !== IMAGETYPE_JPEG || max($g[0], $g[1]) > 2000) return null;
    $b = bin2hex(random_bytes(8));
    return @file_put_contents(famfoto($id, $b), FOTOKOPF . $x, LOCK_EX) !== false ? $b : null;
}
