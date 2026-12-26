package kite.core

import kotlin.math.*
import kotlinx.serialization.json.*

/** NO_FLY needs special permission. CONTROLLED needs an authorization, which is often instant. CAUTION depends on the day. */
enum class ZoneKind { NO_FLY, CONTROLLED, CAUTION }

/** One piece of airspace. [ceiling] is the FAA's drone limit in metres above the ground, where it publishes one. */
class Zone(val kind: ZoneKind, val title: String, val note: String, val ceiling: Double?, val rings: List<List<GeoPoint>>) {
    private val south = rings.minOf { r -> r.minOf { it.lat } }; private val north = rings.maxOf { r -> r.maxOf { it.lat } }
    private val west = rings.minOf { r -> r.minOf { it.lon } }; private val east = rings.maxOf { r -> r.maxOf { it.lon } }
    val middle: GeoPoint get() = GeoPoint((south + north) / 2, (west + east) / 2)
    /** Counts edges crossed, so holes and separate pieces both work. */
    fun contains(p: GeoPoint): Boolean {
        if (p.lat < south || p.lat > north || p.lon < west || p.lon > east) return false
        var inside = false
        for (r in rings) { var j = r.size - 1; for (i in r.indices) { val a = r[i]; val b = r[j]; if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside; j = i } }
        return inside
    }
}

data class AirNote(val kind: ZoneKind, val text: String)

/** Airspace around one place, downloaded at [at]. */
class Airspace internal constructor(val zones: List<Zone>, private val south: Double, private val west: Double, private val north: Double, private val east: Double, val at: Long, val complete: Boolean) {
    /** False when some of [points] are outside what was downloaded, or it is over half an hour old. */
    fun fits(points: List<GeoPoint>, now: Long): Boolean = complete && now - at in 0..1_800_000 && near(points)

    /** True when all of [points] are inside what was downloaded, however old it is. */
    fun near(points: List<GeoPoint>): Boolean = points.all { it.lat in south..north && it.lon in west..east }

    /** What the pilot must know before flying through [route] up to [height] metres. The most serious comes first. */
    fun notes(route: List<GeoPoint>, height: Double, words: (Double) -> String): List<AirNote> {
        val path = along(route)
        // Where the FAA gives a height limit, it says more than the outline of the same airspace.
        val open = path.filter { p -> zones.none { it.ceiling != null && it.contains(p) } }
        val hit = zones.filter { z -> (if (z.kind == ZoneKind.CONTROLLED && z.ceiling == null) open else path).any(z::contains) }
        val out = ArrayList<AirNote>()
        hit.filter { it.kind == ZoneKind.NO_FLY }.forEach { out += AirNote(it.kind, "${it.title}. ${it.note}") }
        for ((title, l) in hit.filter { it.kind == ZoneKind.CONTROLLED }.groupBy { it.title }) {
            val low = l.mapNotNull { it.ceiling }.minOrNull(); val how = l.first().note
            out += AirNote(ZoneKind.CONTROLLED, "$title. You need FAA authorization before you fly here. " + when {
                low == null -> how
                low < 1 -> "The FAA's limit here is 0, so it needs special approval through FAA DroneZone."
                height > low + 1 -> "The FAA's limit here is ${words(low)}, and this goes up to ${words(height)}. $how"
                else -> "The FAA's limit here is ${words(low)}. $how"
            })
        }
        hit.filter { it.kind == ZoneKind.CAUTION }.forEach { out += AirNote(it.kind, "${it.title}. ${it.note}") }
        if (!complete) out += AirNote(ZoneKind.CAUTION, "Some airspace data could not be downloaded. Check with the FAA's B4UFLY before flying.")
        return out.distinct()
    }

    /** Points every 60 metres or so, so a leg that crosses a small zone is noticed. */
    private fun along(r: List<GeoPoint>): List<GeoPoint> = if (r.size < 2) r else r + r.zipWithNext().flatMap { (a, b) -> val n = min(200, (distance(a, b) / 60).toInt()); (1..n).map { val k = it / (n + 1.0); GeoPoint(a.lat + (b.lat - a.lat) * k, a.lon + (b.lon - a.lon) * k) } }

    companion object {
        /** The FAA only covers the United States. Near a border this can be wrong in either direction, so the screens always say whose data it is. */
        fun covered(p: GeoPoint): Boolean = US.any { (s, w, n, e) -> p.lat in s..n && p.lon in w..e }
        private val US = listOf(listOf(24.3, -125.0, 49.5, -66.8), listOf(51.0, -180.0, 71.6, -129.9), listOf(51.0, 172.0, 53.2, 180.0), listOf(18.7, -160.6, 22.5, -154.6), listOf(17.6, -67.4, 18.6, -64.5), listOf(13.1, 144.5, 20.7, 146.2))
    }
}

/** Builds requests for, and reads replies from, the FAA's public maps and its list of temporary flight restrictions. */
class AirspaceRequest(points: List<GeoPoint>, marginMetres: Double = 5000.0) {
    private val south: Double; private val west: Double; private val north: Double; private val east: Double
    private val zones = Array<List<Zone>?>(PARTS.size + 1) { null }
    init { require(points.isNotEmpty()); val f = LocalFrame(points[0]); val l = points.map(f::toLocal)
        val a = f.toGeo(Vec2(l.minOf { it.e } - marginMetres, l.minOf { it.n } - marginMetres)); val b = f.toGeo(Vec2(l.maxOf { it.e } + marginMetres, l.maxOf { it.n } + marginMetres))
        south = a.lat; west = a.lon; north = b.lat; east = b.lon }

    val parts: Int get() = PARTS.size + 1

    /** The address to fetch with GET. */
    fun url(part: Int): String {
        if (part == PARTS.size) return "https://tfr.faa.gov/geoserver/TFR/ows?service=WFS&version=1.1.0&request=GetFeature&typeName=TFR:V_TFR_LOC&outputFormat=application/json"
        val p = PARTS[part]; val y = p.reach / 111_000; val x = y / cos(south * PI / 180).coerceAtLeast(0.1)
        return "https://services6.arcgis.com/ssFJjBXIUyZDrSYZ/arcgis/rest/services/${p.layer}/FeatureServer/0/query?where=${p.where}&geometry=${west - x}%2C${south - y}%2C${east + x}%2C${north + y}" +
            "&geometryType=esriGeometryEnvelope&inSR=4326&outSR=4326&spatialRel=esriSpatialRelIntersects&outFields=${p.fields}&geometryPrecision=5&f=geojson"
    }

    /** Returns false when the reply is unusable. */
    fun accept(part: Int, reply: String): Boolean = try {
        val all = Json.parseToJsonElement(reply).jsonObject["features"]!!.jsonArray.mapNotNull { x ->
            val o = x.jsonObject; val g = o["geometry"] as? JsonObject ?: return@mapNotNull null; val a = o["properties"]!!.jsonObject
            fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (part == PARTS.size) shape(g)?.let { Zone(ZoneKind.NO_FLY, "Temporary flight restriction", "${s("TITLE")}. Look it up on tfr.faa.gov before you fly.", null, it) } else PARTS[part].make(::s, g)
        }
        zones[part] = if (part == 0) merge(all) else all; true
    } catch (e: Exception) { false }

    /** What arrived. A part that never did makes the result incomplete, which the pilot is told. */
    fun result(now: Long): Airspace {
        return Airspace(zones.flatMap { it.orEmpty() }, south, west, north, east, now, zones.all { it != null })
    }

    private class Part(val layer: String, val where: String, val fields: String, val reach: Double = 0.0, val make: ((String) -> String, JsonObject) -> Zone?)
    private companion object {
        const val LAANC = "Ask through an FAA-approved LAANC app. It often takes seconds."
        const val ZONE = "Ask through FAA DroneZone. It can take weeks."
        fun near(name: String) = if (name.isBlank()) "Controlled airspace" else "Controlled airspace at $name"
        val PARTS = listOf(
            Part("FAA_UAS_FacilityMap_Data", "1%3D1", "CEILING,APT1_NAME,APT1_LAANC") { s, g -> val c = s("CEILING").toDoubleOrNull() ?: return@Part null; shape(g)?.let { Zone(ZoneKind.CONTROLLED, near(s("APT1_NAME")), if (s("APT1_LAANC") == "1") LAANC else ZONE, c * 0.3048, it) } },
            // Class B, C, D and surface-level E.
            Part("Class_Airspace", "LOWER_VAL%3D0%20AND%20LOCAL_TYPE%20IN%20(%27CLASS_B%27%2C%27CLASS_C%27%2C%27CLASS_D%27%2C%27CLASS_E2%27)", "NAME") { s, g -> shape(g)?.let { Zone(ZoneKind.CONTROLLED, near(name(s("NAME").replace(Regex(" CLASS [BCDE]\\d?.*$"), ""))), LAANC, null, it) } },
            Part("Special_Use_Airspace", "TYPE_CODE%20IN%20(%27R%27%2C%27P%27%2C%27D%27)%20AND%20LOWER_VAL%3D%270%27", "NAME,TYPE_CODE,TIMESOFUSE") { s, g -> val p = s("TYPE_CODE") == "P"; shape(g)?.let { Zone(ZoneKind.NO_FLY, (if (p) "Prohibited area " else "Restricted area ") + s("NAME"), if (p) "Drones may not fly here." else "Drones may not fly here while it is in use (${s("TIMESOFUSE").ifBlank { "ask the FAA when" }.lowercase()}).", null, it) } },
            Part("Prohibited_Areas", "1%3D1", "NAME") { s, g -> shape(g)?.let { Zone(ZoneKind.NO_FLY, "Prohibited area ${s("NAME")}", "Drones may not fly here.", null, it) } },
            // The FAA's own name for its list of security restrictions over bases and other sites.
            Part("DoD_Mar_13", "1%3D1", "Facility") { s, g -> shape(g)?.let { Zone(ZoneKind.NO_FLY, "Security restriction at ${s("Facility").replace(Regex(" \\d+$"), "")}", "Drones may not fly here below 400 ft without permission from the site.", null, it) } },
            Part("Part_Time_National_Security_UAS_Flight_Restrictions", "1%3D1", "Facility") { s, g -> shape(g)?.let { Zone(ZoneKind.CAUTION, "Part-time security restriction at ${s("Facility").replace(Regex(" \\d+$"), "")}", "Drones may not fly here while it is active. Check with the FAA's B4UFLY.", null, it) } },
            Part("Stadiums", "STATUS_CODE%3D%27Open%27", "NAME", 5556.0) { s, g -> val c = g["coordinates"]!!.jsonArray; val f = LocalFrame(GeoPoint(c[1].jsonPrimitive.double, c[0].jsonPrimitive.double))
                Zone(ZoneKind.CAUTION, "Near ${s("NAME")}", "Drones may not fly within 3 nautical miles of a big stadium event, from an hour before to an hour after.", null, listOf((0 until 48).map { f.toGeo(headingVector(it * 7.5) * 5556.0) })) },
        )
        fun name(s: String) = s.lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

        fun ring(a: JsonArray): List<GeoPoint> = a.map { val p = it.jsonArray; GeoPoint(p[1].jsonPrimitive.double, p[0].jsonPrimitive.double) }
        fun shape(g: JsonObject): List<List<GeoPoint>>? { val c = g["coordinates"] as? JsonArray ?: return null
            return when (g["type"]!!.jsonPrimitive.content) { "Polygon" -> c.map { ring(it.jsonArray) }; "MultiPolygon" -> c.flatMap { p -> p.jsonArray.map { ring(it.jsonArray) } }; else -> null }?.filter { it.size > 2 }?.ifEmpty { null } }

        /** The FAA's height grid is hundreds of small boxes. Neighbours in a row with the same limit become one, which phones draw much faster. */
        fun merge(all: List<Zone>): List<Zone> {
            class Box(val z: Zone) { val s = z.rings[0].minOf { it.lat }; val n = z.rings[0].maxOf { it.lat }; val w = z.rings[0].minOf { it.lon }; val e = z.rings[0].maxOf { it.lon } }
            fun k(v: Double) = (v * 2000).roundToInt()
            return all.map { Box(it) }.groupBy { listOf(it.z.title, it.z.note, it.z.ceiling, k(it.s), k(it.n)) }.values.flatMap { row -> val out = ArrayList<Pair<Box, Double>>()
                for (b in row.sortedBy { it.w }) { val l = out.lastOrNull(); if (l != null && b.w - l.second < 0.0005) out[out.size - 1] = l.first to max(l.second, b.e) else out += b to b.e }
                out.map { (b, e) -> Zone(b.z.kind, b.z.title, b.z.note, b.z.ceiling, listOf(listOf(GeoPoint(b.s, b.w), GeoPoint(b.s, e), GeoPoint(b.n, e), GeoPoint(b.n, b.w)))) } }
        }
    }
}
