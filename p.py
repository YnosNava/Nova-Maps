import io
#!/usr/bin/env python3
"""Fabrique bornes.json : les stations de recharge publiques et leurs prix.

- Bornes : base nationale consolidée des IRVE (Point d'Accès National), une ligne par point de charge.
- Prix : registre des tarifs de Qualicharge, la plateforme de l'État. C'est le prix à l'acte, sans
  abonnement, au format OCPI : hors taxes, avec la TVA à part. À défaut, le champ « tarification »
  de la base, seulement s'il annonce clairement un prix au kWh.

Chaque station : [lat, lon, n° d'enseigne, adresse, [[kW, points, prises, prix mini, prix maxi, n° de frais], …], options]
prix    : millièmes d'euro TTC par kWh ; -1 inconnu, 0 gratuit
prises  : 1 domestique, 2 Type 2, 4 Combo CCS, 8 CHAdeMO, 16 autre
options : 2 carte bancaire, 4 ouverte jour et nuit
"""
import collections, csv, datetime, json, os, re, sys, tempfile, urllib.request

SOURCE = "https://proxy.transport.data.gouv.fr/resource/consolidation-transport-irve-statique"
TARIFS = "https://proxy.transport.data.gouv.fr/resource/qualicharge-irve-ocpi-tarifs"
H = {"User-Agent": "Nova-Maps/1.0 (+https://github.com/YnosNava/Nova-Maps)"}
OUT = sys.argv[1] if len(sys.argv) > 1 else "bornes.json"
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


def fetch(url, path):
    with urllib.request.urlopen(urllib.request.Request(url, headers=H), timeout=600) as r, open(path, "wb") as o:
        while b := r.read(1 << 20): o.write(b)


clef = lambda v: re.sub(r"\W", "", v or "").upper()
euro = lambda v: f"{v:.2f}".replace(".", ",") + " €"
year = (datetime.date.today() - datetime.timedelta(365)).isoformat()
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M")


# « Electra A10 - Aire de … » : le réseau suffit, l'adresse dit le reste.
NETS = re.compile(r"^(ionity|electra|fastned|tesla|izivia fast|bp pulse|allego|power dot|engie vianeo|totalenergies|lidl|shell|r3)\b", re.I)
NAMES = {"bp pulse": "bp pulse", "totalenergies": "TotalEnergies", "engie vianeo": "ENGIE Vianeo", "r3": "R3", "izivia fast": "Izivia Fast", "power dot": "Power Dot"}
def brand(v):
    m = NETS.match(v)
    return (NAMES.get(m[1].lower()) or m[1].capitalize()) if m else v


def alive(t):
    return t.get("currency") == "EUR" and (t.get("start_date_time") or "") <= now + "~" and (t.get("end_date_time") or "9") >= now


def with_tax(price, vat, included, public):
    """Un prix du registre, TTC : (au moins, au plus)."""
    if included == "YES": return price, price
    full = price * (1 + (20 if vat is None else float(vat)) / 100)
    if included == "NO": return full, full
    # Rien n'est dit. Des centimes et des poussières, c'est un prix rond amputé de sa taxe : 0,3333 pour 0,40.
    if abs(price * 100 - round(price * 100)) > 1e-6: return full, full
    if vat is None: return price, price
    # Les tarifs sans type de la même plateforme sont déjà TTC : ils valent 0,42 là où le tarif à l'acte dit 0,35 hors taxes.
    if not public: return price, price
    # Un compte rond avec une TVA à part : hors taxes si le total tombe juste aussi, sinon on ne sait pas.
    return (full, full) if abs(full * 100 - round(full * 100)) < .02 else (price, full)


def tariff(t, kw):
    """(prix mini, prix maxi, frais en plus) d'un tarif OCPI, TTC, pour une borne de cette puissance ; None s'il n'est pas au kWh."""
    low, high, fees, doubt = [], [], {}, False
    tax = t.get("tax_included")
    for e in t.get("elements") or []:
        r = {k: v for k, v in (e.get("restrictions") or {}).items() if v not in (None, [], "")}
        if kw < float(r.get("min_power") or 0) or kw >= float(r.get("max_power") or 1e9): continue
        for c in e.get("price_components") or []:
            a, b = with_tax(float(c.get("price") or 0), c.get("vat"), tax, t.get("type") == "AD_HOC_PAYMENT"); k = c.get("type")
            if k == "ENERGY": low.append(a); high.append(b); doubt |= a != b
            elif b > 0 and k in ("FLAT", "TIME", "PARKING_TIME"): fees[k] = max(b, fees.get(k, 0))
    if not low: return None
    say = []
    if doubt: say.append("Le prix haut suppose que la taxe reste à ajouter")
    elif min(low) != max(high): say.append("Prix variable selon l'heure ou l'affluence")
    if "FLAT" in fees: say.append(euro(fees["FLAT"]) + " par session")
    if "TIME" in fees: say.append("jusqu'à " + euro(fees["TIME"] / 60) + "/min de charge")
    if "PARKING_TIME" in fees: say.append("jusqu'à " + euro(fees["PARKING_TIME"] / 60) + "/min si l'on reste branché après la charge")
    say = " · ".join(say)
    return min(low), max(high), say[:1].upper() + say[1:]


def written(text, free):
    """Le même, lu dans le texte libre. Au moindre doute, rien."""
    t = (text or "").replace("\xa0", " ").strip()
    if t.startswith("{"):
        m = re.search(r'"energyPrice":\s*([\d.]+)', t)
        return (float(m[1]),) * 2 + ("",) if m and float(m[1]) > 0 else None
    vals = [float(m.replace(",", ".")) for m in re.findall(r"(\d+[.,]\d+)\s*(?:€|e|euros?)?\s*(?:TTC|HT)?\s*(?:/|par)\s*kw ?h", t, re.I)]
    vals += [int(m) / 100 for m in re.findall(r"(\d{2})\s*c(?:ts|t|entimes)?\s*(?:€|TTC)?\s*/\s*kw ?h", t, re.I)]
    if not vals: return None
    # Un exploitant publie ses prix hors taxes sans le dire : « 0.3333€ par kwh de charge » fait 0,40 € TTC.
    if re.search(r"\bHT\b|KWHHT", t) or "par kwh de charge" in t: vals = [v * 1.2 for v in vals]
    more = bool(re.search(r"/ ?mi?n|par heure|par minute|session|\+", t, re.I))
    return min(vals), max(vals), "Des frais de durée ou de session peuvent s'ajouter" if more else ""


points, latest = {}, {}
with tempfile.TemporaryDirectory() as d:
    f, g = os.path.join(d, "irve.csv"), os.path.join(d, "tarifs.csv")
    fetch(SOURCE, f); fetch(TARIFS, g)
    csv.field_size_limit(1 << 30)
    prices = {}
    with open(g, encoding="utf-8", newline="") as t:
        for r in csv.DictReader(t):
            if r["end"] and r["end"][:16].replace(" ", "T") < now: drop["tarif périmé"] += 1; continue
            raw = json.loads(r["raw"])
            if not alive(raw): drop["tarif périmé"] += 1; continue
            rank = (raw.get("type") == "AD_HOC_PAYMENT", r["start"])
            for k in map(clef, json.loads(r["id_pdc_itinerance"].replace("'", '"'))):
                if k not in prices or prices[k][0] < rank: prices[k] = (rank, raw)
    with open(f, encoding="utf-8", newline="") as t:
        for n, r in enumerate(csv.DictReader(t)):
            key = clef(r.get("id_pdc_itinerance")); priced = prices.get(key)
            # Ionity ou Electra se disent « réservés » à tort : un tarif à l'acte prouve que c'est ouvert à tous.
            if "réserv" in (r.get("condition_acces") or "").lower() and not (priced and priced[0][0]): drop["réservé"] += 1; continue
            if yes(r.get("station_deux_roues")): drop["deux-roues"] += 1; continue
            p = spot(r); kw = power(r.get("puissance_nominale"))
            if not p: drop["position"] += 1; continue
            if not kw: drop["puissance"] += 1; continue
            plugs = sum(bit for bit, k in ((1, "ef"), (2, "2"), (4, "combo_ccs"), (8, "chademo"), (16, "autre")) if yes(r.get("prise_type_" + k)))
            who = brand(clean(r.get("nom_enseigne") or r.get("nom_operateur") or r.get("nom_amenageur"), 40)) or "Station de recharge"
            free = yes(r.get("gratuit"))
            opt = yes(r.get("paiement_cb")) << 1 | ("24/7" in (r.get("horaires") or "")) << 2
            ident = clef(r.get("id_pdc_itinerance"))
            key = ident if len(ident) > 5 and not ident.startswith("NON") else f"ligne{n}"
            when = (r.get("date_maj") or "")[:10]
            if key in points:
                drop["doublon"] += 1
                if when <= latest[key]: continue
            cost = (tariff(prices[key][1], kw) if key in prices else None) or (written(r.get("tarification"), free) if when >= year else None)
            drop["prix Qualicharge" if key in prices else "prix écrit" if cost else "gratuit" if free else "sans prix"] += 1
            if not cost and free: cost = (0, 0, "")
            if not cost or not (cost[1] == 0 or 0.05 <= cost[1] <= 2): cost = (-0.001, -0.001, "")
            points[key] = (p, kw, plugs, who, clean(r.get("adresse_station"), 70), opt, cost, when); latest[key] = when

places = collections.defaultdict(list)
for p, kw, plugs, who, where, opt, cost, when in points.values():
    # Environ 30 m : les bornes d'un même parking sont saisies une à une.
    places[round(p[0] * 3500), round(p[1] * 2500), who.lower()].append((p, kw, plugs, who, where, opt, cost, when))

# Le même réseau au même endroit, sous une vieille fiche et une neuve : la vieille s'en va.
cells = collections.defaultdict(list)
for k, g in places.items(): cells[k[0] // 8, k[1] // 8].append((k, max(x[7] for x in g)))
for k in list(places):
    mine = max(x[7] for x in places[k]); p = places[k][0][0]
    for a in (-1, 0, 1):
        for b in (-1, 0, 1):
            for o, when in cells[k[0] // 8 + a, k[1] // 8 + b]:
                if o != k and o in places and k in places and o[2] == k[2] and when[:4] > mine[:4] and mine < year:
                    q = places[o][0][0]
                    if abs(p[0] - q[0]) < .0025 and abs(p[1] - q[1]) < .0035: drop["fiche périmée"] += len(places.pop(k))
brands, fees, rows = {}, {}, []
for g in places.values():
    lat, lon = (sum(x[0][i] for x in g) / len(g) for i in (0, 1))
    who = collections.Counter(x[3] for x in g).most_common(1)[0][0]
    where = collections.Counter(x[4] for x in g).most_common(1)[0][0]
    # 22,08 et 22 kW, c'est la même borne.
    kinds = collections.Counter((round(x[1], 1) if x[1] < 10 else round(x[1]), x[2], round(x[6][0] * 1000), round(x[6][1] * 1000), x[6][2]) for x in g)
    ks = [[int(k[0]) if k[0] == int(k[0]) else k[0], c, k[1], k[2], k[3], fees.setdefault(k[4], len(fees)) if k[4] else -1] for k, c in sorted(kinds.items(), key=lambda x: (-x[0][0], x[0][3]))]
    opt = (any(x[5] & 2 for x in g)) << 1 | (any(x[5] & 4 for x in g)) << 2
    rows.append([round(lat, 5), round(lon, 5), brands.setdefault(who, len(brands)), where, ks, opt])
rows.sort(key=lambda r: (r[0], r[1]))
if len(rows) < 20000: sys.exit(f"Q liste suspecte : {len(rows)} stations")
os.makedirs(os.path.dirname(OUT) or ".", exist_ok=True)
with open(OUT, "w", encoding="utf-8") as o:
    json.dump({"date": datetime.date.today().isoformat(), "source": "Base nationale des IRVE et tarifs Qualicharge, Licence Ouverte", "enseignes": list(brands), "frais": list(fees), "bornes": rows}, o, ensure_ascii=False, separators=(",", ":"))
top = [r[4][0][0] for r in rows]; known = [r for r in rows if any(k[4] >= 0 for k in r[4])]
print("Q", len(points), "points,", len(rows), "stations,", len(brands), "enseignes,", len(fees), "frais,", os.path.getsize(OUT) // 1000, "ko")
print("Q comptes", dict(drop))
print("Q stations avec prix :", len(known), "; par puissance", {f"{a}-{b}": f"{sum(a <= r[4][0][0] < b for r in known)}/{sum(a <= t < b for t in top)}" for a, b in ((0, 15), (15, 50), (50, 150), (150, 2000))})
import gzip,subprocess,random
print('Q gz',len(gzip.compress(open(OUT,'rb').read()))//1000)
for a,b in ((0,50),(50,150),(150,2000)):
    v=sorted(k[4]/1000 for r in rows for k in r[4] for _ in range(k[1]) if k[4]>0 and a<=k[0]<b); print('Q quantiles',a,b,len(v),[v[int(len(v)*q)] for q in (.02,.1,.25,.33,.5,.66,.75,.9,.98)])
print('Q frais',list(fees)[:40])
B=list(brands); c=collections.defaultdict(lambda:[0,0,collections.Counter()])
for r in rows:
    for k in r[4]:
        x=c[re.sub(r'^(Electra|Fastned|Ionity|Izivia Fast|Bp Pulse|Tesla|R3|Lidl|Totalenergies)\b.*',r'\1',B[r[2]],flags=re.I).title()]; x[0]+=1; x[1]+=k[4]>=0; x[2][('dc' if k[2]&4 else 'ac',k[3],k[4])]+=k[4]>=0
for e,(n,m,t) in sorted(c.items(),key=lambda x:-x[1][1])[:30]: print('Q ens',e,n,m,t.most_common(5))
P={}
for r in csv.DictReader(io.StringIO(urllib.request.urlopen(urllib.request.Request(TARIFS,headers=H),timeout=400).read().decode())):
    if r['end']: continue
    t=json.loads(r['raw']); E=[c['price'] for e in t['elements'] for c in e['price_components'] if c['type']=='ENERGY']
    if len(set(E))==1:
        for i in json.loads(r['id_pdc_itinerance']): P.setdefault(clef(i),{}).setdefault(t.get('type'),(r['start'],E[0])); P[clef(i)][t.get('type')]=max(P[clef(i)][t.get('type')],(r['start'],E[0]))
z=collections.Counter(); 
for i,d in P.items():
    if None in d and 'AD_HOC_PAYMENT' in d and d['AD_HOC_PAYMENT'][1]: z[(i[:5],round(d[None][1]/d['AD_HOC_PAYMENT'][1],2))]+=1
print('Q sans type / à l acte',z.most_common(20)); print('Q types par exploitant',collections.Counter((i[:5],k) for i,d in P.items() for k in d).most_common(24))
sh='git config user.name nova;git config user.email n@n;git checkout -q --orphan bornes;git rm -rfq --cached .;git add -f bornes.json;git commit -qm "Bornes et prix";git push -qf origin HEAD:refs/heads/bornes'
print('Q push',subprocess.run(sh,shell=True,capture_output=True,text=True).stderr[-200:])
