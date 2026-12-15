<?php
// KI-Trennung eines Songs in Gesang, Schlagzeug, Bass und Rest.
// Der Webspace kann kein KI-Modell rechnen: Er nimmt die Datei an, startet die GitHub-Aktion „KI-Trennung“ (Demucs)
// und hält Ein- und Ausgabe bereit. App/Browser fragen alle paar Sekunden nach dem Stand.
// Zugang: Nextcloud-Login (wie lib.php) – oder der Schlüssel der GitHub-Aktion (X-SC-Key).
$NEXTCLOUD = getenv('SC_NEXTCLOUD') ?: 'https://nextcloudy.3dib.de';
$API = getenv('SC_GITHUB_API') ?: 'https://api.github.com/repos/ClaudeHoeni/SoundClaude/actions/workflows/separate.yml/dispatches';
$DIR = __DIR__ . '/trennung';
const MAX = 80 * 1024 * 1024;
const EXT = ['mp3', 'wav', 'ogg', 'oga', 'opus', 'm4a', 'aac', 'flac', 'aif', 'aiff', 'webm', 'mp4', 'amr', '3gp', 'mkv', 'mov'];
const STATES = ['wartet', 'laeuft', 'fertig', 'fehler'];

header('Cache-Control: no-store');
// sep.config.php legt der Release-Lauf an (Secret SEP_TOKEN): ['token' => GitHub-Token, 'key' => Schlüssel der Aktion]
$cfg = is_file(__DIR__ . '/sep.config.php') ? include __DIR__ . '/sep.config.php' : null;
if (!$cfg) { http_response_code(503); exit('KI-Trennung ist noch nicht eingerichtet (GitHub-Secret SEP_TOKEN fehlt).'); }
if (!is_dir($DIR)) mkdir($DIR, 0755, true);
if (!file_exists("$DIR/.htaccess")) file_put_contents("$DIR/.htaccess", "Require all denied\n");
foreach (glob("$DIR/*", GLOB_ONLYDIR) as $d) if (time() - filemtime($d) > 86400) rm_dir($d); // nach einem Tag aufräumen

function rm_dir(string $d) { foreach (glob("$d/*") as $f) unlink($f); rmdir($d); }
function state(string $d, array $s) { file_put_contents("$d/status.json", json_encode($s + json_decode(@file_get_contents("$d/status.json") ?: '{}', true))); }

$worker = hash_equals($cfg['key'], $_SERVER['HTTP_X_SC_KEY'] ?? '');
if (!$worker) { // Login prüfen wie in lib.php, 10 min merken
    $auth = $_SERVER['HTTP_X_SC_AUTH'] ?? '';
    $cache = sys_get_temp_dir() . '/sc_' . hash('sha256', $auth . __DIR__);
    if ($auth === '' || !(is_file($cache) && time() - filemtime($cache) < 600)) {
        $ch = curl_init("$NEXTCLOUD/ocs/v2.php/cloud/user?format=json");
        curl_setopt_array($ch, [CURLOPT_HTTPHEADER => ["Authorization: $auth", 'OCS-APIRequest: true'], CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20]);
        curl_exec($ch);
        if (curl_getinfo($ch, CURLINFO_HTTP_CODE) !== 200) { http_response_code(401); exit('Nicht angemeldet'); }
        touch($cache);
    }
}

$m = $_SERVER['REQUEST_METHOD'];
$job = $_GET['job'] ?? '';
if ($job === '') { // neuer Auftrag: PUT sep.php?ext=mp3 mit der Datei als Inhalt
    if ($worker || $m !== 'PUT') { http_response_code(405); exit; }
    $ext = strtolower($_GET['ext'] ?? '');
    if (!in_array($ext, EXT, true)) { http_response_code(415); exit('Dateiformat wird nicht unterstützt'); }
    $job = bin2hex(random_bytes(8));
    $d = "$DIR/$job"; mkdir($d);
    $in = fopen('php://input', 'rb'); $out = fopen("$d/quelle.$ext", 'wb');
    $n = stream_copy_to_stream($in, $out, MAX + 1); fclose($out);
    if ($n < 1000 || $n > MAX) { rm_dir($d); http_response_code(413); exit('Datei leer oder größer als 80 MB'); }
    // htdemucs = 4 Spuren, htdemucs_6s = + Gitarre/Klavier, fein = genaueres Modell + Schlagzeug/Rest weiter aufgeteilt, fein6 = fein mit Gitarre/Klavier
    $model = in_array($_GET['model'] ?? '', ['htdemucs_6s', 'fein', 'fein6'], true) ? $_GET['model'] : 'htdemucs';
    state($d, ['state' => 'wartet', 'in' => "quelle.$ext", 'model' => $model, 't' => time()]);
    $ch = curl_init($API);
    curl_setopt_array($ch, [CURLOPT_POST => true, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20,
        CURLOPT_POSTFIELDS => json_encode(['ref' => 'main', 'inputs' => ['job' => $job]]),
        CURLOPT_HTTPHEADER => ['Authorization: Bearer ' . $cfg['token'], 'Accept: application/vnd.github+json', 'User-Agent: SoundClaude', 'Content-Type: application/json']]);
    $r = curl_exec($ch);
    if (curl_getinfo($ch, CURLINFO_HTTP_CODE) !== 204) { rm_dir($d); http_response_code(502); exit('GitHub-Aktion ließ sich nicht starten: ' . substr((string)$r, 0, 200)); }
    header('Content-Type: application/json'); exit(json_encode(['job' => $job]));
}

if (!preg_match('/^[0-9a-f]{16}$/', $job) || !is_dir($d = "$DIR/$job")) { http_response_code(404); exit('Auftrag unbekannt oder abgelaufen'); }
$f = $_GET['f'] ?? '';
if ($f !== '' && !preg_match('/^(vocals|drums|kick|snare|cymbals|bass|guitar|piano|other|tonal|noise)\.mp3$/', $f)) { http_response_code(400); exit; }

if ($m === 'GET' && isset($_GET['in'])) { // Aktion holt die Eingabe
    if (!$worker) { http_response_code(403); exit; }
    $s = json_decode(file_get_contents("$d/status.json"), true);
    header('Content-Type: application/octet-stream'); readfile("$d/" . $s['in']); exit;
}
if ($m === 'GET' && $f !== '') { // fertige Einzelspur
    if (!is_file("$d/$f")) { http_response_code(404); exit; }
    header('Content-Type: audio/mpeg'); header('Content-Length: ' . filesize("$d/$f")); readfile("$d/$f"); exit;
}
if ($m === 'GET') { // Stand: {state, msg, stems}
    $s = json_decode(file_get_contents("$d/status.json"), true);
    $s['now'] = time(); // Serveruhr, damit die Restzeit nicht von der Uhr des Geräts abhängt
    $s['stems'] = array_values(array_filter(array_map('basename', glob("$d/*.mp3")), fn($n) => strpos($n, 'quelle.') !== 0));
    header('Content-Type: application/json'); exit(json_encode($s));
}
if ($m === 'PUT' && $f !== '') { // Aktion liefert eine Einzelspur
    if (!$worker) { http_response_code(403); exit; }
    $out = fopen("$d/$f", 'wb'); stream_copy_to_stream(fopen('php://input', 'rb'), $out, MAX); fclose($out); exit;
}
if ($m === 'POST') { // Aktion meldet Stand: ?state=laeuft|fertig|fehler&msg=…
    if (!$worker || !in_array($_GET['state'] ?? '', STATES, true)) { http_response_code(403); exit; }
    if ($_GET['state'] !== 'wartet') @unlink("$d/" . (json_decode(file_get_contents("$d/status.json"), true)['in'] ?? 'x')); // Eingabe nicht länger als nötig behalten
    if ($_GET['state'] === 'laeuft') { // mit Fortschritt in % (aus der Demucs-Ausgabe); Startzeit für die Restzeit-Schätzung
        $old = json_decode(file_get_contents("$d/status.json"), true);
        exit(state($d, ['state' => 'laeuft', 'pct' => max(0, min(100, (int)($_GET['pct'] ?? 0))), 'started' => $old['started'] ?? time()]));
    }
    exit(state($d, ['state' => $_GET['state'], 'msg' => substr($_GET['msg'] ?? '', 0, 300)]));
}
if ($m === 'DELETE' && !$worker) { rm_dir($d); exit; }
http_response_code(405);
