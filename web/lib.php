<?php
// SoundClaude-Bibliothek: Sounds im Ordner „bibliothek“ auflisten, holen, speichern, löschen.
// Zugang nur mit gültigem Nextcloud-Login (gleiches App-Passwort wie für die Songs).
$NEXTCLOUD = getenv('SC_NEXTCLOUD') ?: 'https://nextcloudy.3dib.de';
$DIR = __DIR__ . '/bibliothek';
const EXT = ['mp3', 'wav', 'ogg', 'oga', 'opus', 'm4a', 'aac', 'flac', 'aif', 'aiff', 'webm', 'mp4', 'amr', '3gp'];
const MAX = 100 * 1024 * 1024;
const CATS = ['Instruments', 'Drums & Percussion', 'Loops', 'Nature', 'Ambient', 'Cinematic', 'SFX', 'Electronic', 'Eigene', 'Instrumente'];

header('Cache-Control: no-store');
if (!is_dir($DIR)) mkdir($DIR, 0755, true);
foreach (CATS as $c) if (!is_dir("$DIR/$c")) mkdir("$DIR/$c", 0755);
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
$isSound = fn($n) => $n !== '' && $n[0] !== '.' && in_array(strtolower(pathinfo($n, PATHINFO_EXTENSION)), EXT, true);
if (isset($_GET['quellen'])) { // Herkunft und Lizenzen der mitgelieferten Sounds
    header('Content-Type: text/plain; charset=utf-8');
    exit(is_file("$DIR/QUELLEN.txt") ? file_get_contents("$DIR/QUELLEN.txt") : 'Noch keine Quellenliste.');
}
// Tags und Notizen je Sound: bibliothek/meta.json {"Kategorie/Datei": {"tags": [...], "note": "..."}}
$META = "$DIR/meta.json";
function meta_edit(string $file, callable $fn) { // mit Sperre, damit gleichzeitige Änderungen nichts verlieren
    $h = fopen($file, 'c+'); flock($h, LOCK_EX);
    $m = json_decode(stream_get_contents($h) ?: '{}', true) ?: [];
    $m = $fn($m);
    ftruncate($h, 0); rewind($h); fwrite($h, json_encode($m ?: new stdClass(), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)); // leer = {} statt []
    flock($h, LOCK_UN); fclose($h);
}
// Link-Bibliothek: externe Sound-Quellen (bibliothek/links.json), von allen Geräten gemeinsam gepflegt
const LINKS = [
    ['name' => 'Soundza', 'url' => 'https://soundza.com/', 'note' => 'Lizenzfrei, auch kommerziell, ohne Namensnennung. Nicht: einzelne Sounds weiterverkaufen oder KI damit trainieren.'],
    ['name' => 'sample.cloud – Natur', 'url' => 'https://sample.cloud/sound-effects/nature', 'note' => 'Echte Naturaufnahmen. Teils CC0, teils CC BY 3.0 (Namensnennung nötig) – Lizenz je Sound prüfen. Download mit kostenlosem Konto.'],
    ['name' => 'SFX Free – Natur', 'url' => 'https://sfxfree.com/category/nature', 'note' => 'CC0, ohne Anmeldung und ohne Namensnennung. Gute Quelle für echte Naturaufnahmen.'],
    ['name' => 'SlapAlert Sounds', 'url' => 'https://slapalert.com/sounds/', 'note' => 'CC0, ohne Anmeldung (E-Mail nur für das ZIP-Paket).'],
    ['name' => 'GetAssetPack (Suchkatalog)', 'url' => 'https://getassetpack.com', 'note' => 'Sucht in ca. 80 Shops. Lizenzen gemischt (CC0, CC BY, nur nicht-kommerziell, Shop-Lizenzen) – je Eintrag prüfen.'],
    ['name' => 'Freesound', 'url' => 'https://freesound.org/search/?f=license:%22Creative+Commons+0%22', 'note' => 'Riesige Sammlung; Link filtert auf CC0. Konto zum Herunterladen nötig.'],
    ['name' => 'Audio Tools Sample Pack', 'url' => 'https://audiotools.com.ar/samplepack/', 'note' => 'CC0. Bereits in der Bibliothek.'],
    ['name' => 'Versilian Community Sample Library (VCSL)', 'url' => 'https://github.com/sgossner/VCSL', 'note' => 'CC0, akustische Instrumente und Percussion. Teilweise in der Bibliothek.'],
    ['name' => 'Kenney Audio', 'url' => 'https://kenney.nl/assets/category:Audio', 'note' => 'CC0, Spiel- und Interface-Geräusche.'],
    ['name' => 'OpenGameArt – CC0 Sound Effects', 'url' => 'https://opengameart.org/content/cc0-sound-effects', 'note' => 'CC0-Sammlung, Lizenz je Paket prüfen.'],
    ['name' => 'smpldsnds Drum Machines', 'url' => 'https://github.com/smpldsnds/drum-machines', 'note' => 'Public Domain, klassische Drum-Computer. Teilweise in der Bibliothek.'],
];
if (isset($_GET['links'])) {
    $LF = "$DIR/links.json";
    if ($m === 'GET') { header('Content-Type: application/json'); exit(is_file($LF) ? file_get_contents($LF) : json_encode(LINKS, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)); }
    if ($m !== 'POST') { http_response_code(405); exit; }
    $in = json_decode(file_get_contents('php://input'), true);
    if (!is_array($in) || count($in) > 500) { http_response_code(400); exit('Ungültige Liste'); }
    $out = [];
    foreach ($in as $l) {
        $url = trim((string)($l['url'] ?? ''));
        if (!preg_match('#^https?://#i', $url) || strlen($url) > 500) continue; // nur Web-Adressen, kein javascript: o. Ä.
        $out[] = ['name' => mb_substr(trim((string)($l['name'] ?? '')) ?: $url, 0, 100), 'url' => $url, 'note' => mb_substr(trim((string)($l['note'] ?? '')), 0, 1000)];
    }
    file_put_contents($LF, json_encode($out, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES), LOCK_EX);
    exit(json_encode($out, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
}
if (isset($_GET['meta']) && !isset($_GET['f'])) {
    header('Content-Type: application/json');
    exit(is_file($META) ? file_get_contents($META) : '{}');
}
$f = $_GET['f'] ?? null;
if ($f === null) { // Liste: Kategorie-Ordner (eine Ebene) und lose Dateien
    if ($m !== 'GET') { http_response_code(405); exit; }
    $out = [];
    foreach (scandir($DIR) as $c) {
        if ($c[0] === '.') continue;
        if (is_dir("$DIR/$c")) { foreach (scandir("$DIR/$c") as $n) if ($isSound($n)) $out[] = ['name' => "$c/$n", 'cat' => $c, 'size' => filesize("$DIR/$c/$n")]; }
        elseif ($isSound($c)) $out[] = ['name' => $c, 'cat' => 'Eigene', 'size' => filesize("$DIR/$c")];
    }
    header('Content-Type: application/json');
    exit(json_encode($out));
}

// Pfad prüfen: höchstens „Kategorie/Datei“, keine Tricks, nur Audio/Video-Endungen
$parts = explode('/', $f);
$file = array_pop($parts);
$cat = $parts[0] ?? '';
if (count($parts) > 1 || !$isSound($file) || $file !== basename($file) || ($cat !== '' && ($cat[0] === '.' || $cat !== basename($cat)))) { http_response_code(400); exit('Pfad nicht erlaubt'); }
if ($cat !== '' && !is_dir("$DIR/$cat")) {
    if ($m !== 'PUT' || !in_array($cat, CATS, true)) { http_response_code(404); exit('Kategorie unbekannt'); }
    mkdir("$DIR/$cat", 0755);
}
$path = $cat === '' ? "$DIR/$file" : "$DIR/$cat/$file";

if ($m === 'GET') {
    if (!is_file($path)) { http_response_code(404); exit; }
    header('Content-Type: application/octet-stream');
    header('Content-Length: ' . filesize($path));
    readfile($path);
} elseif ($m === 'PUT') {
    if (is_file($path)) { http_response_code(409); exit('Gibt es schon in der Bibliothek'); } // nicht doppelt importieren
    $len = (int)($_SERVER['CONTENT_LENGTH'] ?? 0);
    if ($len <= 0 || $len > MAX) { http_response_code(413); exit('Datei zu groß (max. 100 MB)'); }
    $tmp = "$path.part";
    $n = stream_copy_to_stream(fopen('php://input', 'rb'), fopen($tmp, 'wb'));
    if ($n !== $len) { @unlink($tmp); http_response_code(400); exit('Upload unvollständig'); }
    rename($tmp, $path); // erst vollständige Datei sichtbar machen
    http_response_code(201);
} elseif ($m === 'POST' && isset($_GET['meta'])) { // Tags/Notiz setzen
    if (!is_file($path)) { http_response_code(404); exit; }
    $in = json_decode(file_get_contents('php://input'), true) ?: [];
    $tags = array_values(array_unique(array_filter(array_map(fn($t) => mb_substr(trim((string)$t), 0, 40), (array)($in['tags'] ?? [])), 'strlen')));
    $tags = array_slice($tags, 0, 20);
    $note = mb_substr(trim((string)($in['note'] ?? '')), 0, 2000);
    meta_edit($META, function ($all) use ($f, $tags, $note) {
        if (!$tags && $note === '') unset($all[$f]); else $all[$f] = ['tags' => $tags, 'note' => $note];
        return $all;
    });
    http_response_code(204);
} elseif ($m === 'POST' && isset($_GET['move'])) { // in andere Kategorie verschieben
    $to = (string)$_GET['move'];
    if (!in_array($to, CATS, true) && !($to !== '' && $to[0] !== '.' && $to === basename($to) && is_dir("$DIR/$to"))) { http_response_code(400); exit('Kategorie unbekannt'); }
    if (!is_file($path)) { http_response_code(404); exit; }
    if (!is_dir("$DIR/$to")) mkdir("$DIR/$to", 0755);
    if (is_file("$DIR/$to/$file")) { http_response_code(409); exit('Dort gibt es schon einen Sound mit diesem Namen'); }
    rename($path, "$DIR/$to/$file");
    meta_edit($META, function ($all) use ($f, $to, $file) {
        if (isset($all[$f])) { $all["$to/$file"] = $all[$f]; unset($all[$f]); }
        return $all;
    });
    header('Content-Type: application/json');
    echo json_encode(['name' => "$to/$file"]);
} elseif ($m === 'DELETE') {
    if (is_file($path)) unlink($path);
    meta_edit($META, function ($all) use ($f) { unset($all[$f]); return $all; });
    http_response_code(204);
} else http_response_code(405);
