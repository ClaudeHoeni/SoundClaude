<?php
// SoundClaude-Bibliothek: Sounds im Ordner „bibliothek“ auflisten, holen, speichern, löschen.
// Zugang nur mit gültigem Nextcloud-Login (gleiches App-Passwort wie für die Songs).
$NEXTCLOUD = getenv('SC_NEXTCLOUD') ?: 'https://nextcloudy.3dib.de';
$DIR = __DIR__ . '/bibliothek';
const EXT = ['mp3', 'wav', 'ogg', 'oga', 'opus', 'm4a', 'aac', 'flac', 'aif', 'aiff', 'webm', 'mp4', 'amr', '3gp'];
const MAX = 100 * 1024 * 1024;

header('Cache-Control: no-store');
if (!is_dir($DIR)) mkdir($DIR, 0755, true);
// direkter Abruf über die Webadresse gesperrt – nur über dieses Skript
if (!file_exists("$DIR/.htaccess")) file_put_contents("$DIR/.htaccess", "Require all denied\n");

// Login prüfen: Nextcloud fragen, Ergebnis 10 min merken (sonst eine Rückfrage pro Sound)
$auth = $_SERVER['HTTP_X_SC_AUTH'] ?? '';
$cache = sys_get_temp_dir() . '/sc_' . hash('sha256', $auth . __DIR__);
if ($auth === '' || !(is_file($cache) && time() - filemtime($cache) < 600)) {
    $ch = curl_init("$NEXTCLOUD/ocs/v2.php/cloud/user?format=json");
    curl_setopt_array($ch, [CURLOPT_HTTPHEADER => ["Authorization: $auth", 'OCS-APIRequest: true'], CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20]);
    curl_exec($ch);
    if (curl_getinfo($ch, CURLINFO_HTTP_CODE) !== 200) { http_response_code(401); exit('Nicht angemeldet'); }
    touch($cache);
}

$m = $_SERVER['REQUEST_METHOD'];
$f = $_GET['f'] ?? null;
if ($f === null) { // Liste
    if ($m !== 'GET') { http_response_code(405); exit; }
    $out = [];
    foreach (scandir($DIR) as $n) if (in_array(strtolower(pathinfo($n, PATHINFO_EXTENSION)), EXT, true))
        $out[] = ['name' => $n, 'size' => filesize("$DIR/$n"), 'mtime' => filemtime("$DIR/$n")];
    header('Content-Type: application/json');
    exit(json_encode($out));
}

// Dateiname prüfen: kein Pfad, nur Audio/Video-Endungen
$f = basename($f);
if ($f === '' || $f[0] === '.' || !in_array(strtolower(pathinfo($f, PATHINFO_EXTENSION)), EXT, true)) { http_response_code(400); exit('Dateityp nicht erlaubt'); }
$path = "$DIR/$f";

if ($m === 'GET') {
    if (!is_file($path)) { http_response_code(404); exit; }
    header('Content-Type: application/octet-stream');
    header('Content-Length: ' . filesize($path));
    readfile($path);
} elseif ($m === 'PUT') {
    $len = (int)($_SERVER['CONTENT_LENGTH'] ?? 0);
    if ($len <= 0 || $len > MAX) { http_response_code(413); exit('Datei zu groß (max. 100 MB)'); }
    $tmp = "$path.part";
    $n = stream_copy_to_stream(fopen('php://input', 'rb'), fopen($tmp, 'wb'));
    if ($n !== $len) { @unlink($tmp); http_response_code(400); exit('Upload unvollständig'); }
    rename($tmp, $path); // erst vollständige Datei sichtbar machen
    http_response_code(201);
} elseif ($m === 'DELETE') {
    if (is_file($path)) unlink($path);
    http_response_code(204);
} else http_response_code(405);
