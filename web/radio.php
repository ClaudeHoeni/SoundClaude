<?php
// Radio-Mitschnitt im Browser: viele Sender erlauben keinen Abruf von fremden Seiten (oder senden nur http).
// Dieses Skript reicht einen Audio-Stream durch – nur angemeldet (Nextcloud-Login wie lib.php), nur http(s),
// keine internen/privaten Adressen, nur Audio-Inhalte, höchstens 150 MB.
$NEXTCLOUD = getenv('SC_NEXTCLOUD') ?: 'https://nextcloudy.3dib.de';
const MAX = 150 * 1024 * 1024;

$auth = $_SERVER['HTTP_X_SC_AUTH'] ?? '';
$cache = sys_get_temp_dir() . '/sc_' . hash('sha256', $auth . __DIR__);
if ($auth === '' || !(is_file($cache) && time() - filemtime($cache) < 600)) {
    $ch = curl_init("$NEXTCLOUD/ocs/v2.php/cloud/user?format=json");
    curl_setopt_array($ch, [CURLOPT_HTTPHEADER => ["Authorization: $auth", 'OCS-APIRequest: true'], CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20]);
    curl_exec($ch);
    if (curl_getinfo($ch, CURLINFO_HTTP_CODE) !== 200) { http_response_code(401); exit('Nicht angemeldet'); }
    touch($cache);
}

$u = $_GET['u'] ?? '';
$p = parse_url($u);
if (!$p || !in_array(strtolower($p['scheme'] ?? ''), ['http', 'https'], true) || empty($p['host'])) { http_response_code(400); exit('Adresse ungültig'); }
// keine Adressen im eigenen Netz (sonst ließe sich der Server als Sprungbrett missbrauchen)
$ips = gethostbynamel($p['host']) ?: [];
if (!$ips) { http_response_code(502); exit('Sender nicht gefunden'); }
foreach ($ips as $ip) if (!filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) { http_response_code(403); exit('Adresse nicht erlaubt'); }

@set_time_limit(0); @ignore_user_abort(false);
while (ob_get_level()) ob_end_flush();
$sent = 0; $checked = false;
$ch = curl_init($u);
curl_setopt_array($ch, [
    // keine Weiterleitungen (könnten ins eigene Netz führen); die geprüfte IP fest verwenden (kein Umbiegen per DNS)
    CURLOPT_FOLLOWLOCATION => false, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
    CURLOPT_RESOLVE => [$p['host'] . ':' . ($p['port'] ?? (strtolower($p['scheme']) === 'https' ? 443 : 80)) . ':' . $ips[0]],
    CURLOPT_CONNECTTIMEOUT => 15, CURLOPT_USERAGENT => 'SoundClaude',
    CURLOPT_HTTPHEADER => ['Icy-MetaData: 0'], // keine eingestreuten Titel-Daten im Ton
    CURLOPT_WRITEFUNCTION => function ($ch, $data) use (&$sent, &$checked) {
        if (!$checked) { // erst beim ersten Datenblock: Inhaltstyp prüfen
            $type = strtolower((string)curl_getinfo($ch, CURLINFO_CONTENT_TYPE));
            if (!preg_match('#^(audio/|application/ogg|application/octet-stream)#', $type)) { http_response_code(415); return 0; }
            header('Content-Type: ' . $type); header('Cache-Control: no-store'); $checked = true;
        }
        echo $data; flush();
        $sent += strlen($data);
        return ($sent > MAX || connection_aborted()) ? 0 : strlen($data);
    },
]);
curl_exec($ch);
if (!$checked) { http_response_code(502); echo 'Sender nicht erreichbar'; }
