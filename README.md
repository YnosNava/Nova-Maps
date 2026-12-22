<img src="docs/logo.svg" width="96" alt="">

# Nova-Maps

Navigation libre pour Android, sans service Google, sans compte, sans pisteur.
Voiture, vélo, marche et transports en commun, sur le téléphone et sur l'écran de la voiture.

![Carburants, recherche sur la carte, guidage, transports et réglages](docs/telephone.jpg)

![Prix en couleur, lignes ferrées et vue satellite](docs/calques.jpg)

## Ce qu'elle fait

**Tous les trajets**
- Durée comparée en voiture, à vélo, à pied et en transports avant de partir. Chaque mode a ses propres chemins.
- Guidage avec flèche, temps restant, distance, heure d'arrivée, vitesse, et annonces à l'avance.
- Recalcul automatique si vous quittez l'itinéraire. Voix facultative, coupée par défaut.

- Recherche sur la carte : résultats numérotés, et « Rechercher dans cette zone » quand vous la déplacez.

**Voiture**
- Limitation au-dessus de la vitesse, voies à suivre, panneaux de sortie avec leurs directions.
- Péages, zones de danger, prix des carburants, plusieurs à la fois, en vert, jaune ou rouge selon vos seuils.
- **Calques** : plan ou vue satellite, avec ou sans carburants, avec ou sans les lignes de métro, RER, Transilien et tramway.
- Éviter les péages, les autoroutes ou les ferries.

**Transports**
- Métro, RER, bus, tram, TER, Intercités, TGV : horaires, retards, suppressions, perturbations.
- Remplacer une étape par de la marche, du vélo ou un bus. La suite du trajet est recalée.
- Remplacements automatiques, au choix : le bus par le vélo, les longues marches par le vélo…
- Horaires des arrêts proches et liste des arrêts d'une course.

**Écran de la voiture**
- Compatible avec [fair-auto](https://github.com/YnosNava/fair-auto) et conçue pour Android Auto.

![Choix de l'itinéraire et approche d'une bifurcation](docs/voiture.jpg)

## Installer

Prenez l'APK de la dernière [version](https://github.com/YnosNava/Nova-Maps/releases). Android 10 ou plus, processeur ARM 64 bits.
Ensuite, *Réglages → Général → Chercher une mise à jour*.

## Publier une version

Comme pour fair-auto :

1. Une seule fois, dans *Settings → Secrets and variables → Actions*, ajoutez `KEYSTORE_BASE64`, `KEYSTORE_STORE_PASSWORD`, `KEYSTORE_KEY_PASSWORD` et `KEYSTORE_KEY_ALIAS`.
2. Dans *Releases → Draft a new release*, créez une étiquette, par exemple `v0.1.0-alpha`, et publiez.

GitHub compile, signe et joint l'APK. Sans ces secrets, l'APK est signé par une clé jetable : il s'installe, mais ne pourra pas être mis à jour sans désinstallation.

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

- Pas de trafic routier en direct, ni bouchons, ni travaux, ni radars mobiles : aucune source ouverte ne les donne. Les durées en voiture supposent une route dégagée.
- Une connexion est nécessaire pour calculer ou recalculer un trajet.
- Voies, limitations et panneaux viennent d'OpenStreetMap. Ils manquent là où personne ne les a saisis. En cas de doute, le panneau du bord de route a raison.
- **Radars** : l'article R413-15 du Code de la route interdit d'indiquer leur position. L'appli signale donc des *zones de danger* de 300 m, 2 km ou 4 km, d'après la liste officielle des radars fixes.

## D'où viennent les données

| Quoi | Source |
| --- | --- |
| Photos aériennes | [IGN Géoplateforme](https://geoservices.ign.fr), Licence Ouverte |
| Tracé des lignes | [Île-de-France Mobilités](https://data.iledefrance-mobilites.fr/explore/dataset/traces-du-reseau-ferre-idf/), Licence Ouverte |
| Carte | [OpenFreeMap](https://openfreemap.org), [OpenMapTiles](https://openmaptiles.org), © [OpenStreetMap](https://www.openstreetmap.org/copyright) |
| Itinéraires | [Valhalla](https://github.com/valhalla/valhalla), serveur public de FOSSGIS |
| Recherche | [Photon](https://photon.komoot.io), Base Adresse Nationale |
| Transports | [Transitous](https://transitous.org/sources/), Île-de-France Mobilités, SNCF |
| Carburants | [data.economie.gouv.fr](https://data.economie.gouv.fr) |
| Radars fixes | [data.gouv.fr](https://www.data.gouv.fr/datasets/liste-des-radars-fixes-en-france/) |

Ces services voient les positions nécessaires à leurs réponses. Valhalla, Photon et Transitous sont tenus par des bénévoles ou offerts à la communauté : cette appli est faite pour un usage personnel, pas pour une diffusion massive.

## Le code

- `core` : itinéraires, guidage, transports. Du Kotlin pur, testé, sans Android ; il servira au futur site.
- `app` : l'application, téléphone (`ui`) et voiture (`car`).
- `relais` : la page PHP qui garde les clés d'API sur votre serveur.
- `outils/tour.sh` : parcourt toute l'appli sur un émulateur, avec un petit hôte voiture qui parle le même protocole que fair-auto. À lancer depuis l'onglet *Actions*.

```
./gradlew :core:test :app:assembleDebug
```

## Licence

[AGPL-3.0](LICENSE). Polices Inter et JetBrains Mono sous licence OFL.
