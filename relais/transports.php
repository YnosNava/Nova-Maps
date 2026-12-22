<?php
// ============================================================
// transports.php — relais de Nova-Auto vers les API officielles
// d'Île-de-France Mobilités (RATP) et de la SNCF.
//
// Les clés restent sur le serveur, hors du dossier web, dans
// /etc/nova-relais.env. L'appli s'annonce par un mot de passe
// (en-tête X-Nova-Passe) et ne voit jamais les clés.
//
//   transports.php?r=prim/journeys&from=…&to=…
// ============================================================

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');

function refuser(int $code, string $message): never {
    http_response_code($code);
    echo json_encode(['erreur' => $message], JSON_UNESCAPED_UNICODE);
    exit;
}

$conf = @parse_ini_file(getenv('NOVA_RELAIS_ENV') ?: '/etc/nova-relais.env', false, INI_SCANNER_RAW);
if (!$conf || empty($conf['PASSE'])) refuser(500, 'Relais non configuré.');

// 422 et non 401 ou 403 : le proxy en amont remplace ces deux codes par une page web.
if (!hash_equals($conf['PASSE'], $_SERVER['HTTP_X_NOVA_PASSE'] ?? '')) refuser(422, 'Mot de passe du relais refusé.');
if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'GET') refuser(405, 'Lecture seule.');

// Seules ces adresses sont relayées : [base, chemin, clé, en-tête, secondes de cache].
$prim = 'https://prim.iledefrance-mobilites.fr/marketplace/v2/navitia/';
$sncf = 'https://api.sncf.com/v1/coverage/sncf/';
$routes = [
    'prim/journeys'                  => [$prim . 'journeys', 'PRIM', 'apikey', 0],
    'prim/line_reports/line_reports' => [$prim . 'line_reports/line_reports', 'PRIM', 'apikey', 120],
    'sncf/journeys'                  => [$sncf . 'journeys', 'SNCF', 'Authorization', 0],
    'sncf/disruptions'               => [$sncf . 'disruptions', 'SNCF', 'Authorization', 120],
];
// On garde la requête brute : PHP abîmerait les paramètres répétés comme first_section_mode[].
$reste = explode('&', $_SERVER['QUERY_STRING'] ?? '');
$r = rawurldecode(substr(array_shift($reste), 2));
if (!isset($routes[$r])) refuser(404, 'Adresse inconnue du relais.');
[$url, $nom, $entete, $duree] = $routes[$r];
$cle = $conf[$nom] ?? '';
if ($cle === '') refuser(501, "Aucune clé $nom sur le serveur.");
$requete = implode('&', $reste);

$cache = sys_get_temp_dir() . '/nova-relais-' . hash('sha256', "$r?$requete") . '.json';
if ($duree && is_file($cache) && time() - filemtime($cache) < $duree) { readfile($cache); exit; }

$base = getenv('NOVA_RELAIS_ESSAI');
if ($base) $url = $base . '/' . $r;
$corps = @file_get_contents("$url?$requete", false, stream_context_create(['http' => [
    'header' => "$entete: $cle\r\nAccept: application/json\r\nUser-Agent: Nova-Auto-relais",
    'timeout' => 30, 'ignore_errors' => true, 'follow_location' => 0,
]]));
if ($corps === false) refuser(504, "$nom ne répond pas.");
$code = (int) (explode(' ', $http_response_header[0] ?? '')[1] ?? 502);
if ($code === 401 || $code === 403) refuser(502, "Clé $nom refusée par le service.");
http_response_code($code);
if ($duree && $code === 200) {
    file_put_contents("$cache.tmp", $corps, LOCK_EX);
    rename("$cache.tmp", $cache);
}
echo $corps;
