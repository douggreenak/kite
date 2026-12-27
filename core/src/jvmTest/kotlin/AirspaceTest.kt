import kite.core.*
import kotlin.test.*

class AirspaceTest {
    private fun box(s: Double, w: Double, n: Double, e: Double) = "[[[$w,$s],[$e,$s],[$e,$n],[$w,$n],[$w,$s]]]"
    private fun reply(vararg f: Pair<String, String>) = """{"features":[${f.joinToString(",") { (p, g) -> """{"properties":{$p},"geometry":{"type":"Polygon","coordinates":$g}}""" }}]}"""
    private val none = """{"features":[]}"""
    private val here = GeoPoint(64.84, -147.72)
    private fun air(vararg replies: Pair<Int, String>): Airspace { val r = AirspaceRequest(listOf(here)); for (i in 0 until r.parts) assertTrue(r.accept(i, replies.toMap()[i] ?: none), "part $i"); return r.result(0) }
    private val words = { m: Double -> "${(m * 3.28084 + .5).toInt()} ft" }

    @Test fun joinsNeighbouringBoxesAndFindsTheLimit() {
        val g = { c: Int, w: Double -> """"CEILING":$c,"APT1_NAME":"Fairbanks Intl","APT1_LAANC":1""" to box(64.83, w, 64.85, w + .01) }
        val a = air(0 to reply(g(200, -147.74), g(200, -147.73), g(200, -147.72), g(50, -147.71)))
        assertEquals(2, a.zones.size)
        val n = a.notes(listOf(GeoPoint(64.84, -147.735)), 70.0, words).single(); assertEquals(ZoneKind.CONTROLLED, n.kind)
        assertTrue("limit here is 200 ft, and this goes up to 230 ft" in n.text, n.text); assertTrue("LAANC" in n.text)
        // A route that ends in the lower box is held to the lower limit.
        assertTrue("limit here is 50 ft" in a.notes(listOf(GeoPoint(64.84, -147.735), GeoPoint(64.84, -147.705)), 10.0, words).single().text)
        assertTrue(a.notes(listOf(GeoPoint(64.90, -147.735)), 70.0, words).isEmpty())
    }
    /** The height grid can cover only the edge of an airport's zone. The rest must still show. */
    @Test fun keepsTheOutlineWhereThereIsNoGrid() {
        val a = air(0 to reply(""""CEILING":200,"APT1_NAME":"Fairbanks Intl","APT1_LAANC":1""" to box(64.83, -147.74, 64.85, -147.73)), 1 to reply(""""NAME":"FAIRBANKS INTERNATIONAL AIRPORT CLASS D"""" to box(64.80, -147.80, 64.86, -147.72)))
        assertEquals(2, a.zones.size); assertTrue("200 ft" in a.notes(listOf(GeoPoint(64.84, -147.735)), 30.0, words).single().text)
        assertTrue("need FAA authorization" in a.notes(listOf(GeoPoint(64.82, -147.78)), 30.0, words).single().text)
    }
    @Test fun noticesASmallZoneInTheMiddleOfALeg() {
        val a = air(4 to reply(""""Facility":"Ladd Army Airfield (PAFB) 2"""" to box(64.839, -147.7215, 64.841, -147.7185)))
        val n = a.notes(listOf(GeoPoint(64.84, -147.75), GeoPoint(64.84, -147.69)), 30.0, words).single()
        assertEquals(ZoneKind.NO_FLY, n.kind); assertTrue("Ladd Army Airfield (PAFB)." in n.text, n.text)
    }
    @Test fun putsTheMostSeriousFirstAndDrawsStadiums() {
        val r = AirspaceRequest(listOf(here)); val a = air(0 to reply(""""CEILING":0,"APT1_NAME":"X","APT1_LAANC":0""" to box(64.8, -147.8, 64.9, -147.6)),
            6 to """{"features":[{"properties":{"NAME":"Big Park"},"geometry":{"type":"Point","coordinates":[-147.72,64.86]}}]}""", r.parts - 1 to reply(""""TITLE":"Fires, AK"""" to box(64.8, -147.8, 64.9, -147.6)))
        val n = a.notes(listOf(here), 30.0, words); assertEquals(listOf(ZoneKind.NO_FLY, ZoneKind.CONTROLLED, ZoneKind.CAUTION), n.map { it.kind }); assertTrue("special approval" in n[1].text)
    }
    @Test fun saysWhenSomethingIsMissing() {
        val r = AirspaceRequest(listOf(here)); assertFalse(r.accept(0, "<html>busy</html>")); assertFalse(r.accept(1, """{"error":{"code":400}}""")); val a = r.result(0)
        assertFalse(a.complete); assertFalse(a.fits(listOf(here), 1)); assertTrue("could not be downloaded" in a.notes(listOf(here), 30.0, words).single().text)
        assertTrue(air().fits(listOf(here), 1)); assertFalse(air().fits(listOf(here), 2_000_000)); assertFalse(air().fits(listOf(GeoPoint(65.5, -147.7)), 1))
        assertTrue(Airspace.covered(here)); assertFalse(Airspace.covered(GeoPoint(51.5, -0.1)))
    }
    /** Asks the real services. Only when asked to, so a slow day there cannot fail a build. */
    @Test fun readsTheRealThing() {
        if (System.getenv("KITE_LIVE") == null) return
        for (p in listOf(GeoPoint(64.8378, -147.7164), GeoPoint(38.8895, -77.0353), GeoPoint(40.8135, -74.0745))) { val r = AirspaceRequest(listOf(p)); val t = System.currentTimeMillis()
            for (i in 0 until r.parts) { val s = java.net.URI(r.url(i)).toURL().readText(); assertTrue(r.accept(i, s), "part $i: ${s.take(200)}") }
            val a = r.result(0); println("$p: ${a.zones.size} zones in ${System.currentTimeMillis() - t} ms"); a.notes(listOf(p), 60.0, words).forEach { println("   ${it.kind} ${it.text}") } }
    }
}
