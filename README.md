<img src="docs/logo.svg" width="96" alt="">

# Nova-Maps

Navigation libre pour Android, sans service Google, sans compte, sans pisteur.
Voiture, vélo, marche et transports en commun, sur le téléphone et sur l'écran de la voiture.

![Prix des carburants, guidage et transports](docs/telephone.jpg)

## Ce qu'elle fait

**Tous les trajets**
- Durée comparée en voiture, à vélo, à pied et en transports avant de partir. Chaque mode a ses propres chemins.
- **Heure de départ** : trafic habituel selon le jour, l'heure et les routes, avec une marge en minutes.
- **Partage de position** : un lien, une durée, et vos proches suivent votre trajet sur nova-maps.fr. Contenu chiffré, effacé à la fin.
- Guidage avec flèche, temps restant, distance, heure d'arrivée, vitesse, et annonces à l'avance.
- Recalcul automatique si vous quittez l'itinéraire. Voix facultative, coupée par défaut.
- **Étapes** : ajoutez-les avant ou pendant le trajet, et faites-les glisser pour changer l'ordre.
- **Autres itinéraires** : à comparer et à prendre en cours de route, sur le téléphone comme dans la voiture.
- **Lieux par genre** : quatorze genres, autour de vous ou le long de la route, avec cuisine et ouverture quand elles sont connues.
- **Vos lieux** : un nom, une adresse. Un lieu trouvé sur la carte s'y ajoute d'un bouton.
- Recherche sur la carte : résultats numérotés, et « Rechercher dans cette zone » quand vous la déplacez.

**Voiture**
- Limitation au-dessus de la vitesse, voies à suivre, panneaux de sortie avec leurs directions.
- **Zones radar**, en bleu sur le tracé : seulement sur votre route et dans votre sens.
- Péages, prix des carburants, plusieurs à la fois, en vert, jaune ou rouge selon vos seuils.
- **Apparence** : thèmes Nova, Fairphone et Papier, ou le vôtre, en sombre ou en clair ; flèche à votre couleur, ou remplacée par votre image.
- **Bornes électriques** : 37 000 stations ouvertes à tous, avec puissance, prises et prix du kWh quand il est publié.
- **Calques** : plan ou vue satellite, avec ou sans carburants et bornes, avec ou sans les lignes de métro, RER, Transilien et tramway.
- Éviter les péages, les autoroutes ou les ferries.

**Transports**
- Métro, RER, bus, tram, TER, Intercités, TGV : horaires, retards, suppressions, perturbations.
- Remplacer une étape par de la marche, du vélo ou un bus. La suite du trajet est recalée.
- Remplacements automatiques, au choix : le bus par le vélo, les longues marches par le vélo…
- Horaires des arrêts proches et liste des arrêts d'une course.

**Écran de la voiture**
- Compatible avec [fair-auto](https://github.com/YnosNava/fair-auto) et conçue pour Android Auto.
- Boutons + et − : le zoom choisi tient, centré sur votre flèche.

![Choix de l'itinéraire et approche d'une bifurcation](docs/voiture.jpg)

## Sources officielles (facultatif)

Tout marche sans clé. Les API officielles ajoutent la page *Info trafic* et leurs propres trajets.

**Avec un serveur** (Apache et PHP 8.1 ou plus) : les clés restent chez lui, l'appli ne connaît que son adresse et un mot de passe.

```
git clone https://github.com/YnosNava/Nova-Maps && cd Nova-Maps
bash relais/installer.sh <dossier web> <adresse publique de transports.php>
```

Puis *Réglages → Sources* dans l'appli.

**Sans serveur** : collez les clés dans les réglages.

Où les obtenir :

| Réseau | Où l'obtenir |
| --- | --- |
| RATP, RER, Transilien, bus d'Île-de-France | [PRIM, Île-de-France Mobilités](https://prim.iledefrance-mobilites.fr) |
| TGV, Intercités, TER | [API SNCF](https://numerique.sncf.com/startup/api/token-developpeur/) |

## Limites connues

- Pas de trafic en direct, ni accidents, ni travaux, ni radars mobiles. Les durées en voiture suivent le trafic *habituel* : la forme des journées vient des comptages de Paris, l'ampleur dans 29 villes de l'indice TomTom 2025. Ailleurs, l'heure change peu la durée.
- Une connexion est nécessaire pour calculer ou recalculer un trajet.
- Voies, limitations et panneaux viennent d'OpenStreetMap. Ils manquent là où personne ne les a saisis. En cas de doute, le panneau du bord de route a raison.
- **Radars** : l'article R413-15 du Code de la route interdit d'indiquer leur position. L'appli signale donc des *zones* de 300 m, 2 km ou 4 km, jamais un point. La liste officielle ne donne ni la route ni le sens : ils viennent d'OpenStreetMap. Quand le sens manque, la zone est signalée dans les deux.

## D'où viennent les données

| Quoi | Source |
| --- | --- |
| Photos aériennes | [IGN Géoplateforme](https://geoservices.ign.fr), Licence Ouverte |
| Tracé des lignes | [Île-de-France Mobilités](https://data.iledefrance-mobilites.fr/explore/dataset/traces-du-reseau-ferre-idf/), Licence Ouverte |
| Carte | [OpenFreeMap](https://openfreemap.org), [OpenMapTiles](https://openmaptiles.org), © [OpenStreetMap](https://www.openstreetmap.org/copyright) |
| Itinéraires | [Valhalla](https://github.com/valhalla/valhalla), serveur public de FOSSGIS |
| Recherche | [Photon](https://photon.komoot.io), Base Adresse Nationale |
| Lieux par genre | [Overpass](https://overpass-api.de), à défaut Photon ; © OpenStreetMap |
| Transports | [Transitous](https://transitous.org/sources/), Île-de-France Mobilités, SNCF |
| Carburants | [data.economie.gouv.fr](https://data.economie.gouv.fr) |
| Bornes électriques | [Base nationale des IRVE](https://www.data.gouv.fr/datasets/685965d0ab901919e14a4a1b/) et [tarifs Qualicharge](https://www.data.gouv.fr/datasets/6818bce2d9af175f6e01a1b2/). Liste refaite par *Actions → Bornes → Run workflow*, sur la branche `bornes` |
| Radars fixes | [data.gouv.fr](https://www.data.gouv.fr/datasets/liste-des-radars-fixes-en-france/), sens et routes d'OpenStreetMap. Liste refaite à la main : *Actions → Radars → Run workflow* |

Ces services voient les positions nécessaires à leurs réponses. Valhalla, Photon et Transitous sont tenus par des bénévoles ou offerts à la communauté : cette appli est faite pour un usage personnel, pas pour une diffusion massive.

## Le code

- `core` : itinéraires, guidage, transports. Du Kotlin pur, testé, sans Android ; il servira au futur site.
- `app` : l'application, téléphone (`ui`) et voiture (`car`).
- `relais` : les pages PHP du serveur. `transports.php` garde les clés d'API, `partage.php` tient les partages de position.
- `outils/tour.sh` : parcourt toute l'appli sur un émulateur, avec un petit hôte voiture qui parle le même protocole que fair-auto. À lancer depuis l'onglet *Actions*.

```
./gradlew :core:test :app:assembleDebug
```

## Licence

[AGPL-3.0](LICENSE). Police Inter sous licence OFL.
