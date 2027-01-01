<?php
// Die Handys fragen hier alle zwei Sekunden nach. Dauerverbindungen würden auf Webhosting alle PHP-Prozesse belegen.
require __DIR__ . '/runde.inc.php';
require __DIR__ . '/push.inc.php';
require __DIR__ . '/frist.inc.php';
require __DIR__ . '/familie.inc.php';
ini_set('display_errors', '0');

function antwort(int $code, array $o): void {
    http_response_code($code);
    kopf('application/json');
    echo json_encode($o, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}
// Freier Text behält seine Kommas.
function satz($s, int $n): string {
    return str_replace("\u{201A}", ',', sauber(str_replace(',', "\u{201A}", is_scalar($s) ? (string)$s : ''), $n));
}
function sauber($s, int $n): string {
    $s = is_scalar($s) ? (string)$s : '';
    $s = trim((string)preg_replace('/[\x00-\x1f\x7f,\s]+/u', ' ', $s));
    return preg_match('/^.{0,' . $n . '}/u', $s, $t) ? trim($t[0]) : '';
}
// Für die Statistik: Ein Abend beginnt mit dem ersten Spiel und endet, wenn drei Stunden nichts passiert.
function mitzaehlen(array &$d, $alt, int $handys): void {
    $spiele = ['quiz', 'wissen', 'raten', 'jahr', 'klick', 'hang', 'galg', 'mio', 'schar', 'brett', 'verb', 'film', 'toene', 'worte', 'schnell', 'spruch', 'lied', 'jugend', 'duell', 'stimmt', 'wenn', 'wilde', 'eher', 'lieber', 'wp', 'bombe', 'schw', 'rad', 'wolf', 'zahl', 'rede', 'wort', 'blei', 'video', 'musik', 'uhr', 'stall', 'reihe', 'paar'];
    $sicht = fn($x) => is_string($x['view'] ?? null) ? (string)preg_replace('/^o(?=film|toene|klick|hang|galg)/', '', rtrim($x['view'], '2')) : ''; // Online-Fassungen zählen zum selben Spiel
    $v = $sicht($d['state']);
    $neu = in_array($v, $spiele, true) && $v !== $sicht($alt);
    $a = $d['abende'] ?? [];
    $n = count($a) - 1;
    if ($n < 0 || time() - $a[$n][1] > 3 * 3600) {
        if (!$neu || $n >= 99) return;
        $a[++$n] = [time(), time(), 0, []];
        $d['ort'] ??= ort(); // einmal pro Runde
    }
    $a[$n][1] = time();
    $a[$n][2] = max($a[$n][2], $handys);
    if ($neu) $a[$n][3][$v] = ($a[$n][3][$v] ?? 0) + 1;
    $d['abende'] = $a;
}

if ($_SERVER['REQUEST_METHOD'] !== 'POST') antwort(405, ['error' => 'Nur POST']);
if (stripos($_SERVER['CONTENT_TYPE'] ?? '', 'application/json') !== 0) antwort(415, ['error' => 'JSON erwartet']);
$roh = (string)file_get_contents('php://input', false, null, 0, 150001);
if (strlen($roh) > 150000) antwort(413, ['error' => 'Zu groß']);
$j = json_decode($roh, true, 16);
if (strlen($roh) > 20000 && ($j['do'] ?? '') !== 'state') antwort(413, ['error' => 'Zu groß']); // Nur der Spielstand darf größer sein.
if (!is_array($j)) antwort(400, ['error' => 'Ungültige Anfrage']);

// Die Statistik über alle Runden gehört nur dem Betreiber. Er schaltet mit seinem geheimen Link genau ein Gerät frei, je Adresse einmal.
// Neues Gerät: neuen Code würfeln, hier den Hash eintragen und die 2 im Dateinamen hochzählen.
if (($j['do'] ?? '') === 'statistik') {
    $x = DATEN . '/statistikgeraet2-' . (stripos($_SERVER['HTTP_HOST'] ?? '', 'spiel.') === 0 ? 'spiel' : 'musik') . '.php';
    $g = is_string($j['g'] ?? null) && preg_match('/^[0-9a-f]{32}$/D', $j['g']) ? hash('sha256', $j['g']) : '';
    $code = is_string($j['s'] ?? null) && hash_equals('632b9b6a37894857f670fd41c77b971179236071ee3a2c4b7485e695a59b79eb', hash('sha256', $j['s']));
    if ($code && $g !== '' && ($j['binden'] ?? false) === true && ($h = @fopen($x, 'x'))) { fwrite($h, SCHUTZ . $g); fclose($h); }
    if (!passt(is_file($x) ? substr((string)file_get_contents($x), strlen(SCHUTZ)) : null, $g)) antwort(403, ['error' => 'Nur auf dem Gerät des Betreibers', 'frei' => $code && !is_file($x)]);
    $alle = [zahlen('') + ['eigen' => true]];
    foreach (glob(DATEN . '/????????-schluessel.php') ?: [] as $x) $alle[] = zahlen(substr(basename($x), 0, 8));
    foreach (array_slice(@file(DATEN . '/archiv.php', FILE_IGNORE_NEW_LINES) ?: [], 1) as $x) if (is_array($x = json_decode($x, true))) $alle[] = $x;
    antwort(200, ['runden' => $alle, 'kritik' => array_reverse(array_values(array_filter(array_map(fn($x) => json_decode($x, true), array_slice(@file(DATEN . '/kritik.php', FILE_IGNORE_NEW_LINES) ?: [], 1)))))]);
}

$id = kennung($j['m'] ?? $j['r'] ?? null);
$s = schluessel($id);
$master = passt($s['m'] ?? null, $j['m'] ?? null);
if (!$master && !passt($s['r'] ?? null, $j['r'] ?? null)) antwort(403, ['error' => 'Falscher Link']);
$do = $j['do'] ?? '';
if (!in_array($do, ['poll', 'state', 'answer', 'info', 'kritik', 'push', 'chat', 'weg', 'wunsch', 'neu', 'blick', 'raus'], true)) antwort(400, ['error' => 'Ungültige Anfrage']);
if ($do === 'neu' && !$master || $do === 'state' && !$master && !isset($j['v'])) antwort(403, ['error' => 'Nur für den Spielmacher']);
if (($do === 'state' || $do === 'neu') && !is_array($j['state'] ?? null) || !in_array(gettype($j['voll'] ?? null), ['NULL', 'string'], true)) antwort(400, ['error' => 'Ungültige Anfrage']);

// Kritik und Wünsche vom Schluss, ohne Namen. Höchstens 40 je Runde und 500 insgesamt.
if ($do === 'kritik') {
    $t = sauber($j['t'] ?? '', 600);
    $i = sauber($j['i'] ?? '', 600);
    $b = is_array($j['b'] ?? null) ? array_slice(array_values(array_unique(array_filter($j['b'], fn($x) => is_string($x) && preg_match('/^[a-z]{2,8}$/D', $x)))), 0, 40) : [];
    if ($t . $i === '' && !$b) antwort(400, ['error' => 'Kein Text']);
    $f = @fopen(DATEN . '/kritik.php', 'c+');
    if (!$f || !flock($f, LOCK_EX)) antwort(500, ['error' => 'Ordner daten ist nicht beschreibbar']);
    $alt = (string)stream_get_contents($f);
    if (substr_count($alt, "\n") > 500 || substr_count($alt, '"r":"' . $id . '"') >= 40) antwort(429, ['error' => 'Zu viele']);
    $zeile = ($alt === '' ? SCHUTZ : '') . json_encode(['z' => time(), 'r' => $id, 't' => $t, 'i' => $i, 'b' => $b], JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE) . "\n";
    $ok = fwrite($f, $zeile) === strlen($zeile) && fflush($f);
    flock($f, LOCK_UN);
    antwort($ok ? 200 : 500, ['ok' => $ok]);
}

// Benachrichtigung: erst holt sich das Master-Handy den öffentlichen Schlüssel, dann meldet es sein Ziel. Es folgt gleich ein Probeanstoß.
$ziel = $j['ziel'] ?? null;
if ($do === 'push') {
    if ($ziel === null) antwort(200, ['k' => ($k = pushschluessel()) ? b64($k[1]) : '']);
    if (!pushziel($ziel)) antwort(400, ['error' => 'Unbekannter Dienst']);
}

$f = @fopen(datei($id, 'stand'), 'c+');
if (!$f || !flock($f, LOCK_EX)) antwort(500, ['error' => 'Ordner daten ist nicht beschreibbar']);
$d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
$d = (is_array($d) ? $d : []) + ['state' => null, 'at' => 0, 'key' => '', 'by' => [], 'da' => [], 'master' => 0];
$jetzt = (int)round(microtime(true) * 1000);
$neu = false;
$code = 200;
$aus = ['ok' => true];
if (!is_array($d['abo'] ?? null)) $d['abo'] = [];
// Vertretung: Meldet sich das Master-Handy neun Sekunden lang nicht, leitet ein Gast-Handy das laufende Online-Spiel. Es darf nur nachfragen und den Stand schreiben.
// amt: c = Erlaubnis, k = Seite, die sie hat, t = zuletzt gesehen. Das Master-Handy beendet sie mit seiner nächsten Nachfrage.
$amt = !$master && passt($d['amt']['c'] ?? null, $j['v'] ?? null) && in_array($do, ['poll', 'state'], true) && !isset($d['weiter']);
if (isset($j['v']) && !$amt) antwort(403, ['error' => 'Vertretung ist vorbei']);
if ($amt && $jetzt - $d['amt']['t'] > 2000) { $d['amt']['t'] = $jetzt; $neu = true; }
if ($master && $do === 'poll' && isset($d['amt'])) { unset($d['amt']); $neu = true; }
$hielt = halte($d);
$um = pausenUm($d, $neu);
$vorbei = pauseVorbei($d, $hielt, $um, [], $neu);
$anstoss = [...$vorbei, ...frist($d, $neu)];
if ($vorbei || $um) $hielt = halte($d);
$d['weg'] ??= []; // wer Pause macht, bis wann
$d['raus'] = array_filter($d['raus'] ?? [], fn($x) => isset($x[1])); // wer ausgestiegen ist, wann
$d['chat'] = array_values(array_filter($d['chat'] ?? [], fn($x) => time() - $x['z'] < 604800));

// Anwesend ist, wer sich in den letzten zehn Sekunden gemeldet hat.
// Drei Stunden lang bleibt bekannt, wer da war. So sieht der Spielmacher auch, wer kam, während er in einer anderen App war.
$alle = array_filter($d['da'], fn($x) => $jetzt - $x[1] < 3 * 3600000);
if ($do === 'poll' && $master && $jetzt - $d['master'] > 3000) { $d['master'] = $jetzt; $neu = true; }
if ($master && $do === 'poll' && isset($d['frei'])) {
    // Der neue Spielmacher ist da. Seine Benachrichtigung läuft ab jetzt als Master-Handy.
    $k = '_' . $d['frei']['n'];
    if (isset($d['abo'][$k])) { $d['abo'][''] = $d['abo'][$k]; unset($d['abo'][$k]); }
    unset($d['frei'], $alle[$k], $d['da'][$k]);
    $neu = true;
}
if ($do === 'poll' && !$master && !$amt && ($n = sauber($j['name'] ?? '', 20)) !== '' && time() - ($d['raus']['_' . $n][1] ?? 0) > 15) {
    if (isset($d['raus']['_' . $n])) { unset($d['raus']['_' . $n]); $neu = true; } // wieder eingestiegen
    $k = '_' . $n; // Vorsatz, damit PHP Namen wie "7" nicht in Zahlen umwandelt
    $war = $alle[$k] ?? $alle['_' . sauber($j['alt'] ?? '', 20)] ?? null;
    // Auch wer nach mehr als zwei Minuten wiederkommt, wird gemeldet.
    if ((!$war || $jetzt - $war[1] > 120000) && ($d['state']['raum'] ?? false) === true && count($alle) < 60) { $anstoss = array_filter([$d['abo'][''] ?? '']); $d['neu']['m'] = ['Neu im Warteraum', $n . ($war ? ' ist wieder da' : ' ist da') . '. Antippen, um zurückzukommen.', time()]; }
    if (isset($alle[$k]) ? $jetzt - $alle[$k][1] > 3000 : count($alle) < 60) { $alle[$k] = [$n, $jetzt]; $neu = true; }
    $alt = '_' . sauber($j['alt'] ?? '', 20); // nach dem Umbenennen
    if ($alt !== $k && isset($alle[$alt])) {
        unset($alle[$alt]);
        if (isset($d['weg'][$alt])) { $d['weg'][$k] = [$n] + $d['weg'][$alt]; unset($d['weg'][$alt]); }
        if (isset($d['abo'][$alt])) { $d['abo'][$k] = $d['abo'][$alt]; unset($d['abo'][$alt]); }
        if (isset($d['by'][$alt])) { $d['by'][$k] ??= [$n, $d['by'][$alt][1]]; unset($d['by'][$alt]); }
        $neu = true;
    }
    $d['da'] = $alle;
}
$da = array_filter($alle, fn($x) => $jetzt - $x[1] < 10000);
$namen = array_column(array_values($da), 0);

if ($do === 'neu' && ($j['daneben'] ?? false) === true) {
    // Noch ein Spiel, das laufende bleibt, wie es ist.
    $n = anlegen();
    if (is_array($n)) { merken($n['m']); $aus = $n; }
    else { $code = 503; $aus = ['error' => $n]; }
} elseif ($do === 'blick') {
    // Kurzer Stand für die Liste der laufenden Spiele. Zählt nicht als Anwesenheit, Antworten stehen nicht drin.
    $z = $d['state'] ?? [];
    $fern = is_array($z['fern'] ?? null) ? $z['fern'] : null;
    $l = is_array($z['lauf'] ?? null) ? $z['lauf'] : [];
    $aus = ['view' => $z['view'] ?? '', 'raum' => ($z['raum'] ?? false) === true, 'fern' => $fern !== null, 'offen' => !empty($z['open']), 'r' => $l['r'] ?? 0, 'von' => $l['von'] ?? 0,
        'wer' => $l['wer'] ?? $fern['wer'] ?? array_column(array_values($alle), 0), 'da' => array_merge(array_column(array_values($d['by']), 0), !empty($fern['eigen']) ? [$fern['ich'] ?? ''] : []), 'dran' => is_string($fern['dran'] ?? null) ? $fern['dran'] : null, 'wahl' => empty($fern['wahl']['g']) ? $fern['wahl']['wer'] ?? null : null];
} elseif ($do === 'neu') {
    // Neues Online-Spiel: eigene leere Runde mit eigenem Link. Die alte ist damit zu und meldet sich nicht mehr.
    $n = isset($d['weiter']) ? schluessel(kennung($d['weiter'])) : null; // zweimal getippt
    if (!$n) {
        $n = anlegen();
        if (is_array($n)) { $d['weiter'] = $n['m']; $d['state'] = $j['state']; $d['at'] = max($jetzt, $d['at'] + 1); $d['key'] = ''; $d['by'] = $d['abo'] = []; unset($d['gez'], $d['aus']); $neu = true; }
    }
    if (is_array($n)) { merken($n['m']); $aus = $n; }
    else { $code = 503; $aus = ['error' => $n]; }
} elseif (isset($d['weiter']) && in_array($do, ['state', 'push'], true)) {
    // Hier geht nichts mehr weiter, das Master-Handy erfährt unten, wo seine neue Runde ist.
    $ziel = null;
} elseif ($do === 'state' && isset($d['aus']) && ($j['state']['key'] ?? '') === $d['aus']['key']) {
    // Das Spiel ist inzwischen abgelaufen, das Master-Handy weiß es nur noch nicht.
} elseif ($do === 'state' && $master && isset($j['vn'], $d['voll']) && $j['vn'] !== ($d['vn'] ?? 0)) {
    // Inzwischen wurde vertreten, das Master-Handy holt sich erst den neuen Stand.
    $code = 409; $aus = ['error' => 'Veraltet'];
} elseif ($do === 'state' && $amt && !is_array($j['state']['fern'] ?? null) && ($j['state']['view'] ?? '') !== 'tsieg') {
    $code = 409; $aus = ['error' => 'Geht nicht'];
} elseif ($do === 'state') {
    if (isset($j['voll'])) { $d['voll'] = $j['voll']; $d['vt'] = $jetzt; } else unset($d['voll']);
    $alt = $d['state'];
    $d['state'] = $j['state'];
    mitzaehlen($d, $alt, count($da));
    // Ohne Zeitlimit: Wer die Seite gerade nicht offen hat, erfährt, dass aufgelöst ist. Wer sich abgemeldet hat, bleibt ungestört.
    if (($d['state']['fern']['ohne'] ?? false) === true && ($d['state']['open'] ?? false) === true && empty($alt['open'])) {
        $anstoss = array_values(array_diff_key($d['abo'], ['' => 1], $da, $d['weg']));
        $d['neu']['g'] = ['Die Lösung ist da', (is_string($x = $d['state']['fern']['wahl']['wer'] ?? null) ? sauber($x, 20) . ' ist an der Reihe und sucht das nächste Spiel aus.' : 'Antippen, um zu sehen, wer richtig lag.'), time()];
    }
    $d['at'] = max($jetzt, $d['at'] + 1);
    $key = $j['state']['key'] ?? '';
    if (is_string($key) && $key !== '' && $key !== $d['key']) { $d['key'] = $key; $d['by'] = []; $d['seit'] = time(); unset($d['aus'], $d['gez']); if (strpos($key, ':online:')) $d['wu'] = []; }
    $neu = true;
} elseif ($do === 'answer') {
    $n = sauber($j['name'] ?? '', 20);
    $a = satz($j['a'] ?? '', 120);
    $key = $d['state']['key'] ?? '';
    // Nach dem Auflösen zählt keine Antwort mehr.
    if ($n === '' || $a === '' || $key === '' || ($j['key'] ?? null) !== $key || !empty($d['state']['open'])) { $code = 409; $aus = ['error' => 'Zu spät']; }
    elseif (count($d['by']) >= 60 && !isset($d['by']['_' . $n])) { $code = 429; $aus = ['error' => 'Zu viele Mitspieler']; }
    else {
        // Das Master-Handy erfährt von der Antwort, wenn dort gerade eine andere App offen ist.
        $zurueck = isset($d['weg']['_' . $n]);
        if (!isset($d['by']['_' . $n]) && ($zurueck || ($d['state']['fern']['ohne'] ?? false) === true) && $jetzt - $d['master'] > 6000) {
            $anstoss = array_filter([$d['abo'][''] ?? '']);
            $d['neu']['m'] = [$n . ' hat geantwortet', ($zurueck ? 'Und ist wieder da. ' : '') . 'Antippen, um weiterzuspielen.', time()];
        }
        $d['by']['_' . $n] = [$n, $a]; unset($d['weg']['_' . $n]); $neu = true;
    }
} elseif ($do === 'raus') {
    // Aussteigen: Die anderen spielen weiter. Steigt der Spielmacher aus, gilt sein Link nicht mehr und ein anderes Handy bekommt gleich einen neuen.
    $n = sauber($j['name'] ?? '', 20);
    $wer = $d['state']['lauf']['wer'] ?? [];
    if (!is_array($wer) || !in_array($n, $wer, true) || ($master && ($n !== ($d['state']['fern']['ich'] ?? null) || !isset($d['voll']))) || (!$master && $n === ($d['state']['fern']['ich'] ?? null))) { $code = 409; $aus = ['error' => 'Geht nicht']; }
    else {
        $d['raus']['_' . $n] = [$n, time()];
        unset($alle['_' . $n], $d['da']['_' . $n], $d['by']['_' . $n], $d['weg']['_' . $n], $d['abo'][$master ? '' : '_' . $n]);
        if ($master) {
            if (!neuerMaster($id)) { $code = 500; $aus = ['error' => 'Speichern hat nicht geklappt']; }
            else { $d['frei'] = ['k' => '', 'n' => '', 't' => 0]; $d['vn'] = ($d['vn'] ?? 0) + 1; $d['master'] = 0; }
        }
        $neu = $code === 200;
    }
} elseif ($do === 'push') {
    $k = $master ? '' : '_' . sauber($j['name'] ?? '', 20);
    if ($k === '_' || (count($d['abo']) >= 60 && !isset($d['abo'][$k]))) { $code = 429; $ziel = null; }
    else { $d['abo'] = array_diff($d['abo'], [$ziel]); $d['abo'][$k] = $ziel; if (($j['probe'] ?? false) === true) $d['neu'][$master ? 'm' : 'g'] ??= ['Benachrichtigung ist an', 'So meldet sich der Spieleabend.', time()]; $neu = true; }
} elseif ($do === 'weg') {
    $n = sauber($j['name'] ?? '', 20);
    if (isset($j['ohne'])) {
        // Die anderen wollen nicht warten.
        $k = '_' . sauber($j['ohne'], 20);
        if (isset($d['weg'][$k]) && $k !== '_' . $n) { $d['weg'][$k][3] = 1; $neu = true; }
        $aus = ['weg' => array_values($d['weg'])];
    } else {
    $min = min(7200, max(0, (int)($j['min'] ?? 0))); // 7200 heißt „weiß noch nicht“, die Frist von vier Tagen endet vorher
    if ($n === '' || ($min && count($d['weg']) >= 60)) { $code = 409; $aus = ['error' => 'Geht nicht']; }
    else {
        unset($d['weg']['_' . $n]);
        if ($min) $d['weg']['_' . $n] = [$n, time() + $min * 60, $min];
        $neu = true;
        $aus = ['weg' => array_values($d['weg'])];
    }
    }
} elseif ($do === 'wunsch') {
    // Wunschspiele während der Partie. Welche es gibt, prüft das Master-Handy.
    $n = sauber($j['name'] ?? '', 20);
    if ($n === '' || (count($d['wu'] ?? []) >= 60 && !isset($d['wu']['_' . $n]))) { $code = 409; $aus = ['error' => 'Geht nicht']; }
    elseif (isset($j['g'])) {
        // Wer an der Reihe ist, sucht das nächste Spiel aus. Ob das stimmt, prüft das Master-Handy noch einmal.
        if (($j['key'] ?? null) !== $d['key'] || empty($d['state']['open']) || ($d['state']['fern']['wahl']['wer'] ?? null) !== $n) { $code = 409; $aus = ['error' => 'Zu spät']; }
        else {
            $d['wahl'] = [$n, sauber($j['g'], 10), $d['key']];
            $neu = true;
            if (($d['state']['fern']['ohne'] ?? false) === true && $jetzt - $d['master'] > 6000) {
                $anstoss = array_filter([$d['abo'][''] ?? '']);
                $d['neu']['m'] = [$n . ' hat ein Spiel ausgesucht', 'Antippen, um weiterzuspielen.', time()];
            }
        }
    }
    else { $d['wu']['_' . $n] = [$n, sauber($j['w'] ?? '', 60)]; $neu = true; }
} elseif ($do === 'chat') {
    $n = sauber($j['name'] ?? '', 20);
    $t = satz($j['t'] ?? '', 300);
    if ($n === '' || $t === '' || ($d['state']['chat'] ?? false) !== true) { $code = 409; $aus = ['error' => 'Kein Chat']; }
    elseif (count(array_filter($d['chat'], fn($x) => $x['n'] === $n && time() - $x['z'] < 10)) >= 8) { $code = 429; $aus = ['error' => 'Zu schnell']; }
    else {
        $d['cn'] = ($d['cn'] ?? 0) + 1;
        $d['chat'] = array_slice([...$d['chat'], ['i' => $d['cn'], 'n' => $n, 't' => $t, 'z' => time()]], -60);
        $anstoss = array_values(array_diff_key($d['abo'], [$master ? '' : '_' . $n => 1]));
        $neu = true;
    }
} elseif ($do === 'info') {
    $aus = ['phones' => $namen, 'master' => $jetzt - $d['master'] < 10000, 'jetzt' => time(), 'chat' => array_slice(array_values(array_filter($d['chat'], fn($x) => $x['n'] !== sauber($j['name'] ?? '', 20))), -1), 'neu' => $d['neu'][$master ? 'm' : 'g'] ?? null];
} elseif ($master || $amt) {
    $aus = ['answers' => ['key' => $d['key'], 'by' => (object)array_column(array_values($d['by']), 1, 0)], 'names' => $namen, 'war' => array_column(array_values(array_diff_key($alle, $da)), 0), 'r' => $s['r']];
    if (isset($j['vn']) && $j['vn'] !== ($d['vn'] ?? 0)) $aus += ['vn' => $d['vn'] ?? 0] + (isset($d['voll']) ? ['voll' => $d['voll'], 'alter' => $jetzt - $d['vt']] : []);
} else {
    $aus = ['at' => $d['at'], 'state' => $d['state'], 'age' => $jetzt - $d['at']];
    $k = $j['kann'] ?? null;
    $kann = is_string($k) && preg_match('/^[0-9a-f]{16}$/D', $k);
    if (isset($d['frei'])) {
        // Das erste Handy, das mitspielt und gerade offen ist, wird Spielmacher. Meldet es sich nicht damit, kommt nach 20 Sekunden ein anderes dran.
        $n = sauber($j['name'] ?? '', 20);
        if ($kann && !isset($d['raus']['_' . $n]) && in_array($n, $d['state']['lauf']['wer'] ?? [], true) && !isset($d['weg']['_' . $n])) {
            if ($d['frei']['k'] !== $k && $jetzt - $d['frei']['t'] > 20000 && neuerMaster($id)) { $d['frei'] = ['k' => $k, 'n' => $n, 't' => $jetzt]; $neu = true; }
            if ($d['frei']['k'] === $k) { $aus['chef'] = schluessel($id)['m']; merken($aus['chef']); }
        }
    } elseif ($kann && isset($d['voll']) && !isset($d['weiter']) && is_array($d['state']['fern'] ?? null) && $jetzt - $d['master'] > 9000) {
        // Die ersten Sekunden mehr braucht das Handy zum Laden.
        if ($jetzt - ($d['amt']['t'] ?? 0) > 8000) { $d['amt'] = ['c' => bin2hex(random_bytes(16)), 'k' => $k, 't' => $jetzt + 7000]; $d['vn'] = ($d['vn'] ?? 0) + 1; $neu = true; }
        if ($d['amt']['k'] === $k) $aus['amt'] = $d['amt']['c'];
    }
}

if ($do === 'poll') $aus['jetzt'] = time();
if ($do === 'poll') $aus['gez'] = $d['gez'] ?? null;
if ($do === 'poll' && ($master || $amt)) $aus += ['aus' => $d['aus'] ?? null, 'wu' => array_values($d['wu'] ?? []), 'wahl' => $d['wahl'] ?? null, 'weiter' => $master ? $d['weiter'] ?? null : null, 'raus' => array_column(array_values($d['raus']), 0)];
if ($do === 'poll') $aus['weg'] = array_values($d['weg']);
if ($do === 'poll') $aus['chat'] = array_values(array_filter($d['chat'], fn($x) => $x['i'] > (int)($j['c'] ?? 0)));
$anstoss = [...array_values($anstoss), ...pauseVorbei($d, $hielt, [], [...$hielt, ...$namen, sauber($j['name'] ?? '', 20), ...($master || $jetzt - $d['master'] < 6000 ? [$d['state']['fern']['ich'] ?? ''] : [])], $neu)];
if ($neu) {
    $t = SCHUTZ . json_encode($d, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    rewind($f);
    if (fwrite($f, $t) !== strlen($t) || !ftruncate($f, strlen($t)) || !fflush($f)) { $code = 500; $aus = ['error' => 'Speichern hat nicht geklappt']; }
}
flock($f, LOCK_UN);
// Zur Probe angestoßen wird nur, wenn jemand die Benachrichtigung gerade einschaltet, nicht bei jedem Öffnen der Seite.
if ($do === 'push' && $ziel) $aus['status'] = ($j['probe'] ?? false) === true ? anstossen([$ziel])[0] : 201;
if ($anstoss) anstossen(array_values($anstoss));
alleRunden();
if ($do === 'poll') $aus['v'] = (int)@filemtime(__DIR__ . '/index.html');
antwort($code, $aus);
