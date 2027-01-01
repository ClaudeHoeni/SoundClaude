<?php
// Online ohne Zeitlimit: Wer drei Tage lang nicht antwortet, wird angezählt. Nach vier Tagen ist das Spiel aus,
// dann gewinnt, wer rechtzeitig geantwortet hat. Haben das mehrere, entscheiden ihre Punkte.
const ANZAEHLEN = 3 * 86400, SCHLUSS = 4 * 86400;

function aufzaehlen(array $n): string {
    $l = array_pop($n);
    return $n ? implode(', ', $n) . ' und ' . $l : (string)$l;
}
// Prüft eine Runde und liefert die Handys, die angestoßen werden sollen. $neu wird wahr, wenn der Stand zu speichern ist.
function frist(array &$d, bool &$neu): array {
    $f = $d['state']['fern'] ?? null;
    $wer = array_values(array_filter(is_array($f['wer'] ?? null) ? $f['wer'] : [], 'is_string'));
    if (($f['ohne'] ?? false) !== true || !empty($d['state']['open']) || !$wer) {
        if (isset($d['gez'])) { unset($d['gez']); $neu = true; }
        return [];
    }
    if (!isset($d['seit'])) { $d['seit'] = time(); $neu = true; }
    $da = array_values(array_filter($wer, fn($n) => isset($d['by']['_' . $n]) || (!empty($f['eigen']) && $n === ($f['ich'] ?? ''))));
    $fehlt = array_values(array_diff($wer, $da));
    $alter = time() - $d['seit'];
    if (!$fehlt || $alter < ANZAEHLEN) {
        if (isset($d['gez'])) { unset($d['gez']); $neu = true; }
        return [];
    }
    $wir = aufzaehlen($fehlt);
    if ($alter >= SCHLUSS) {
        $punkte = fn($n) => (int)($f['pkt'][$n] ?? 0);
        // Beim Buchstabenrad fehlt immer nur, wer dran ist. Dann gewinnt jemand von den anderen.
        $rest = array_values(array_filter(array_diff(is_array($f['alle'] ?? null) ? $f['alle'] : [], $wer), 'is_string'));
        $topf = $da ?: $rest ?: $wer;
        $m = max(array_map($punkte, $topf));
        $w = $da || $rest || $m ? array_values(array_filter($topf, fn($n) => $punkte($n) === $m)) : [];
        $d['aus'] = ['key' => $d['key'], 'w' => $w, 'fehlt' => $fehlt];
        $d['state'] = ['view' => 'tsieg', 'open' => true, 'key' => '', 'fern' => null, 'raum' => false, 'win' => ['w' => $w], 'aus' => $fehlt] + $d['state'];
        $d['at'] = max((int)round(microtime(true) * 1000), $d['at'] + 1);
        unset($d['gez']);
        $text = ['Das Spiel ist aus', ($w ? 'Gewonnen: ' . aufzaehlen($w) . '. ' : '') . 'Von ' . $wir . ' kam vier Tage lang keine Antwort.', time()];
    } else {
        $gez = ['key' => $d['key'], 'n' => $fehlt, 'bis' => $d['seit'] + SCHLUSS];
        $alt = $d['gez'] ?? null;
        if ($alt === $gez) return [];
        $d['gez'] = $gez;
        $neu = true;
        if (($alt['key'] ?? null) === $d['key']) return []; // Es fehlen nur weniger als vorher.
        $z = (new DateTime('@' . $gez['bis']))->setTimezone(new DateTimeZone('Europe/Berlin'));
        $text = [$wir . (count($fehlt) > 1 ? ' werden' : ' wird') . ' angezählt', 'Ohne Antwort bis ' . ['Sonntag', 'Montag', 'Dienstag', 'Mittwoch', 'Donnerstag', 'Freitag', 'Samstag'][(int)$z->format('w')] . ', ' . $z->format('H:i') . ' Uhr ist das Spiel aus.', time()];
    }
    $neu = true;
    $d['neu'] = ['m' => $text, 'g' => $text];
    return array_values(is_array($d['abo'] ?? null) ? $d['abo'] : []);
}
// Geht alle Runden durch, höchstens alle zehn Minuten. Nötig, weil bei einer liegen gebliebenen Runde vielleicht tagelang niemand die Seite öffnet.
function alleRunden(): void {
    $uhr = DATEN . '/wecker.txt';
    if ((int)@filemtime($uhr) > time() - 600 || !@touch($uhr)) return;
    foreach (glob(DATEN . '/*stand.php') ?: [] as $x) {
        if (!($f = @fopen($x, 'r+')) || !flock($f, LOCK_EX)) continue;
        $d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
        $neu = false;
        $ziele = is_array($d) ? frist($d, $neu) : [];
        if ($neu) {
            $t = SCHUTZ . json_encode($d, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
            rewind($f);
            if (fwrite($f, $t) === strlen($t)) ftruncate($f, strlen($t));
        }
        fclose($f);
        if ($ziele) anstossen($ziele);
    }
}
