import json,urllib.request
def ask(a,b):
  body=dict(locations=[dict(lat=a[0],lon=a[1]),dict(lat=b[0],lon=b[1])],costing="auto",format="osrm",shape_format="polyline6",banner_instructions=True,voice_instructions=False,language="fr-FR",directions_options=dict(language="fr-FR"))
  r=urllib.request.Request("https://valhalla1.openstreetmap.de/route",json.dumps(body).encode(),{"Content-Type":"application/json","User-Agent":"nova-maps"})
  return json.load(urllib.request.urlopen(r,timeout=30))
for a,b in [((48.632,2.553),(48.600,2.590)),((48.62,2.54),(48.575,2.58)),((48.59,2.60),(48.63,2.55)),((47.32,5.04),(47.29,5.10))]:
  try:
    j=ask(a,b)
    for l in j["routes"][0]["legs"]:
      st=l["steps"]
      for i,s in enumerate(st):
        m=s["maneuver"]
        if "round" in m["type"] or "rotary" in m["type"]:
          print("Q",json.dumps(dict(m={k:v for k,v in m.items() if k!="instruction"},name=s.get("name"),ix=[{k:x.get(k) for k in("bearings","entry","in","out","location")} for x in s["intersections"]]),ensure_ascii=False),flush=True)
  except Exception as e: print("Q ERR",e,flush=True)
