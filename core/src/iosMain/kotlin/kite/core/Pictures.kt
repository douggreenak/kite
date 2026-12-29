@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package kite.core

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/* Pictures cross between Swift and Kotlin as NSData, four bytes a pixel: blue, green, red and an unused one. Swift can only read Kotlin's own arrays one number at a time. */

private fun IntArray.data(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = (size * 4).toULong()) }
private fun ByteArray.data(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
private fun NSData.ints(): IntArray { val a = IntArray((length / 4uL).toInt()); if (a.isNotEmpty()) a.usePinned { memcpy(it.addressOf(0), bytes, (a.size * 4).toULong()) }; return a }
private fun NSData.byteArray(): ByteArray { val a = ByteArray(length.toInt()); if (a.isNotEmpty()) a.usePinned { memcpy(it.addressOf(0), bytes, length) }; return a }

fun pictureData(p: Pixels): NSData = p.argb.data()
/** What the simulator's camera sees. Its height is 9/16 of [width]. */
fun simFrame(t: Telemetry, width: Int): NSData { val start = GeoPoint(64.8378, -147.7164); return SimScene.photo(width, width * 9 / 16, t.heading, t.gimbalPitch, LocalFrame(start).toLocal(t.position ?: start), t.height + 0.3).argb.data() }
fun brightness(picture: NSData): List<Float> = histogram(picture.ints()).toList()
fun glareMarks(picture: NSData, width: Int): NSData = glare(picture.ints(), width).data()
fun aimedPhoto(jpeg: NSData, yaw: Double, pitch: Double): NSData = PhotoTags.aimed(jpeg.byteArray(), yaw, pitch).data()
fun spherePhoto(jpeg: NSData, width: Int, height: Int): NSData = PhotoTags.asSphere(jpeg.byteArray(), width, height).data()

interface PhotoData { fun load(index: Int, width: Int, height: Int): NSData? }
class JoinedData(val width: Int, val height: Int, val picture: NSData?, val sphere: Boolean, val problem: String?)

/** Joins photos taken from one spot. [heads] is the start of each file, which says where the camera pointed. */
fun joinPhotos(heads: List<NSData>, photos: PhotoData, maxWidth: Int, progress: PartDone): JoinedData {
    val about = heads.map { PhotoTags.read(it.byteArray()) ?: return JoinedData(0, 0, null, false, "These photos do not say where the camera pointed, so Kite cannot join them.") }
    val r = PanoramaJoin(about, { i, w -> val h = (w.toLong() * about[i].height / about[i].width).toInt(); photos.load(i, w, h)?.let { Pixels(w, h, it.ints()) } }, progress).run(maxWidth)
    return JoinedData(r.picture?.width ?: 0, r.picture?.height ?: 0, r.picture?.argb?.data(), r.sphere, r.problem)
}

/** Shows [s] the next picture of a hyperlapse, already made [Steady.W] by [Steady.H]. */
fun steadyAdd(s: Steady, picture: NSData) { val p = picture.ints(); s.add(ByteArray(p.size) { k -> val c = p[k]; (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte() }) }
