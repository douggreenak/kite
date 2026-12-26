package kite.core

import kotlin.math.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Bare-ground elevation in metres above sea level. Trees, wires and buildings are not in it. */
@Serializable
class TerrainGrid(
    val south: Double, val west: Double, val stepLat: Double, val stepLon: Double,
    val rows: Int, val cols: Int, val values: List<Double>,
) {
    /** True when every point has a known height, so nothing needs downloading. */
    fun covers(points: List<GeoPoint>): Boolean = points.all { elevation(it) != null }
    fun elevation(p: GeoPoint): Double? {
        val y = (p.lat - south) / stepLat; val x = (p.lon - west) / stepLon
        if (y < -1e-6 || x < -1e-6 || y > rows - 1 + 1e-6 || x > cols - 1 + 1e-6) return null
        val r = floor(y).toInt().coerceIn(0, rows - 2); val c = floor(x).toInt().coerceIn(0, cols - 2)
        val fy = (y - r).coerceIn(0.0, 1.0); val fx = (x - c).coerceIn(0.0, 1.0)
        fun v(i: Int, j: Int) = values[i * cols + j]
        val z = (v(r, c) * (1 - fx) + v(r, c + 1) * fx) * (1 - fy) + (v(r + 1, c) * (1 - fx) + v(r + 1, c + 1) * fx) * fy
        return if (z.isNaN()) null else z
    }
}

/** Builds requests for, and reads replies from, the USGS 3DEP elevation service. It covers the United States. */
class TerrainRequest(points: List<GeoPoint>, marginMetres: Double = 250.0) {
    private val south: Double; private val west: Double; private val dLat: Double; private val dLon: Double
    private val rows: Int; private val cols: Int
    private val got: Array<Double>

    init {
        require(points.isNotEmpty())
        val f = LocalFrame(points[0]); val l = points.map(f::toLocal)
        val lo = f.toGeo(Vec2(l.minOf { it.e } - marginMetres, l.minOf { it.n } - marginMetres))
        val w = l.maxOf { it.e } - l.minOf { it.e } + 2 * marginMetres
        val h = l.maxOf { it.n } - l.minOf { it.n } + 2 * marginMetres
        val step = max(10.0, max(w, h) / 60)
        cols = ceil(w / step).toInt() + 1; rows = ceil(h / step).toInt() + 1
        val one = f.toGeo(Vec2(l.minOf { it.e } - marginMetres + step, l.minOf { it.n } - marginMetres + step))
        south = lo.lat; west = lo.lon; dLat = one.lat - lo.lat; dLon = one.lon - lo.lon
        got = Array(rows * cols) { Double.NaN }
    }

    val batches: Int get() = (rows * cols + BATCH - 1) / BATCH
    val url: String get() = "https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer/getSamples"

    /** Form body for a POST request. */
    fun body(batch: Int): String {
        val pts = (batch * BATCH until min(rows * cols, (batch + 1) * BATCH)).joinToString(",") {
            "[${west + (it % cols) * dLon},${south + (it / cols) * dLat}]"
        }
        val g = """{"points":[$pts],"spatialReference":{"wkid":4326}}"""
        val enc = buildString { for (ch in g) when (ch) {
            '{' -> append("%7B"); '}' -> append("%7D"); '"' -> append("%22"); '[' -> append("%5B"); ']' -> append("%5D")
            ':' -> append("%3A"); ',' -> append("%2C"); '+' -> append("%2B"); else -> append(ch)
        } }
        return "geometry=$enc&geometryType=esriGeometryMultipoint&returnFirstValueOnly=true&interpolation=RSP_BilinearInterpolation&f=json"
    }

    /** Returns false when the reply is unusable. */
    fun accept(batch: Int, reply: String): Boolean = try {
        val s = Json.parseToJsonElement(reply).jsonObject["samples"]!!.jsonArray
        for (x in s) {
            val o = x.jsonObject
            val i = batch * BATCH + o["locationId"]!!.jsonPrimitive.int
            o["value"]!!.jsonPrimitive.content.toDoubleOrNull()?.let { if (it > -500 && it < 9000) got[i] = it }
        }
        s.isNotEmpty()
    } catch (e: Exception) { false }

    fun result(): TerrainGrid? =
        if (got.all { it.isNaN() }) null else TerrainGrid(south, west, dLat, dLon, rows, cols, got.toList())

    private companion object { const val BATCH = 500 }
}
