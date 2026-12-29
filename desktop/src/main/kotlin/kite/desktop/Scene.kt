package kite.desktop

import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.stream.IntStream
import javax.imageio.ImageIO
import javax.imageio.stream.ImageInputStream
import kotlin.math.*
import kotlinx.serialization.json.*

/* Draws 3D models and Gaussian splats with nothing but the processor, so they look the same on every computer and need no browser or graphics driver. */

data class V3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z); operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z); operator fun times(k: Double) = V3(x * k, y * k, z * k)
    infix fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length get() = sqrt(this dot this); val unit get() = this * (1 / length.coerceAtLeast(1e-12))
}

/** Where the viewer looks from: [away] from the point [on], turned about [up]. Angles are in radians, [fov] is from top to bottom. */
data class Eye(val on: V3, val away: Double, val turn: Double, val tilt: Double, val fov: Double, val up: V3) {
    private val a = (if (abs(up.x) < .9) V3(1.0, 0.0, 0.0) else V3(0.0, 1.0, 0.0)).let { (it - up * (up dot it)).unit }; private val b = up cross a
    private val out = (a * cos(turn) + b * sin(turn)) * cos(tilt) + up * sin(tilt)
    val at = on + out * away; val ahead = out * -1.0; val right = (ahead cross up).unit; val top = right cross ahead
    /** Moves the view sideways and up, by parts of the picture's height. */
    fun slide(x: Double, y: Double): Eye { val k = 2 * away * tan(fov / 2); return copy(on = on - right * (x * k) + top * (y * k)) }
    fun turned(x: Double, y: Double) = copy(turn = turn - x, tilt = (tilt + y).coerceIn(-1.54, 1.54))
    /** Where a point is in a picture [w] by [h], or null when it is behind. */
    fun place(p: V3, w: Int, h: Int): Pair<Double, Double>? { val d = p - at; val z = d dot ahead; if (z <= away * 1e-4) return null; val f = h / 2.0 / tan(fov / 2); return w / 2.0 + f * (d dot right) / z to h / 2.0 - f * (d dot top) / z }
    /** The way a place in the picture points. */
    fun ray(x: Double, y: Double, w: Int, h: Int): V3 { val f = h / 2.0 / tan(fov / 2); return (ahead * f + right * (x - w / 2.0) - top * (y - h / 2.0)).unit }
    companion object { fun from(at: V3, on: V3, fov: Double, up: V3): Eye { val e = Eye(on, (at - on).length, 0.0, 0.0, fov, up.unit); val d = (at - on).unit; return e.copy(turn = atan2(d dot e.b, d dot e.a), tilt = asin((d dot e.up).coerceIn(-1.0, 1.0)).coerceIn(-1.54, 1.54)) } }
}

private val workers = Runtime.getRuntime().availableProcessors()
private fun share(n: Int, f: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach(f)
/** Runs [f] on ranges that together cover 0 until [n]. */
private fun split(n: Int, f: (Int, Int) -> Unit) { val k = workers * 4; share(k) { i -> f((n.toLong() * i / k).toInt(), (n.toLong() * (i + 1) / k).toInt()) } }
private const val NIGHT = 0xFF0F1720.toInt()

/** Something to look at. */
abstract class Scene {
    abstract val middle: V3; abstract val span: Double
    /** Fills [out] with a picture [w] by [h]. [fine] takes longer and looks better. */
    abstract fun draw(e: Eye, w: Int, h: Int, fine: Boolean, out: IntArray)
}

/** A picture on a model, with smaller copies for when it is far away. */
class Skin(first: IntArray, w: Int, h: Int) {
    val level = ArrayList<IntArray>(); val wide = ArrayList<Int>(); val high = ArrayList<Int>()
    init { var p = first; var a = w; var b = h; while (true) { level += p; wide += a; high += b; if (a <= 4 || b <= 4) break; val nw = a / 2; val nh = b / 2; val q = IntArray(nw * nh); val s = p; val sw = a
        share(nh) { y -> for (x in 0 until nw) { val i = y * 2 * sw + x * 2; val c0 = s[i]; val c1 = s[i + 1]; val c2 = s[i + sw]; val c3 = s[i + sw + 1]
            q[y * nw + x] = ((c0 and 0xFF00FF) + (c1 and 0xFF00FF) + (c2 and 0xFF00FF) + (c3 and 0xFF00FF) + 0x20002 shr 2 and 0xFF00FF) or ((c0 and 0xFF00) + (c1 and 0xFF00) + (c2 and 0xFF00) + (c3 and 0xFF00) + 0x200 shr 2 and 0xFF00) } }
        p = q; a = nw; b = nh } }
    companion object {
        /** Reads a picture, taking only every second, third or later dot when it is larger than [most] dots. */
        fun read(s: ImageInputStream, most: Long): Skin { val r = ImageIO.getImageReaders(s).asSequence().firstOrNull() ?: throw Exception("Its picture is in a format Splatter does not know."); r.input = s
            try { val k = ceil(sqrt(r.getWidth(0).toDouble() * r.getHeight(0) / most)).toInt().coerceAtLeast(1); val b = r.read(0, r.defaultReadParam.apply { setSourceSubsampling(k, k, 0, 0) }); val p = IntArray(b.width * b.height); share(b.height) { y -> b.getRGB(0, y, b.width, 1, p, y * b.width, b.width) }; return Skin(p, b.width, b.height) } finally { r.dispose() } }
    }
}

/** A surface of triangles. [uv] has two numbers for each corner point, and [part] says which skin each triangle wears, or -1. */
class Mesh(private val at: FloatArray, private val uv: FloatArray, private val tri: IntArray, private val part: ByteArray, private val skins: List<Skin>, /** Height is on the third axis rather than the second. */ val tall: Boolean) : Scene() {
    private val n = at.size / 3; private val m = tri.size / 3; val triangles get() = m
    private val low = DoubleArray(3) { a -> var v = Float.MAX_VALUE; for (i in 0 until n) v = min(v, at[i * 3 + a]); v.toDouble() }; private val top = DoubleArray(3) { a -> var v = -Float.MAX_VALUE; for (i in 0 until n) v = max(v, at[i * 3 + a]); v.toDouble() }
    override val middle = V3((low[0] + top[0]) / 2, (low[1] + top[1]) / 2, (low[2] + top[2]) / 2); override val span = if (tall) max(top[0] - low[0], top[1] - low[1]) else max(top[0] - low[0], top[2] - low[2])
    val up = if (tall) V3(0.0, 0.0, 1.0) else V3(0.0, 1.0, 0.0)
    private val sx = FloatArray(n); private val sy = FloatArray(n); private val sz = FloatArray(n); private val from = ShortArray(m); private val to = ShortArray(m); private var depth = FloatArray(0)

    @Synchronized override fun draw(e: Eye, w: Int, h: Int, fine: Boolean, out: IntArray) {
        val f = (h / 2.0 / tan(e.fov / 2)).toFloat(); val r = e.right; val c = e.top; val a = e.ahead; val p = e.at; val cx = w / 2f; val cy = h / 2f; val near = (e.away * .002).toFloat()
        val rx = r.x.toFloat(); val ry = r.y.toFloat(); val rz = r.z.toFloat(); val ux = c.x.toFloat(); val uy = c.y.toFloat(); val uz = c.z.toFloat(); val ax = a.x.toFloat(); val ay = a.y.toFloat(); val az = a.z.toFloat(); val px = p.x.toFloat(); val py = p.y.toFloat(); val pz = p.z.toFloat()
        split(n) { i0, i1 -> for (i in i0 until i1) { val x = at[i * 3] - px; val y = at[i * 3 + 1] - py; val z = at[i * 3 + 2] - pz; val d = x * ax + y * ay + z * az
            if (d < near) sz[i] = 0f else { val k = 1 / d; sz[i] = k; sx[i] = cx + f * k * (x * rx + y * ry + z * rz); sy[i] = cy - f * k * (x * ux + y * uy + z * uz) } } }
        val bands = min(h, workers * 4); val tallBand = (h + bands - 1) / bands
        split(m) { i0, i1 -> for (i in i0 until i1) { val p0 = tri[i * 3]; val p1 = tri[i * 3 + 1]; val p2 = tri[i * 3 + 2]; from[i] = 1; to[i] = 0
            if (sz[p0] == 0f || sz[p1] == 0f || sz[p2] == 0f) continue
            val x0 = min(sx[p0], min(sx[p1], sx[p2])); val x1 = max(sx[p0], max(sx[p1], sx[p2])); val y0 = min(sy[p0], min(sy[p1], sy[p2])); val y1 = max(sy[p0], max(sy[p1], sy[p2]))
            if (x1 < 0 || x0 >= w || y1 < 0 || y0 >= h || floor(x1 - .5f) < ceil(x0 - .5f) || floor(y1 - .5f) < ceil(y0 - .5f)) continue
            from[i] = (max(0f, y0).toInt() / tallBand).toShort(); to[i] = (min(h - 1f, y1).toInt() / tallBand).toShort() } }
        if (depth.size < w * h) depth = FloatArray(w * h); val far = depth
        share(bands) { b -> val top = b * tallBand; val end = min(h, top + tallBand); if (top < end) { java.util.Arrays.fill(far, top * w, end * w, 0f); java.util.Arrays.fill(out, top * w, end * w, NIGHT); for (i in 0 until m) if (from[i] <= b && to[i] >= b) fill(i, top, end, w, fine, far, out) } }
    }

    private fun fill(i: Int, top: Int, end: Int, w: Int, fine: Boolean, far: FloatArray, out: IntArray) {
        val a = tri[i * 3]; val b = tri[i * 3 + 1]; val c = tri[i * 3 + 2]; val ax = sx[a]; val ay = sy[a]; val bx = sx[b]; val by = sy[b]; val cx = sx[c]; val cy = sy[c]
        val area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax); if (abs(area) < 1e-6f) return; val k = 1 / area
        val x0 = max(0f, ceil(min(ax, min(bx, cx)) - .5f)).toInt(); val x1 = min(w - 1f, floor(max(ax, max(bx, cx)) - .5f)).toInt(); val y0 = max(top.toFloat(), ceil(min(ay, min(by, cy)) - .5f)).toInt(); val y1 = min(end - 1f, floor(max(ay, max(by, cy)) - .5f)).toInt()
        // How much each corner counts for at a dot, and how that changes one dot to the right.
        val db = (cy - ay) * k; val dc = -(by - ay) * k; val za = sz[a]; val zb = sz[b]; val zc = sz[c]; val skin = part[i].toInt().let { if (it < 0) null else skins[it] }
        val ua = uv[a * 2] * za; val va = uv[a * 2 + 1] * za; val ub = uv[b * 2] * zb; val vb = uv[b * 2 + 1] * zb; val uc = uv[c * 2] * zc; val vc = uv[c * 2 + 1] * zc
        var pic = IntArray(0); var tw = 0; var th = 0; var plain = 0
        if (skin != null) { val t = abs((uv[b * 2] - uv[a * 2]) * (uv[c * 2 + 1] - uv[a * 2 + 1]) - (uv[b * 2 + 1] - uv[a * 2 + 1]) * (uv[c * 2] - uv[a * 2])) * skin.wide[0] * skin.high[0]
            var l = 0; var ratio = t * abs(k); while (ratio > 2.2f && l < skin.level.lastIndex) { ratio /= 4; l++ }; pic = skin.level[l]; tw = skin.wide[l]; th = skin.high[l] }
        else { val e = V3((at[b * 3] - at[a * 3]).toDouble(), (at[b * 3 + 1] - at[a * 3 + 1]).toDouble(), (at[b * 3 + 2] - at[a * 3 + 2]).toDouble()); val g = V3((at[c * 3] - at[a * 3]).toDouble(), (at[c * 3 + 1] - at[a * 3 + 1]).toDouble(), (at[c * 3 + 2] - at[a * 3 + 2]).toDouble()); val s = (90 + 130 * abs((e cross g).unit dot V3(.4, .5, .76))).toInt(); plain = NIGHT and -0x1000000 or (s shl 16) or (s shl 8) or s }
        for (y in y0..y1) { val dy = y + .5f - ay; val dx = x0 + .5f - ax; var wb = (dx * (cy - ay) - dy * (cx - ax)) * k; var wc = (dy * (bx - ax) - dx * (by - ay)) * k; var o = y * w + x0
            for (x in x0..x1) { val wa = 1 - wb - wc
                if (wa >= -1e-5f && wb >= -1e-5f && wc >= -1e-5f) { val z = wa * za + wb * zb + wc * zc
                    if (z > far[o]) { far[o] = z
                        if (tw == 0) out[o] = plain else { val u = (wa * ua + wb * ub + wc * uc) / z; val v = (wa * va + wb * vb + wc * vc) / z; val fu = (u - floor(u)) * tw; val fv = (v - floor(v)) * th
                            if (!fine) out[o] = pic[min(th - 1, fv.toInt()) * tw + min(tw - 1, fu.toInt())] or -0x1000000
                            else { val gu = max(0f, fu - .5f); val gv = max(0f, fv - .5f); val iu = min(tw - 1, gu.toInt()); val iv = min(th - 1, gv.toInt()); val r = min(tw - 1, iu + 1); val s = min(th - 1, iv + 1) * tw; val t = iv * tw
                                val p = ((gu - iu) * 256).toInt(); val q = ((gv - iv) * 256).toInt(); out[o] = mix(mix(pic[t + iu], pic[t + r], p), mix(pic[s + iu], pic[s + r], p), q) or -0x1000000 } } } }
                wb += db; wc += dc; o++ } }
    }
    private fun mix(a: Int, b: Int, k: Int): Int = (((a and 0xFF00FF) * (256 - k) + (b and 0xFF00FF) * k) ushr 8 and 0xFF00FF) or (((a ushr 8 and 0xFF) * (256 - k) + (b ushr 8 and 0xFF) * k) and 0xFF00)

    /** The nearest place where a line from [o] along [d] meets the surface. */
    fun hit(o: V3, d: V3): V3? { val best = DoubleArray(workers * 4) { Double.MAX_VALUE }; val k = best.size
        share(k) { j -> for (i in (m.toLong() * j / k).toInt() until (m.toLong() * (j + 1) / k).toInt()) { val a = tri[i * 3] * 3; val b = tri[i * 3 + 1] * 3; val c = tri[i * 3 + 2] * 3; val ax = at[a].toDouble(); val ay = at[a + 1].toDouble(); val az = at[a + 2].toDouble(); val ex = at[b] - ax; val ey = at[b + 1] - ay; val ez = at[b + 2] - az; val gx = at[c] - ax; val gy = at[c + 1] - ay; val gz = at[c + 2] - az
            val px = d.y * gz - d.z * gy; val py = d.z * gx - d.x * gz; val pz = d.x * gy - d.y * gx; val det = ex * px + ey * py + ez * pz; if (abs(det) < 1e-14) continue
            val tx = o.x - ax; val ty = o.y - ay; val tz = o.z - az; val u = (tx * px + ty * py + tz * pz) / det; if (u < 0 || u > 1) continue
            val qx = ty * ez - tz * ey; val qy = tz * ex - tx * ez; val qz = tx * ey - ty * ex; val v = (d.x * qx + d.y * qy + d.z * qz) / det; if (v < 0 || u + v > 1) continue
            val t = (gx * qx + gy * qy + gz * qz) / det; if (t > 1e-6 && t < best[j]) best[j] = t } }
        return best.min().takeIf { it < Double.MAX_VALUE }?.let { o + d * it } }

    companion object {
        /** The most dots of picture to keep, so that a large model fits in memory. */
        private const val DOTS = 60_000_000L

        fun read(f: File): Mesh = if (f.extension.lowercase() == "obj") obj(f) else glb(f)

        private fun glb(f: File): Mesh = RandomAccessFile(f, "r").use { r ->
            fun int() = Integer.reverseBytes(r.readInt())
            if (int() != 0x46546C67) throw Exception("It is not a GLB file."); int(); int(); val jn = int(); int(); val j = Json.parseToJsonElement(String(ByteArray(jn).also(r::readFully))).jsonObject; val start = 20L + jn + 8
            if ("KHR_draco_mesh_compression" in (j["extensionsRequired"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList())) { val o = File(f.path.removeSuffix(".glb") + ".obj"); if (o.exists()) return@use obj(o); throw Exception("It is packed in a way Splatter cannot open. Build the model again.") }
            fun list(k: String) = j[k]?.jsonArray?.map { it.jsonObject } ?: emptyList()
            fun JsonObject.n(k: String, d: Int = 0) = this[k]?.jsonPrimitive?.int ?: d
            val views = list("bufferViews"); val acc = list("accessors")
            fun bytes(v: JsonObject, skip: Int = 0): ByteBuffer { val b = ByteArray(v.n("byteLength") - skip); r.seek(start + (v["byteOffset"]?.jsonPrimitive?.long ?: 0L) + skip); r.readFully(b); return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN) }
            /** Numbers of any of the kinds the format allows, one after another. */
            fun <T> values(i: Int, make: (Int) -> T, put: (T, Int, ByteBuffer, Int, Int) -> Unit): T { val a = acc[i]; val v = views[a.n("bufferView")]; val b = bytes(v, a.n("byteOffset")); val per = when (a["type"]!!.jsonPrimitive.content) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; else -> 4 }; val kind = a.n("componentType"); val size = when (kind) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }; val step = v.n("byteStride", per * size); val c = a.n("count"); val o = make(c * per); for (q in 0 until c) for (z in 0 until per) put(o, q * per + z, b, q * step + z * size, kind); return o }
            fun floats(i: Int) = values(i, ::FloatArray) { o, k, b, p, kind -> o[k] = when (kind) { 5126 -> b.getFloat(p); 5123 -> (b.getShort(p).toInt() and 0xFFFF) / 65535f; 5121 -> (b.get(p).toInt() and 255) / 255f; else -> throw Exception("It holds numbers Splatter does not know.") } }
            fun ints(i: Int) = values(i, ::IntArray) { o, k, b, p, kind -> o[k] = when (kind) { 5125 -> b.getInt(p); 5123 -> b.getShort(p).toInt() and 0xFFFF; else -> b.get(p).toInt() and 255 } }
            val nodes = list("nodes"); val jobs = ArrayList<Pair<DoubleArray, JsonObject>>()
            fun walk(i: Int, m: DoubleArray) { val n = nodes[i]; val t = mul(m, local(n)); n["mesh"]?.let { q -> list("meshes")[q.jsonPrimitive.int]["primitives"]!!.jsonArray.forEach { jobs += t to it.jsonObject } }; n["children"]?.jsonArray?.forEach { walk(it.jsonPrimitive.int, t) } }
            val roots = list("scenes").getOrNull(j.n("scene"))?.get("nodes")?.jsonArray?.map { it.jsonPrimitive.int } ?: nodes.indices.toList(); roots.forEach { walk(it, DoubleArray(16) { k -> if (k % 5 == 0) 1.0 else 0.0 }) }; if (jobs.isEmpty()) throw Exception("There is no model in it.")
            val textures = list("textures"); val used = LinkedHashMap<Int, Int>(); val at = ArrayList<FloatArray>(); val uv = ArrayList<FloatArray>(); val tri = ArrayList<IntArray>(); val part = ArrayList<ByteArray>(); var base = 0
            for ((t, p) in jobs) { if (p.n("mode", 4) != 4) continue; val at0 = p["attributes"]!!.jsonObject; val v = floats(at0.n("POSITION")); for (i in v.indices step 3) { val x = v[i]; val y = v[i + 1]; val z = v[i + 2]; for (a in 0..2) v[i + a] = (t[a] * x + t[4 + a] * y + t[8 + a] * z + t[12 + a]).toFloat() }
                val c = v.size / 3; at += v; uv += at0["TEXCOORD_0"]?.let { floats(it.jsonPrimitive.int) } ?: FloatArray(c * 2); val q = p["indices"]?.let { ints(it.jsonPrimitive.int) } ?: IntArray(c) { it }; for (i in q.indices) q[i] += base; tri += q; base += c
                val image = p["material"]?.let { list("materials")[it.jsonPrimitive.int]["pbrMetallicRoughness"]?.jsonObject?.get("baseColorTexture")?.jsonObject?.n("index") }?.let { textures[it].n("source") }?.takeIf { "TEXCOORD_0" in at0 }
                part += ByteArray(q.size / 3).also { b -> b.fill(image?.let { used.getOrPut(it) { used.size } }?.toByte() ?: -1) } }
            val skins = used.keys.map { i -> val im = list("images")[i]; val s = im["bufferView"]?.let { v -> ImageIO.createImageInputStream(java.io.ByteArrayInputStream(bytes(views[v.jsonPrimitive.int]).array())) } ?: ImageIO.createImageInputStream(beside(f, im["uri"]!!.jsonPrimitive.content)); s.use { Skin.read(it, DOTS / used.size) } }
            make(join(at), join(uv), tri.let { l -> IntArray(l.sumOf { it.size }).also { o -> var k = 0; l.forEach { it.copyInto(o, k); k += it.size } } }, part.let { l -> ByteArray(l.sumOf { it.size }).also { o -> var k = 0; l.forEach { it.copyInto(o, k); k += it.size } } }, skins) }
        private fun join(l: List<FloatArray>) = if (l.size == 1) l[0] else FloatArray(l.sumOf { it.size }).also { o -> var k = 0; l.forEach { it.copyInto(o, k); k += it.size } }
        /** A file next to the model, and never one from anywhere else. */
        private fun beside(f: File, name: String): File { val n = java.net.URLDecoder.decode(name, "UTF-8"); if (n != File(n).name || !File(f.parentFile, n).exists()) throw Exception("Its picture file is missing."); return File(f.parentFile, n) }
        private fun make(at: FloatArray, uv: FloatArray, tri: IntArray, part: ByteArray, skins: List<Skin>): Mesh { val s = DoubleArray(3) { a -> var l = Float.MAX_VALUE; var h = -Float.MAX_VALUE; for (i in a until at.size step 3) { l = min(l, at[i]); h = max(h, at[i]) }; (h - l).toDouble() }; if (tri.isEmpty() || tri.any { it < 0 || it >= at.size / 3 }) throw Exception("The model is damaged."); return Mesh(at, uv, tri, part, skins, s[2] < s[1]) }
        private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(16) { i -> (0..3).sumOf { a[it * 4 + i % 4] * b[i / 4 * 4 + it] } }
        private fun local(n: JsonObject): DoubleArray { fun l(k: String, d: List<Double>) = n[k]?.jsonArray?.map { it.jsonPrimitive.double } ?: d
            n["matrix"]?.let { return l("matrix", emptyList()).toDoubleArray() }; val (x, y, z, w) = l("rotation", listOf(0.0, 0.0, 0.0, 1.0)); val s = l("scale", listOf(1.0, 1.0, 1.0)); val t = l("translation", listOf(0.0, 0.0, 0.0))
            return doubleArrayOf((1 - 2 * (y * y + z * z)) * s[0], 2 * (x * y + z * w) * s[0], 2 * (x * z - y * w) * s[0], 0.0, 2 * (x * y - z * w) * s[1], (1 - 2 * (x * x + z * z)) * s[1], 2 * (y * z + x * w) * s[1], 0.0, 2 * (x * z + y * w) * s[2], 2 * (y * z - x * w) * s[2], (1 - 2 * (x * x + y * y)) * s[2], 0.0, t[0], t[1], t[2], 1.0) }

        private fun obj(f: File): Mesh {
            val v = Floats(); val vt = Floats(); val at = Floats(); val uv = Floats(); val tri = Ints(); val part = Ints(); val seen = HashMap<Long, Int>(); val files = LinkedHashMap<String, String>(); val order = LinkedHashMap<String, Int>(); var now = -1; val ring = IntArray(64)
            f.forEachLine { s -> when {
                s.startsWith("v ") -> s.trim().split(' ').filter { it.isNotEmpty() }.let { for (i in 1..3) v += it[i].toFloat() }
                s.startsWith("vt ") -> s.trim().split(' ').filter { it.isNotEmpty() }.let { vt += it[1].toFloat(); vt += 1 - it[2].toFloat() }
                s.startsWith("mtllib ") -> { var name = ""; beside(f, s.substring(7).trim()).forEachLine { l -> val q = l.trim(); if (q.startsWith("newmtl ")) name = q.substring(7).trim() else if (q.startsWith("map_Kd ")) files[name] = q.substring(7).trim() } }
                s.startsWith("usemtl ") -> now = files[s.substring(7).trim()]?.let { order.getOrPut(it) { order.size } } ?: -1
                s.startsWith("f ") -> { val c = s.trim().split(' ').filter { it.isNotEmpty() }.drop(1); if (c.size <= 64) { c.forEachIndexed { i, x -> val q = x.split('/'); val a = q[0].toInt().let { if (it < 0) v.n / 3 + it else it - 1 }; val b = q.getOrNull(1)?.toIntOrNull()?.let { if (it < 0) vt.n / 2 + it else it - 1 } ?: -1
                    ring[i] = seen.getOrPut(a.toLong() shl 32 or (b.toLong() and 0xFFFFFFFFL)) { for (k in 0..2) at += v.a[a * 3 + k]; if (b >= 0) { uv += vt.a[b * 2]; uv += vt.a[b * 2 + 1] } else { uv += 0f; uv += 0f }; at.n / 3 - 1 } }
                    for (i in 2 until c.size) { tri += ring[0]; tri += ring[i - 1]; tri += ring[i]; part += now } } } } }
            val skins = order.keys.map { n -> ImageIO.createImageInputStream(beside(f, n)).use { Skin.read(it, DOTS / order.size) } }
            return make(at.a.copyOf(at.n), uv.a.copyOf(uv.n), tri.a.copyOf(tri.n), ByteArray(part.n) { part.a[it].toByte() }, skins)
        }
        private class Floats { var a = FloatArray(4096); var n = 0; operator fun plusAssign(x: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = x } }
        private class Ints { var a = IntArray(4096); var n = 0; operator fun plusAssign(x: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = x } }
    }
}

/** A cloud of soft, coloured blobs, as made by splat trainers. */
class Splats private constructor(private val n: Int, private val at: FloatArray, private val spread: FloatArray, private val alpha: FloatArray, private val base: FloatArray, private val shine: ByteArray, private val terms: Int) : Scene() {
    val count get() = n
    override val middle: V3; override val span: Double
    init { val s = IntArray(min(n, 20_000)) { (it.toLong() * n / min(n, 20_000)).toInt() }; fun mid(a: Int) = s.map { at[it * 3 + a] }.sorted()[s.size / 2].toDouble()
        middle = V3(mid(0), mid(1), mid(2)); span = 2 * s.map { (V3(at[it * 3].toDouble(), at[it * 3 + 1].toDouble(), at[it * 3 + 2].toDouble()) - middle).length }.sorted()[s.size * 8 / 10] }
    private val got = FloatArray(n * 11); private val order = LongArray(n); private var from = ByteArray(n); private var to = ByteArray(n); private var red = FloatArray(0); private var green = FloatArray(0); private var blue = FloatArray(0); private var left = FloatArray(0)

    @Synchronized override fun draw(e: Eye, w: Int, h: Int, fine: Boolean, out: IntArray) {
        val f = (h / 2.0 / tan(e.fov / 2)).toFloat(); val r = e.right; val c = e.top; val a = e.ahead; val p = e.at; val cx = w / 2f; val cy = h / 2f; val near = (e.away * .02).toFloat()
        val rx = r.x.toFloat(); val ry = r.y.toFloat(); val rz = r.z.toFloat(); val ux = -c.x.toFloat(); val uy = -c.y.toFloat(); val uz = -c.z.toFloat(); val ax = a.x.toFloat(); val ay = a.y.toFloat(); val az = a.z.toFloat(); val px = p.x.toFloat(); val py = p.y.toFloat(); val pz = p.z.toFloat()
        val bands = min(h, min(120, workers * 4)); val tall = (h + bands - 1) / bands; val g = got
        split(n) { i0, i1 -> val co = FloatArray(16); for (i in i0 until i1) { order[i] = Long.MAX_VALUE
            val x = at[i * 3] - px; val y = at[i * 3 + 1] - py; val z = at[i * 3 + 2] - pz; val d = x * ax + y * ay + z * az; if (d < near) continue
            val k = f / d; val sx = x * rx + y * ry + z * rz; val sy = x * ux + y * uy + z * uz; val mx = cx + k * sx; val my = cy + k * sy; if (mx < -w || mx > 2 * w || my < -h || my > 2 * h) continue
            // How the blob's spread looks from here: the two directions of the picture, seen back in the scene.
            val qx = sx / d; val qy = sy / d; val jx = k * (rx - qx * ax); val jy = k * (ry - qx * ay); val jz = k * (rz - qx * az); val lx = k * (ux - qy * ax); val ly = k * (uy - qy * ay); val lz = k * (uz - qy * az)
            val o = i * 6; val s0 = spread[o]; val s1 = spread[o + 1]; val s2 = spread[o + 2]; val s3 = spread[o + 3]; val s4 = spread[o + 4]; val s5 = spread[o + 5]
            val tx = s0 * jx + s1 * jy + s2 * jz; val ty = s1 * jx + s3 * jy + s4 * jz; val tz = s2 * jx + s4 * jy + s5 * jz
            val aa = jx * tx + jy * ty + jz * tz + .3f; val bb = lx * tx + ly * ty + lz * tz; val dd = lx * (s0 * lx + s1 * ly + s2 * lz) + ly * (s1 * lx + s3 * ly + s4 * lz) + lz * (s2 * lx + s4 * ly + s5 * lz) + .3f
            val det = aa * dd - bb * bb; if (det <= 1e-6f) continue; val wide = 3 * sqrt(aa); val high = 3 * sqrt(dd); if (mx + wide < 0 || mx - wide > w || my + high < 0 || my - high > h) continue
            var cr = base[i * 3]; var cg = base[i * 3 + 1]; var cb = base[i * 3 + 2]
            if (terms > 0) { val l = 1 / sqrt(x * x + y * y + z * z); harmonics(x * l, y * l, z * l, co, terms); var u = i * terms * 3; for (t in 0 until terms) { val v = co[t]; cr += v * shine[u]; cg += v * shine[u + 1]; cb += v * shine[u + 2]; u += 3 } }
            val q = i * 11; g[q] = mx; g[q + 1] = my; g[q + 2] = dd / det; g[q + 3] = -bb / det; g[q + 4] = aa / det; g[q + 5] = high; g[q + 6] = cr.coerceIn(0f, 1f); g[q + 7] = cg.coerceIn(0f, 1f); g[q + 8] = cb.coerceIn(0f, 1f); g[q + 9] = alpha[i]; order[i] = d.toRawBits().toLong() shl 32 or i.toLong() } }
        java.util.Arrays.parallelSort(order); var seen = java.util.Arrays.binarySearch(order, Long.MAX_VALUE - 1); if (seen < 0) seen = -seen - 1
        split(seen) { i0, i1 -> for (i in i0 until i1) { val q = order[i].toInt() * 11; from[i] = ((g[q + 1] - g[q + 5]).toInt().coerceIn(0, h - 1) / tall).toByte(); to[i] = ((g[q + 1] + g[q + 5]).toInt().coerceIn(0, h - 1) / tall).toByte() } }
        if (red.size < w * h) { red = FloatArray(w * h); green = FloatArray(w * h); blue = FloatArray(w * h); left = FloatArray(w * h) }; val re = red; val gr = green; val bl = blue; val le = left
        share(bands) { b -> val top = b * tall; val end = min(h, top + tall); if (top < end) { for (l in listOf(re, gr, bl)) java.util.Arrays.fill(l, top * w, end * w, 0f); java.util.Arrays.fill(le, top * w, end * w, 1f)
            // Nearest first, so that anything hidden costs almost nothing.
            for (s in 0 until seen) if (from[s] <= b && to[s] >= b) { val q = order[s].toInt() * 11; val mx = g[q]; val my = g[q + 1]; val ia = g[q + 2]; val ib = g[q + 3]; val id = g[q + 4]; val hi = g[q + 5]; val cr = g[q + 6]; val cg = g[q + 7]; val cb = g[q + 8]; val al = g[q + 9]
                for (y in max(top, ceil(my - hi - .5f).toInt())..min(end - 1, floor(my + hi - .5f).toInt())) { val dy = y + .5f - my; val half = ib * dy; val under = half * half - ia * (id * dy * dy - 9); if (under <= 0) continue; val root = sqrt(under)
                    val x0 = max(0, ceil(mx + (-half - root) / ia - .5f).toInt()); val x1 = min(w - 1, floor(mx + (-half + root) / ia - .5f).toInt()); if (x0 > x1) continue
                    val dx = x0 + .5f - mx; var v = ia * dx * dx + 2 * half * dx + id * dy * dy; var step = ia * (2 * dx + 1) + 2 * half; var o = y * w + x0
                    for (x in x0..x1) { val t = le[o]; if (t > .004f) { val m = al * FALL[(v * 100).toInt().coerceIn(0, 900)]; val k = t * m; re[o] += k * cr; gr[o] += k * cg; bl[o] += k * cb; le[o] = t - k }; v += step; step += 2 * ia; o++ } } }
            for (o in top * w until end * w) { val t = le[o]; out[o] = -0x1000000 or (((re[o] + t * .059f) * 255).toInt().coerceIn(0, 255) shl 16) or (((gr[o] + t * .09f) * 255).toInt().coerceIn(0, 255) shl 8) or ((bl[o] + t * .125f) * 255).toInt().coerceIn(0, 255) } } }
    }

    companion object {
        private val FALL = FloatArray(902) { exp(-it / 200f) }
        /** How a blob's colour changes with the direction it is seen from, scaled for numbers from -127 to 127. */
        private fun harmonics(x: Float, y: Float, z: Float, o: FloatArray, terms: Int) { val k = REST / 127
            o[0] = -.4886025f * y * k; o[1] = .4886025f * z * k; o[2] = -.4886025f * x * k; if (terms < 8) return
            val xx = x * x; val yy = y * y; val zz = z * z; o[3] = 1.0925484f * x * y * k; o[4] = -1.0925484f * y * z * k; o[5] = .3153916f * (2 * zz - xx - yy) * k; o[6] = -1.0925484f * x * z * k; o[7] = .5462742f * (xx - yy) * k; if (terms < 15) return
            o[8] = -.5900436f * y * (3 * xx - yy) * k; o[9] = 2.8906114f * x * y * z * k; o[10] = -.4570458f * y * (4 * zz - xx - yy) * k; o[11] = .3731763f * z * (2 * zz - 3 * xx - 3 * yy) * k; o[12] = -.4570458f * x * (4 * zz - xx - yy) * k; o[13] = 1.4453057f * z * (xx - yy) * k; o[14] = -.5900436f * x * (xx - 3 * yy) * k }
        private const val REST = 1.5f

        fun read(f: File, progress: (Double) -> Unit = {}): Splats = f.inputStream().buffered(1 shl 16).use { s ->
            val d = DataInputStream(s); val names = ArrayList<String>(); val place = ArrayList<Int>(); var size = 0; var n = 0; var inside = false; var known = false
            fun line(): String { val b = StringBuilder(); while (true) { val c = d.read(); if (c < 0 || b.length > 1000) throw Exception("It is not a splat file."); if (c == 10) return b.toString().trim(); b.append(c.toChar()) } }
            if (line() != "ply") throw Exception("It is not a splat file.")
            while (true) { val l = line().split(' '); when (l[0]) { "format" -> known = l[1] == "binary_little_endian"; "element" -> { inside = l[1] == "vertex"; if (inside) n = l[2].toInt() else if (n == 0) throw Exception("It is laid out in a way Splatter does not know.") }
                "property" -> if (inside) { names += l.last(); place += size; size += when (l[1]) { "float", "float32", "int", "uint", "int32", "uint32" -> 4; "double", "float64" -> 8; "short", "ushort", "int16", "uint16" -> 2; else -> 1 } }; "end_header" -> break } }
            fun at(k: String) = names.indexOf(k).let { if (it < 0) throw Exception("It is not a Gaussian splat.") else place[it] }
            if (!known || n <= 0) throw Exception("It holds no splats.")
            val p = intArrayOf(at("x"), at("y"), at("z")); val dc = IntArray(3) { at("f_dc_$it") }; val op = at("opacity"); val sc = IntArray(3) { at("scale_$it") }; val ro = IntArray(4) { at("rot_$it") }; val terms = when (names.count { it.startsWith("f_rest_") } / 3) { in 0..2 -> 0; in 3..7 -> 3; in 8..14 -> 8; else -> 15 }; val per = names.count { it.startsWith("f_rest_") } / 3; val rest = IntArray(terms * 3) { at("f_rest_${it % 3 * per + it / 3}") }
            val xyz = FloatArray(n * 3); val sp = FloatArray(n * 6); val al = FloatArray(n); val ba = FloatArray(n * 3); val sh = ByteArray(n * terms * 3); val row = 4096; val raw = ByteArray(row * size); val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN); var i = 0; val m = FloatArray(9)
            while (i < n) { val k = min(row, n - i); d.readFully(raw, 0, k * size)
                for (j in 0 until k) { val o = j * size; val q = i + j; for (a in 0..2) { xyz[q * 3 + a] = b.getFloat(o + p[a]); ba[q * 3 + a] = .5f + .2820948f * b.getFloat(o + dc[a]) }; al[q] = 1 / (1 + exp(-b.getFloat(o + op)))
                    var w = b.getFloat(o + ro[0]); var x = b.getFloat(o + ro[1]); var y = b.getFloat(o + ro[2]); var z = b.getFloat(o + ro[3]); val l = 1 / sqrt(w * w + x * x + y * y + z * z).coerceAtLeast(1e-9f); w *= l; x *= l; y *= l; z *= l
                    val s0 = exp(b.getFloat(o + sc[0])); val s1 = exp(b.getFloat(o + sc[1])); val s2 = exp(b.getFloat(o + sc[2]))
                    m[0] = (1 - 2 * (y * y + z * z)) * s0; m[1] = 2 * (x * y - w * z) * s1; m[2] = 2 * (x * z + w * y) * s2; m[3] = 2 * (x * y + w * z) * s0; m[4] = (1 - 2 * (x * x + z * z)) * s1; m[5] = 2 * (y * z - w * x) * s2; m[6] = 2 * (x * z - w * y) * s0; m[7] = 2 * (y * z + w * x) * s1; m[8] = (1 - 2 * (x * x + y * y)) * s2
                    var c = q * 6; for (u in 0..2) for (v in u..2) sp[c++] = m[u * 3] * m[v * 3] + m[u * 3 + 1] * m[v * 3 + 1] + m[u * 3 + 2] * m[v * 3 + 2]
                    for (t in rest.indices) sh[q * rest.size + t] = (b.getFloat(o + rest[t]) / REST * 127).roundToInt().coerceIn(-127, 127).toByte() }
                i += k; progress(i / n.toDouble()) }
            Splats(n, xyz, sp, al, ba, sh, terms) }
    }
}
