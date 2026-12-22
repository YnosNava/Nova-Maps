#!/usr/bin/env bash
# Installe le relais de Nova-Maps à côté de phone.p12. À lancer en root ; se relance sans danger.
#   bash installer.sh [dossier web] [adresse publique]
set -euo pipefail
WEB=${1:-/var/www/html/googoo}
ADRESSE=${2:-https://ynosnava.fr/googoo/transports.php}
ENV=${NOVA_ENV:-/etc/nova-relais.env}
GROUPE=${NOVA_GROUPE:-www-data}
ICI=$(cd "$(dirname "$0")" && pwd)

[ "$(id -u)" = 0 ] || { echo "À lancer en root."; exit 1; }
[ -d "$WEB" ] || { echo "Dossier absent : $WEB"; exit 1; }

lire(){ [ -f "$ENV" ] && sed -n "s/^$1=\"\(.*\)\"$/\1/p" "$ENV" || true; }
demander(){ # $1 = question, $2 = valeur déjà en place ; rien ne s'affiche à l'écran
  local v; read -rsp "$1$([ -n "$2" ] && echo ' (Entrée = garder)') : " v; echo >&2
  v=${v//[[:space:]]/}; v=${v//\"/}; echo "${v:-$2}"
}
PRIM=$(demander "Clé Île-de-France Mobilités" "$(lire PRIM)")
SNCF=$(demander "Clé SNCF" "$(lire SNCF)")
PASSE=$(lire PASSE); PASSE=${PASSE:-$(openssl rand -hex 16)}

# Le fichier naît déjà fermé : jamais lisible par tous, même un instant.
tmp=$(mktemp "$ENV.XXXXXX"); trap 'rm -f "$tmp"' EXIT
printf 'PRIM="%s"\nSNCF="%s"\nPASSE="%s"\n' "$PRIM" "$SNCF" "$PASSE" > "$tmp"
chown "root:$GROUPE" "$tmp"; chmod 640 "$tmp"; mv "$tmp" "$ENV"
install -o root -g "$GROUPE" -m 640 "$ICI/transports.php" "$WEB/transports.php"

echo; echo "Essai par l'adresse publique :"
essai(){ # le mot de passe passe par l'entrée standard, invisible dans « ps »
  printf 'header = "X-Nova-Passe: %s"\n' "$PASSE" |
    curl -sS -m 40 -K - -A "Nova-Maps/installeur" -w '\n%{http_code}' "$ADRESSE?r=$1" 2>&1 || true
}
verdict(){
  local r code corps; r=$(essai "$2"); code=${r##*$'\n'}; corps=${r%$'\n'*}
  if [ "$code" = 200 ] && [ "${corps:0:1}" = "{" ]; then echo "  $1 : bon"
  elif [ "${corps:0:1}" = "<" ]; then echo "  $1 : une page web a répondu à la place du relais (Anubis ou proxy)"
  else echo "  $1 : $code ${corps:0:200}"; fi
}
[ -n "$PRIM" ] && verdict "RATP" "prim/line_reports/line_reports&count=1"
[ -n "$SNCF" ] && verdict "SNCF" "sncf/disruptions&count=1"

cat <<FIN

À saisir une fois dans Nova-Maps, Réglages → Sources :
  Adresse      : $ADRESSE
  Mot de passe : $PASSE
FIN
