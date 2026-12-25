#!/usr/bin/env python3
"""Fabrique donnees/bornes.json : les stations de recharge publiques, d'après la base nationale des IRVE.

La base donne une ligne par point de charge, avec des doublons, des puissances en watts et des
coordonnées fausses. On garde l'accès libre, on fusionne par lieu et par enseigne, on compte les points.

Chaque station : [lat, lon, n° d'enseigne, adresse, [[kW, points, prises], …], options]
prises  : 1 domestique, 2 Type 2, 4 Combo CCS, 8 CHAdeMO, 16 autre
options : 1 gratuite, 2 carte bancaire, 4 ouverte jour et nuit
"""
import collections, csv, datetime, json, os, re, sys, tempfile, urllib.request

SOURCE = "https://www.data.gouv.fr/api/1/datasets/r/eb76d20a-8501-400e-b336-d85724de5435"
H = {"User-Agent": "Nova-Maps/1.0 (+https://github.com/YnosNava/Nova-Maps)"}
OUT = sys.argv[1] if len(sys.argv) > 1 else "donnees/bornes.json"
# Métropole et Corse, puis outre-mer.
ZONES = [(41.2, 51.2, -5.3, 9.7), (14.3, 18.2, -63.2, -60.7), (2.0, 6.0, -54.7, -51.5), (-21.5, -20.8, 55.1, 55.9), (-13.1, -12.6, 44.9, 45.4)]
yes = lambda v: (v or "").strip().lower() in ("true", "1", "oui", "vrai")
drop = collections.Counter()


def spot(r):
    try:
        a, b = float(r["consolidated_latitude"]), float(r["consolidated_longitude"])
    except (KeyError, ValueError, TypeError):
        m = re.findall(r"-?\d+(?:\.\d+)?", r.get("coordonneesXY") or "")
        if len(m) != 2: return None
        b, a = map(float, m)
    # Des exploitants inversent latitude et longitude.
    for p in ((a, b), (b, a)):
        if any(s <= p[0] <= n and w <= p[1] <= e for s, n, w, e in ZONES): return p


def power(v):
    try: p = float((v or "").replace(",", "."))
    except ValueError: return 0
    if p >= 1000: p /= 1000
    return p if 1 <= p <= 1000 else 0


def clean(t, n):
    t = re.sub(r"\s+", " ", t or "").strip(" ,;-")
    if t.isupper() and len(t) > 5: t = t.capitalize() if " " not in t else t.title()
    return t[:n]


points, latest = {}, {}
with tempfile.TemporaryDirectory() as d:
    f = os.path.join(d, "irve.csv")
    with urllib.request.urlopen(urllib.request.Request(SOURCE, headers=H), timeout=600) as r, open(f, "wb") as o:
        while b := r.read(1 << 20): o.write(b)
    with open(f, encoding="utf-8", newline="") as t:
        for n, r in enumerate(csv.DictReader(t)):
            if "réserv" in (r.get("condition_acces") or "").lower(): drop["réservé"] += 1; continue
            if yes(r.get("station_deux_roues")): drop["deux-roues"] += 1; continue
            p = spot(r); kw = power(r.get("puissance_nominale"))
            if not p: drop["position"] += 1; continue
            if not kw: drop["puissance"] += 1; continue
            plugs = sum(bit for bit, k in ((1, "ef"), (2, "2"), (4, "combo_ccs"), (8, "chademo"), (16, "autre")) if yes(r.get("prise_type_" + k)))
            who = clean(r.get("nom_enseigne") or r.get("nom_operateur") or r.get("nom_amenageur"), 40) or "Station de recharge"
            opt = yes(r.get("gratuit")) | yes(r.get("paiement_cb")) << 1 | ("24/7" in (r.get("horaires") or "")) << 2
            ident = re.sub(r"\W", "", (r.get("id_pdc_itinerance") or "")).upper()
            key = ident if len(ident) > 5 and not ident.startswith("NON") else f"ligne{n}"
            when = (r.get("date_maj") or "")[:10]
            if key in points:
                drop["doublon"] += 1
                if when <= latest[key]: continue
            points[key] = (p, kw, plugs, who, clean(r.get("adresse_station"), 70), opt); latest[key] = when

places = collections.defaultdict(list)
for p, kw, plugs, who, where, opt in points.values():
    # Environ 30 m : les bornes d'un même parking sont saisies une à une.
    places[round(p[0] * 3500), round(p[1] * 2500), who.lower()].append((p, kw, plugs, who, where, opt))

brands, rows = {}, []
for g in places.values():
    lat, lon = (sum(x[0][i] for x in g) / len(g) for i in (0, 1))
    who = collections.Counter(x[3] for x in g).most_common(1)[0][0]
    where = collections.Counter(x[4] for x in g).most_common(1)[0][0]
    # 22,08 et 22 kW, c'est la même borne.
    kinds = collections.Counter((round(x[1], 1) if x[1] < 10 else round(x[1]), x[2]) for x in g)
    ks = [[int(k) if k == int(k) else k, c, m] for (k, m), c in sorted(kinds.items(), key=lambda x: -x[0][0])]
    opt = (all(x[5] & 1 for x in g)) | (any(x[5] & 2 for x in g)) << 1 | (any(x[5] & 4 for x in g)) << 2
    rows.append([round(lat, 5), round(lon, 5), brands.setdefault(who, len(brands)), where, ks, opt])
rows.sort(key=lambda r: (r[0], r[1]))
if len(rows) < 20000: sys.exit(f"Q liste suspecte : {len(rows)} stations")
os.makedirs(os.path.dirname(OUT) or ".", exist_ok=True)
with open(OUT, "w", encoding="utf-8") as o:
    json.dump({"date": datetime.date.today().isoformat(), "source": "Base nationale des IRVE, Licence Ouverte", "enseignes": list(brands), "bornes": rows}, o, ensure_ascii=False, separators=(",", ":"))
top = [r[4][0][0] for r in rows]
print("Q", len(points), "points,", len(rows), "stations,", len(brands), "enseignes,", os.path.getsize(OUT) // 1000, "ko ; écartés", dict(drop))
print("Q puissance maxi :", {k: sum(t >= k for t in top) for k in (3, 7, 22, 50, 100, 150, 300)}, "au plus", max(top))
print("Q enseignes", collections.Counter(list(brands)[r[2]] for r in rows).most_common(25))
