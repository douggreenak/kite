package kite.core

import kotlin.math.*

/** A picture as 0xAARRGGBB numbers, row by row. */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/** Where the camera pointed for one photo, in degrees, and its size. */
class PanoPhoto(val yaw: Double, val pitch: Double, val roll: Double, val width: Int, val height: Int, val focal35: Double)

/** Opens photo [index], made smaller so it is about [width] across. */
fun interface PhotoLoader { fun load(index: Int, width: Int): Pixels? }

class Joined(val picture: Pixels?, val sphere: Boolean, val problem: String?)

/**
 * Joins photos taken from one spot. DJI saves where the camera pointed to within a degree or two, so this only has to
 * nudge each photo until its neighbours line up, even out the brightness, and blend the edges.
 */
class PanoramaJoin(private val photos: List<PanoPhoto>, private val loader: PhotoLoader, private val progress: PartDone) {
    private class Grey(val w: Int, val h: Int, val v: ByteArray) {
        operator fun get(x: Int, y: Int) = v[y * w + x].toInt() and 255
        fun at(x: Double, y: Double): Double { val i = floor(x).toInt(); val j = floor(y).toInt(); if (i < 0 || j < 0 || i >= w - 1 || j >= h - 1) return -1.0
            val a = x - i; val b = y - j; return (this[i, j] * (1 - a) + this[i + 1, j] * a) * (1 - b) + (this[i, j + 1] * (1 - a) + this[i + 1, j + 1] * a) * b }
        fun half() = Grey(w / 4, h / 4, ByteArray((w / 4) * (h / 4)) { k -> val x = k % (w / 4) * 4; val y = k / (w / 4) * 4; var s = 0; for (j in 0..3) for (i in 0..3) s += this[x + i, y + j]; (s / 16).toByte() })
    }
    /** The same spot seen in two photos: where it is in each, as a fraction of the focal length, and how bright. */
    private class Match(val a: Int, val b: Int, val ax: Double, val ay: Double, val bx: Double, val by: Double, val la: Double, val lb: Double)

    private val n = photos.size
    /** Rows are right, up and forward in east, north, up. */
    private val turn = Array(n) { base(photos[it]) }
    private val start = Array(n) { turn[it].copyOf() }
    /** Focal length as a fraction of the photo's width. */
    private var focal = photos.firstOrNull()?.let { val d = hypot(it.width.toDouble(), it.height.toDouble()); it.focal35 / 43.267 * d / it.width } ?: 1.0

    /** [maxWidth] is how wide a full circle may be. A narrower panorama gets the same detail in fewer pixels. */
    fun run(maxWidth: Int): Joined {
        if (n < 2) return Joined(null, false, "Choose at least 2 photos from one panorama.")
        if (photos.any { it.width != photos[0].width || it.height != photos[0].height }) return Joined(null, false, "These photos are not all the same shape, so they are not from one panorama.")
        val fine = ArrayList<Grey>(n)
        for (i in 0 until n) { fine += grey(loader.load(i, 800) ?: return Joined(null, false, "Photo ${i + 1} could not be opened.")); progress.at(0.25 * (i + 1) / n) }
        val small = fine.map { it.half() }; val pairs = pairs()
        if (pairs.isEmpty()) return Joined(null, false, "These photos do not overlap, so they are not from one panorama.")
        // First find big errors in small pictures, then settle the last fraction of a degree.
        var m = pairs.flatMap { (a, b) -> matches(a, b, small, 7, 12, 0.72) }; solve(m, false)
        m = pairs.flatMap { (a, b) -> matches(a, b, fine, 10, 6, 0.8) }; solve(m, true)
        m = pairs.flatMap { (a, b) -> matches(a, b, fine, 10, 3, 0.85) }; val left = solve(m, true)
        progress.at(0.4)
        // A panorama has every photo tied to the rest. Without that it is a set of unrelated photos.
        val seen = HashSet<Int>().apply { add(0) }; var grew = true; while (grew) { grew = false; for (x in left) if ((x.a in seen) != (x.b in seen)) { seen += x.a; seen += x.b; grew = true } }
        if (left.size < 6 || seen.size < n * 0.5) return Joined(null, false, "These photos do not fit together. Choose the photos of one panorama only.")
        return draw(maxWidth, gains(left))
    }

    private fun base(p: PanoPhoto): DoubleArray { val y = p.yaw * PI / 180; val q = p.pitch * PI / 180; val o = p.roll * PI / 180
        val f = doubleArrayOf(sin(y) * cos(q), cos(y) * cos(q), sin(q)); val r = doubleArrayOf(cos(y), -sin(y), 0.0); val u = cross(r, f)
        return DoubleArray(9) { k -> val c = k % 3; when (k / 3) { 0 -> r[c] * cos(o) - u[c] * sin(o); 1 -> r[c] * sin(o) + u[c] * cos(o); else -> f[c] } } }
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun ahead(i: Int) = doubleArrayOf(turn[i][6], turn[i][7], turn[i][8])
    /** The direction in the world of a point in a photo. x goes right and y goes up, both in photo widths. */
    private fun ray(i: Int, x: Double, y: Double, f: Double = focal): DoubleArray { val a = x / f; val b = y / f; val l = sqrt(a * a + b * b + 1); val t = turn[i]; return DoubleArray(3) { (t[it] * a + t[3 + it] * b + t[6 + it]) / l } }

    private fun grey(p: Pixels) = Grey(p.width, p.height, ByteArray(p.argb.size) { val c = p.argb[it]; (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte() })

    private fun pairs(): List<Pair<Int, Int>> { val wide = 2 * atan(0.5 * hypot(1.0, photos[0].height.toDouble() / photos[0].width) / focal)
        return (0 until n).flatMap { a -> (a + 1 until n).filter { b -> acos(dot(ahead(a), ahead(b)).coerceIn(-1.0, 1.0)) < wide * 0.8 }.map { a to it } } }

    /** Finds small squares of photo [a] in photo [b], looking up to [reach] pixels from where they should be. */
    private fun matches(a: Int, b: Int, all: List<Grey>, r: Int, reach: Int, need: Double): List<Match> {
        val p = all[a]; val q = all[b]; val w = p.w; val h = p.h; val size = (2 * r + 1) * (2 * r + 1)
        class Spot(val x: Int, val y: Int, val busy: Double)
        fun project(x: Double, y: Double): Pair<Double, Double>? { val d = ray(a, (x + 0.5 - w / 2.0) / w, (h / 2.0 - y - 0.5) / w); val t = turn[b]; val z = t[6] * d[0] + t[7] * d[1] + t[8] * d[2]; if (z < 0.2) return null
            return (t[0] * d[0] + t[1] * d[1] + t[2] * d[2]) / z * focal * w + w / 2.0 - 0.5 to h / 2.0 - 0.5 - (t[3] * d[0] + t[4] * d[1] + t[5] * d[2]) / z * focal * w }
        val spots = ArrayList<Spot>()
        for (gy in 0 until 14) for (gx in 0 until 18) { val x = r + 1 + gx * (w - 2 * r - 3) / 17; val y = r + 1 + gy * (h - 2 * r - 3) / 13; val at = project(x.toDouble(), y.toDouble()) ?: continue
            if (at.first < r + 2 || at.second < r + 2 || at.first > w - r - 3 || at.second > h - r - 3) continue
            var s = 0.0; var ss = 0.0; var k = 0; for (j in -r..r step 2) for (i in -r..r step 2) { val v = p[x + i, y + j]; s += v; ss += v * v; k++ }
            spots += Spot(x, y, ss / k - (s / k) * (s / k)) }
        val out = ArrayList<Match>(); val pa = DoubleArray(size); val bx = DoubleArray(size); val by = DoubleArray(size)
        for (s in spots.filter { it.busy > 20 }.sortedByDescending { it.busy }.take(18)) {
            var sum = 0.0; var k = 0; var ok = true
            for (j in -r..r) for (i in -r..r) { val v = p[s.x + i, s.y + j].toDouble(); pa[k] = v; sum += v; val t = project((s.x + i).toDouble(), (s.y + j).toDouble()); if (t == null) ok = false else { bx[k] = t.first; by[k] = t.second }; k++ }
            if (!ok) continue
            val mean = sum / size; var va = 0.0; for (i in 0 until size) { pa[i] -= mean; va += pa[i] * pa[i] }
            var light = 0.0
            fun score(dx: Double, dy: Double, close: Boolean): Double { var sb = 0.0; var sbb = 0.0; var sab = 0.0
                for (i in 0 until size) { val x = bx[i] + dx; val y = by[i] + dy; val v = if (close) q.at(x, y) else { val c = (x + 0.5).toInt(); val e = (y + 0.5).toInt(); if (x < 0 || y < 0 || c >= w || e >= h) -1.0 else q[c, e].toDouble() }; if (v < 0) return -1.0; sb += v; sbb += v * v; sab += v * pa[i] }
                val vb = sbb - sb * sb / size; light = sb / size; return if (vb < 1) -1.0 else sab / sqrt(va * vb) }
            var best = -1.0; var ox = 0; var oy = 0
            for (dy in -reach..reach) for (dx in -reach..reach) { val c = score(dx.toDouble(), dy.toDouble(), false); if (c > best) { best = c; ox = dx; oy = dy } }
            // A best place on the edge of the search is usually not the real one.
            if (best < need - 0.05 || abs(ox) == reach || abs(oy) == reach) continue
            val c = score(ox.toDouble(), oy.toDouble(), true); if (c < need) continue; val lb = light
            fun peak(l: Double, r: Double) = if (l < -0.5 || r < -0.5) 0.0 else { val d = l - 2 * c + r; if (d > -1e-9) 0.0 else (0.5 * (l - r) / d).coerceIn(-0.6, 0.6) }
            val fx = ox + peak(score(ox - 1.0, oy.toDouble(), true), score(ox + 1.0, oy.toDouble(), true)); val fy = oy + peak(score(ox.toDouble(), oy - 1.0, true), score(ox.toDouble(), oy + 1.0, true))
            val mid = size / 2
            out += Match(a, b, (s.x + 0.5 - w / 2.0) / w, (h / 2.0 - s.y - 0.5) / w, (bx[mid] + fx + 0.5 - w / 2.0) / w, (h / 2.0 - 0.5 - by[mid] - fy) / w, mean, lb)
        }
        return out
    }

    /** Turns every photo a little so that matching spots point the same way. Returns the matches that agree. */
    private fun solve(all: List<Match>, zoom: Boolean): List<Match> {
        var use = all; val size = 3 * n + 1
        repeat(8) { step ->
            val h = Array(size) { DoubleArray(size) }; val g = DoubleArray(size)
            for (m in use) {
                val a = ray(m.a, m.ax, m.ay); val b = ray(m.b, m.bx, m.by); val e = 1e-4; val a2 = ray(m.a, m.ax, m.ay, focal * (1 + e)); val b2 = ray(m.b, m.bx, m.by, focal * (1 + e))
                val r = DoubleArray(3) { a[it] - b[it] }; val far = sqrt(dot(r, r)); val w = 1 / max(1.0, far / 0.003)
                for (c in 0..2) { // One row for each of x, y and z.
                    val i1 = (c + 1) % 3; val i2 = (c + 2) % 3
                    val at = intArrayOf(3 * m.a + i1, 3 * m.a + i2, 3 * m.b + i1, 3 * m.b + i2, 3 * n); val v = doubleArrayOf(a[i2], -a[i1], -b[i2], b[i1], ((a2[c] - a[c]) - (b2[c] - b[c])) / e)
                    for (x in 0..4) { g[at[x]] -= w * v[x] * r[c]; for (y in 0..4) h[at[x]][at[y]] += w * v[x] * v[y] } } }
            // DJI's own reading keeps the horizon level and holds photos of plain sky in place.
            for (i in 0 until n) { val w = drift(i); for (c in 0..2) { h[3 * i + c][3 * i + c] += 0.02; g[3 * i + c] -= 0.02 * w[c] } }
            h[3 * n][3 * n] += if (zoom) 5.0 else 1e9
            val d = cholesky(h, g) ?: return use
            for (i in 0 until n) spin(i, doubleArrayOf(d[3 * i], d[3 * i + 1], d[3 * i + 2])); if (zoom) focal *= 1 + d[3 * n].coerceIn(-0.03, 0.03)
            if (step == 3 || step == 5) { val f = all.map { val a = ray(it.a, it.ax, it.ay); val b = ray(it.b, it.bx, it.by); sqrt((0..2).sumOf { c -> (a[c] - b[c]).pow(2) }) }; val mid = f.sorted().getOrElse(f.size / 2) { 0.0 }; use = all.filterIndexed { i, _ -> f[i] <= max(0.002, 3 * mid) } }
        }
        return use
    }
    /** How far a photo has been turned from DJI's reading, as a small rotation. */
    private fun drift(i: Int): DoubleArray { val s = start[i]; val t = turn[i]; val o = DoubleArray(3); for (k in 0..2) { val c = cross(doubleArrayOf(s[3 * k], s[3 * k + 1], s[3 * k + 2]), doubleArrayOf(t[3 * k], t[3 * k + 1], t[3 * k + 2])); for (j in 0..2) o[j] += c[j] / 2 }; return o }
    private fun spin(i: Int, w: DoubleArray) { val a = sqrt(dot(w, w)); if (a < 1e-12) return; val k = doubleArrayOf(w[0] / a, w[1] / a, w[2] / a); val t = turn[i]
        for (r in 0..2) { val v = doubleArrayOf(t[3 * r], t[3 * r + 1], t[3 * r + 2]); val c = cross(k, v); val d = dot(k, v); for (j in 0..2) t[3 * r + j] = v[j] * cos(a) + c[j] * sin(a) + k[j] * d * (1 - cos(a)) } }

    private fun cholesky(h: Array<DoubleArray>, g: DoubleArray): DoubleArray? { val m = g.size; val l = Array(m) { DoubleArray(m) }
        for (i in 0 until m) for (j in 0..i) { var s = h[i][j]; for (k in 0 until j) s -= l[i][k] * l[j][k]; if (i == j) { if (s <= 1e-12) return null; l[i][i] = sqrt(s) } else l[i][j] = s / l[j][j] }
        val y = DoubleArray(m); for (i in 0 until m) { var s = g[i]; for (k in 0 until i) s -= l[i][k] * y[k]; y[i] = s / l[i][i] }
        for (i in m - 1 downTo 0) { var s = y[i]; for (k in i + 1 until m) s -= l[k][i] * y[k]; y[i] = s / l[i][i] }; return y }

    /** How much to brighten each photo so that shared spots look the same. */
    private fun gains(m: List<Match>): DoubleArray { val h = Array(n) { DoubleArray(n) }; val g = DoubleArray(n)
        for (x in m) if (x.la > 8 && x.lb > 8 && x.la < 245 && x.lb < 245) { val d = ln(x.lb / x.la); h[x.a][x.a] += 1.0; h[x.b][x.b] += 1.0; h[x.a][x.b] -= 1.0; h[x.b][x.a] -= 1.0; g[x.a] += d; g[x.b] -= d }
        for (i in 0 until n) h[i][i] += 0.3
        return cholesky(h, g)?.let { s -> DoubleArray(n) { exp(s[it].coerceIn(-0.7, 0.7)) } } ?: DoubleArray(n) { 1.0 } }

    private fun draw(maxWidth: Int, gain: DoubleArray): Joined {
        val yaws = (0 until n).filter { abs(turn[it][8]) < 0.95 }.map { atan2(turn[it][6], turn[it][7]) }.sorted()
        val gap = yaws.indices.maxByOrNull { (if (it + 1 < yaws.size) yaws[it + 1] else yaws[0] + 2 * PI) - yaws[it] } ?: 0
        val empty = if (yaws.isEmpty()) 0.0 else (if (gap + 1 < yaws.size) yaws[gap + 1] else yaws[0] + 2 * PI) - yaws[gap]
        val across = 2 * atan(0.5 / focal); val sphere = yaws.size >= 5 && empty < across * 1.02
        val tall = atan(0.5 * photos[0].height / photos[0].width / focal)
        val scale = min(maxWidth / (2 * PI), focal * photos[0].width)
        // The middle of the picture is the middle of what was photographed. A sphere starts where the drone was facing.
        val first = if (sphere) atan2(turn[0][6], turn[0][7]) else yaws[(gap + 1) % yaws.size]; val wide = if (sphere) 2 * PI else min(2 * PI, 2 * PI - empty + 2.4 * across)
        val centre = if (sphere) first else first + (2 * PI - empty) / 2
        val top = if (sphere) PI / 2 else min(PI / 2, (0 until n).maxOf { asin(turn[it][8].coerceIn(-1.0, 1.0)) } + tall * 1.1); val bottom = if (sphere) -PI / 2 else max(-PI / 2, (0 until n).minOf { asin(turn[it][8].coerceIn(-1.0, 1.0)) } - tall * 1.1)
        val cell = 8; val w = ((wide * scale).toInt() / cell).coerceAtLeast(4) * cell; val h = if (sphere) w / 2 / cell * cell else (((top - bottom) * scale).toInt() / cell).coerceAtLeast(4) * cell
        val sx = DoubleArray(w) { sin(centre + ((it + 0.5) / w - 0.5) * wide) }; val cx = DoubleArray(w) { cos(centre + ((it + 0.5) / w - 0.5) * wide) }
        fun row(y: Double) = top - (y + 0.5) / h * (top - bottom)
        // Colour comes from all photos, softly mixed. Fine detail comes from just the best one, so nothing is doubled.
        val gw = w / cell + 1; val gh = h / cell + 1; val soft = FloatArray(gw * gh * 3); val weight = FloatArray(gw * gh)
        val out = IntArray(w * h); val best = ByteArray(w * h)
        val nodeX = DoubleArray(gw) { centre + ((it * cell + 0.0) / w - 0.5) * wide }
        for (i in 0 until n) {
            val p = loader.load(i, (scale / focal).roundToInt().coerceAtMost(photos[i].width)) ?: return Joined(null, false, "Photo ${i + 1} could not be opened.")
            val pw = p.width; val ph = p.height; val f = focal * pw; val t = turn[i]; val k = (gain[i] * 256).roundToInt(); val aspect = ph.toDouble() / pw
            val bs = max(4, pw / 60); val lw = (pw + bs - 1) / bs; val lh = (ph + bs - 1) / bs; val low = FloatArray(lw * lh * 3); val count = IntArray(lw * lh)
            for (y in 0 until ph) for (x in 0 until pw) { val c = p.argb[y * pw + x]; val o = y / bs * lw + x / bs; low[3 * o] += (c shr 16 and 255).toFloat(); low[3 * o + 1] += (c shr 8 and 255).toFloat(); low[3 * o + 2] += (c and 255).toFloat(); count[o]++ }
            for (o in count.indices) for (c in 0..2) low[3 * o + c] = low[3 * o + c] / count[o] * gain[i].toFloat()
            val rgb = FloatArray(3)
            fun blurred(x: Double, y: Double) { val u = ((x + 0.5) / bs - 0.5).coerceIn(0.0, lw - 1.0); val v = ((y + 0.5) / bs - 0.5).coerceIn(0.0, lh - 1.0); val a = min(u.toInt(), max(0, lw - 2)); val b = min(v.toInt(), max(0, lh - 2)); val fu = (u - a).toFloat(); val fv = (v - b).toFloat(); val a1 = min(a + 1, lw - 1); val b1 = min(b + 1, lh - 1)
                for (c in 0..2) rgb[c] = (low[3 * (b * lw + a) + c] * (1 - fu) + low[3 * (b * lw + a1) + c] * fu) * (1 - fv) + (low[3 * (b1 * lw + a) + c] * (1 - fu) + low[3 * (b1 * lw + a1) + c] * fu) * fv }
            val near = cos(atan(0.5 * hypot(1.0, aspect) / focal) + 0.02)
            for (gy in 0 until gh) { val e = top - (gy * cell).toDouble() / h * (top - bottom); val ce = cos(e); val z = sin(e)
                for (gx in 0 until gw) { val dx = sin(nodeX[gx]) * ce; val dy = cos(nodeX[gx]) * ce; val a = t[6] * dx + t[7] * dy + t[8] * z; if (a < near) continue
                    val x = (t[0] * dx + t[1] * dy + t[2] * z) / a * f + pw / 2.0 - 0.5; val y = ph / 2.0 - 0.5 - (t[3] * dx + t[4] * dy + t[5] * z) / a * f
                    // A little outside still counts, so the colour is known right up to the edge.
                    val m = min(1 - abs(2 * (x + 0.5) / pw - 1), 1 - abs(2 * (y + 0.5) / ph - 1)); if (m < -0.05) continue
                    val q = (max(m, 0.0) + 0.004).toFloat().let { it * it }; blurred(x, y); val o = gy * gw + gx; weight[o] += q; for (c in 0..2) soft[3 * o + c] += rgb[c] * q } }
            for (oy in 0 until h) { val e = row(oy.toDouble()); val ce = cos(e); val z = sin(e); val a0 = t[8] * z; val x0 = t[2] * z; val y0 = t[5] * z; var ox = 0
                while (ox < w) { val dx = sx[ox] * ce; val dy = cx[ox] * ce; val a = t[6] * dx + t[7] * dy + a0
                    if (a < near) { ox += if (near - a > 0.12) 12 else 1; continue }
                    val x = (t[0] * dx + t[1] * dy + x0) / a * f + pw / 2.0 - 0.5; val y = ph / 2.0 - 0.5 - (t[3] * dx + t[4] * dy + y0) / a * f
                    if (x >= 0 && y >= 0 && x < pw - 1 && y < ph - 1) {
                        val m = 1 + (254 * min(1 - abs(2 * (x + 0.5) / pw - 1), 1 - abs(2 * (y + 0.5) / ph - 1))).toInt().coerceIn(0, 254); val o = oy * w + ox
                        if (m > (best[o].toInt() and 255)) { best[o] = m.toByte(); blurred(x, y)
                            val xi = x.toInt(); val yi = y.toInt(); val fx = ((x - xi) * 256).toInt(); val fy = ((y - yi) * 256).toInt(); val o2 = yi * pw + xi; val c00 = p.argb[o2]; val c10 = p.argb[o2 + 1]; val c01 = p.argb[o2 + pw]; val c11 = p.argb[o2 + pw + 1]
                            fun ch(s: Int): Int { val v = ((c00 shr s and 255) * (256 - fx) + (c10 shr s and 255) * fx) * (256 - fy) + ((c01 shr s and 255) * (256 - fx) + (c11 shr s and 255) * fx) * fy; return ((v shr 8) * k shr 16) }
                            // The difference from the soft colour, which can be negative, in ten bits each.
                            fun d(s: Int, c: Int) = (ch(s) - rgb[c].roundToInt() + 512).coerceIn(0, 1023)
                            out[o] = (d(16, 0) shl 20) or (d(8, 1) shl 10) or d(0, 2) } }
                    ox++ } }
            progress.at(0.4 + 0.5 * (i + 1) / n)
        }
        // The bits no photo reached: carry the nearest colour in the column on, fading to one even colour.
        if (sphere) fill(soft, weight, gw, gh)
        for (oy in 0 until h) { val gy = oy / cell; val v = (oy % cell + 0.5f) / cell
            for (ox in 0 until w) { val o = oy * w + ox; val some = best[o].toInt() != 0; if (!some && !sphere) { out[o] = 0; continue }
                val gx = ox / cell; val u = (ox % cell + 0.5f) / cell; val a = gy * gw + gx; val w0 = weight[a] * (1 - u) * (1 - v); val w1 = weight[a + 1] * u * (1 - v); val w2 = weight[a + gw] * (1 - u) * v; val w3 = weight[a + gw + 1] * u * v; val s = w0 + w1 + w2 + w3
                if (s <= 0f) { out[o] = 0xFF shl 24; continue }
                val k0 = (1 - u) * (1 - v) / s; val k1 = u * (1 - v) / s; val k2 = (1 - u) * v / s; val k3 = u * v / s; val d = if (some) out[o] else (512 shl 20) or (512 shl 10) or 512
                fun ch(c: Int, sh: Int) = (soft[3 * a + c] * k0 + soft[3 * (a + 1) + c] * k1 + soft[3 * (a + gw) + c] * k2 + soft[3 * (a + gw + 1) + c] * k3 + ((d shr sh and 1023) - 512)).roundToInt().coerceIn(0, 255)
                out[o] = (0xFF shl 24) or (ch(0, 20) shl 16) or (ch(1, 10) shl 8) or ch(2, 0) } }
        progress.at(0.97)
        if (sphere) return Joined(Pixels(w, h, out), true, null)
        val (l, u, r, d) = crop(best, w, h); val nw = r - l; val nh = d - u; if (nw < 64 || nh < 64) return Joined(null, false, "These photos leave gaps, so they do not make one picture.")
        return Joined(Pixels(nw, nh, IntArray(nw * nh) { out[(it / nw + u) * w + it % nw + l] }), false, null)
    }

    private fun fill(soft: FloatArray, weight: FloatArray, gw: Int, gh: Int) {
        for (up in listOf(true, false)) { val rows = if (up) (0 until gh) else (gh - 1 downTo 0)
            val edge = IntArray(gw) { x -> rows.firstOrNull { weight[it * gw + x] > 0.0001f } ?: -1 }; val mean = FloatArray(3); var k = 0
            for (x in 0 until gw) if (edge[x] >= 0) { k++; val o = edge[x] * gw + x; for (c in 0..2) mean[c] += soft[3 * o + c] / weight[o] }
            if (k < gw / 2) continue; for (c in 0..2) mean[c] /= k.toFloat()
            // Running totals along the edge, three times round, so any stretch of it can be averaged at once. Further away it is averaged over more, which leaves no streaks.
            val run = DoubleArray((3 * gw + 1) * 3); for (x in 0 until 3 * gw) { val e = edge[x % gw]; val o = e * gw + x % gw; for (c in 0..2) run[3 * (x + 1) + c] = run[3 * x + c] + if (e < 0) mean[c].toDouble() else (soft[3 * o + c] / weight[o]).toDouble() }
            for (x in 0 until gw) { val e = edge[x]; if (e < 0) continue; val far = if (up) e else gh - 1 - e
                for (y in rows) { if (y == e) break; val away = abs(y - e); val t = (away.toFloat() / far).coerceIn(0f, 1f); val r = min(gw / 2 - 1, away * 2); val q = y * gw + x; weight[q] = 1f
                    for (c in 0..2) soft[3 * q + c] = ((run[3 * (gw + x + r + 1) + c] - run[3 * (gw + x - r) + c]) / (2 * r + 1)).toFloat() * (1 - t) + mean[c] * t } } }
    }

    /** The biggest simple rectangle without holes: keep cutting whichever side is worst. */
    private fun crop(best: ByteArray, w: Int, h: Int): List<Int> { val s = 4; val cw = w / s; val ch = h / s; val sum = IntArray((cw + 1) * (ch + 1))
        for (y in 0 until ch) for (x in 0 until cw) sum[(y + 1) * (cw + 1) + x + 1] = (if (best[y * s * w + x * s].toInt() == 0) 1 else 0) + sum[y * (cw + 1) + x + 1] + sum[(y + 1) * (cw + 1) + x] - sum[y * (cw + 1) + x]
        fun holes(l: Int, u: Int, r: Int, d: Int) = sum[d * (cw + 1) + r] - sum[u * (cw + 1) + r] - sum[d * (cw + 1) + l] + sum[u * (cw + 1) + l]
        var l = 0; var u = 0; var r = cw; var d = ch
        while (r - l > 2 && d - u > 2 && holes(l, u, r, d) > 0) { val a = holes(l, u, l + 1, d) / (d - u).toDouble(); val b = holes(r - 1, u, r, d) / (d - u).toDouble(); val c = holes(l, u, r, u + 1) / (r - l).toDouble(); val e = holes(l, d - 1, r, d) / (r - l).toDouble()
            when (maxOf(a, b, c, e)) { a -> l++; b -> r--; c -> u++; else -> d-- } }
        return if (holes(l, u, r, d) > 0) listOf(0, 0, 0, 0) else listOf((l + 1) * s, (u + 1) * s, (r - 1) * s, (d - 1) * s) }
}

/** What DJI writes inside each photo. */
object PhotoTags {
    /** Reads the camera's direction from a photo's first bytes. Null when it is not a DJI photo that says where it pointed. */
    fun read(head: ByteArray): PanoPhoto? {
        val s = CharArray(min(head.size, 200_000)) { (head[it].toInt() and 255).toChar() }.concatToString()
        fun tag(k: String): Double? { val i = s.indexOf("drone-dji:$k"); if (i < 0) return null; return Regex("[-+]?\\d+(\\.\\d+)?").find(s.substring(i + 10 + k.length, min(s.length, i + 40 + k.length)))?.value?.toDoubleOrNull() }
        val yaw = tag("GimbalYawDegree") ?: return null; val pitch = tag("GimbalPitchDegree") ?: return null; val (w, h) = size(head) ?: return null
        return PanoPhoto(yaw, pitch, tag("GimbalRollDegree")?.takeIf { abs(it) < 20 } ?: 0.0, w, h, focal(head) ?: 24.0)
    }
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private inline fun segments(b: ByteArray, f: (Int, Int, Int) -> Boolean) { var i = 2; while (i + 4 < b.size && u(b, i) == 255) { val m = u(b, i + 1); val l = u(b, i + 2) * 256 + u(b, i + 3); if (f(m, i + 4, l - 2) || m == 0xDA) return; i += 2 + l } }
    fun size(b: ByteArray): Pair<Int, Int>? { var r: Pair<Int, Int>? = null; segments(b) { m, i, _ -> if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC && i + 5 < b.size) { r = u(b, i + 3) * 256 + u(b, i + 4) to u(b, i + 1) * 256 + u(b, i + 2); true } else false }; return r }
    /** The lens, as its 35 mm equivalent, from the photo's EXIF block. */
    private fun focal(b: ByteArray): Double? { var r: Double? = null
        try { segments(b) { m, at, _ -> if (m == 0xE1 && u(b, at) == 'E'.code && u(b, at + 1) == 'x'.code) { val t = at + 6; val little = u(b, t) == 'I'.code
            fun n(i: Int, k: Int): Int { var v = 0; for (j in 0 until k) v = v or (u(b, i + j) shl 8 * (if (little) j else k - 1 - j)); return v }
            fun find(d: Int, tag: Int): Int? { val c = n(t + d, 2); for (e in 0 until c) { val q = t + d + 2 + 12 * e; if (n(q, 2) == tag) return if (n(q + 2, 2) == 3) n(q + 8, 2) else n(q + 8, 4) }; return null }
            r = find(n(t + 4, 4), 0x8769)?.let { find(it, 0xA405) }?.toDouble()?.takeIf { it in 8.0..200.0 }; true } else false } } catch (e: IndexOutOfBoundsException) { }
        return r }

    private fun xmp(jpeg: ByteArray, space: String, fields: String): ByteArray {
        val t = "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description rdf:about=\"\" $space $fields/></rdf:RDF></x:xmpmeta>".encodeToByteArray()
        val l = t.size + 2; return jpeg.copyOfRange(0, 2) + byteArrayOf(-1, 0xE1.toByte(), (l shr 8).toByte(), l.toByte()) + t + jpeg.copyOfRange(2, jpeg.size)
    }
    /** Marks a full sphere so that photo apps let people look around inside it. */
    fun asSphere(jpeg: ByteArray, width: Int, height: Int) = xmp(jpeg, "xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\"", "GPano:UsePanoramaViewer=\"True\" GPano:ProjectionType=\"equirectangular\" GPano:FullPanoWidthPixels=\"$width\" GPano:FullPanoHeightPixels=\"$height\" GPano:CroppedAreaImageWidthPixels=\"$width\" GPano:CroppedAreaImageHeightPixels=\"$height\" GPano:CroppedAreaLeftPixels=\"0\" GPano:CroppedAreaTopPixels=\"0\"")
    /** What a DJI photo says about its direction. The simulator uses it. */
    fun aimed(jpeg: ByteArray, yaw: Double, pitch: Double) = xmp(jpeg, "xmlns:drone-dji=\"http://www.dji.com/drone-dji/1.0/\"", "drone-dji:GimbalYawDegree=\"$yaw\" drone-dji:GimbalPitchDegree=\"$pitch\" drone-dji:GimbalRollDegree=\"0.0\"")
}

/** How many pixels there are at each brightness, from black to white. The tallest bar is 1. */
fun histogram(p: IntArray, bars: Int = 48): FloatArray { val n = IntArray(bars)
    for (c in p) n[(((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8) * bars / 256]++
    val top = n.max().coerceAtLeast(1); return FloatArray(bars) { n[it].toFloat() / top } }

/** Red stripes over the parts of a picture that are too bright to hold any detail, and clear everywhere else. */
fun glare(p: IntArray, width: Int): IntArray = IntArray(p.size) { i -> val c = p[i]; if (c shr 16 and 255 >= 250 && c shr 8 and 255 >= 250 && c and 255 >= 250 && (i % width + i / width) / 2 % 2 == 0) 0xFFFF3B3B.toInt() else 0 }
