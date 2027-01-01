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
    @unlink(famdatei($id));
}
