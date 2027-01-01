<?php
// Spieltisch für „Ab in den Stall!“, „Rummeln“ und „Pärchen finden“. Der Server würfelt, mischt und prüft jeden Zug, kein Handy muss dafür offen bleiben.
// Jeder Tisch ist eine eigene Datei daten/tisch-<Kennung>.php und unabhängig von den Runden in api.php.
require __DIR__ . '/runde.inc.php';
ini_set('display_errors', '0');

const FELDER = 36, DAHEIM = 99;
const HEU = [3, 9, 15, 21, 27, 33], KORN = [5, 17, 29];
const PLAETZE = [2 => [0, 3], [0, 2, 4], [0, 1, 3, 4], [0, 1, 2, 3, 4], [0, 1, 2, 3, 4, 5]]; // Startplätze je Spielerzahl, alle sechs Felder einer
const ZAHLEN = 12, STEINE = 99, STERN = 96; // Steine 0 bis 95: zweimal vier Farben mit 1 bis 12, ab 96 drei Joker
const RAUS = 30; // So viel müssen die eigenen Reihen beim ersten Auslegen zusammen ergeben
const MOTIVE = 28, PAARE = [1 => 6, 2 => 10]; // Bilder in bild/paar/, Zahl der Paare je Stufe

function raus(int $code, array $o): void {
    http_response_code($code);
    kopf('application/json');
    echo json_encode($o, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}
function name($s): string {
    $s = trim((string)preg_replace('/[\x00-\x1f\x7f,\s]+/u', ' ', is_scalar($s) ? (string)$s : ''));
    return preg_match('/^.{0,20}/u', $s, $t) ? trim($t[0]) : '';
}
function meldung(array &$d, array $e): void {
    $d['en'] = ($d['en'] ?? 0) + 1;
    $d['ev'] = array_slice([...$d['ev'] ?? [], [$d['en'], ...$e]], -40);
}

// ---------- Ab in den Stall! ----------
function feld(array $d, int $s, int $p): int { return ($d['platz'][$s] * 6 + $p) % FELDER; }
// Welche Hühner mit dieser Zahl laufen dürfen: [Huhn => neuer Stand].
function laufbar(array $d, int $w): array {
    $s = $d['dran'];
    $L = [];
    foreach ($d['pos'][$s] as $k => $p) {
        if ($p === DAHEIM || ($p < 0 && $w !== 6)) continue;
        $n = $p < 0 ? 0 : $p + $w;
        if ($n >= FELDER) { $L[$k] = DAHEIM; continue; }
        if (in_array($n, $d['pos'][$s], true)) continue;
        $f = feld($d, $s, $n);
        if (in_array($f, HEU, true)) foreach ($d['pos'] as $a => $P) foreach ($P as $q) if ($a !== $s && $q >= 0 && $q < FELDER && feld($d, $a, $q) === $f) continue 3;
        $L[$k] = $n;
    }
    return $L;
}
function laufen(array &$d, int $k, int $n): void {
    $s = $d['dran'];
    $w = $d['w'];
    $f = $n === DAHEIM ? -1 : feld($d, $s, $n);
    $weg = null;
    if ($f >= 0) foreach ($d['pos'] as $a => $P) foreach ($P as $x => $q) if ($a !== $s && $q >= 0 && $q < FELDER && feld($d, $a, $q) === $f) { $weg = [$a, $x]; $d['pos'][$a][$x] = -1; }
    meldung($d, ['lauf', $s, $k, $d['pos'][$s][$k], $n, $weg]);
    $d['pos'][$s][$k] = $n;
    $d['w'] = 0;
    $d['vers'] = 0;
    if (min($d['pos'][$s]) === DAHEIM) { $d['phase'] = 'ende'; $d['sieger'] = [$s]; return; }
    if ($w === 6 || in_array($f, KORN, true)) meldung($d, ['nochmal', $s, $w === 6 ? 'sechs' : 'korn']);
    else weiter($d);
}
function wuerfeln(array &$d): void {
    $d['w'] = $w = random_int(1, 6);
    meldung($d, ['wurf', $d['dran'], $w]);
    $L = laufbar($d, $w);
    if (count($L) === 1) { laufen($d, array_key_first($L), reset($L)); return; }
    if ($L) return; // Auswahl
    $d['w'] = 0;
    $unterwegs = array_filter($d['pos'][$d['dran']], fn($p) => $p >= 0 && $p < FELDER);
    $d['vers']++;
    if ($w === 6 || (!$unterwegs && $d['vers'] < 3)) { meldung($d, ['nochmal', $d['dran'], $w === 6 ? 'sechs' : 'versuch']); return; }
    meldung($d, ['nichts', $d['dran']]);
    weiter($d);
}

// ---------- Rummeln ----------
function zahl(int $x): int { return $x >= STERN ? 0 : $x % ZAHLEN + 1; }
function farbe(int $x): int { return intdiv($x % 48, ZAHLEN); }
function gueltig(array $r): bool {
    $n = count($r);
    $e = array_values(array_filter($r, fn($x) => $x < STERN));
    if ($n < 3 || !$e) return $n >= 3;
    $z = array_map('zahl', $e);
    $f = array_map('farbe', $e);
    if (count(array_unique($z)) === 1 && count(array_unique($f)) === count($f) && $n <= 4) return true;
    return count(array_unique($f)) === 1 && count(array_unique($z)) === count($z) && max($z) - min($z) < $n && $n <= ZAHLEN;
}
// Einfacher Vorschlag: neue Reihe nur aus der Hand, sonst ein Stein zum Anlegen. Umbauen muss man selbst.
// Liefert [Steine, Reihe auf dem Tisch oder -1].
function vorschlag(array $hand, array $tisch): ?array {
    $e = array_values(array_filter($hand, fn($x) => $x < STERN));
    $s = array_values(array_filter($hand, fn($x) => $x >= STERN));
    $gut = [];
    for ($z = 1; $z <= ZAHLEN; $z++) {
        $g = [];
        foreach ($e as $x) if (zahl($x) === $z) $g[farbe($x)] = $x;
        if (count($g) > count($gut)) $gut = array_values($g);
    }
    for ($f = 0; $f < 4; $f++) {
        $g = [];
        for ($z = 1; $z <= ZAHLEN + 1; $z++) {
            $t = null;
            foreach ($e as $x) if (farbe($x) === $f && zahl($x) === $z) $t = $x;
            if ($t !== null) { $g[] = $t; continue; }
            if (count($g) > count($gut)) $gut = $g;
            $g = [];
        }
    }
    if (count($gut) >= 3) return [$gut, -1];
    foreach ($tisch as $i => $r) foreach ($e as $x) if (gueltig([...$r, $x])) return [[$x], $i];
    if ($s) {
        foreach ($e as $a) foreach ($e as $b) if ($a < $b && gueltig([$a, $b, $s[0]])) return [[$a, $b, $s[0]], -1];
        foreach ($tisch as $i => $r) if (gueltig([...$r, $s[0]])) return [[$s[0]], $i];
    }
    return null;
}
// Summe einer gültigen Reihe. Ein Joker zählt so viel wie der Stein, den er ersetzt.
function wert(array $r): int {
    $n = count($r);
    $z = array_map('zahl', array_values(array_filter($r, fn($x) => $x < STERN)));
    if (!$z) return ZAHLEN * $n;
    $s = min(min($z), ZAHLEN + 1 - $n);
    $lauf = count(array_unique(array_map('farbe', array_filter($r, fn($x) => $x < STERN)))) === 1 && $s > 0 && $s + $n > max($z) ? $n * $s + intdiv($n * ($n - 1), 2) : 0;
    return max($lauf, count(array_unique($z)) === 1 && $n <= 4 ? $z[0] * $n : 0);
}
// Wer noch nicht herausgekommen ist. Partien von vor 1.56.0 kennen die Regel nicht und laufen ohne sie zu Ende.
function drin(array $d): bool { return isset($d['raus']) && !$d['raus'][$d['dran']]; }
// Sucht Reihen nur aus der Hand, die zusammen für das Herauskommen reichen, möglichst ohne Joker.
function erstes(array $hand): ?array {
    $da = [];
    foreach ($hand as $x) $da[$x >= STERN ? 'j' : $x % 48][] = $x;
    $K = [];
    for ($z = 0; $z < ZAHLEN; $z++) foreach ([[0, 1, 2], [0, 1, 3], [0, 2, 3], [1, 2, 3], [0, 1, 2, 3]] as $F) $K[] = array_map(fn($f) => $f * ZAHLEN + $z, $F);
    for ($f = 0; $f < 4; $f++) for ($n = 3; $n < 6; $n++) for ($a = 0; $a + $n <= ZAHLEN; $a++) $K[] = range($f * ZAHLEN + $a, $f * ZAHLEN + $a + $n - 1); // Längere Reihen lassen sich immer teilen
    $fehlt = fn($k) => count(array_filter($k, fn($x) => empty($da[$x])));
    $K = array_values(array_filter($K, fn($k) => $fehlt($k) <= count($da['j'] ?? []) && $fehlt($k) < count($k)));
    usort($K, fn($a, $b) => $fehlt($a) <=> $fehlt($b) ?: array_sum(array_map('zahl', $b)) <=> array_sum(array_map('zahl', $a)));
    $mal = 0;
    $such = function (int $ab, array $da, int $summe, array $R) use (&$such, &$mal, $K) {
        if ($summe >= RAUS) return $R;
        for ($i = $ab; $i < count($K) && $mal++ < 20000; $i++) {
            $d = $da;
            $r = [];
            foreach ($K[$i] as $x) { $q = !empty($d[$x]) ? $x : 'j'; if (empty($d[$q])) continue 2; $r[] = array_pop($d[$q]); }
            if ($x = $such($i, $d, $summe + array_sum(array_map('zahl', $K[$i])), [...$R, $r])) return $x;
        }
        return null;
    };
    return $such(0, $da, 0, []);
}
// Platz jeder Reihe auf dem Tisch als [Zeile, Spalte], null heißt: Die Handys suchen selbst einen freien. Ohne Angabe behält jede Reihe den Platz der alten, aus der sie stammt.
function plaetze(array $d, array $R, $ort): array {
    $R = array_values($R);
    if (is_array($ort) && $ort === array_values($ort) && count($ort) === count($R) && !array_filter($ort, fn($o) => !is_array($o) || count($o) !== 2 || !is_int($o[0] ?? null) || !is_int($o[1] ?? null) || $o[0] < 0 || $o[0] > 60 || $o[1] < 0 || $o[1] > 8)) return $ort;
    $frei = $d['tisch'];
    return array_map(function ($r) use (&$frei, $d) {
        foreach ($frei as $i => $a) if (count(array_intersect($a, $r)) * 2 > count($a)) { unset($frei[$i]); return $d['ort'][$i] ?? null; }
        return null;
    }, $R);
}
// Steine vom Tisch, die in eine andere Reihe gewandert sind. Zu Hause ist eine alte Reihe dort, wo die meisten ihrer Steine liegen.
function umgelegt(array $alt, array $R): array {
    $um = [];
    foreach ($alt as $a) {
        $n = array_map(fn($r) => count(array_intersect($a, $r)), $R);
        array_push($um, ...array_diff($a, $R[array_search(max($n), $n, true)]));
    }
    return $um;
}
// Nimmt den neuen Tisch nur an, wenn nichts verschwindet, nichts dazuerfunden ist und alles passt.
function legen(array &$d, $R, $ort = null): string {
    if (!is_array($R) || count($R) > 40) return 'Das geht nicht';
    $alle = [];
    foreach ($R as $r) {
        if (!is_array($r) || count($r) > ZAHLEN) return 'Das geht nicht';
        foreach ($r as $x) { if (!is_int($x)) return 'Das geht nicht'; $alle[] = $x; }
        if (!gueltig($r)) return 'Eine Reihe passt noch nicht';
    }
    $alt = array_merge([], ...$d['tisch']);
    $neu = array_values(array_diff($alle, $alt));
    if (count(array_unique($alle)) !== count($alle) || array_diff($alt, $alle) || array_diff($neu, $d['hand'][$d['dran']])) return 'Das geht nicht';
    if (!$neu) return 'Leg mindestens einen eigenen Stein';
    if (drin($d)) {
        // Es zählen nur Reihen ganz aus eigenen Steinen. Reichen sie, darf man im selben Zug auch anbauen und umbauen.
        $w = array_sum(array_map('wert', array_filter($R, fn($r) => !array_intersect($r, $alt))));
        if ($w < RAUS) return ($w ? "Das sind erst $w. " : '') . 'Zum Herauskommen brauchst du eigene Reihen mit zusammen ' . RAUS;
        $d['raus'][$d['dran']] = true;
    }
    $d['ort'] = plaetze($d, $R, $ort);
    $d['um'] = umgelegt($d['tisch'], $R);
    $d['tisch'] = array_values(array_map('array_values', $R));
    $d['hand'][$d['dran']] = array_values(array_diff($d['hand'][$d['dran']], $neu));
    $d['neu'] = $neu;
    $d['passe'] = 0;
    meldung($d, ['gelegt', $d['dran'], count($neu), count($d['um'])]);
    if (!$d['hand'][$d['dran']]) { $d['phase'] = 'ende'; $d['sieger'] = [$d['dran']]; }
    else weiter($d);
    return '';
}
function ziehen(array &$d): void {
    $d['neu'] = $d['um'] = [];
    if ($d['sack']) { $d['hand'][$d['dran']][] = array_pop($d['sack']); meldung($d, ['gezogen', $d['dran']]); }
    else {
        meldung($d, ['passt', $d['dran']]);
        if (++$d['passe'] >= count($d['sp'])) { // Niemand kann mehr: Es gewinnt, wer am wenigsten auf der Hand hat.
            $p = array_map(fn($h) => array_sum(array_map(fn($x) => zahl($x) ?: 20, $h)), $d['hand']);
            $d['phase'] = 'ende';
            $d['sieger'] = array_keys($p, min($p), true);
            return;
        }
    }
    weiter($d);
}

// ---------- Pärchen finden ----------
function aufdecken(array &$d, int $k): void {
    $s = $d['dran'];
    $m = $d['karten'][$k];
    if ($d['auf'] === null) { $d['auf'] = $k; meldung($d, ['auf', $s, $k, $m]); return; }
    $a = $d['auf'];
    $d['auf'] = null;
    if ($d['karten'][$a] !== $m) { meldung($d, ['daneben', $s, $k, $m, $a, $d['karten'][$a]]); weiter($d); return; }
    $d['fort'][$a] = $d['fort'][$k] = $s;
    $d['t0'] = time();
    meldung($d, ['paar', $s, $k, $m, $a]);
    if (!in_array(-1, $d['fort'], true)) {
        $n = array_count_values($d['fort']);
        $d['phase'] = 'ende';
        $d['sieger'] = array_keys($n, max($n), true);
    }
}
function zu(array $d): array { return array_keys(array_filter($d['fort'], fn($x, $k) => $x < 0 && $k !== $d['auf'], ARRAY_FILTER_USE_BOTH)); }
function mischen(array $s): array {
    for ($k = count($s) - 1; $k > 0; $k--) { $j = random_int(0, $k); [$s[$k], $s[$j]] = [$s[$j], $s[$k]]; }
    return $s;
}

// ---------- gemeinsam ----------
function weiter(array &$d): void {
    $d['dran'] = ($d['dran'] + 1) % count($d['sp']);
    $d['vers'] = $d['w'] = 0;
    $d['t0'] = time();
}
function vertreten(array &$d): void {
    if ($d['spiel'] === 'stall') {
        if (!$d['w']) { wuerfeln($d); return; }
        $L = laufbar($d, $d['w']);
        arsort($L); // das vorderste Huhn zuerst
        laufen($d, array_key_first($L), reset($L));
        return;
    }
    if ($d['spiel'] === 'paar') { $z = zu($d); aufdecken($d, $z[random_int(0, count($z) - 1)]); return; }
    if (drin($d)) { if (!($v = erstes($d['hand'][$d['dran']])) || legen($d, [...$d['tisch'], ...$v]) !== '') ziehen($d); return; }
    $v = vorschlag($d['hand'][$d['dran']], $d['tisch']);
    if (!$v) { ziehen($d); return; }
    $R = $d['tisch'];
    if ($v[1] < 0) $R[] = $v[0]; else array_push($R[$v[1]], ...$v[0]);
    if (legen($d, $R) !== '') ziehen($d);
}
// Wer weg ist, wird vertreten, bis sein Handy sich wieder meldet. Sind alle weg, bleibt das Spiel stehen.
function weg(array $d, int $s): bool { return time() - ($d['da'][$d['sp'][$s]['g']] ?? 0) > 60; }
function aus(array $d): bool { return time() - ($d['da'][$d['sp'][$d['dran']]['g']] ?? 0) > 15; }
// So viele Sekunden hat die Person noch, die dran ist. Die Zeit zählt immer erst ab Beginn ihres Zugs: drei Minuten, mit dunklem oder geschlossenem Handy eine.
function frist(array $d): int {
    $ende = $d['t0'] + 180;
    if (aus($d)) $ende = min($ende, 60 + max($d['t0'], $d['da'][$d['sp'][$d['dran']]['g']] ?? 0));
    return max(0, $ende - time());
}
function vertretung(array &$d): void {
    for ($i = 0; $i < 60 && $d['phase'] === 'spiel' && !empty($d['sp'][$d['dran']]['auto']) && weg($d, $d['dran']) && !frist($d);) {
        if (!array_filter($d['sp'], fn($x) => empty($x['auto']))) return;
        for ($s = $d['dran']; $i < 60 && $d['phase'] === 'spiel' && $d['dran'] === $s; $i++) vertreten($d);
    }
}
function start(array &$d, string $spiel, int $stufe = 1): void {
    $n = count($d['sp']);
    foreach ($d['sp'] as &$x) $x['auto'] = false;
    unset($x);
    $d = ['spiel' => $spiel, 'stufe' => $stufe, 'phase' => 'spiel', 'dran' => random_int(0, $n - 1), 't0' => time(), 'ev' => [], 'w' => 0, 'vers' => 0, 'sieger' => [], 'nr' => ($d['nr'] ?? 0) + 1] + $d;
    unset($d['pos'], $d['platz'], $d['sack'], $d['hand'], $d['tisch'], $d['neu'], $d['um'], $d['passe'], $d['raus'], $d['ort'], $d['karten'], $d['fort'], $d['auf']);
    if ($spiel === 'stall') {
        $d['platz'] = PLAETZE[$n];
        $d['pos'] = array_fill(0, $n, $n > 4 ? [0, -1] : [0, -1, -1]);
    } elseif ($spiel === 'paar') {
        $m = array_slice(mischen(range(0, MOTIVE - 1)), 0, PAARE[$d['stufe']]);
        $d += ['karten' => mischen([...$m, ...$m]), 'fort' => array_fill(0, 2 * count($m), -1), 'auf' => null];
    } else {
        $s = mischen(range(0, STEINE - 1));
        $d['hand'] = [];
        for ($k = 0; $k < $n; $k++) $d['hand'][] = array_splice($s, 0, 12);
        $d += ['sack' => $s, 'tisch' => [], 'neu' => [], 'passe' => 0, 'raus' => array_fill(0, $n, false)];
    }
    meldung($d, ['beginnt', $d['dran']]);
}
// Was ein Handy sehen darf: fremde Steine nur als Anzahl.
function sicht(array $d, string $g): array {
    $ich = array_keys(array_filter($d['sp'], fn($x) => $x['g'] === $g));
    $o = ['v' => $d['v'], 'z' => $d['z'], 'nr' => $d['nr'] ?? 0, 'spiel' => $d['spiel'], 'phase' => $d['phase'], 'ich' => $ich, 'leiter' => $d['leiter'] === $g,
        'sp' => array_map(fn($x) => ['n' => $x['n'], 'auto' => !empty($x['auto']), 'frei' => $x['g'] === ''], $d['sp']), 'dran' => $d['dran'] ?? 0, 'sieger' => $d['sieger'] ?? [], 'ev' => $d['ev'] ?? []] + zeit($d);
    if (isset($d['pos'])) $o += ['pos' => $d['pos'], 'platz' => $d['platz'], 'w' => $d['w'], 'wahl' => $d['phase'] === 'spiel' && $d['w'] ? (object)laufbar($d, $d['w']) : null];
    if (isset($d['karten'])) $o += ['fort' => $d['fort'], 'stufe' => $d['stufe'], 'karten' => array_map(fn($m, $f, $k) => $f >= 0 || $k === $d['auf'] ? $m : -1, $d['karten'], $d['fort'], array_keys($d['karten']))]; // Verdeckte Bilder verrät der Server nicht
    if (isset($d['hand'])) $o += ['raus' => $d['raus'] ?? null, 'ort' => $d['ort'] ?? [], 'tisch' => $d['tisch'], 'neu' => $d['neu'], 'um' => $d['um'] ?? [], 'sack' => count($d['sack']), 'zahl' => array_map('count', $d['hand']), 'hand' => (object)($d['phase'] === 'ende' ? $d['hand'] : array_intersect_key($d['hand'], array_flip($ich)))];
    return $o;
}
function darfVertreten(array $d): bool { return $d['phase'] === 'spiel' && !frist($d); }
function zeit(array $d): array { return $d['phase'] === 'spiel' ? ['fuer' => darfVertreten($d), 'rest' => frist($d), 'aus' => aus($d)] : ['fuer' => false]; }

if (PHP_SAPI === 'cli') return; // für tisch_test.php
if ($_SERVER['REQUEST_METHOD'] !== 'POST') raus(405, ['fehler' => 'Nur POST']);
if (stripos($_SERVER['CONTENT_TYPE'] ?? '', 'application/json') !== 0) raus(415, ['fehler' => 'JSON erwartet']);
$j = json_decode((string)file_get_contents('php://input', false, null, 0, 8000), true, 6);
if (!is_array($j)) raus(400, ['fehler' => 'Ungültige Anfrage']);
$do = $j['do'] ?? '';
$g = $j['g'] ?? '';
if (!is_string($g) || !preg_match('/^[0-9a-f]{32}$/D', $g)) raus(400, ['fehler' => 'Ungültige Anfrage']);
$spiel = in_array($j['spiel'] ?? '', ['stall', 'reihe', 'paar'], true) ? $j['spiel'] : null;

if ($do === 'neu') {
    if (!$spiel) raus(400, ['fehler' => 'Ungültige Anfrage']);
    if (!is_dir(DATEN)) @mkdir(DATEN, 0755);
    $n = 0;
    foreach (glob(DATEN . '/tisch-*.php') ?: [] as $x) if (@filemtime($x) < time() - RUHE) @unlink($x); else $n++;
    if ($n >= 300) raus(503, ['fehler' => 'Im Moment sind zu viele Spieltische offen. Bitte später noch einmal versuchen.']);
    $t = bin2hex(random_bytes(8));
    $f = @fopen(DATEN . "/tisch-$t.php", 'x');
    if (!$f || !fwrite($f, SCHUTZ . json_encode(['v' => 1, 'z' => 0, 'spiel' => $spiel, 'phase' => 'lobby', 'leiter' => $g, 'sp' => [], 'da' => []]))) raus(500, ['fehler' => 'Ordner daten ist nicht beschreibbar']);
    raus(200, ['t' => $t]);
}

$t = $j['t'] ?? '';
if (!is_string($t) || !preg_match('/^[0-9a-f]{16}$/D', $t) || !($f = @fopen(DATEN . "/tisch-$t.php", 'r+'))) raus(404, ['fehler' => 'Diesen Spieltisch gibt es nicht mehr']);
flock($f, LOCK_EX);
$d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
if (!is_array($d)) raus(500, ['fehler' => 'Dieser Spieltisch ist beschädigt']);
$schreib = false;
$neu = false;
$fehler = '';
// Ein Handy mit dunklem Bildschirm oder anderer App davor zählt nicht als da. Sobald es wieder offen ist, endet die Vertretung von selbst.
$offen = ($j['sicht'] ?? true) !== false;
if ($offen) foreach ($d['sp'] as &$x) if ($x['g'] === $g && !empty($x['auto'])) { $x['auto'] = false; $d['v']++; $schreib = true; }
unset($x);
if ($offen && (isset($d['da'][$g]) || count($d['da']) < 40)) if (time() - ($d['da'][$g] ?? 0) > 4) { $d['da'][$g] = time(); $schreib = true; }

$ruht = $d['phase'] !== 'spiel';
$meins = !$ruht && $d['sp'][$d['dran']]['g'] === $g;
$mit = (bool)array_filter($d['sp'], fn($x) => $x['g'] === $g);
// Ein doppelter Tipp oder eine wiederholte Anfrage trägt noch die alte Zugnummer und ändert nichts mehr.
$frisch = ($j['z'] ?? null) === $d['z'];
if ($do === 'dazu') {
    $n = name($j['name'] ?? '');
    $da = array_keys(array_filter($d['sp'], fn($x) => mb_strtolower($x['n']) === mb_strtolower($n)));
    if ($n === '') $fehler = 'Bitte einen Namen eintragen';
    elseif ($da) {
        // Gleicher Name von einem anderen Gerät: Platz übernehmen, wenn das alte Gerät weg ist.
        $x = &$d['sp'][$da[0]];
        if (($j['frei'] ?? false) === true) $fehler = $n . ' ist schon dabei';
        elseif ($x['g'] === $g) $fehler = $n . ' ist schon dabei';
        elseif (time() - ($d['da'][$x['g']] ?? 0) < 20) $fehler = 'Den Namen gibt es hier schon. Nimm bitte einen anderen.';
        else { $x['g'] = $g; $x['auto'] = false; $neu = true; }
        unset($x);
    }
    elseif (!$ruht) $fehler = 'Das Spiel läuft schon. Beim nächsten bist du dabei.';
    elseif (count($d['sp']) >= 6) $fehler = 'Mehr als sechs können nicht mitspielen';
    else { $d['sp'][] = ['n' => $n, 'g' => ($j['frei'] ?? false) === true && $d['leiter'] === $g ? '' : $g]; /* leer: Platz für ein Handy, das gleich kommt */ if ($d['phase'] === 'ende') $d['phase'] = 'lobby'; $neu = true; }
} elseif ($do === 'raus') {
    $k = $j['k'] ?? -1;
    if ($ruht && $frisch && is_int($k) && isset($d['sp'][$k]) && ($d['sp'][$k]['g'] === $g || $d['leiter'] === $g)) { array_splice($d['sp'], $k, 1); $d['phase'] = 'lobby'; $neu = true; }
} elseif ($do === 'start') {
    if ($ruht && $frisch && ($mit || $d['leiter'] === $g)) {
        if (count($d['sp']) < 2) $fehler = 'Dafür braucht ihr mindestens zwei Namen';
        else { start($d, $spiel ?? $d['spiel'], ($j['stufe'] ?? $d['stufe'] ?? 1) === 2 ? 2 : 1); $neu = true; }
    }
} elseif ($do === 'ende') {
    if (!$ruht && $frisch && ($mit || $d['leiter'] === $g)) { $d['phase'] = 'lobby'; $neu = true; }
} elseif ($do === 'da') {
    foreach ($d['sp'] as &$x) if ($x['g'] === $g && !empty($x['auto'])) { $x['auto'] = false; $neu = true; }
    unset($x);
} elseif ($do === 'fuer') {
    if (!$ruht && $frisch && $mit && darfVertreten($d)) {
        $s = $d['dran'];
        $d['sp'][$s]['auto'] = weg($d, $s); // Ist das Handy offen, gilt die Vertretung nur für diesen Zug.
        for ($i = 0; $i < 60 && $d['phase'] === 'spiel' && $d['dran'] === $s; $i++) vertreten($d);
        $neu = true;
    }
} elseif ($do === 'wurf') {
    if ($meins && $frisch && $d['spiel'] === 'stall' && !$d['w']) { wuerfeln($d); $neu = true; }
} elseif ($do === 'huhn') {
    $k = $j['k'] ?? -1;
    if ($meins && $frisch && $d['spiel'] === 'stall' && $d['w'] && is_int($k) && isset(($L = laufbar($d, $d['w']))[$k])) { laufen($d, $k, $L[$k]); $neu = true; }
} elseif ($do === 'karte') {
    if ($meins && $frisch && $d['spiel'] === 'paar' && in_array($j['k'] ?? null, zu($d), true)) { aufdecken($d, $j['k']); $neu = true; }
} elseif ($do === 'lege') {
    if ($meins && $frisch && $d['spiel'] === 'reihe') { $fehler = legen($d, $j['r'] ?? null, $j['o'] ?? null); $neu = $fehler === ''; }
} elseif ($do === 'zieh') {
    if ($meins && $frisch && $d['spiel'] === 'reihe') { ziehen($d); $neu = true; }
} elseif ($do !== 'poll' && $do !== 'tipp') raus(400, ['fehler' => 'Ungültige Anfrage']);

// Die Frist läuft ab, ohne dass jemand tippt: Dann stößt die nächste Abfrage die Vertretung an.
if (!$neu) { $w = $d['ev'] ?? []; vertretung($d); $neu = ($d['ev'] ?? []) !== $w; }
else vertretung($d);
if ($neu) {
    $d['v']++;
    $d['z']++;
    $schreib = true;
}
if ($schreib) {
    $s = SCHUTZ . json_encode($d, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    rewind($f);
    if (fwrite($f, $s) !== strlen($s) || !ftruncate($f, strlen($s)) || !fflush($f)) raus(500, ['fehler' => 'Speichern hat nicht geklappt']);
}
flock($f, LOCK_UN);
$o = $do === 'poll' && ($j['v'] ?? 0) === $d['v'] ? ['v' => $d['v']] + zeit($d) : sicht($d, $g);
if ($do === 'tipp' && $meins && $d['spiel'] === 'reihe') $o['tipp'] = drin($d) ? ['raus' => erstes($d['hand'][$d['dran']])] : vorschlag($d['hand'][$d['dran']], $d['tisch']);
if ($fehler !== '') $o['fehler'] = $fehler;
$o['seite'] = (int)@filemtime(__DIR__ . '/tisch.html');
raus(200, $o);
