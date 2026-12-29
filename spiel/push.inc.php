<?php
// Stößt Handys an (Web Push, RFC 8030 und 8292). Die Nachricht ist leer, übertragen wird kein Name.
function b64(string $s): string { return rtrim(strtr(base64_encode($s), '+/', '-_'), '='); }
// Eigener Schlüssel des Servers, einmal erzeugt, liegt in daten/ und nie im Repo.
function pushschluessel(): ?array {
    $f = @fopen(DATEN . '/push.php', 'c+');
    if (!$f || !flock($f, LOCK_EX)) return null;
    $pem = substr((string)stream_get_contents($f), strlen(SCHUTZ));
    if ($pem === '') {
        $k = openssl_pkey_new(['private_key_type' => OPENSSL_KEYTYPE_EC, 'curve_name' => 'prime256v1']);
        if (!$k || !openssl_pkey_export($k, $pem)) return null;
        rewind($f);
        fwrite($f, SCHUTZ . $pem);
        fflush($f);
    }
    flock($f, LOCK_UN);
    $k = openssl_pkey_get_private($pem);
    $e = $k ? openssl_pkey_get_details($k)['ec'] ?? null : null;
    return $e ? [$k, "\x04" . str_pad($e['x'], 32, "\0", STR_PAD_LEFT) . str_pad($e['y'], 32, "\0", STR_PAD_LEFT)] : null;
}
// Nur die Dienste der Browserhersteller, damit niemand den Server woandershin schickt.
function pushziel($u): bool {
    return is_string($u) && strlen($u) < 800 && preg_match('~^https://(fcm\.googleapis\.com|updates\.push\.services\.mozilla\.com|web\.push\.apple\.com|[a-z0-9.-]+\.notify\.windows\.com)/[\x21-\x7e]+$~D', $u) === 1;
}
// Alle Handys gleichzeitig, damit niemand auf die anderen wartet. Liefert je Ziel den Status des Dienstes.
function anstossen(array $ziele): array {
    if (!function_exists('curl_init') || !($s = pushschluessel())) return array_fill(0, count($ziele), 0);
    $m = curl_multi_init();
    $L = [];
    foreach ($ziele as $url) {
        $t = b64('{"typ":"JWT","alg":"ES256"}') . '.' . b64(json_encode(['aud' => preg_replace('~^(https?://[^/]+).*~', '$1', $url), 'exp' => time() + 43200, 'sub' => 'https://spiel.3dib.de/Spieleabend/'], JSON_UNESCAPED_SLASHES));
        openssl_sign($t, $der, $s[0], OPENSSL_ALGO_SHA256);
        // Aus der DER-Unterschrift die zwei 32-Byte-Zahlen holen.
        $r = substr($der, 4, ord($der[3]));
        $q = substr($der, 6 + strlen($r));
        $sig = '';
        foreach ([$r, $q] as $x) $sig .= str_pad(ltrim($x, "\0"), 32, "\0", STR_PAD_LEFT);
        $L[] = $c = curl_init($url);
        curl_setopt_array($c, [CURLOPT_POST => true, CURLOPT_POSTFIELDS => '', CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 5, CURLOPT_HTTPHEADER => ['TTL: 604800', 'Urgency: high', 'Authorization: vapid t=' . $t . '.' . b64($sig) . ', k=' . b64($s[1])]]);
        curl_multi_add_handle($m, $c);
    }
    do { $ok = curl_multi_exec($m, $an); if ($an) curl_multi_select($m, 1); } while ($an && $ok === CURLM_OK);
    return array_map(fn($c) => (int)curl_getinfo($c, CURLINFO_HTTP_CODE), $L);
}
