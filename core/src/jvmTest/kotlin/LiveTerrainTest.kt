import java.net.*
import kite.core.*
import kotlin.test.*

/** Talks to the real USGS service. Only runs when KITE_LIVE is set, so normal tests need no internet. */
class LiveTerrainTest {
    @Test fun downloadsRealGround() {
        if (System.getenv("KITE_LIVE") == null) return
        val area = Areas.rectangle(GeoPoint(64.88, -147.90), GeoPoint(64.884, -147.89), 0.0) // hills west of Fairbanks
        val r = TerrainRequest(area)
        for (b in 0 until r.batches) {
            val c = URI(r.url).toURL().openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 40000
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(r.body(b).toByteArray()) }
            assertTrue(r.accept(b, c.inputStream.bufferedReader().readText()), "batch $b")
        }
        val t = r.result()!!
        println("grid ${t.rows}x${t.cols}, batches ${r.batches}, ${t.values.min()}..${t.values.max()} m, gaps ${t.values.count { it.isNaN() }}")
        val p = MappingPlanner.plan("a", "Hill", MappingSettings(area, followTerrain = true), area[0], t)
        assertNull(p.error); println("photos ${p.photoCount}, points ${p.mission!!.waypoints.size}, batteries ${p.estimate.batteries}, heights ${p.mission!!.waypoints.minOf { it.height }}..${p.mission!!.waypoints.maxOf { it.height }}")
        println(MissionChecks.check(Estimator.split(p.mission!!, area[0])[0], area[0], t, Limits(maxHeight = 300.0, maxDistance = 2000.0)))
    }
}
