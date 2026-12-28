<?php
// Wer die Runde einrichtet, bekommt ein Cookie. Nur dieser Browser sieht danach die beiden QR-Codes.
require __DIR__ . '/runde.inc.php';
ini_set('display_errors', '0');
kopf('text/html');
header('X-Frame-Options: DENY');
$s = schluessel();
$fehler = '';
if (!$s && $_SERVER['REQUEST_METHOD'] === 'POST') {
    if (!is_dir(DATEN)) @mkdir(DATEN, 0755);
    $neu = ['m' => bin2hex(random_bytes(16)), 'r' => bin2hex(random_bytes(8))];
    // "x" legt die Datei nur an, wenn es sie noch nicht gibt: Der Erste gewinnt.
    $f = @fopen(DATEN . '/schluessel.php', 'x');
    if ($f && fwrite($f, SCHUTZ . json_encode($neu)) && fclose($f)) {
        $https = ($_SERVER['HTTPS'] ?? 'off') !== 'off' || ($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https';
        setcookie('silvester', $neu['m'], ['expires' => time() + 30 * 86400, 'path' => rtrim(dirname($_SERVER['SCRIPT_NAME']), '/') . '/', 'secure' => $https, 'httponly' => true, 'samesite' => 'Lax']);
        header('Location: start.php', true, 303);
        exit;
    }
    $s = schluessel();
    if (!$s) $fehler = 'Der Server darf hier keine Dateien anlegen. Bitte im Dateimanager oder FTP-Programm einen Unterordner „daten“ anlegen und ihm Schreibrechte geben.';
}
$darf = $s && passt($s['m'], $_COOKIE['silvester'] ?? null);
?>
<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><title>Silvester-Spieleabend einrichten</title><meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box}body{margin:0;background:#4a0d2b;color:#fff3e0;font:20px/1.45 Verdana,sans-serif}
main{max-width:1100px;margin:auto;padding:28px 20px}h1{font:400 2.4rem/1.1 Georgia,serif;margin:0 0 8px}p{margin:0 0 12px}main>p a{color:#ffd98a}
.two{display:grid;gap:20px;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));margin:20px 0}
section{background:#fff6e8;color:#34071d;border-radius:24px;padding:24px;text-align:center}h2{margin:0 0 6px;font-size:1.5rem}
svg{width:min(100%,320px);height:auto;background:#fff;border-radius:12px}section a{color:#8a1f45;font-weight:700}
button{font:inherit;font-weight:700;min-height:60px;border-radius:12px;border:0;background:#ff6a5c;color:#34071d;padding:0 24px;cursor:pointer}
</style></head><body><main>
<?php if ($darf): ?>
<h1>Die Runde ist bereit</h1><p id="on" role="status"></p><p id="http" hidden>Diese Seite läuft ohne Verschlüsselung. <a id="tls">Mit https öffnen</a></p>
<div class="two"><section><h2>1. Master-Handy</h2><p>Nur für den Spielmacher. Diesen Code nicht weitergeben.</p><div id="qm"></div><p><a id="am" target="_blank" rel="noopener">Master-Link öffnen</a></p></section>
<section><h2>2. Alle anderen</h2><p>Mitlesen und antworten</p><div id="qg"></div><p><a id="ag" target="_blank" rel="noopener">Gäste-Link öffnen</a></p></section></div>
<script src="qrcode.js"></script><script>
const K=<?= json_encode($s) ?>,$=i=>document.getElementById(i),base=new URL('./',location.href).href.split(/[?#]/)[0];
const qr=t=>{const q=qrcode(0,'M');q.addData(t);q.make();return q.createSvgTag({cellSize:6,margin:12,scalable:true})};
for(const[k,q,a]of[['m','qm','am'],['r','qg','ag']]){const u=base+'#'+k+'='+K[k];$(q).innerHTML=qr(u);$(a).href=u}
if(location.protocol==='http:'){$('http').hidden=false;$('tls').href=location.href.replace(/^http:/,'https:')}
async function load(){if(document.hidden)return;try{const q=await fetch('api.php',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({do:'info',m:K.m})}),d=await q.json();if(!q.ok)throw Error(d.error);
$('on').textContent=(d.master?'Master-Handy verbunden. ':'Master-Handy noch nicht verbunden. ')+(d.phones.length?'Mitspieler: '+d.phones.join(', '):'Noch keine Mitspieler.')}catch(e){$('on').textContent='Der Server antwortet nicht richtig: '+e.message}}
load();setInterval(load,4000);
</script>
<?php elseif ($s): ?>
<h1>Schon eingerichtet</h1><p>Die QR-Codes zeigt nur der Browser, in dem die Runde eingerichtet wurde.</p><p>Neu anfangen: auf dem Webspace im Unterordner „daten“ alle Dateien löschen und diese Seite neu laden. Alte Links gelten dann nicht mehr.</p>
<?php else: ?>
<h1>Silvester-Spieleabend</h1><?php if ($fehler): ?><p role="alert"><?= htmlspecialchars($fehler) ?></p><?php endif ?>
<p>Einmal einrichten, dann erscheinen die QR-Codes für das Master-Handy und für alle anderen. Danach sieht sie nur dieser Browser.</p>
<form method="post"><button>Runde einrichten</button></form>
<?php endif ?>
</main></body></html>
