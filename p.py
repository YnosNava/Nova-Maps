#!/usr/bin/env python3
"""Fabrique donnees/radars.json, que lisent l'appli et le site.

La liste officielle dit quels radars existent, mais ni leur sens ni leur route. OpenStreetMap décrit
chaque contrôle sens par sens : « from » et « to » sont des points de la chaussée contrôlée. On garde
les contrôles d'OpenStreetMap confirmés par un radar officiel tout proche, puis on demande à Valhalla
le nom de la route. Un radar officiel qu'OpenStreetMap ignore reste, sans sens connu.

Sources : ministère de l'Intérieur (Licence Ouverte), contributeurs d'OpenStreetMap (ODbL).
Se lance par l'action « Radars » de GitHub ; il faut osmium-tool et environ 6 Go de disque.
"""
import collections, datetime, json, math, os, subprocess, sys, time, urllib.parse, urllib.request
import xml.etree.ElementTree as ET

UA = {"User-Agent": "Nova-Maps/1.0 (+https://github.com/YnosNava/Nova-Maps)"}
OFFICIEL = "https://www.data.gouv.fr/api/1/datasets/r/17f7cfd9-a5fe-4b6a-9f5d-3625feaa396e"
FRANCE = "https://download.geofabrik.de/europe/france-latest.osm.pbf"
VALHALLA = "https://valhalla1.openstreetmap.de/locate"
TMP = os.environ.get("RADARS_TMP", "/tmp/radars")
SORTIE = "radars.json"


def dist(a, b):
    k = math.cos(math.radians((a[0] + b[0]) / 2))
    return 111195 * math.hypot(a[0] - b[0], (a[1] - b[1]) * k)


def cap(a, b):
    k = math.cos(math.radians((a[0] + b[0]) / 2))
    return math.degrees(math.atan2((b[1] - a[1]) * k, b[0] - a[0])) % 360


class Grille:
    def __init__(self): self.c = collections.defaultdict(list)
    def pose(self, p, x): self.c[int(p[0] * 50), int(p[1] * 50)].append((p, x))
    def pres(self, p, m):
        a, b = int(p[0] * 50), int(p[1] * 50)
        return sorted(((dist(p, q), i, x) for u in (-1, 0, 1) for v in (-1, 0, 1) for i, (q, x) in enumerate(self.c.get((a + u, b + v), ())) if dist(p, q) < m), key=lambda t: t[:2])


def officiels():
    texte = urllib.request.urlopen(urllib.request.Request(OFFICIEL, headers=UA), timeout=60).read().decode("latin-1")
    for l in texte.splitlines()[1:]:
        c = [x.strip() for x in l.split(";")]
        try: yield {"id": c[0], "type": c[1], "limit": int(c[3]) if c[3].isdigit() else 0, "at": (float(c[4].replace(",", ".")), float(c[5].replace(",", ".")))}
        except (IndexError, ValueError): pass


def controles():
    os.makedirs(TMP, exist_ok=True)
    pbf, osm = f"{TMP}/france.osm.pbf", f"{TMP}/controles.osm"
    if not os.path.exists(osm):
        subprocess.run(["curl", "-fsSL", "-A", UA["User-Agent"], "-o", pbf, FRANCE], check=True)
        subprocess.run(["osmium", "tags-filter", "-O", "-o", osm, pbf, "r/type=enforcement"], check=True)
        os.remove(pbf)
    noeuds = {}
    for x in ET.parse(osm).getroot():
        if x.tag == "node": noeuds[x.get("id")] = (float(x.get("lat")), float(x.get("lon")))
        if x.tag != "relation": continue
        t = {k.get("k"): k.get("v") for k in x.findall("tag")}
        genre = (t.get("enforcement") or "").split(";")
        k = "t" if "average_speed" in genre else "v" if "maxspeed" in genre else "f" if set(genre) & {"traffic_signals", "red_light_camera"} else None
        if not k: continue
        role = lambda r: [noeuds[m.get("ref")] for m in x.findall("member") if m.get("role") == r and m.get("type") == "node" and m.get("ref") in noeuds]
        a, b, d = role("from"), role("to"), role("device")
        if not (a or b): continue
        yield {"id": "o" + x.get("id"), "k": k, "limit": int(t["maxspeed"]) if t.get("maxspeed", "").isdigit() else 0, "a": a, "b": b, "d": d}


def main():
    off = list(officiels())
    if len(off) < 2000: sys.exit("La liste officielle semble tronquée.")
    grille = Grille()
    for r in off: grille.pose(r["at"], r)
    vus, sortie, seuls = set(), [], 0
    for c in controles():
        # Le radar officiel le plus proche d'un des points. Les tronçons sont longs : leurs deux bouts comptent.
        proches = sorted((t for p in c["a"] + c["b"] + c["d"] for t in grille.pres(p, 400)), key=lambda t: t[0])
        if not proches: seuls += 1; continue
        for _, _, r in proches: vus.add(r["id"])
        r = proches[0][2]
        a, b = (c["a"] or [None])[0], (c["b"] or [None])[0]
        # Sans point de sortie, le boîtier, posé au bord de la route, indique au moins la direction.
        d = min(c["d"], key=lambda p: dist(p, b or a)) if c["d"] else None
        if a and b and dist(a, b) < 3: b = None
        sens = cap(a, b) if a and b else cap(a, d) if a and d and dist(a, d) > 40 else cap(d, b) if b and d and dist(d, b) > 40 else None
        sortie.append({"id": c["id"], "k": "n" if r["type"] == "ETPN" and c["k"] == "f" else c["k"], "limit": c["limit"] or r["limit"], "at": d or b or a, "a": a, "b": b, "h": sens})
    for r in off:
        if r["id"] not in vus: sortie.append({"id": r["id"], "k": {"ETFR": "f", "ETPN": "n", "ETVM": "t"}.get(r["type"], "v"), "limit": r["limit"], "at": r["at"], "a": None, "b": None, "h": None})
    print(f"Q {len(off)} officiels, {len(vus)} retrouvés dans OpenStreetMap ; {len(sortie)} contrôles, {sum(x['h'] is None for x in sortie)} sans sens ; {seuls} contrôles d'OpenStreetMap écartés, faute de radar officiel")

    # Le nom de la route, tel que l'appli le recevra du même serveur.
    for i in range(0, len(sortie), 15):
        lot = sortie[i:i + 15]
        q = {"locations": [{"lat": (x["b"] or x["a"] or x["at"])[0], "lon": (x["b"] or x["a"] or x["at"])[1], **({"heading": round(x["h"]) % 360, "heading_tolerance": 60} if x["h"] is not None else {})} for x in lot], "costing": "auto", "verbose": True}
        for essai in range(4):
            try:
                rep = json.load(urllib.request.urlopen(urllib.request.Request(VALHALLA + "?json=" + urllib.parse.quote(json.dumps(q)), headers=UA), timeout=60)); break
            except Exception as e: rep = []; time.sleep(5 * (essai + 1)); print("Q reprise", i, e)
        for x, r in zip(lot, rep):
            bords = sorted((r or {}).get("edges") or [], key=lambda e: e.get("distance", 1e9))
            x["r"] = (bords[0]["edge_info"].get("names") or [])[:4] if bords and bords[0].get("distance", 1e9) < 60 else []
        time.sleep(1.3)
    p = lambda q: [round(q[0], 6), round(q[1], 6)] if q else None
    radars = [[x["id"], x["k"], x["limit"], p(x["at"]), p(x["a"]), p(x["b"]), None if x["h"] is None else round(x["h"]), x.get("r", [])] for x in sortie]
    print("Q sans nom de route :", sum(not x[7] for x in radars))
    with open(SORTIE, "w", encoding="utf-8") as f:
        f.write('{"date":"%s","source":"Ministère de l\'Intérieur (Licence Ouverte), © contributeurs OpenStreetMap (ODbL)","radars":[\n' % datetime.date.today())
        f.write(",\n".join(json.dumps(x, ensure_ascii=False, separators=(",", ":")) for x in radars) + "\n]}\n")


subprocess.run("sudo apt-get update -q >/dev/null; sudo apt-get install -y -q osmium-tool >/dev/null",shell=True)
main()
subprocess.run("git config user.name sonde; git config user.email s@users.noreply.github.com; git checkout -q -b tmp; git add radars.json; git commit -qm r; git push -qf origin HEAD:refs/heads/captures-radars",shell=True)
