<?php
// ============================================================
// partage.php — partage de position de Nova-Maps.
//
// Le téléphone dépose ici sa position, chiffrée : la clé n'est que
// dans le lien (après le #), que les navigateurs n'envoient jamais.
// Ce serveur ne connaît donc ni les positions, ni les itinéraires.
//
// Tout est effacé à l'arrêt du partage ou à son échéance.
// Rangement : /var/lib/nova-partage (hors du dossier web), à créer
// et à donner à www-data.
//
//   POST ?a=creer           {"fin":secondes}  -> {"id","jeton"}
//   POST ?a=pos|fond&id=…   message chiffré   (en-tête X-Nova-Jeton)
//   POST ?a=fin&id=…        {"fin":secondes}
//   POST ?a=stop&id=…
//   GET  ?a=lire&id=…&fond=version
// ============================================================

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
header('X-Robots-Tag: noindex');

const DUREE_MAX = 31 * 86400;     // un mois au plus
const PARTAGES_MAX = 500;         // en tout, sur ce serveur
const CREATIONS_PAR_HEURE = 60;   // par adresse
const TAILLES = ['pos' => 4000, 'fond' => 600000];

function rendre(array $r, int $code = 200): never {
    http_response_code($code);
    echo json_encode($r, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}
// 422 et non 401 ou 403 : le proxy en amont remplace ces deux codes par une page web.
function refuser(string $message, int $code = 422): never { rendre(['erreur' => $message], $code); }

$dossier = getenv('NOVA_PARTAGE_DIR') ?: '/var/lib/nova-partage';
if (!is_dir($dossier) || !is_writable($dossier)) refuser("Le dossier des partages n'est pas prêt sur le serveur.", 500);

function ecrire(string $fichier, string $texte): void {
    $t = $fichier . '.' . bin2hex(random_bytes(4)) . '.tmp';
    if (file_put_contents($t, $texte) !== strlen($texte) || !rename($t, $fichier)) { @unlink($t); refuser('Écriture impossible sur le serveur.', 500); }
}
function effacer(string $base): void { foreach (['.pos', '.fond', '.json'] as $x) @unlink($base . $x); }
function fiche(string $base): ?array {
    $f = json_decode((string) @file_get_contents("$base.json"), true);
    if (!is_array($f)) return null;
    if ($f['fin'] <= time()) { effacer($base); return null; }
    return $f;
}
function corps(int $max): string {
    $c = (string) file_get_contents('php://input', false, null, 0, $max + 1);
    if (strlen($c) > $max) refuser('Message trop gros.', 413);
    return $c;
}
/** Une échéance valable, en secondes. */
function echeance(): int {
    $fin = json_decode(corps(200), true)['fin'] ?? null;
    if (!is_int($fin) || $fin < time() + 30) refuser('Échéance invalide.');
    return min($fin, time() + DUREE_MAX);
}

// Le ménage, au plus une fois par minute : les partages échus, et les restes.
$repere = "$dossier/menage";
if (time() - (int) @filemtime($repere) >= 60) {
    touch($repere);
    foreach (glob("$dossier/*.json") as $f) fiche(substr($f, 0, -5));
    // Un envoi croisé avec l'arrêt pourrait laisser un message orphelin.
    foreach (glob("$dossier/*.{pos,fond}", GLOB_BRACE) as $f) if (!is_file(substr($f, 0, strrpos($f, '.')) . '.json')) @unlink($f);
    foreach (glob("$dossier/ip-*") as $f) if (time() - filemtime($f) > 3600) @unlink($f);
    foreach (glob("$dossier/*.tmp") as $f) if (time() - filemtime($f) > 600) @unlink($f);
}

$action = $_GET['a'] ?? '';
$ecrit = ($_SERVER['REQUEST_METHOD'] ?? '') === 'POST';

if ($action === 'creer' && $ecrit) {
    $fin = echeance();
    $compteur = fopen("$dossier/ip-" . substr(hash('sha256', $_SERVER['REMOTE_ADDR'] ?? ''), 0, 24), 'c+');
    flock($compteur, LOCK_EX);
    [$debut, $n] = array_map('intval', explode(' ', stream_get_contents($compteur) . ' 0 0'));
    if (time() - $debut > 3600) { $debut = time(); $n = 0; }
    if ($n >= CREATIONS_PAR_HEURE) refuser('Trop de partages créés. Réessayez dans une heure.', 429);
    ftruncate($compteur, 0); rewind($compteur); fwrite($compteur, "$debut " . ($n + 1)); fclose($compteur);
    if (count(glob("$dossier/*.json")) >= PARTAGES_MAX) refuser('Le serveur est plein.', 503);
    $id = rtrim(strtr(base64_encode(random_bytes(12)), '+/', '-_'), '=');
    $jeton = bin2hex(random_bytes(24));
    ecrire("$dossier/$id.json", json_encode(['fin' => $fin, 'jeton' => hash('sha256', $jeton)]));
    rendre(['id' => $id, 'jeton' => $jeton, 'fin' => $fin, 'maintenant' => time()]);
}

$id = $_GET['id'] ?? '';
if (!is_string($id) || !preg_match('/^[A-Za-z0-9_-]{16}$/', $id)) refuser('Partage inconnu.');
$base = "$dossier/$id";
$f = fiche($base);
if (!$f) rendre(['fini' => true]);

if (!$ecrit) {
    if ($action !== 'lire') refuser('Demande inconnue.');
    clearstatcache();
    $lu = @file_get_contents("$base.pos");
    // La version du fond est sa date : elle ne change que s'il change.
    $version = is_file("$base.fond") ? (string) filemtime("$base.fond") . '-' . fileinode("$base.fond") : '';
    $r = ['fin' => $f['fin'], 'age' => $lu === false ? null : round(microtime(true) - (float) strtok($lu, "\n"), 1), 'pos' => $lu === false ? null : strtok("\n"), 'v' => $version];
    if ($version !== '' && ($_GET['fond'] ?? '') !== $version) $r['fond'] = @file_get_contents("$base.fond") ?: null;
    rendre($r);
}

if (!hash_equals($f['jeton'], hash('sha256', $_SERVER['HTTP_X_NOVA_JETON'] ?? ''))) refuser('Ce partage ne vous appartient pas.');
switch ($action) {
    case 'pos': case 'fond':
        $c = corps(TAILLES[$action]);
        if (!preg_match('/^[A-Za-z0-9_-]{40,}$/D', $c)) refuser('Message illisible.');
        ecrire("$base.$action", $action === 'pos' ? sprintf("%.3F\n%s", microtime(true), $c) : $c);
        rendre(['ok' => true, 'fin' => $f['fin']]);
    case 'fin':
        $f['fin'] = echeance();
        ecrire("$base.json", json_encode($f));
        rendre(['ok' => true, 'fin' => $f['fin']]);
    case 'stop':
        effacer($base);
        rendre(['fini' => true]);
}
refuser('Demande inconnue.');
