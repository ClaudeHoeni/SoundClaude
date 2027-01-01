<?php
// Wer die Runde einrichtet, bekommt ein Cookie. Nur dieser Browser sieht danach Master- und Gäste-Code.
require __DIR__ . '/runde.inc.php';
ini_set('display_errors', '0');
kopf('text/html');
header('X-Frame-Options: DENY');
$fehler = '';

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    $neu = anlegen();
    if (is_array($neu)) {
        merken($neu['m']);
        // Kam der Tipp von einer der beiden Karten, geht es gleich weiter ins Spiel (siehe Skript unten).
        $art = in_array($_POST['art'] ?? '', ['raum', 'online'], true) ? '&art=' . $_POST['art'] : '';
        header('Location: start.php?runde=' . kennung($neu['m']) . $art, true, 303);
        exit;
    }
    $fehler = $neu;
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
// Beide Spielarten zum Antippen. Ohne Runde richtet der Tipp eine ein, sonst führt er in die vorhandene.
$karte = fn(string $art, string $titel, string $text): string => ($s ? '<a class="karte" data-art="' . $art . '">' : '<button class="karte" name="art" value="' . $art . '">') . '<strong>' . $titel . '</strong><span>' . $text . '</span><b>So spielen</b>' . ($s ? '</a>' : '</button>');
$arten = '<h2>So könnt ihr spielen</h2><p class="mitte">Tippt an, wie ihr spielen wollt.</p><form method="post" action="start.php" class="two arten">'
    . $karte('raum', 'Zusammen in einem Raum', 'Ihr sitzt beieinander. Ein einziges Handy oder ein Laptop reicht für alle, ob ihr zwei seid oder zehn. Wer mag, spielt am eigenen Handy mit.')
    . $karte('online', 'Online gegeneinander', 'Jeder spielt von zu Hause. Ihr bekommt dieselben Fragen und könnt euch im Chat schreiben.') . '</form>';
// Brettspiele laufen an eigenen Spieltischen (tisch.html) und brauchen keine Runde.
$brett = '<h2>Brettspiele</h2><p class="mitte">Für zwei bis sechs Leute, an einem Handy oder jeder am eigenen, auch von zu Hause aus.</p><div class="two arten">'
    . implode('', array_map(fn($x) => '<a class="karte" href="tisch.html#neu=' . $x[0] . '"><strong>' . $x[1] . '</strong><span>' . $x[2] . '</span><b>Spielen</b></a>', [
        ['stall', 'Ab in den Stall!', 'Würfeln, Hühner nach Hause bringen und andere zurückscheuchen.'],
        ['reihe', 'Rummeln', 'Zahlensteine ablegen und umbauen, bis die Hand leer ist.'],
        ['paar', 'Pärchen finden', 'Karten aufdecken und gleiche Bilder merken.'],
    ])) . '</div><p class="mitte"><a href="tisch.html">Zurück an einen offenen Spieltisch</a></p>';
?>
<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><title>Spieleabend einrichten</title><meta property="og:title" content="Spieleabend"><meta property="og:description" content="Spaß und Unterhaltung für zwischendurch, ob online oder zusammen miteinander. Chris und 3DIB wünschen <?= time() < strtotime('2027-01-02 00:00 Europe/Berlin') ? 'einen guten Rutsch' : 'schöne Spiele' ?>!"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="manifest" href="manifest.json"><meta name="theme-color" content="#4a0d2b"><link rel="icon" href="symbol/app192.png"><link rel="apple-touch-icon" href="symbol/voll180.png">
<style>
/* Great Vibes, freie Lizenz: schrift/OFL-gruss.txt */
@font-face{font-family:Gruss;src:url(schrift/gruss.woff2) format('woff2');font-display:swap}
*{box-sizing:border-box}body{margin:0;background:#4a0d2b;color:#fff3e0;font:24px/1.45 Verdana,sans-serif}
main{max-width:1100px;margin:auto;padding:28px 20px}h1{font:400 2.8rem/1.1 Georgia,serif;margin:0 0 8px}p{margin:0 0 12px}main>p a{color:#ffd98a}
.two{display:grid;gap:20px;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));margin:20px 0}
section{background:#fff6e8;color:#34071d;border-radius:24px;padding:24px;text-align:center}h2{margin:0 0 6px;font-size:1.9rem}.gruss{margin:44px 0 12px;font:clamp(2rem,10.5vw,3.4rem)/1.25 Gruss,Georgia,serif;color:#ffd98a;text-align:center;text-wrap:balance}h3{margin:28px 0 6px}summary{cursor:pointer;padding:12px 0}input{display:block;width:100%;font:inherit;padding:12px;margin-top:8px}[role=status]:not(:empty){margin-top:10px}ul{margin:0;padding:0;list-style:none}li a{display:inline-block;padding:10px 0;color:#ffd98a}
svg{width:min(100%,320px);height:auto;background:#fff;border-radius:12px}section a{color:#8a1f45;font-weight:700}
button{font:inherit;font-weight:700;min-height:68px;border-radius:12px;border:0;background:#ff6a5c;color:#34071d;padding:12px 24px;cursor:pointer}
h1,main>h2,#familie>h2{text-align:center;text-wrap:balance;font:clamp(3rem,15vw,5rem)/1.15 Gruss,Georgia,serif}main>h2,#familie>h2{margin-top:28px;font-size:clamp(2.2rem,11vw,3.6rem);color:#ffd98a}.arten{margin:12px 0 16px}#famruf:not(:empty){margin-bottom:24px}
.mitte{text-align:center}.karte{display:flex;flex-direction:column;align-items:center;gap:12px;background:#fff6e8;color:#34071d;border-radius:24px;padding:24px;text-align:center;text-decoration:none;font-weight:400;cursor:pointer}.karte strong{font-size:1.9rem;line-height:1.2}.karte b{margin-top:auto;border-radius:12px;background:#ff6a5c;padding:14px 28px}.karte:hover b,.karte:focus-visible b{background:#34071d;color:#fff6e8}.karte:focus-visible{outline:5px solid #ffd98a;outline-offset:4px}
.karte{width:100%}button.karte,a.karte{font-family:inherit}a.los{display:inline-block;border-radius:12px;background:#ff6a5c;color:#34071d;padding:16px 24px;text-decoration:none}
</style></head><body><main>
<div id="famruf"></div><div id="laeuft" hidden><h1>Deine laufenden Spiele</h1><ul></ul></div>
<?php if ($fehler): ?><p role="alert"><?= htmlspecialchars($fehler) ?></p><?php endif ?>
<?php if ($s): ?>
<h1>Spieleabend</h1><p id="http" hidden>Diese Seite läuft ohne Verschlüsselung. <a id="tls">Mit https öffnen</a></p>
<?= $arten ?>
<p>Dieses Gerät leitet dann das Spiel. Mitspieler kannst du auch im Spiel noch einladen.</p>
<div id="familie"></div>
<?= $brett ?>
<details class="mehr"<?= $wahl !== null ? ' open' : '' ?>><summary>Anderes Handy leiten lassen oder Mitspieler einladen</summary><p>Runde vom <?= $wann($meine[$id]) ?>. <span id="on" role="status"></span></p>
<div class="two"><section><h2>Anderes Handy leitet</h2><p>Zum Beispiel, wenn du am Laptop sitzt. Scanne diesen Code mit dem Handy, das leiten soll. Wer Code oder Link hat, steuert die ganze Runde.</p><div id="qm"></div><button id="tm">Master-Link verschicken</button><p id="mm" role="status"></p></section>
<section><h2>Mitspieler einladen</h2><p>Nur nötig, wenn andere am eigenen Handy mitspielen.</p><div id="qg"></div><p><a id="ag" target="_blank" rel="noopener">Gäste-Link öffnen</a></p><button id="tg">Einladung verschicken</button><p id="mg" role="status"></p></section></div>
</details>
<h3>Das Spiel weiterempfehlen</h3><p>Für Leute, die woanders spielen. Sie spielen damit unter sich, nicht mit euch.</p>
<button id="tf">Spiel weiterempfehlen</button><p id="mf" role="status"></p>
<?php if (count($meine) > 1): ?><h3>Deine anderen Runden</h3><ul><?php foreach ($meine as $k => $t): if ((string)$k !== $id): ?><li><a href="?runde=<?= $k ?>">Runde vom <?= $wann($t) ?></a></li><?php endif; endforeach ?></ul><?php endif ?>
<details><summary>Noch eine Runde einrichten</summary><p>Sie ist völlig getrennt, mit eigenem Spielmacher, eigenen Mitspielern und eigenen Punkten. Diese hier läuft weiter.</p>
<form method="post" action="start.php"><button>Weitere Runde einrichten</button></form></details>
<script src="qrcode.js"></script><script src="teilen.js"></script><script>
const K=<?= json_encode($s) ?>,$=i=>document.getElementById(i),base=/^(musik|spiel)\.3dib\.de$/.test(location.hostname)?'https://spiel.3dib.de/Spieleabend/':new URL('./',location.href).href.split(/[?#]/)[0];
const qr=t=>{const q=qrcode(0,'M');q.addData(t);q.make();return q.createSvgTag({cellSize:6,margin:12,scalable:true})};
for(const[k,q]of[['m','qm'],['r','qg']])$(q).innerHTML=qr(base+'#'+k+'='+K[k]);$('ag').href=base+'#r='+K.r;
for(const a of document.querySelectorAll('[data-art]'))a.href=base+'#m='+K.m+'&art='+a.dataset.art;
{const a=new URLSearchParams(location.search).get('art');if(a==='raum'||a==='online')location.replace(base+'#m='+K.m+'&art='+a)}
$('tg').onclick=()=>einladen.gast(base,K.r,$('mg'));$('tf').onclick=()=>einladen.freunde(base,$('mf'));
$('tm').onclick=()=>teilen('Du bist Spielmacher beim Spieleabend. Diesen Link bitte nicht weitergeben:',base+'#m='+K.m,$('mm'));
if(location.protocol==='http:'){$('http').hidden=false;$('tls').href=location.href.replace(/^http:/,'https:')}
async function load(){if(document.hidden)return;try{const q=await fetch('api.php',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({do:'info',m:K.m})}),d=await q.json();if(!q.ok)throw Error(d.error);
$('on').textContent=(d.master?'Das Spiel ist geöffnet. ':'Das Spiel ist noch nicht geöffnet. ')+(d.phones.length?'Mitspieler: '+d.phones.join(', '):'Noch keine Mitspieler.')}catch(e){$('on').textContent='Der Server antwortet nicht richtig: '+e.message}}
load();setInterval(load,4000);
</script>
<?php else: ?>
<h1>Spieleabend</h1>
<?= $arten ?>
<p>Dieses Gerät leitet dann das Spiel. Wer am eigenen Handy mitspielt, kommt per QR-Code oder Einladung dazu.</p>
<p>Willst du nur mitspielen? Dann scanne den Code, den dein Spielmacher zeigt.</p>
<div id="familie"></div>
<?= $brett ?>
<details><summary>Soll ein anderes Handy leiten?</summary><p>Zum Beispiel, wenn du am Laptop sitzt. Richte die Runde hier ein, danach gibst du das Leiten per Code ab.</p><form method="post" action="start.php"><button>Runde einrichten</button></form></details>
<?php endif ?>
<div id="app"></div><script src="familie.js"></script><script>FAM.kasten(document.getElementById('familie'),document.getElementById('famruf'))</script><script src="spiele.js"></script><script src="app.js"></script><script>
document.getElementById('app').innerHTML=alsApp;
{const box=document.getElementById('laeuft'),malen=()=>{const L=SPIELE.lies();box.hidden=!L.length;box.lastChild.replaceChildren(...L.map(x=>{const s=SPIELE.stand(x),a=document.createElement('a'),li=document.createElement('li');a.href='./'+x.h;a.textContent=(s.mit||'Laufendes Spiel')+': '+s.text;li.append(a);return li}));
// Die App hat keine Adresszeile. Ohne diesen Eintrag käme niemand nach dem Schließen in eine Runde im Raum zurück.
let z='';try{z=localStorage.getItem('silvester-zuletzt')||''}catch{}if(/^#[mr]=[0-9a-f-]+$/.test(z)&&!L.some(x=>x.h===z)){const a=document.createElement('a'),li=document.createElement('li');a.href='./'+z;a.textContent='Zurück in die letzte Runde';li.append(a);box.lastChild.append(li);box.hidden=false}};
const holen=async()=>{if(document.hidden)return;await SPIELE.frage();malen()};malen();holen();setInterval(holen,10000);document.addEventListener('visibilitychange',holen)}
</script><p class="gruss">Einen lieben Gruß von Chrissie</p>
</main></body></html>
