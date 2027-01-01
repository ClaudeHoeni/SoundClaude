<?php
// Familienrunde: Gruppe anlegen, beitreten, einladen. Wer Mitglied ist, weist sich mit dem Schlüssel aus, den sein Gerät beim Beitreten bekommen hat.
require __DIR__ . '/runde.inc.php';
require __DIR__ . '/push.inc.php';
require __DIR__ . '/familie.inc.php';
ini_set('display_errors', '0');

function antwort(int $code, array $o): void {
    http_response_code($code);
    kopf('application/json');
    echo json_encode($o, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}
function text($s, int $n): string {
    $s = trim((string)preg_replace('/[\x00-\x1f\x7f\s]+/u', ' ', is_scalar($s) ? (string)$s : ''));
    return preg_match('/^.{0,' . $n . '}/u', $s, $t) ? trim($t[0]) : '';
}
$rufname = fn($s): string => text(str_replace(',', ' ', is_scalar($s) ? (string)$s : ''), 20); // Kommas trennen im Spiel die Namen.
$klein = fn(string $s): string => function_exists('mb_strtolower') ? mb_strtolower($s) : strtolower($s);

if ($_SERVER['REQUEST_METHOD'] !== 'POST') antwort(405, ['error' => 'Nur POST']);
if (stripos($_SERVER['CONTENT_TYPE'] ?? '', 'application/json') !== 0) antwort(415, ['error' => 'JSON erwartet']);
$roh = (string)file_get_contents('php://input', false, null, 0, 10001);
if (strlen($roh) > 10000) antwort(413, ['error' => 'Zu groß']);
$j = json_decode($roh, true, 8);
if (!is_array($j)) antwort(400, ['error' => 'Ungültige Anfrage']);
$do = $j['do'] ?? '';

if ($do === 'neu') {
    $name = text($j['titel'] ?? '', 30);
    $n = $rufname($j['name'] ?? '');
    if ($name === '' || $n === '') antwort(400, ['error' => 'Bitte beide Felder ausfüllen.']);
    if (!is_dir(DATEN)) @mkdir(DATEN, 0755);
    if (count(glob(DATEN . '/familie-????????.php') ?: []) >= 200) antwort(503, ['error' => 'Im Moment gibt es zu viele Familienrunden.']);
    $id = bin2hex(random_bytes(4));
    $k = bin2hex(random_bytes(16));
    $d = ['n' => $name, 'c' => bin2hex(random_bytes(8)), 'chef' => 'a0', 'nr' => 1, 'm' => ['a0' => ['n' => $n, 'g' => [hash('sha256', $k)], 'abo' => []]], 'einl' => []];
    if (!($f = @fopen(famdatei($id), 'x+')) || !famschreiben($f, $d)) antwort(500, ['error' => 'Speichern hat nicht geklappt.']);
    antwort(200, ['f' => $id, 'k' => $k]);
}

$id = is_string($j['f'] ?? null) ? $j['f'] : '';
$f = famoffen($id);
if (!$f) antwort(404, ['error' => 'Diese Familienrunde gibt es nicht mehr.']);
$d = famlesen($f);
$jetzt = time();

// Mit dem Einladungslink: nachsehen und beitreten.
if ($do === 'schau' || $do === 'rein') {
    if (!passt($d['c'] ?? null, $j['c'] ?? null)) antwort(403, ['error' => 'Dieser Einladungslink gilt nicht mehr. Lass dir einen neuen schicken.']);
    if ($do === 'schau') antwort(200, ['n' => $d['n'], 'm' => array_map(fn($x) => $x['n'], $d['m'])]);
    $k = bin2hex(random_bytes(16));
    $ich = $j['ich'] ?? null;
    if (is_string($ich) && isset($d['m'][$ich])) $d['m'][$ich]['g'] = array_slice([...$d['m'][$ich]['g'], hash('sha256', $k)], -6); // Dieselbe Person auf einem weiteren Gerät.
    else {
        $n = $rufname($j['name'] ?? '');
        if ($n === '') antwort(400, ['error' => 'Bitte trag deinen Namen ein.']);
        if (in_array($klein($n), array_map(fn($x) => $klein($x['n']), $d['m']), true)) antwort(409, ['error' => 'Den Namen gibt es hier schon. Bist du das, tippe oben darauf. Sonst nimm einen anderen.']);
        if (count($d['m']) >= 40) antwort(429, ['error' => 'Die Familienrunde ist voll.']);
        $d['m']['a' . $d['nr']++] = ['n' => $n, 'g' => [hash('sha256', $k)], 'abo' => []];
    }
    antwort(famschreiben($f, $d) ? 200 : 500, ['f' => $id, 'k' => $k]);
}

$h = is_string($j['k'] ?? null) ? hash('sha256', $j['k']) : '';
$ich = null;
foreach ($d['m'] as $k => $x) if (in_array($h, $x['g'], true)) $ich = $k;
if ($ich === null) antwort(403, ['error' => 'Du gehörst nicht mehr zu dieser Familienrunde.']);
$andere = array_values(array_diff(array_keys($d['m']), [$ich]));
$chef = $ich === $d['chef'];
$neu = false;
$ziele = [];
$aus = ['ok' => true];
$code = 200;

$ziele = famtag($d, $neu);

// Einladungen gelten einen Tag und nur, solange die Runde läuft.
$d['einl'] = array_values(array_filter($d['einl'], function ($e) use ($jetzt) {
    $r = kennung($e['r']);
    $s = stand($r);
    return $jetzt - $e['t'] < 86400 && passt(schluessel($r)['r'] ?? null, $e['r']) && !isset($s['weiter']) && !in_array($s['state']['view'] ?? '', ['ende', 'tsieg'], true);
}));

if ($do === 'info') {
    // Der eigene Anstoß kommt gerade erst an, geschrieben wird nur, wenn der Tag gewechselt hat.
    if ($neu) famschreiben($f, $d);
    fclose($f);
    if ($ziele) anstossen(array_slice($ziele, 0, 100));
    antwort(200, ['neu' => $d['m'][$ich]['neu'] ?? null, 'jetzt' => $jetzt]);
} elseif ($do === 'push') {
    $ziel = $j['ziel'] ?? null;
    if ($ziel === null) antwort(200, ['k' => ($k = pushschluessel()) ? b64($k[1]) : '']);
    if (!pushziel($ziel)) antwort(400, ['error' => 'Unbekannter Dienst']);
    foreach ($d['m'] as $k => $x) $d['m'][$k]['abo'] = array_diff($x['abo'] ?? [], [$ziel]);
    $d['m'][$ich]['abo'][substr($h, 0, 16)] = $ziel;
    if (($j['probe'] ?? false) === true) $ziele = [...$ziele, ...famsagen($d, [$ich], 'Benachrichtigung ist an', 'So meldet sich „' . $d['n'] . '“.')];
    $neu = true;
} elseif ($do === 'einladen') {
    // Ohne eigene Runde wird eine neue angelegt. Mit Master-Code gilt die Einladung für die Runde, die gerade im Warteraum steht.
    $m = $j['m'] ?? null;
    if ($m === null) $s = anlegen();
    else { $s = schluessel(kennung($m)); if (!passt($s['m'] ?? null, $m)) antwort(403, ['error' => 'Falscher Link']); }
    if (!is_array($s)) antwort(503, ['error' => $s]);
    $alt = array_values(array_filter($d['einl'], fn($e) => $e['r'] === $s['r']))[0]['t'] ?? 0;
    if ($m === null) merken($s['m']);
    $aus = ['m' => $s['m'], 'n' => count($andere)];
    if ($jetzt - $alt >= 30) { // zweimal getippt
        $d['einl'] = array_slice([...array_filter($d['einl'], fn($e) => $e['r'] !== $s['r']), ['w' => $ich, 'r' => $s['r'], 't' => $jetzt]], -5);
        $ziele = [...$ziele, ...famsagen($d, $andere, $d['m'][$ich]['n'] . ' lädt zum Spielen ein', 'Familienrunde „' . $d['n'] . '“. Antippen, um mitzuspielen.')];
        $neu = true;
    }
} elseif ($do === 'antw') {
    // Geantwortet wird auf die neueste Frage, auch noch nach 19 Uhr.
    $n = count($d['tage']) - 1;
    $t = text($j['a'] ?? '', 200);
    if ($n < 0 || $d['tage'][$n]['d'] !== ($j['d'] ?? null) || $t === '') { $code = 409; $aus = ['error' => 'Inzwischen gibt es eine neue Frage.']; }
    else { $d['tage'][$n]['a'][$ich] = [$d['m'][$ich]['n'], $t]; $neu = true; }
} elseif ($do === 'still') {
    $d['m'][$ich]['still'] = ($j['an'] ?? false) !== true;
    $neu = true;
} elseif ($do === 'raus') {
    // Selbst verlassen darf jeder, andere herausnehmen nur, wer die Gruppe angelegt hat. Danach gilt der alte Einladungslink nicht mehr.
    $wen = is_string($j['wen'] ?? null) ? $j['wen'] : $ich;
    if (!isset($d['m'][$wen]) || ($wen !== $ich && !$chef)) antwort(403, ['error' => 'Das darf nur, wer die Familienrunde angelegt hat.']);
    unset($d['m'][$wen]);
    if ($wen !== $ich) $d['c'] = bin2hex(random_bytes(8));
    if (!$d['m']) { famloeschen($id, $d); antwort(200, ['ok' => true]); }
    if (!isset($d['m'][$d['chef']])) $d['chef'] = (string)array_key_first($d['m']);
    $d['einl'] = array_values(array_filter($d['einl'], fn($e) => $e['w'] !== $wen));
    $neu = true;
} elseif ($do === 'stand') {
    $aus = ['n' => $d['n'], 'c' => $d['c'], 'ich' => $ich, 'chef' => $d['chef'], 'm' => array_map(fn($x) => $x['n'], $d['m']), 'an' => isset($d['m'][$ich]['abo'][substr($h, 0, 16)]),
        'einl' => array_map(fn($e) => ['w' => $d['m'][$e['w']]['n'] ?? '', 'selbst' => $e['w'] === $ich, 'r' => $e['r'], 't' => $e['t']], $d['einl']),
        'still' => !empty($d['m'][$ich]['still']),
        // Vor 19 Uhr ist nur zu sehen, wer geantwortet hat.
        'tage' => array_map(fn($x) => ['d' => $x['d'], 'q' => $x['q'], 'z' => $x['z'], 'ich' => $x['a'][$ich][1] ?? null, 'a' => $x['z'] ? array_values($x['a']) : array_map(fn($y) => [$y[0]], array_values($x['a']))], array_reverse(array_slice($d['tage'], -15)))];
} else antwort(400, ['error' => 'Ungültige Anfrage']);

if ($neu && !famschreiben($f, $d)) { $code = 500; $aus = ['error' => 'Speichern hat nicht geklappt.']; $ziele = []; }
fclose($f);
if ($ziele) anstossen(array_slice($ziele, 0, 100));
antwort($code, $aus);
