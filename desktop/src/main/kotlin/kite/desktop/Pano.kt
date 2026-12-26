package kite.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kite.core.*
import kotlin.concurrent.thread

/** Joins photos taken from one spot into a single picture. It keeps going if another screen is opened. */
class Pano(from: List<File>) {
    var step by mutableStateOf("Looking for photos…"); private set
    var part by mutableStateOf<Float?>(null); private set
    var running by mutableStateOf(true); private set
    var problem by mutableStateOf<String?>(null); private set
    var made by mutableStateOf<File?>(null); private set
    var preview by mutableStateOf<ImageBitmap?>(null); private set
    var about by mutableStateOf(""); private set
    init { thread(isDaemon = true) { try { join(from) } catch (e: OutOfMemoryError) { problem = "This computer does not have enough memory to join these photos." } catch (e: Exception) { problem = "They could not be joined: ${e.message}" }; running = false } }

    private fun join(from: List<File>) {
        val l = from.flatMap { PhotoImport.find(it) }.distinct()
        if (l.size < 2) { problem = "Choose all the photos of one panorama. They must be JPEG photos from a DJI drone."; return }
        if (l.size > 60) { problem = "That is ${l.size} photos. Choose only the photos of one panorama, which is 3 to 26."; return }
        val r = files(l, if (Runtime.getRuntime().maxMemory() > 2_500_000_000) 8192 else 5000) { part = it.toFloat(); step = "Joining ${l.size} photos" }
        val p = r.picture ?: run { problem = r.problem; return }
        step = "Saving"; part = null
        val dir = File(App.library.root, "Panoramas").apply { mkdirs() }; val stem = "Panorama from ${l.first().nameWithoutExtension}"; var to = File(dir, "$stem.jpg"); var n = 2; while (to.exists()) to = File(dir, "$stem (${n++}).jpg")
        save(r, to); about = "${p.width} × ${p.height} pixels" + if (r.sphere) ". Facebook, Google Photos and other 360 viewers let you look around in it." else ""
        val w = minOf(1600, p.width); preview = scale(picture(p), w, (w.toLong() * p.height / p.width).toInt()).toComposeImageBitmap(); made = to
    }

    companion object {
        private fun picture(p: Pixels) = BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, p.width, p.height, p.argb, 0, p.width) }
        private fun scale(i: BufferedImage, w: Int, h: Int): BufferedImage { val o = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); o.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(i, 0, 0, w, h, null); dispose() }; return o }
        /** Reads a photo about [w] wide, without ever holding all of it when only a small one is needed. */
        private fun read(f: File, w: Int): Pixels? = ImageIO.createImageInputStream(f).use { s -> val r = ImageIO.getImageReaders(s).asSequence().firstOrNull() ?: return null
            try { r.input = s; val full = r.getWidth(0); val h = (w.toLong() * r.getHeight(0) / full).toInt(); val k = (full / w / 2).coerceAtLeast(1); val i = scale(r.read(0, r.defaultReadParam.apply { setSourceSubsampling(k, k, 0, 0) }), w, h); Pixels(w, h, i.getRGB(0, 0, w, h, null, 0, w)) } finally { r.dispose() } }

        fun files(l: List<File>, width: Int, progress: (Double) -> Unit): Joined {
            val about = l.map { f -> PhotoTags.read(f.inputStream().use { it.readNBytes(262_144) }) ?: return Joined(null, false, "${f.name} does not say where its camera pointed. Only photos from a DJI drone do.") }
            return PanoramaJoin(about, { i, w -> read(l[i], w) }, { progress(it) }).run(width)
        }
        fun save(r: Joined, to: File) { val p = r.picture!!; Cameras.jpeg(picture(p), to); if (r.sphere) to.writeBytes(PhotoTags.asSphere(to.readBytes(), p.width, p.height)) }
    }
}

@Composable
fun PanoramaScreen() = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    val p = App.pano; val busy = p?.running == true
    fun pick(f: List<File>) { if (f.isNotEmpty()) App.pano = Pano(f) }
    Text("Join a panorama", style = MaterialTheme.typography.headlineMedium)
    Text("Makes one wide or 360° picture from photos your drone took while turning on the spot. Kite's panoramas and DJI Fly's both work.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val done = p?.made != null
        if (done) OutlinedButton({ pick(Pick.photos("Choose all the photos of one panorama")) }) { Text("Join another") } else Button({ pick(Pick.photos("Choose all the photos of one panorama")) }, enabled = !busy) { Text("Choose photos") }
        OutlinedButton({ Pick.folder("Choose the folder of one panorama")?.let { pick(listOf(it)) } }, enabled = !busy) { Text("Choose a folder") }
        Text("Or drop them here. Your photos are not changed.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (p == null) return@Column
    if (busy) { Text(p.step); val f = p.part; if (f == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ f }, Modifier.fillMaxWidth()) }
    p.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
    p.preview?.let { Image(it, "The joined panorama", Modifier.weight(1f, false).fillMaxWidth(), contentScale = ContentScale.Fit) }
    p.made?.let { f -> Text(p.about); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button({ openOutside(f.path) }) { Text("Open") }
        FilledTonalButton({ Pick.save("Save the panorama", f.name)?.let { to -> try { f.copyTo(to, true); App.message = "Saved to ${to.path}" } catch (e: Exception) { App.message = "It could not be saved there: ${e.message}" } } }) { Text("Save a copy…") }; TextButton({ openOutside(f.parent) }) { Text("Open folder") } } }
}
