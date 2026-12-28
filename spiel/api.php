<?php
// Die Handys fragen hier alle zwei Sekunden nach. Dauerverbindungen würden auf Webhosting alle PHP-Prozesse belegen.
require __DIR__ . '/runde.inc.php';
ini_set('display_errors', '0');

function antwort(int $code, array $o): void {
    http_response_code($code);
    kopf('application/json');
    echo json_encode($o, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}
function sauber($s, int $n): string {
    $s = is_scalar($s) ? (string)$s : '';
    $s = trim((string)preg_replace('/[\x00-\x1f\x7f,\s]+/u', ' ', $s));
    return preg_match('/^.{0,' . $n . '}/u', $s, $t) ? trim($t[0]) : '';
}

if ($_SERVER['REQUEST_METHOD'] !== 'POST') antwort(405, ['error' => 'Nur POST']);
if (stripos($_SERVER['CONTENT_TYPE'] ?? '', 'application/json') !== 0) antwort(415, ['error' => 'JSON erwartet']);
$roh = (string)file_get_contents('php://input', false, null, 0, 20001);
if (strlen($roh) > 20000) antwort(413, ['error' => 'Zu groß']);
$j = json_decode($roh, true, 16);
if (!is_array($j)) antwort(400, ['error' => 'Ungültige Anfrage']);

$id = kennung($j['m'] ?? $j['r'] ?? null);
$s = schluessel($id);
$master = passt($s['m'] ?? null, $j['m'] ?? null);
if (!$master && !passt($s['r'] ?? null, $j['r'] ?? null)) antwort(403, ['error' => 'Falscher Link']);
$do = $j['do'] ?? '';
if (!in_array($do, ['poll', 'state', 'answer', 'info'], true)) antwort(400, ['error' => 'Ungültige Anfrage']);
if (in_array($do, ['state', 'info'], true) && !$master) antwort(403, ['error' => 'Nur für den Spielmacher']);
if ($do === 'state' && !is_array($j['state'] ?? null)) antwort(400, ['error' => 'Ungültige Anfrage']);

$f = @fopen(datei($id, 'stand'), 'c+');
if (!$f || !flock($f, LOCK_EX)) antwort(500, ['error' => 'Ordner daten ist nicht beschreibbar']);
$d = json_decode(substr((string)stream_get_contents($f), strlen(SCHUTZ)), true);
$d = (is_array($d) ? $d : []) + ['state' => null, 'at' => 0, 'key' => '', 'by' => [], 'da' => [], 'master' => 0];
$jetzt = (int)round(microtime(true) * 1000);
$neu = false;
$code = 200;
$aus = ['ok' => true];

// Anwesend ist, wer sich in den letzten zehn Sekunden gemeldet hat.
$da = array_filter($d['da'], fn($x) => $jetzt - $x[1] < 10000);
if ($do === 'poll' && $master && $jetzt - $d['master'] > 3000) { $d['master'] = $jetzt; $neu = true; }
if ($do === 'poll' && !$master && ($n = sauber($j['name'] ?? '', 20)) !== '') {
    $k = '_' . $n; // Vorsatz, damit PHP Namen wie "7" nicht in Zahlen umwandelt
    if (isset($da[$k]) ? $jetzt - $da[$k][1] > 3000 : count($da) < 60) { $da[$k] = [$n, $jetzt]; $d['da'] = $da; $neu = true; }
}
$namen = array_column(array_values($da), 0);

if ($do === 'state') {
    $d['state'] = $j['state'];
    $d['at'] = max($jetzt, $d['at'] + 1);
    $key = $j['state']['key'] ?? '';
    if (is_string($key) && $key !== '' && $key !== $d['key']) { $d['key'] = $key; $d['by'] = []; }
    $neu = true;
} elseif ($do === 'answer') {
    $n = sauber($j['name'] ?? '', 20);
    $a = sauber(str_replace(',', "\u{201A}", is_scalar($j['a'] ?? null) ? (string)$j['a'] : ''), 60);
    $a = str_replace("\u{201A}", ',', $a);
    $key = $d['state']['key'] ?? '';
    // Nach dem Auflösen zählt keine Antwort mehr.
    if ($n === '' || $a === '' || $key === '' || ($j['key'] ?? null) !== $key || !empty($d['state']['open'])) { $code = 409; $aus = ['error' => 'Zu spät']; }
    elseif (count($d['by']) >= 60 && !isset($d['by']['_' . $n])) { $code = 429; $aus = ['error' => 'Zu viele Mitspieler']; }
    else { $d['by']['_' . $n] = [$n, $a]; $neu = true; }
} elseif ($do === 'info') {
    $aus = ['phones' => $namen, 'master' => $jetzt - $d['master'] < 10000];
} elseif ($master) {
    $aus = ['answers' => ['key' => $d['key'], 'by' => (object)array_column(array_values($d['by']), 1, 0)], 'names' => $namen, 'r' => $s['r']];
} else {
    $aus = ['at' => $d['at'], 'state' => $d['state'], 'age' => $jetzt - $d['at']];
}

if ($neu) {
    $t = SCHUTZ . json_encode($d, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    rewind($f);
    if (fwrite($f, $t) !== strlen($t) || !ftruncate($f, strlen($t)) || !fflush($f)) { $code = 500; $aus = ['error' => 'Speichern hat nicht geklappt']; }
}
flock($f, LOCK_UN);
antwort($code, $aus);
