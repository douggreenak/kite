package kite.core

import kotlin.math.*

/** A pretend landscape, so the simulator has something to photograph. It is the same from every flight. */
object SimScene {
    private fun hash(x: Int, y: Int): Double { var h = x * 374761393 + y * 668265263; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xFFFF) / 65535.0 }
    private fun noise(x: Double, y: Double): Double { val i = floor(x).toInt(); val j = floor(y).toInt(); val a = (x - i).let { it * it * (3 - 2 * it) }; val b = (y - j).let { it * it * (3 - 2 * it) }
        return (hash(i, j) * (1 - a) + hash(i + 1, j) * a) * (1 - b) + (hash(i, j + 1) * (1 - a) + hash(i + 1, j + 1) * a) * b }
    private fun rgb(r: Double, g: Double, b: Double, k: Double = 1.0) = (0xFF shl 24) or ((r * k).roundToInt().coerceIn(0, 255) shl 16) or ((g * k).roundToInt().coerceIn(0, 255) shl 8) or (b * k).roundToInt().coerceIn(0, 255)

    /** The colour in one direction from [at], in metres east, north and up. */
    private fun colour(dx: Double, dy: Double, dz: Double, at: Vec2, height: Double): Int {
        val round = atan2(dx, dy); val hill = 0.02 + 0.07 * noise(round * 4 + 40, 3.0) + 0.03 * noise(round * 13 + 90, 7.0)
        val flat = hypot(dx, dy)
        if (dz > hill * flat) { val up = dz / sqrt(flat * flat + dz * dz); val c = (noise(dx / (dz + 0.15) * 1.3, dy / (dz + 0.15) * 1.3) + 0.5 * noise(dx / (dz + 0.15) * 3.7, dy / (dz + 0.15) * 3.7) - 0.7).coerceIn(0.0, 0.8); return rgb(150 - 95 * up + 130 * c, 190 - 75 * up + 90 * c, 225 - 40 * up + 40 * c) }
        if (dz > -0.012 * flat) { val t = noise(round * 60, dz / flat * 300); return rgb(70.0 + 35 * t, 95.0 + 35 * t, 100.0 + 30 * t) }
        val d = max(1.0, height) / -dz; val x = at.e + dx * d; val y = at.n + dy * d; val far = d * flat
        // Fields with hedges, a road each way and a few houses.
        val fx = floor(x / 42).toInt(); val fy = floor(y / 34).toInt(); val ex = x - fx * 42; val ey = y - fy * 34; val kind = hash(fx, fy)
        val fine = if (far < 250) noise(x * 1.7, y * 1.7) else 0.5; val rough = noise(x / 6, y / 6); val k = 0.72 + 0.3 * fine + 0.2 * rough
        val hx = ex - 14 - 10 * hash(fx, fy + 77); val hy = ey - 12 - 8 * hash(fx + 77, fy); val house = kind > 0.55 && abs(hx) < 5.5 && abs(hy) < 4
        val c = when {
            abs(x - 6 * sin(y / 60) - 20) < 3.2 || abs(y + 25) < 2.6 -> rgb(128.0, 126.0, 122.0, 0.85 + 0.2 * fine)
            house -> if (hy > 0) rgb(172.0, 84.0, 66.0, 0.9 + 0.15 * fine) else rgb(128.0, 58.0, 48.0, 0.9 + 0.15 * fine)
            ex < 1.6 || ey < 1.6 -> rgb(48.0, 78.0, 40.0, k)
            noise(x / 5 + 200, y / 5) > 0.76 -> rgb(42.0, 72.0, 36.0, k)
            kind < 0.3 -> rgb(150.0, 138.0, 82.0, k * (0.94 + 0.12 * (floor(y / 1.4).toInt() and 1)))
            kind < 0.6 -> rgb(98.0, 126.0, 66.0, k)
            else -> rgb(118.0, 142.0, 78.0, k)
        }
        val haze = (1 - exp(-far / 1500)).coerceIn(0.0, 0.85); fun mix(s: Int, air: Double): Double { return (c shr s and 255) * (1 - haze) + air * haze }
        return rgb(mix(16, 150.0), mix(8, 175.0), mix(0, 190.0))
    }

    /** A photo with the Mini 2's lens. */
    fun photo(width: Int, height: Int, yaw: Double, pitch: Double, at: Vec2, up: Double, bright: Double = 1.0): Pixels {
        val y = yaw * PI / 180; val q = pitch * PI / 180; val f = 24 / 43.267 * hypot(width.toDouble(), height.toDouble()); val out = IntArray(width * height)
        for (j in 0 until height) for (i in 0 until width) { val a = (i + 0.5 - width / 2.0) / f; val b = (height / 2.0 - j - 0.5) / f; val fwd = cos(q) - b * sin(q); val dz = sin(q) + b * cos(q)
            var c = colour(sin(y) * fwd + cos(y) * a, cos(y) * fwd - sin(y) * a, dz, at, up); if (bright != 1.0) c = rgb((c shr 16 and 255).toDouble(), (c shr 8 and 255).toDouble(), (c and 255).toDouble(), bright); out[j * width + i] = c }
        return Pixels(width, height, out)
    }
    /** What a joined panorama should look like: [wide] degrees across, with [yaw] in the middle. */
    fun around(width: Int, height: Int, yaw: Double, wide: Double, top: Double, bottom: Double, at: Vec2, up: Double): Pixels { val out = IntArray(width * height)
        for (j in 0 until height) { val e = (top - (j + 0.5) / height * (top - bottom)) * PI / 180; for (i in 0 until width) { val r = (yaw + ((i + 0.5) / width - 0.5) * wide) * PI / 180; out[j * width + i] = colour(sin(r) * cos(e), cos(r) * cos(e), sin(e), at, up) } }; return Pixels(width, height, out) }
}
