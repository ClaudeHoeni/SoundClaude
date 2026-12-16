<?php
// SoundClaude: reicht WebDAV-Anfragen an die Nextcloud weiter.
// Nötig, weil der Browser von musik.3dib.de aus nicht direkt auf eine andere Domain zugreifen darf.
$NEXTCLOUD = getenv('SC_NEXTCLOUD') ?: 'https://nextcloudy.3dib.de'; // hier anpassen, falls andere Nextcloud

// Anhör-Link: öffentliche Nur-Lesen-Freigabe einer Datei im Ordner „SoundClaude“ (POST dav.php?share=Export/Name.wav)
if (isset($_GET['share'])) {
    $rel = $_GET['share'];
    if ($_SERVER['REQUEST_METHOD'] !== 'POST' || $rel === '' || str_contains($rel, '..') || str_starts_with($rel, '/')) { http_response_code(400); exit('Pfad nicht erlaubt'); }
    $ch = curl_init("$NEXTCLOUD/ocs/v2.php/apps/files_sharing/api/v1/shares?format=json");
    curl_setopt_array($ch, [CURLOPT_POST => true, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 30,
        CURLOPT_POSTFIELDS => http_build_query(['path' => "/SoundClaude/$rel", 'shareType' => 3, 'permissions' => 1]),
        CURLOPT_HTTPHEADER => ['Authorization: ' . ($_SERVER['HTTP_X_SC_AUTH'] ?? ''), 'OCS-APIRequest: true']]);
    $r = curl_exec($ch);
    http_response_code(curl_getinfo($ch, CURLINFO_HTTP_CODE) ?: 502);
    header('Content-Type: application/json'); exit($r);
}

// Anmeldung über die Nextcloud-Seite (Login Flow v2): start = Anmelde-Link holen, poll = nachsehen, ob die Nextcloud ein App-Passwort ausgegeben hat
if (isset($_GET['flow'])) {
    $f = $_GET['flow']; $tok = $_POST['token'] ?? '';
    if ($_SERVER['REQUEST_METHOD'] !== 'POST' || !in_array($f, ['start', 'poll'], true) || ($f === 'poll' && !preg_match('/^[A-Za-z0-9]{20,256}$/', $tok))) { http_response_code(400); exit('Anfrage nicht erlaubt'); }
    $ch = curl_init("$NEXTCLOUD/index.php/login/v2" . ($f === 'poll' ? '/poll' : ''));
    curl_setopt_array($ch, [CURLOPT_POST => true, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20, CURLOPT_USERAGENT => 'SoundClaude (Web)', // Name des App-Passworts in der Nextcloud
        CURLOPT_POSTFIELDS => $f === 'poll' ? http_build_query(['token' => $tok]) : '']);
    $r = curl_exec($ch);
    http_response_code(curl_getinfo($ch, CURLINFO_HTTP_CODE) ?: 502);
    header('Content-Type: application/json'); header('Cache-Control: no-store');
    if ($f === 'start' && $r) { $j = json_decode($r, true); exit(json_encode(['login' => $j['login'] ?? '', 'token' => $j['poll']['token'] ?? ''])); }
    exit($r ?: '');
}

$p = $_GET['p'] ?? '';
$m = $_SERVER['REQUEST_METHOD'];
// nur der Ordner „SoundClaude“ eines Nutzers und die Abfrage der eigenen Benutzer-ID – kein offener Proxy
$whoami = $p === 'ocs/v2.php/cloud/user?format=json' && $m === 'GET';
if (!$whoami && (!preg_match('#^remote\.php/dav/files/[^/]+/SoundClaude/[^?\#]*$#', $p) || str_contains($p, '..'))) { http_response_code(400); exit('Pfad nicht erlaubt'); }
if (!in_array($m, ['GET', 'PUT', 'DELETE', 'MKCOL'], true)) { http_response_code(405); exit; }
set_time_limit(0);

$ch = curl_init($NEXTCLOUD . '/' . $p);
// eigener Header, weil manche Server „Authorization“ nicht an PHP durchreichen
curl_setopt($ch, CURLOPT_HTTPHEADER, ['Authorization: ' . ($_SERVER['HTTP_X_SC_AUTH'] ?? ''), 'OCS-APIRequest: true', 'X-NC-WebDAV-AutoMkcol: 1']);
curl_setopt($ch, CURLOPT_CUSTOMREQUEST, $m);
if ($m === 'PUT') {
    curl_setopt($ch, CURLOPT_UPLOAD, true);
    curl_setopt($ch, CURLOPT_INFILE, fopen('php://input', 'rb'));
    curl_setopt($ch, CURLOPT_INFILESIZE, (int)($_SERVER['CONTENT_LENGTH'] ?? 0));
}
// Status der Nextcloud übernehmen, Inhalt durchstreamen (Aufnahmen können groß sein)
curl_setopt($ch, CURLOPT_HEADERFUNCTION, function ($c, $line) {
    if (preg_match('#^HTTP/\S+ (\d{3})#', $line, $mm)) http_response_code((int)$mm[1]);
    return strlen($line);
});
curl_setopt($ch, CURLOPT_WRITEFUNCTION, function ($c, $data) { echo $data; return strlen($data); });
header('Cache-Control: no-store');
if (curl_exec($ch) === false) { http_response_code(502); echo 'Nextcloud nicht erreichbar: ' . curl_error($ch); }
