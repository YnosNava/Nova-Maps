package fr.ynosnava.nova.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class CoreTest {
    /** Encode un tracé comme Valhalla, pour fabriquer des réponses de test. */
    private fun encode(points: List<LatLon>): String {
        val sb = StringBuilder()
        var la = 0L; var lo = 0L
        fun put(v: Long) { var x = if (v < 0) (v shl 1).inv() else v shl 1; while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }; sb.append((x.toInt() + 63).toChar()) }
        for (p in points) { val a = Math.round(p.lat * 1e6); val b = Math.round(p.lon * 1e6); put(a - la); put(b - lo); la = a; lo = b }
        return sb.toString()
    }

    private val origin = LatLon(48.0, 2.0)
    /** 3 km plein nord puis 1 km plein est, un point tous les 100 m. */
    private val shape = (0..30).map { offset(origin, it * 100.0, 0.0) } + (1..10).map { offset(offset(origin, 3000.0, 0.0), it * 100.0, 90.0) }

    private fun routeJson() = """{"routes":[{"duration":240,"distance":4000,"geometry":"${encode(shape).replace("\\", "\\\\")}","legs":[{
      "annotation":{"maxspeed":[${(0 until 40).joinToString(",") { if (it < 30) """{"speed":130,"unit":"km/h"}""" else """{"unknown":true}""" }}]},
      "steps":[
       {"name":"Autoroute du Soleil","ref":"A 6; E 15","distance":3000,"duration":120,"mode":"driving","maneuver":{"type":"depart","instruction":"Conduisez vers le nord."},
        "intersections":[{"geometry_index":0,"classes":["motorway","toll"]},{"geometry_index":10,"toll_collection":{"type":"toll_booth"}},
         {"geometry_index":28,"lanes":[{"indications":["straight"],"valid":false,"active":false},{"indications":["straight","slight right"],"valid_indication":"slight right","valid":true,"active":true}]}]},
       {"name":"","ref":"A 38","destinations":"A 38: Dijon, Autun, Pouilly en Auxois","exits":"24","distance":500,"duration":60,"mode":"driving",
        "maneuver":{"type":"off ramp","modifier":"slight right","instruction":"Prenez la sortie A 38 vers Dijon."},"intersections":[{"geometry_index":30}]},
       {"name":"","ref":"M 905","distance":100,"duration":10,"mode":"driving","maneuver":{"type":"roundabout","exit":2,"modifier":"right","instruction":"Entrez dans le rond-point et prenez la 2e sortie."},"intersections":[{"geometry_index":35}]},
       {"name":"Route de Dijon","ref":"M 905","distance":400,"duration":50,"mode":"driving","maneuver":{"type":"exit roundabout","modifier":"right","instruction":"Quittez le rond-point."},"intersections":[{"geometry_index":36}]},
       {"name":"","distance":0,"duration":0,"mode":"driving","maneuver":{"type":"arrive","instruction":"Vous êtes arrivé."},"intersections":[{"geometry_index":40}]}
      ]}]}]}"""

    private val route get() = Valhalla.parseRoutes(routeJson(), TravelMode.CAR).single()
    private fun fix(along: Double, speed: Double = 30.0, side: Double = 0.0, t: Long = 0) = Fix(offset(route.path.pointAt(along), side, 90.0), speed, route.path.bearingAt(along), 5.0, t)

    @Test fun boussole() {
        // À plat, le haut vers l'est : x du téléphone pointe au sud, y à l'est, z au ciel.
        val flat = floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)
        assertEquals(90.0, Compass.heading(flat, 0)!!, .01); assertEquals(180.0, Compass.heading(flat, 1)!!, .01); assertEquals(0.0, Compass.heading(flat, 3)!!, .01)
        // Debout, le dos vers le nord : x à l'est, y au ciel, z au sud.
        assertEquals(0.0, Compass.heading(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f), 0)!!, .01)
        assertEquals(-20.0, Compass.turn(10.0, 350.0), .01); assertEquals(0.0, Compass.smooth(350.0, 10.0, .5), .01)
    }

    @Test fun `un trajet a etapes se lit d'un seul tenant`() {
        // Deux tronçons : 100 m au nord, puis 200 m. Les numéros de points repartent de zéro au second.
        val pts = listOf(0.0, 50.0, 100.0, 200.0, 300.0).map { offset(origin, it, 0.0) }
        fun step(type: String, i: Int, d: Double, name: String) = """{"mode":"driving","name":"$name","distance":$d,"duration":${d / 10},"maneuver":{"type":"$type","modifier":"right","instruction":"x"},"intersections":[{"geometry_index":$i}]}"""
        fun leg(speeds: String, vararg s: String) = """{"annotation":{"maxspeed":[$speeds]},"steps":[${s.joinToString(",")}]}"""
        val body = """{"routes":[{"duration":30,"geometry":"${encode(pts)}","legs":[
            ${leg("""{"speed":30},{"speed":30}""", step("depart", 0, 50.0, "A"), step("turn", 1, 50.0, "B"), step("arrive", 2, 0.0, "B"))},
            ${leg("""{"speed":50},{"speed":70}""", step("depart", 0, 100.0, "C"), step("turn", 1, 100.0, "D"), step("arrive", 2, 0.0, "D"))}]}]}"""
        val r = Valhalla.parseRoutes(body, TravelMode.CAR).single().named(listOf("Boulangerie"))
        assertEquals(100.0, r.stops.single(), 1.0)
        assertEquals(listOf(0.0, 50.0, 100.0, 100.0, 200.0, 300.0), r.steps.map { Math.round(it.along / 10) * 10.0 })
        assertEquals(listOf(30, 30, 50, 70), r.limits.toList())
        assertEquals("Boulangerie", r.steps[2].headline); assertEquals("D", r.steps[5].headline)
        val n = Navigator(r)
        fun at(m: Double) = n.update(Fix(offset(origin, m, 0.0), 8.0, 0.0, 5.0, 0))
        val a = at(70.0); assertEquals(Turn.ARRIVE, a.next!!.turn); assertFalse(a.arrived); assertEquals(230.0, a.remainingDistance, 3.0); assertEquals(23.0, a.remainingTime, 1.0)
        assertEquals("Vous arrivez à votre étape.", a.announce)
        val c = at(120.0); assertEquals("D", c.next!!.headline); assertEquals(50, c.limit); assertFalse(c.arrived); assertEquals(18.0, c.remainingTime, 1.0)
        assertTrue(at(290.0).arrived)
        val q = Valhalla.routeBody(origin, pts.last(), TravelMode.CAR, RouteOptions(), alternates = 2, via = listOf(pts[2]))
        assertFalse("alternates" in q); assertEquals(3, Regex("\"lat\"").findAll(q).count())
    }

    @Test fun `on reconnait l'itineraire deja suivi`() {
        val rest = route.copy(path = Path(route.path.slice(700.0, route.length)))
        assertTrue(rest.follows(route)); assertFalse(route.copy(path = Path(listOf(origin, offset(origin, 2000.0, 45.0), offset(origin, 4000.0, 20.0)))).follows(route))
    }

    @Test fun `ordre des etapes`() {
        val l = listOf(0.0, 1000.0, 5000.0).map { offset(origin, it, 0.0) }
        assertEquals(2, Stops.bestIndex(l, offset(origin, 3000.0, 0.0))); assertEquals(1, Stops.bestIndex(l, offset(origin, 500.0, 0.0)))
        assertEquals(listOf("b", "c", "a"), Stops.move(listOf("a", "b", "c"), 0, 2)); assertEquals(listOf("c", "a", "b"), Stops.move(listOf("a", "b", "c"), 2, 0))
    }

    @Test fun lignesFerrees() {
        fun f(mode: String, name: String, color: String, geo: String) = """{"type":"Feature","geometry":$geo,"properties":{"mode":"$mode","res_com":"$name","colourweb_hexa":$color}}"""
        val line = """{"type":"LineString","coordinates":[[2.30,48.80],[2.31,48.81],[2.32,48.82]]}"""
        val multi = """{"type":"MultiLineString","coordinates":[[[2.1,48.1],[2.2,48.2]],[[2.3,48.3],[2.4,48.4]]]}"""
        val t = Rails.parse("""{"type":"FeatureCollection","features":[${f("METRO", "METRO 14", "\"640082\"", line)},${f("TRAMWAY", "TRAM 3a", "\"FF5A00\"", multi)},${f("RER", "TER HAUTS-DE-FRANCE", "\"008b5b\"", line)},${f("TRAIN", "TRAIN J", "null", line)},${f("RER", "RER B", "\"5091cb\"", line)}]}""")
        assertEquals(listOf("14", "T3a", "T3a", "B"), t.map { it.label })
        assertEquals(LatLon(48.81, 2.31), t[0].middle); assertEquals("#ff5a00", t[1].color)
        assertEquals("#ffbe00", Rails.onDark("#ffbe00")); assertTrue(Rails.onDark("#640082") != "#640082")
        assertTrue(Rails.darkText("#ffbe00")); assertFalse(Rails.darkText("#640082"))
        assertTrue("ligne-T3a" in Rails.badges(t)); assertTrue("[2.310000,48.810000]" in Rails.lines(t, true))
        assertTrue("ORTHOPHOTOS" in MapStyle.json(Skin.of(Look.PAPIER, false), true)); assertFalse("ORTHOPHOTOS" in MapStyle.json(Skin.of(Look.NOVA, true)))
    }

    @Test fun `la route est lue en entier`() {
        val r = route
        assertEquals(4000.0, r.length, 15.0)
        assertTrue(r.hasTollRoad && r.hasMotorway && !r.hasFerry)
        assertEquals(1000.0, r.tolls.single(), 5.0)
        assertEquals(130, r.limitAt(500.0))
        assertEquals(0, r.limitAt(3500.0))
        assertEquals(listOf(Turn.DEPART, Turn.EXIT_RIGHT, Turn.ROUNDABOUT, Turn.ARRIVE), r.steps.map { it.turn })
        assertEquals(500.0, r.steps[2].length, 0.1)
        assertEquals(2, r.steps[2].roundaboutExit)
        val s = r.steps[1].sign!!
        assertEquals(listOf("A 38"), s.refs); assertEquals(listOf("Dijon", "Autun", "Pouilly en Auxois"), s.towards); assertEquals("24", s.exit); assertTrue(s.isMotorway)
    }

    @Test fun `le rond-point se dessine, sorties comprises`() {
        // Relevé à Lieusaint : une sortie laissée à droite, la deuxième presque en face.
        val a = Ring.of(186.0, listOf(213.0), 159.0, 2)
        assertEquals(153.0, a.passed.single(), .1); assertEquals(207.0, a.out, .1)
        val b = Ring.of(359.0, listOf(89.0, 1.0), 275.0, 3)
        assertEquals(listOf(90.0, 178.0), b.passed); assertEquals(264.0, b.out, .1)
        // Compte faux, demi-tour, sorties serrées : le dessin reste lisible.
        assertEquals(listOf(90.0, 180.0), Ring.of(0.0, emptyList(), 270.0, 3).passed)
        assertEquals(322.0, Ring.of(0.0, listOf(90.0, 0.0, 270.0), 178.0, 4).out, .1)
        val c = Ring.of(0.0, listOf(100.0, 98.0, 95.0, 92.0), 90.0, 5); val all = c.passed + c.out
        assertTrue("$all", all.zipWithNext().all { (x, y) -> y - x >= 33.9 } && all.first() >= 34.9 && all.last() <= 322.1)
        val s = route.steps[1]
        assertEquals("A 38 · Dijon, Autun", s.brief(24)); assertEquals("A 38 · Dijon", s.brief(14)); assertEquals("A 38", s.brief(5))
    }

    @Test fun `le guidage previent, montre les voies et compte le temps`() {
        val n = Navigator(route)
        val a = n.update(fix(900.0))
        assertEquals(2100.0, a.nextDistance, 10.0)
        assertEquals(130, a.limit)
        assertEquals(100.0, a.nextToll!!, 10.0)
        assertNull(a.announce)
        assertEquals(204.0, a.remainingTime, 3.0)
        val b = n.update(fix(1050.0))
        assertEquals("Dans 2 kilomètres, prenez la sortie A 38 vers Dijon.", b.announce)
        assertNull(n.update(fix(1080.0)).announce)
        val c = n.update(fix(2100.0))
        assertNotNull(c.lanes)
        assertEquals(listOf(false, true), c.lanes!!.lanes.map { it.good })
        assertTrue(c.announce!!.startsWith("Dans 900 mètres") )
        assertTrue(n.update(fix(3980.0)).arrived)
    }

    @Test fun `on ne recalcule qu'apres plusieurs ecarts`() {
        val n = Navigator(route)
        n.update(fix(500.0))
        repeat(3) { assertFalse(n.update(fix(520.0 + it, side = 200.0)).offRoute) }
        assertTrue(n.update(fix(560.0, side = 200.0)).offRoute)
        assertFalse(n.update(fix(600.0)).offRoute)
    }

    @Test fun `le contresens fait quitter l'itineraire`() {
        val n = Navigator(route)
        n.update(fix(1000.0))
        repeat(4) { n.update(fix(900.0 - it * 30).copy(bearing = 180.0)) }
        assertTrue(n.update(fix(700.0).copy(bearing = 180.0)).offRoute)
    }

    /** Une autoroute vers le nord, puis une bretelle à droite à 3 km, vers une départementale. */
    private fun trip(vararg turns: Triple<Double, Double, String>): Route {
        var p = origin; val pts = arrayListOf(p); val steps = ArrayList<Step>(); var along = 0.0
        for ((cap, m, ref) in turns) { steps += Step(Turn.STRAIGHT, null, "x", "", ref, null, along, m, m / 20); repeat((m / 50).toInt()) { p = offset(p, 50.0, cap); pts += p }; along += m }
        return Route(TravelMode.CAR, Path(pts), steps, along / 20, IntArray(pts.size - 1) { 130 }, emptyList(), emptyList(), false, false, false)
    }
    private fun radar(from: Double, to: Double, side: Double = 0.0, section: Boolean = false, roads: List<String> = listOf("A 6")): Radar {
        fun at(m: Double) = offset(offset(origin, m, 0.0), side, 90.0)
        return Radar("o1", section, 130, at((from + to) / 2), at(from), at(to), bearing(at(from), at(to)), roads)
    }

    @Test fun `un radar ne compte que sur ma route et dans mon sens`() {
        val straight = trip(Triple(0.0, 10_000.0, "A 6")); val leaving = trip(Triple(0.0, 3000.0, "A 6"), Triple(50.0, 400.0, ""), Triple(80.0, 6000.0, "D 7"))
        val z = Radars.along(straight, listOf(radar(4900.0, 5100.0))).single()
        assertEquals(4000.0, z.end - z.start, 1.0); assertTrue(5000.0 in z.start..z.end); assertTrue(kotlin.math.abs((z.start + z.end) / 2 - 5000) > 20)
        // Le tronçon d'en face, à vingt mètres : rien. Même posé sur mon tracé, son sens l'écarte.
        assertTrue(Radars.along(straight, listOf(radar(8000.0, 4000.0, -20.0, true), radar(8000.0, 4000.0, 0.0, true))).isEmpty())
        // Je sors avant le radar : rien, ni sur l'autoroute, ni sur la départementale.
        assertTrue(Radars.along(leaving, listOf(radar(2950.0, 3600.0), radar(3500.0, 3600.0))).isEmpty())
        // Je le croise puis je sors : la zone s'arrête à la bretelle.
        assertEquals(3000.0, Radars.along(leaving, listOf(radar(2700.0, 2800.0))).single().end, 1.0)
        // Un tronçon à mon sens couvre tout son parcours.
        val t = Radars.along(straight, listOf(radar(2000.0, 8000.0, 0.0, true))).single(); assertEquals(1700.0, t.start, 2.0); assertEquals(8200.0, t.end, 2.0)
    }

    @Test fun `la zone s'annonce, se traverse et s'oublie`() {
        val g = Navigator(route, listOf(Hazard(600.0, 1500.0)))
        assertNull("rien avant la zone", g.update(fix(500.0)).hazard)
        val z = g.hazards.first(); val a = g.update(fix(700.0)).hazard!!; assertEquals(z.end - 700, a, 5.0); assertEquals(100.0, a - g.update(fix(800.0)).hazard!!, 5.0); assertNull(g.update(fix(1600.0)).hazard)
    }

    @Test fun `sans itineraire, seule ma route compte`() {
        val r = listOf(radar(4900.0, 5100.0)); val here = offset(origin, 5000.0, 0.0)
        assertTrue(Radars.around(offset(origin, 4700.0, 0.0), 0.0, listOf("A 6", "E 15"), r)); assertFalse(Radars.around(offset(origin, 4700.0, 0.0), 180.0, listOf("A 6"), r))
        assertFalse(Radars.around(offset(here, 300.0, 90.0), 0.0, listOf("D 7"), r)); assertFalse(Radars.around(offset(origin, 500.0, 0.0), 0.0, listOf("A 6"), r))
        val t = listOf(radar(2000.0, 8000.0, 0.0, true)); assertTrue(Radars.around(offset(origin, 3000.0, 0.0), 5.0, listOf("A 6"), t)); assertFalse(Radars.around(offset(origin, 3000.0, 0.0), 5.0, listOf("D 7"), t))
    }

    @Test fun `la liste des radars se lit`() {
        val l = Radars.parse("""{"date":"x","radars":[["o12","t",110,[48.1,2.1],[48.0,2.0],[48.2,2.2],42,["A 6","E 15"]],["51256","v",50,[47.7,6.8],null,null,null,[]]]}""")
        assertEquals(2, l.size); assertTrue(l[0].section); assertEquals(LatLon(48.2, 2.2), l[0].to); assertEquals(42.0, l[0].heading!!, 0.0); assertEquals(listOf("A 6", "E 15"), l[0].roads); assertNull(l[1].heading); assertNull(l[1].from)
        val here = Valhalla.parseHere("""[{"edges":[{"distance":4.2,"edge_info":{"names":["A 6","E 15"],"speed_limit":130}},{"distance":1.1,"edge_info":{"names":["D 7"],"speed_limit":80}}]}]"""); assertEquals(80, here.limit); assertEquals(listOf("D 7"), here.roads)
    }

    @Test fun `requete Valhalla`() {
        val b = Valhalla.routeBody(origin, shape.last(), TravelMode.CAR, RouteOptions(true, true, true), 359.8, 2)
        assertTrue("\"use_tolls\":0" in b && "\"use_highways\":0" in b && "\"use_ferry\":0" in b && "\"heading\":0" in b && "\"alternates\":2" in b)
        assertFalse("use_tolls" in Valhalla.routeBody(origin, shape.last(), TravelMode.BIKE, RouteOptions(true)))
    }

    @Test fun `textes`() {
        assertEquals("350 m", formatDistance(340.0)); assertEquals("1,2 km", formatDistance(1234.0)); assertEquals("12 km", formatDistance(12_300.0))
        assertEquals("1 h 05", formatDuration(3900.0)); assertEquals("2 h", formatDuration(7200.0))
        assertEquals("2 kilomètres et demi", speakDistance(2500.0)); assertEquals("1 kilomètre et demi", speakDistance(1500.0))
        assertEquals("Trafic coupé\nReprise à 18h", plain("<p>Trafic coup&eacute;</p><p>Reprise &agrave; 18h</p>"))
    }

    @Test fun `le theme choisi reste lisible, comme sur le site`() {
        fun all(s: Skin) = listOf(s.void, s.panel, s.raised, s.signal, s.fill, s.onFill, s.online, s.offline, s.warn, s.ink, s.muted, s.dim, s.motorway, s.road, s.route, s.routeCasing, s.alt, s.altCasing, s.lowBack, s.midBack, s.highBack, s.over, s.police, s.shieldA, s.shieldN, s.shieldD).joinToString(" ") { "#%06x".format(it and 0xFFFFFF) } + " | " + with(s.map) { listOf(land, park, built, water, building, casing, minor, secondary, primary, motorwayRoad, path, rail, text, label, halo, waterText, border).joinToString(" ") }
        val c = CustomColors(0xFFE8F0FF.toInt(), 0xFF6B7280.toInt(), 0xFFFF7AB8.toInt())
        assertEquals("#6b7280 #5c626e #4d525c #fff8fb #ff7ab8 #14181a #f2fcf4 #fff9f9 #fef8ef #ffffff #f6f7f7 #9fa3ac #f4f8fe #fcf8e9 #ff7ab8 #592b40 #3f68d6 #b4c8ff #1c3022 #302b18 #351f1d #766972 #f4f7ff #f6f9ff #fff6f6 #fcf8e9 | #6b7280 #697d78 #6f7684 #5f7f96 #777d8a #3b3f46 #7d838f #898e99 #979ca6 #a9adb5 #898e99 #868b97 #ffffff #f6f7f7 #464a53 #cbdee7 #9fa3ac", all(Skin.of(Look.CUSTOM, true, c)))
        assertEquals("#e8f0ff #f5f8ff #dce4f2 #8e4c6c #ff7ab8 #14181a #1f733c #ae2f3a #8d5802 #1c1d1f #62646c #a1a6b1 #2a62bd #806000 #ff7ab8 #592b40 #2450d8 #14308a #e9f6ec #fbf5dc #fdebec #eed8e0 #1746c8 #2a62bd #b52a3a #7a5c00 | #e8f0ff #c2decf #e2eaf8 #a8d1ed #d8dfed #bbc2ce #fcfdff #ffffff #d0d7e4 #bfc6d2 #bfc6d2 #c3cad7 #1c1d1f #62646c #f6f9ff #2e759a #a1a6b1", all(Skin.of(Look.CUSTOM, false, c)))
        assertSame(Skin.of(Look.CUSTOM, true, c), Skin.of(Look.CUSTOM, true, c.copy()))
        val r = java.util.Random(7)
        repeat(3000) { val s = Skin.of(Look.CUSTOM, false, CustomColors(light = r.nextInt() or 0xFF000000.toInt(), accent = r.nextInt() or 0xFF000000.toInt()))
            for ((a, g) in listOf(s.ink to s.raised, s.ink to s.panel, s.signal to s.raised, s.muted to s.panel, s.onFill to s.fill, s.lowInk to s.lowBack, s.online to s.panel, s.offline to s.over)) assertTrue(CustomSkin.contrast(a, g) >= 4.45) }
    }

    @Test fun `les bornes et leur prix au kWh`() {
        val l = Chargers.parse("""{"date":"2026-12-25","enseignes":["Electra","Sigeif","Lidl"],"frais":["1,20 € par session"],"bornes":[[48.8,2.3,0,"1 rue A",[[150,4,4,390,640,0],[22,1,3,-1,-1,-1]],6],[48.81,2.31,1,"",[[7.4,2,2,-1,-1,-1]],0],[48.8,2.3,0,"",[],0],[48.82,2.32,2,"",[[120,2,4,390,390,-1]],4],[48.83,2.33,1,"",[[22,2,2,0,0,-1]],4]]}""")
        assertEquals(4, l.size); val c = l[0].charger!!
        assertEquals("Electra", l[0].city); assertEquals("150 kW", c.points[0].label); assertEquals("0,39 à 0,64 €", c.points[0].price); assertEquals("1,20 € par session", c.points[0].fees); assertEquals("2026-12-25", c.day)
        assertEquals("Type 2, Prise domestique", c.points[1].plugNames); assertNull(c.points[1].price); assertEquals("Carte bancaire · Jour et nuit", c.notes)
        fun seen(least: Int, zoom: Double) = Chargers.pins(l, least, LatLon(48.0, 2.0), LatLon(49.0, 3.0), zoom)
        assertEquals(listOf("0,64", "Prix ?", "0,39", "Gratuit"), seen(0, 14.0).map { it.label }); assertEquals(listOf(false, false, true, true), seen(0, 14.0).map { it.cheapest })
        assertEquals(3, seen(22, 14.0).size); assertEquals(listOf("0,64"), seen(0, 8.0).map { it.label })
        assertEquals(PriceLevel.HIGH, Chargers.RANGE.level(0.64)); assertEquals(PriceLevel.LOW, Chargers.RANGE.level(0.39))
    }

    @Test fun `carburants et adresses`() {
        fun st(id: Int, lat: Double, more: String) = """{"id":$id,"adresse":"67 Avenue Raspail","ville":"Gentilly","geom":{"lon":2.348,"lat":$lat},$more}"""
        val all = Fuels.stations("[" + listOf(
            st(1, 48.81, """"gplc_prix":0.999,"gplc_maj":"2026-12-22T07:32:00+00:00","e10_prix":1.924,"e10_maj":"2026-12-22T07:32:00+00:00""""),
            st(2, 48.82, """"gplc_prix":0.899,"gplc_maj":"2026-08-31T07:32:00+00:00""""),
            st(3, 48.83, """"gplc_prix":null,"carburants_rupture_temporaire":"E85;GPLc","gplc_rupture_debut":"2026-12-07T07:19:46+00:00","e10_prix":1.8,"e10_maj":"2026-12-21T07:32:00+00:00""""),
            st(4, 48.84, """"gazole_prix":2.1"""), st(5, 45.0, """"gplc_prix":0.5,"gplc_maj":"2026-12-22T07:32:00+00:00""""),
        ).joinToString(",") + "]")
        assertEquals("1,924", all[0].price(Fuel.E10)); assertNull(all[3].price(Fuel.GPL)); assertEquals(setOf(Fuel.E85, Fuel.GPL), all[2].out)
        val pins = Fuels.pins(all, setOf(Fuel.E10, Fuel.GPL), LatLon(48.0, 2.0), LatLon(49.0, 3.0), java.time.LocalDate.of(2026, 12, 22))
        assertEquals(listOf("1" to Fuel.GPL, "2" to Fuel.GPL, "3" to Fuel.GPL), pins.map { it.station.id to it.fuel })
        // Le prix d'août est plus bas, mais trop vieux pour être sacré.
        assertEquals(listOf(true, false, false), pins.map { it.cheapest })
        // Une cuve vide reste sur la carte : c'est le cas de la plupart des Total qui vendent du GPL.
        assertNull(pins[2].price); assertEquals("Rupture", pins[2].label); assertEquals("2026-12-07", all[2].outSince[Fuel.GPL])
        assertEquals(Fuel.E10, Fuels.pins(all, setOf(Fuel.E10, Fuel.GPL), LatLon(48.0, 2.0), LatLon(49.0, 3.0), java.time.LocalDate.of(2028, 1, 1)).last().fuel)
        assertEquals(Fuel.E10, Fuels.pins(all, setOf(Fuel.E10), LatLon(48.0, 2.0), LatLon(49.0, 3.0)).last().fuel)
        assertEquals(listOf(PriceLevel.LOW, PriceLevel.MID, PriceLevel.MID, PriceLevel.HIGH), listOf(0.999, 1.0, 1.099, 1.1).map { Fuel.GPL.range.level(it) })
        assertEquals(1.05, Fuel.parsePrice("1,05 €")!!, 0.0); assertNull(Fuel.parsePrice("1,")?.takeIf { it != 1.0 }); assertNull(Fuel.parsePrice("abc")); assertNull(Fuel.parsePrice("105"))
        assertTrue(Fuel.entries.all { it.range.green < it.range.red })
        val bk = Place("Burger King", "", LatLon(48.8, 2.3))
        assertEquals(2, Geocoder.distinct(listOf(bk, bk.copy(at = LatLon(48.8003, 2.3)), bk.copy(at = LatLon(48.803, 2.3)))).size)
        val ban = Geocoder.parseBan("""{"features":[{"geometry":{"coordinates":[2.35995,48.855602]},"properties":{"score":0.97,"name":"12 Rue de Rivoli","postcode":"75004","city":"Paris"}}]}""")
        val ph = Geocoder.parsePhoton("""{"features":[{"geometry":{"coordinates":[2.37,48.84]},"properties":{"name":"Gare de Lyon","street":"Place Louis Armand","postcode":"75012","city":"Paris","countrycode":"FR","country":"France"}}]}""")
        assertEquals("Place Louis Armand, 75012 Paris", ph[0].detail)
        // Une adresse écrite n'est sûre qu'avec son numéro et sa ville.
        fun found(score: Double, number: String?) = """{"features":[{"geometry":{"coordinates":[2.33,48.8]},"properties":{"score":$score,"name":"${number?.plus(" ") ?: ""}Rue de l'Église",${number?.let { "\"housenumber\":\"$it\"," } ?: ""}"postcode":"13200","city":"Saint-Rémy"}}]}"""
        assertEquals("12 Rue de l'Église, 13200 Saint-Rémy", Geocoder.exact("12 rue de l'eglise, SAINT REMY", found(.97, "12"))!!.address)
        assertNotNull(Geocoder.exact("12 rue de l'église 13200", found(.97, "12"))); assertNotNull(Geocoder.exact("rue de l'église Saint-Rémy", found(.95, null)))
        assertNull(Geocoder.exact("12 rue de l'église", found(.97, "12"))); assertNull(Geocoder.exact("99 rue de l'église 13200", found(.85, null))); assertNull(Geocoder.exact("12 rue eglis saint remy", found(.62, "12"))); assertNull(Geocoder.exact("rien", """{"features":[]}"""))
        assertEquals("94110 Arcueil", Place("Arcueil", "94110 Arcueil", LatLon(48.8, 2.33)).address)
        assertEquals("12 Rue de Rivoli", Geocoder.merge("12 rue", ph, ban)[0].name); assertEquals("Gare de Lyon", Geocoder.merge("gare", ph, ban)[0].name)
    }

    @Test fun `les voies du virage suivant ne s'affichent pas trop tot`() {
        val late = route.let { r -> r.copy(lanes = listOf(LaneGroup(r.steps[1].along + 12, r.lanes[0].lanes))) }
        assertNull(Navigator(late).update(fix(2700.0)).lanes)
        assertNotNull(Navigator(late).update(fix(3005.0)).lanes)
    }

    // --- Transports ---
    private val t0 = Instant.parse("2026-12-22T09:00:00Z")
    private fun at(min: Long) = t0 + Duration.ofMinutes(min)
    private fun leg(k: LegKind, a: Long, b: Long) = Leg(k, StopCall("a", origin, at(a)), StopCall("b", shape.last(), at(b)), at(a), at(b), line = if (k.street) "" else "1")
    private val trip = Journey(listOf(leg(LegKind.WALK, 0, 10), leg(LegKind.RER, 10, 30), leg(LegKind.WALK, 30, 33), leg(LegKind.BUS, 40, 55), leg(LegKind.WALK, 55, 60)), "t")

    private fun bike(min: Long) = JourneyEditor.street(LegKind.BIKE, trip.legs[2].from, trip.legs[4].to, at(30), Duration.ofMinutes(min), shape, 4000.0)

    @Test fun `un bus remplace par un velo emporte la marche autour`() {
        val span = JourneyEditor.span(trip, 3)
        assertEquals(2..4, span)
        val r = JourneyEditor.replace(trip, span, listOf(bike(12)))
        assertNull(r.missed)
        assertEquals(listOf(LegKind.WALK, LegKind.RER, LegKind.BIKE), r.journey.legs.map { it.kind })
        assertEquals(at(42), r.journey.end)
        assertEquals(4..4, JourneyEditor.span(trip, 4))
    }

    @Test fun `remplacements d'office`() {
        val rules = SwapRules(mapOf(LegKind.BUS to LegKind.BIKE))
        assertEquals(2..4 to LegKind.BIKE, JourneyEditor.nextSwap(trip, rules, 0))
        assertNull(JourneyEditor.nextSwap(trip, rules, 5)); assertNull(JourneyEditor.nextSwap(trip, SwapRules(), 0))
        val two = Journey(listOf(leg(LegKind.WALK, 0, 5), leg(LegKind.BUS, 5, 10), leg(LegKind.WALK, 10, 12), leg(LegKind.BUS, 15, 20), leg(LegKind.BUS, 21, 25), leg(LegKind.RER, 30, 40)), "t")
        assertEquals(0..4 to LegKind.BIKE, JourneyEditor.nextSwap(two, rules, 0))
        assertEquals(0..0 to LegKind.BIKE, JourneyEditor.nextSwap(trip, SwapRules(longWalk = 10), 0))
        assertNull(JourneyEditor.nextSwap(trip, SwapRules(longWalk = 11), 0))
        // Un trajet tout en bus devient une seule étape.
        val all = Journey(listOf(leg(LegKind.WALK, 0, 5), leg(LegKind.BUS, 5, 10)), "t")
        val r = JourneyEditor.replace(all, JourneyEditor.nextSwap(all, rules, 0)!!.first, listOf(bike(12)))
        assertNull(r.missed); assertEquals(1, r.journey.legs.size)
        assertTrue("cycling_speed\":23.0" in Valhalla.routeBody(origin, origin, TravelMode.BIKE, RouteOptions(pace = Pace(bike = 23.0))))
    }

    @Test fun `aller au train a velo fait partir plus tard`() {
        val b = JourneyEditor.street(LegKind.BIKE, trip.legs[0].from, trip.legs[0].to, at(0), Duration.ofMinutes(4), shape, 900.0)
        val r = JourneyEditor.replace(trip, 0..0, listOf(b))
        assertEquals(at(6), r.journey.start); assertNull(r.missed); assertEquals(at(60), r.journey.end)
    }

    @Test fun `une marche trop longue fait manquer le bus`() {
        val w = JourneyEditor.street(LegKind.WALK, trip.legs[2].from, trip.legs[2].to, at(30), Duration.ofMinutes(15), shape, 900.0)
        assertEquals(3, JourneyEditor.replace(trip, 2..2, listOf(w)).missed)
    }

    @Test fun `alertes Transitous`() {
        fun plan(effect: String, start: String, end: String) = Transitous.parsePlan("""{"itineraries":[{"legs":[{"tripTo":{"name":"Charles de Gaulle"},"mode":"SUBWAY","displayName":"6","routeColor":"6ECA97","routeTextColor":"000000","startTime":"2026-12-22T09:48:00Z","endTime":"2026-12-22T09:58:00Z","headsign":"Étoile","realTime":true,
          "from":{"name":"Denfert-Rochereau","lat":48.83,"lon":2.33,"departure":"2026-12-22T09:48:00Z","scheduledDeparture":"2026-12-22T09:45:00Z"},"to":{"name":"Bir-Hakeim","lat":48.85,"lon":2.28,"arrival":"2026-12-22T09:58:00Z"},
          "legGeometry":{"points":"","precision":6},"alerts":[{"effect":"$effect","headerText":"Trafic interrompu","descriptionText":"<b>Panne</b>","impactPeriod":[{"start":"$start","end":"$end"}]}]}]}]}""").single()
        val j = plan("NO_SERVICE", "2026-12-22T09:18:00Z", "1970-01-01T00:00:00Z")
        assertTrue(j.blocked); assertEquals("Panne", j.alerts.single().text); assertEquals(3, j.legs[0].delayMinutes); assertEquals("#6ECA97", j.legs[0].color)
        assertTrue(plan("NO_SERVICE", "2026-12-22T23:00:00Z", "2026-12-23T02:00:00Z").alerts.isEmpty())
        assertEquals(Severity.INFO, plan("ACCESSIBILITY_ISSUE", "2026-12-22T09:18:00Z", "2026-12-22T23:00:00Z").alerts.single().severity)
    }

    @Test fun `trajets et info trafic Navitia`() {
        val body = """{"disruptions":[{"id":"d1","status":"active","severity":{"name":"bloquante","effect":"NO_SERVICE"},"messages":[{"text":"<p>RER B interrompu entre Paris et Laplace</p>","channel":{"types":["web"]}},{"text":"RER B : interrompu","channel":{"types":["title"]}}],"impacted_objects":[{"pt_object":{"id":"line:B","embedded_type":"line"}}]}],
          "journeys":[{"sections":[
            {"type":"street_network","mode":"walking","departure_date_time":"20261222T100000","arrival_date_time":"20261222T100600","from":{"name":"Chez moi","address":{"name":"1 rue X","coord":{"lat":"48.8","lon":"2.33"}}},"to":{"stop_point":{"name":"Laplace (Arcueil)","coord":{"lat":"48.808","lon":"2.334"}}}},
            {"type":"waiting","departure_date_time":"20261222T100600","arrival_date_time":"20261222T101000"},
            {"type":"public_transport","departure_date_time":"20261222T101200","base_departure_date_time":"20261222T101000","arrival_date_time":"20261222T102000","data_freshness":"realtime",
             "display_informations":{"code":"B","color":"5291CE","text_color":"FFFFFF","physical_mode":"RER","commercial_mode":"RER","direction":"Aéroport CDG 2 (Le Mesnil)","network":"RER","links":[{"type":"disruption","id":"d1"}]},
             "from":{"stop_point":{"name":"Laplace","coord":{"lat":"48.808","lon":"2.334"}}},"to":{"stop_point":{"name":"Châtelet","coord":{"lat":"48.86","lon":"2.34"}}},
             "stop_date_times":[{"stop_point":{"name":"Laplace"},"departure_date_time":"20261222T101200"},{"stop_point":{"name":"Gentilly"},"departure_date_time":"20261222T101400"},{"stop_point":{"name":"Châtelet"},"departure_date_time":"20261222T102000"}],
             "geojson":{"type":"LineString","coordinates":[[2.334,48.808],[2.34,48.86]]}}]}],
          "line_reports":[{"line":{"id":"line:B","code":"B","name":"RER B","color":"5291CE","commercial_mode":{"name":"RER"},"network":{"name":"RER"}},"pt_objects":[]}]}"""
        val j = Navitia.PRIM.parsePlan(body).single()
        assertEquals(listOf(LegKind.WALK, LegKind.RER), j.legs.map { it.kind })
        assertEquals(Instant.parse("2026-12-22T09:00:00Z"), j.start)
        assertEquals("B", j.legs[1].line); assertEquals(2, j.legs[1].delayMinutes); assertEquals(listOf("Gentilly"), j.legs[1].stops.map { it.name }); assertEquals("Laplace", j.legs[0].to.name)
        assertTrue(j.blocked); assertEquals("RER B : interrompu", j.alerts.single().title)
        val r = Navitia.PRIM.parseReports(body).single()
        assertEquals("B", r.line); assertEquals(Severity.BLOCKING, r.alerts.single().severity)
    }

    @Test fun `le relais recoit la meme demande`() {
        val r = "https://exemple.fr/transports.php"
        assertEquals("$r?r=prim/line_reports/line_reports&count=200&forbidden_uris%5B%5D=physical_mode%3ABus", Navitia.PRIM.viaRelay(r, Navitia.PRIM.reportsUrl()))
        assertTrue(Navitia.PRIM.viaRelay(r, Navitia.PRIM.planUrl(origin, origin, Instant.EPOCH)).startsWith("$r?r=prim/journeys&from="))
        assertTrue(Navitia.SNCF.viaRelay(r, Navitia.SNCF.reportsUrl()).startsWith("$r?r=sncf/disruptions&count="))
    }

    @Test fun `mises a jour`() {
        assertTrue(Updates.compare("v0.10.0", "0.9.9") > 0); assertTrue(Updates.compare("v0.2.0", "0.2.0-alpha") > 0); assertEquals(0, Updates.compare("v0.2.0-alpha", "0.2.0-alpha"))
        val body = """[{"tag_name":"v0.1.0-alpha","assets":[{"name":"nova-maps.apk","browser_download_url":"u1"}]},{"tag_name":"v0.3.0","assets":[]},{"tag_name":"v0.2.0-alpha","assets":[{"name":"nova-maps.apk","browser_download_url":"u2","size":42,"digest":"sha256:ab"}],"body":"**Nova**\r\n## Nouveautés\r\n- Un `point`\r\n## Installation\r\nRien\r\n## À savoir\r\nFin"}]"""
        val r = Updates.newer(body, "0.1.0-alpha")!!; assertEquals(42L, r.size); assertEquals("ab", r.sha256); assertEquals("Nova\nNouveautés\n• Un point\nÀ savoir\nFin", r.notes)
        assertEquals("u2", Updates.newer(body, "0.1.0-alpha")!!.url); assertNull(Updates.newer(body, "0.2.0-alpha"))
    }

    @Test fun `le style de carte est un JSON complet`() {
        for (look in Look.entries) for (night in listOf(true, false)) { val s = parse(MapStyle.json(Skin.of(look, night))); assertEquals("8", s.str("version")); assertTrue(s.arr("layers").size > 20) }
    }

    private fun straight(from: LatLon, km: Int, seconds: Double, limit: Int, ref: String = ""): Route {
        val path = Path((0..km * 10).map { offset(from, it * 100.0, 90.0) })
        val s = Step(Turn.DEPART, null, "", "", ref, null, 0.0, path.length, seconds)
        return Route(TravelMode.CAR, path, listOf(s, s.copy(turn = Turn.ARRIVE, along = path.length, length = 0.0, duration = 0.0)), seconds, IntArray(path.points.size - 1) { limit }, emptyList(), emptyList(), false, false, false)
    }
    private val paris = java.time.ZoneId.of("Europe/Paris")
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(paris).toInstant()

    @Test fun trafficFollowsTheClock() {
        val street = straight(LatLon(48.857, 2.30), 6, 1200.0, 30)
        fun min(r: Route, t: String) = Traffic.at(r, at(t), paris).duration / 60
        // Mardi 1er décembre 2026 : la nuit, le soir ; le jour de l'an compte comme un dimanche.
        println("rue " + listOf("2026-12-01T03:00", "2026-12-01T09:00", "2026-12-01T18:00", "2026-12-06T09:00").map { "%.3f".format(java.util.Locale.US, min(street, it)) })
        assertTrue(min(street, "2026-12-01T03:00") < 17); assertTrue(min(street, "2026-12-01T18:00") > 24)
        assertEquals(min(street, "2026-12-06T09:00"), min(street, "2027-01-01T09:00"), 1e-9)
        val fast = straight(LatLon(48.82, 2.30), 6, 480.0, 70, "A 6")
        assertTrue(min(fast, "2026-12-01T18:00") > 14)
        // En pleine campagne, l'heure ne change presque rien.
        val country = straight(LatLon(46.4, 2.6), 30, 1080.0, 130, "A 71")
        assertEquals(min(country, "2026-12-01T03:00"), min(country, "2026-12-01T18:00"), 1.3)
        val r = Traffic.at(street, at("2026-12-01T18:00"), paris)
        assertTrue(r.jam > 300 && r.margin > 120); assertEquals(r.duration, r.steps.sumOf { it.duration }, 1e-6)
        // Recompter ne s'accumule pas.
        assertEquals(min(street, "2026-12-01T03:00"), min(r, "2026-12-01T03:00"), 1e-9)
        val wanted = at("2026-12-01T09:00")
        val u = Traffic.Plan(street).until(wanted, paris)
        assertEquals(wanted.toEpochMilli() / 1000.0, u.start / 1000.0 + u.duration, 5.0)
        assertTrue(Traffic.isHoliday(java.time.LocalDate.of(2027, 3, 29))); assertTrue(Traffic.isHoliday(java.time.LocalDate.of(2026, 5, 14))); assertTrue(!Traffic.isHoliday(java.time.LocalDate.of(2026, 12, 28)))
        assertEquals("± 4 min", Traffic.formatMargin(240.0)); assertEquals("± 15 min", Traffic.formatMargin(800.0))
    }

    @Test fun sharingIsSealed() {
        val key = Sharing.newKey(); val s = Sharing.seal(key, Sharing.POS, "où ?")
        assertEquals("où ?", Sharing.open(key, Sharing.POS, s))
        assertTrue(runCatching { Sharing.open(key, Sharing.BACK, s) }.isFailure); assertTrue(runCatching { Sharing.open(Sharing.newKey(), Sharing.POS, s) }.isFailure)
        // Le même message que relit le site, dans ses essais.
        println("scelle " + Sharing.seal("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", Sharing.POS, "{\"a\":48.85}", ByteArray(12) { it.toByte() }))
        val r = straight(LatLon(48.85, 2.3), 5, 600.0, 50)
        val back = parse(Sharing.back(Share("i", "t", key, 0, 15), r, Place("Chez moi", "", LatLon(48.85, 2.37)), emptyList(), null, false, "#fff"))
        val line = decodePolyline(back.str("r")!!, 5)
        assertEquals(2, line.size); assertEquals(5000.0, Path(line).length, 5.0); assertEquals(600.0, back.arr("e").last().let { (it as kotlinx.serialization.json.JsonArray)[1].toString().toDouble() }, 0.0)
        assertEquals("https://x/suivi/#i.$key", Share("i", "t", key, 0, 15).link("https://x"))
    }

    @Test fun roomBesideThePlayer() {
        val r = CarRoom(800, 480, 1f)
        r.set(Box(0, 0, 800, 410), Box(0, 0, 800, 410)); assertEquals(400, r.centerX)
        // Le guidage seul : une carte à gauche, les boutons à droite.
        r.set(Box(345, 0, 730, 410), Box(0, 0, 730, 410)); assertEquals(537, r.centerX); assertEquals(730, r.gauges); assertTrue(!r.narrow)
        // La musique à droite : l'hôte renonce et annonce tout l'écran.
        r.set(Box(0, 0, 800, 410), Box(0, 0, 440, 410))
        assertEquals(Box(345, 0, 440, 410), r.area); assertTrue(r.narrow); assertEquals(510, r.gauges); assertEquals((345 + 426) / 2, r.centerX)
        // La musique à gauche : la carte passe à droite.
        r.set(Box(0, 0, 800, 410), Box(360, 0, 800, 410)); assertEquals(Box(360, 0, 455, 410), r.area); assertTrue(r.centerX in 290..371)
        // Sans carte de guidage, la place annoncée est juste.
        r.set(Box(0, 0, 440, 410), Box(0, 0, 440, 410)); assertEquals(220, r.centerX); assertTrue(!r.narrow)
        r.set(Box(345, 0, 730, 410), Box(0, 0, 730, 410)); assertEquals(537, r.centerX)
    }

    @Test fun leansIntoTurnsThenStandsUp() {
        val l = Lean(); repeat(30) { l.step(0.0, .033) }; assertEquals(0.0, l.angle, 1e-9)
        repeat(45) { l.step(30 * .033, .033) }; assertEquals(14.6, l.angle, 1.0)
        repeat(60) { l.step(0.0, .033) }; assertTrue(kotlin.math.abs(l.angle) < .3)
        repeat(60) { l.step(-90 * .033, .033) }; assertTrue(l.angle in -16.0..-15.0)
    }

    @Test fun genresAndHours() {
        assertEquals(Genre.POOL, Genre.of("Piscines")); assertEquals(Genre.POOL, Genre.of("aquati")); assertEquals(Genre.RESTAURANT, Genre.of("restaurant")); assertEquals(Genre.FAST, Genre.of("fast-food")); assertEquals(Genre.BAKERY, Genre.of("Boulangerie")); assertEquals(Genre.MUSEUM, Genre.of("musée"))
        assertNull(Genre.of("rue de la")); assertNull(Genre.of("res")); assertNull(Genre.of("resta", whole = true)); assertEquals(Genre.CAFE, Genre.of("café", whole = true))
        fun at(s: String) = java.time.LocalDateTime.parse(s)
        // Mardi 29 décembre 2026.
        assertEquals("Ouvert jusqu'à 14:30", Hours.say("Su-Th 12:00-14:30, 18:30-22:30; Fr 12:00-14:30", at("2026-12-29T13:00")))
        assertEquals("Fermé, ouvre à 18:30", Hours.say("Su-Th 12:00-14:30, 18:30-22:30", at("2026-12-29T15:00")))
        assertEquals("Fermé", Hours.say("Mo-Fr 08:00-12:00; Sa,Su off", at("2027-01-02T09:00")))
        assertEquals("Ouvert jusqu'à 02:00", Hours.say("Mo-Su 18:00-02:00", at("2026-12-30T01:10")))
        assertEquals("Ouvert jusqu'à 14:00", Hours.say("Mo-Fr 12:00-14:00; Mo-Sa 19:00-22:00", at("2026-12-29T13:00")))
        assertEquals("Fermé", Hours.say("Mo-Su 08:00-20:00; Tu 09:00-12:00", at("2026-12-29T13:00")))
        assertEquals("Ouvert 24 h/24", Hours.say("24/7", at("2026-12-29T03:00")))
        assertEquals("Ouvert jusqu'à 12:00", Hours.say("Mo-Fr 08:00-19:00, Sa 09:00-12:00", at("2027-01-02T10:00")))
        // Jour férié sans précision, ou écriture inconnue : on se tait.
        assertNull(Hours.say("Mo-Su 09:00-19:00", at("2026-12-25T10:00"))); assertEquals("Fermé", Hours.say("Mo-Su 09:00-19:00; PH off", at("2026-12-25T10:00")))
        assertNull(Hours.say("Apr-Oct 10:00-18:00", at("2026-12-29T13:00")))
        val body = """{"elements":[{"type":"way","center":{"lat":48.80,"lon":2.30},"tags":{"leisure":"sports_centre","sport":"swimming","name":"Piscine des Blagis","addr:city":"Sceaux"}},
            {"type":"way","center":{"lat":48.8005,"lon":2.3003},"tags":{"leisure":"swimming_pool","name":"Grand bassin"}},{"type":"node","lat":48.9,"lon":2.4,"tags":{"leisure":"water_park","name":"Aquaboulevard","opening_hours":"24/7"}}]}"""
        val p = Nearby.parse(Genre.POOL, body, at("2026-12-29T13:00"))
        assertEquals(listOf("Piscine des Blagis", "Aquaboulevard"), p.map { it.name }); assertEquals("Parc aquatique · Ouvert 24 h/24", p[1].note); assertEquals("Sceaux", p[0].detail)
        val r = Nearby.parse(Genre.RESTAURANT, """{"elements":[{"type":"node","lat":48.9,"lon":2.4,"tags":{"amenity":"restaurant","name":"Chez Lin","cuisine":"chinese;sushi","addr:housenumber":"3","addr:street":"rue Haute"}}]}""", at("2026-12-29T13:00")).single()
        assertEquals("Cuisine : chinoise, sushis", r.note); assertEquals("3 rue Haute", r.detail)
        assertTrue(java.net.URLDecoder.decode(Nearby.inside(Genre.PHARMACY, LatLon(48.0, 2.0), LatLon(48.1, 2.1)), "UTF-8").contains("nwr[amenity=pharmacy](48.00000,2.00000,48.10000,2.10000);"))
    }
}
