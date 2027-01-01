<?php
// Für einen Cronjob beim Webhoster: schaut nach, ob in einer Online-Runde jemand anzuzählen ist, und verschickt die Frage des Tages. Zeigt nichts an und bewirkt höchstens alle zehn Minuten etwas.
require __DIR__ . '/runde.inc.php';
require __DIR__ . '/push.inc.php';
require __DIR__ . '/frist.inc.php';
require __DIR__ . '/familie.inc.php';
ini_set('display_errors', '0');
kopf('text/plain');
alleRunden();
echo 'ok';
