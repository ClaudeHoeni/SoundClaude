<?php
// Wer die Runde einrichtet, bekommt ein Cookie. Nur dieser Browser sieht danach die beiden QR-Codes.
require __DIR__ . '/runde.inc.php';
ini_set('display_errors', '0');
kopf('text/html');
header('X-Frame-Options: DENY');
const HOECHSTENS = 200, RUHE = 14 * 86400;
$fehler = '';

// Runden, die 14 Tage lang niemand benutzt hat, machen Platz. Ihre Zahlen für die Statistik bleiben in archiv.php. Die allererste Runde bleibt immer.
function aufraeumen(): int {
    $n = 0;
    foreach (glob(DATEN . '/????????-schluessel.php') ?: [] as $f) {
        $stand = datei(substr(basename($f), 0, 8), 'stand');
        if (max((int)@filemtime($f), (int)@filemtime($stand)) < time() - RUHE) {
            $z = zahlen(substr(basename($f), 0, 8));
            if ($z['abende']) @file_put_contents(DATEN . '/archiv.php', (is_file(DATEN . '/archiv.php') ? '' : SCHUTZ) . json_encode($z, JSON_UNESCAPED_UNICODE) . "\n", FILE_APPEND | LOCK_EX);
            @unlink($f); @unlink($stand);
        }
        else $n++;
    }
    return $n;
}

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    if (!is_dir(DATEN)) @mkdir(DATEN, 0755);
    $id = bin2hex(random_bytes(4));
    $neu = ['m' => $id . '-' . bin2hex(random_bytes(16)), 'r' => $id . '-' . bin2hex(random_bytes(8))];
    if (aufraeumen() >= HOECHSTENS) $fehler = 'Im Moment laufen zu viele Runden. Bitte später noch einmal versuchen.';
    // "x" legt die Datei nur an, wenn es sie noch nicht gibt. So überschreibt keine Runde eine andere.
    elseif (($f = @fopen(datei($id, 'schluessel'), 'x')) && fwrite($f, SCHUTZ . json_encode($neu)) && fclose($f)) {
        $https = ($_SERVER['HTTPS'] ?? 'off') !== 'off' || ($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https';
        setcookie('silvester_' . $id, $neu['m'], ['expires' => time() + 30 * 86400, 'path' => rtrim(dirname($_SERVER['SCRIPT_NAME']), '/') . '/', 'secure' => $https, 'httponly' => true, 'samesite' => 'Lax']);
        header('Location: start.php?runde=' . $id, true, 303);
        exit;
    }
    else $fehler = 'Der Server darf hier keine Dateien anlegen. Bitte im Dateimanager oder FTP-Programm einen Unterordner „daten“ anlegen und ihm Schreibrechte geben.';
}

// Alle Runden, die dieser Browser eingerichtet hat, die neueste zuerst.
$meine = [];
foreach ($_COOKIE as $name => $wert) {
    if (!preg_match('/^silvester(?:_([0-9a-f]{8}))?$/', (string)$name, $t)) continue;
    $id = $t[1] ?? '';
    if (passt(schluessel($id)['m'] ?? null, $wert)) $meine[$id] = (int)@filemtime(datei($id, 'schluessel'));
}
arsort($meine);
$wahl = is_string($_GET['runde'] ?? null) ? $_GET['runde'] : null;
$id = $wahl !== null && isset($meine[$wahl]) ? $wahl : (string)(array_key_first($meine) ?? '');
$s = $meine ? schluessel($id) : null;
$wann = fn(int $t): string => (new DateTime('@' . $t))->setTimezone(new DateTimeZone('Europe/Berlin'))->format('d.m., H:i') . ' Uhr';
?>
<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><title>Silvester-Spieleabend einrichten</title><meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box}body{margin:0;background:#4a0d2b;color:#fff3e0;font:24px/1.45 Verdana,sans-serif}
main{max-width:1100px;margin:auto;padding:28px 20px}h1{font:400 2.8rem/1.1 Georgia,serif;margin:0 0 8px}p{margin:0 0 12px}main>p a{color:#ffd98a}
.two{display:grid;gap:20px;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));margin:20px 0}
section{background:#fff6e8;color:#34071d;border-radius:24px;padding:24px;text-align:center}h2{margin:0 0 6px;font-size:1.9rem}.gruss{margin:36px 0 0;font:italic 1.8rem/1.3 Georgia,serif;color:#ffd98a}h3{margin:28px 0 6px}summary{cursor:pointer;padding:12px 0}input{display:block;width:100%;font:inherit;padding:12px;margin-top:8px}[role=status]:not(:empty){margin-top:10px}ul{margin:0;padding:0;list-style:none}li a{display:inline-block;padding:10px 0;color:#ffd98a}
svg{width:min(100%,320px);height:auto;background:#fff;border-radius:12px}section a{color:#8a1f45;font-weight:700}
button{font:inherit;font-weight:700;min-height:68px;border-radius:12px;border:0;background:#ff6a5c;color:#34071d;padding:12px 24px;cursor:pointer}
</style></head><body><main>
<?php if ($fehler): ?><p role="alert"><?= htmlspecialchars($fehler) ?></p><?php endif ?>
<?php if ($s): ?>
<h1>Die Runde ist bereit</h1><p>Eingerichtet am <?= $wann($meine[$id]) ?></p><p id="on" role="status"></p><p id="http" hidden>Diese Seite läuft ohne Verschlüsselung. <a id="tls">Mit https öffnen</a></p>
<div class="two"><section><h2>1. Master-Handy</h2><p>Nur für den Spielmacher. Diesen Code nicht weitergeben.</p><div id="qm"></div><p><a id="am" target="_blank" rel="noopener">Master-Link öffnen</a></p><details><summary>Spielmacher ist jemand anderes?</summary><p>Wer diesen Link hat, steuert die ganze Runde. Schick ihn nur an diese eine Person.</p><button id="tm">Master-Link verschicken</button><p id="mm" role="status"></p></details></section>
<section><h2>2. Alle anderen</h2><p>Mitlesen und antworten</p><div id="qg"></div><p><a id="ag" target="_blank" rel="noopener">Gäste-Link öffnen</a></p><button id="tg">Mitspieler per Link einladen</button><p id="mg" role="status"></p></section></div>
<h3>Freunde feiern woanders?</h3><p>Schick ihnen diesen Link. Damit richten sie ihre eigene Runde ein, mit eigenem Spielmacher. Eure Codes stehen nicht darin.</p>
<button id="tf">Freunden eine eigene Runde schicken</button><p id="mf" role="status"></p>
<?php if (count($meine) > 1): ?><h3>Deine anderen Runden</h3><ul><?php foreach ($meine as $k => $t): if ((string)$k !== $id): ?><li><a href="?runde=<?= $k ?>">Runde vom <?= $wann($t) ?></a></li><?php endif; endforeach ?></ul><?php endif ?>
<h3>Noch eine Runde</h3><p>Sie ist völlig getrennt, mit eigenem Spielmacher, eigenen Mitspielern und eigenen Punkten. Diese hier läuft weiter.</p>
<form method="post" action="start.php"><button>Weitere Runde einrichten</button></form>
<script src="qrcode.js"></script><script src="teilen.js"></script><script>
const K=<?= json_encode($s) ?>,$=i=>document.getElementById(i),base=location.hostname==='musik.3dib.de'?'https://spiel.3dib.de/Silvester2026/':new URL('./',location.href).href.split(/[?#]/)[0];
const qr=t=>{const q=qrcode(0,'M');q.addData(t);q.make();return q.createSvgTag({cellSize:6,margin:12,scalable:true})};
for(const[k,q,a]of[['m','qm','am'],['r','qg','ag']]){const u=base+'#'+k+'='+K[k];$(q).innerHTML=qr(u);$(a).href=u}
$('tg').onclick=()=>einladen.gast(base,K.r,$('mg'));$('tf').onclick=()=>einladen.freunde(base,$('mf'));
$('tm').onclick=()=>teilen('Du bist Spielmacher beim Silvester-Spieleabend. Diesen Link bitte nicht weitergeben:',base+'#m='+K.m,$('mm'));
if(location.protocol==='http:'){$('http').hidden=false;$('tls').href=location.href.replace(/^http:/,'https:')}
async function load(){if(document.hidden)return;try{const q=await fetch('api.php',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({do:'info',m:K.m})}),d=await q.json();if(!q.ok)throw Error(d.error);
$('on').textContent=(d.master?'Master-Handy verbunden. ':'Master-Handy noch nicht verbunden. ')+(d.phones.length?'Mitspieler: '+d.phones.join(', '):'Noch keine Mitspieler.')}catch(e){$('on').textContent='Der Server antwortet nicht richtig: '+e.message}}
load();setInterval(load,4000);
</script>
<?php else: ?>
<h1>Silvester-Spieleabend</h1>
<p>Hier richtest du eine eigene Runde ein. Danach erscheinen zwei QR-Codes, einer für das Master-Handy und einer für alle anderen. Nur dieser Browser zeigt sie wieder an.</p>
<p>Willst du nur mitspielen? Dann scanne den Code, den dein Spielmacher zeigt.</p>
<form method="post" action="start.php"><button>Runde einrichten</button></form>
<?php endif ?>
<p class="gruss">Einen lieben Gruß von Chrissie</p>
</main></body></html>
