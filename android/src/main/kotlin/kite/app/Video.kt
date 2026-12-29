package kite.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.*
import android.net.Uri
import android.os.Bundle
import android.view.Surface
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kite.core.*
import java.nio.ByteBuffer
import kotlinx.coroutines.*

/** Makes an MP4 from pictures as they arrive. */
class VideoWriter(file: File, private val w: Int, private val h: Int, /** Pictures a second, or 0 to keep the time each one came. */ private val rate: Int = 0) {
    private val codec = MediaCodec.createEncoderByType("video/avc"); private val surface: Surface; private val mux = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1; private val info = MediaCodec.BufferInfo(); private var written = 0; private var closed = false
    init {
        codec.configure(MediaFormat.createVideoFormat("video/avc", w, h).apply { setInteger("color-format", MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger("bitrate", if (w > 1000) 16_000_000 else 4_000_000); setInteger("frame-rate", if (rate > 0) rate else 15); setInteger("i-frame-interval", 1) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = codec.createInputSurface(); codec.start()
    }
    fun add(b: Bitmap) = draw { it.drawBitmap(b, null, Rect(0, 0, w, h), null) }
    @Synchronized fun draw(f: (android.graphics.Canvas) -> Unit) { if (closed) return; val c = surface.lockHardwareCanvas(); try { f(c) } finally { surface.unlockCanvasAndPost(c) }; drain(false) }
    private fun drain(end: Boolean) { while (true) { val i = codec.dequeueOutputBuffer(info, if (end) 1_000_000 else 0)
        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start() } else if (i >= 0) { val d = codec.getOutputBuffer(i)!!; if (info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { if (rate > 0) info.presentationTimeUs = written * 1_000_000L / rate; mux.writeSampleData(track, d, info); written++ }; codec.releaseOutputBuffer(i, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return } else return } }
    /** Returns false when nothing worth keeping was made. */
    @Synchronized fun finish(): Boolean { if (closed) return false; closed = true; val ok = try { codec.signalEndOfInputStream(); drain(true); if (track >= 0) mux.stop(); written > 5 } catch (e: Exception) { false }
        try { codec.stop() } catch (e: Exception) { }; codec.release(); surface.release(); try { mux.release() } catch (e: Exception) { }; return ok }
}

/** Makes a hyperlapse's photos, oldest first, into a steady video. Returns what went wrong, or null. */
fun lapseVideo(photos: List<File>, to: File, progress: (Float) -> Unit): String? {
    fun wide(f: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }.outWidth
    fun read(f: File, want: Int): Bitmap? = wide(f).takeIf { it > 0 }?.let { w -> BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((w / want).coerceAtLeast(1)) }) }
    /** The part of a picture with the shape of the video. */
    fun middle(b: Bitmap): Rect { val h = minOf(b.height, b.width * 9 / 16); val w = minOf(b.width, h * 16 / 9); return Rect((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2) }
    val smooth = Paint(Paint.FILTER_BITMAP_FLAG); val steady = Steady(); val small = Bitmap.createBitmap(Steady.W, Steady.H, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(small); val px = IntArray(Steady.W * Steady.H); val good = mutableListOf<File>()
    photos.forEachIndexed { i, f -> read(f, 320)?.let { b -> c.drawBitmap(b, middle(b), Rect(0, 0, Steady.W, Steady.H), smooth); b.recycle(); small.getPixels(px, 0, Steady.W, 0, 0, Steady.W, Steady.H)
        steady.add(ByteArray(px.size) { k -> val p = px[k]; (((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8).toByte() }); good += f }; progress(.4f * (i + 1) / photos.size) }
    if (good.size < 10) return "Too few of the photos could be read."
    val w = if (wide(good[0]) >= 1900) 1920 else 960; val h = w * 9 / 16; val out = VideoWriter(to, w, h, Hyperlapse.RATE); var ok = false
    try { good.forEachIndexed { i, f -> read(f, w)?.let { b -> val m = steady.move(i); val zw = w * Steady.ZOOM; val zh = h * Steady.ZOOM; val x = ((w - zw) / 2 + m.e * zw).toFloat(); val y = ((h - zh) / 2 + m.n * zh).toFloat()
        out.draw { it.drawBitmap(b, middle(b), RectF(x, y, x + zw.toFloat(), y + zh.toFloat()), smooth) }; b.recycle() }; progress(.4f + .6f * (i + 1) / good.size) } } finally { ok = out.finish() }
    return if (ok) null else "The video could not be made on this phone."
}

/** Part of a video, in milliseconds. */
class Clip(val uri: Uri, val name: String, val length: Long, val from: Long = 0, val to: Long = length) { fun cut(a: Long, b: Long) = Clip(uri, name, length, a, b) }

object VideoEdit {
    fun open(c: Context, uri: Uri, name: String): Clip? = try { MediaMetadataRetriever().run { try { setDataSource(c, uri); extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }?.let { Clip(uri, name, it) } } finally { release() } } } catch (e: Exception) { null }

    /** Puts [clips] one after another without losing any quality. Each starts at the nearest full picture before where it was cut. Returns what went wrong, or null. */
    fun join(c: Context, clips: List<Clip>, to: File, progress: (Float) -> Unit): String? {
        var mux: MediaMuxer? = null; var out = -1; var started = false; var base = 0L; var first: MediaFormat? = null; val total = clips.sumOf { it.to - it.from }.coerceAtLeast(1) * 1000
        try {
            for (k in clips) { val x = MediaExtractor()
                try {
                    x.setDataSource(c, k.uri, null); val t = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return "${k.name} has no picture."
                    x.selectTrack(t); val f = x.getTrackFormat(t); val a = first
                    if (a == null) { first = f; mux = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); val turn = if (f.containsKey("rotation-degrees")) f.getInteger("rotation-degrees") else 0; mux.setOrientationHint(turn); out = mux.addTrack(f); mux.start(); started = true }
                    else if (listOf(MediaFormat.KEY_MIME).any { a.getString(it) != f.getString(it) } || listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT).any { a.getInteger(it) != f.getInteger(it) } || listOf("csd-0", "csd-1").any { !same(a, f, it) }) return "These videos were filmed at different quality settings, so they cannot be joined."
                    x.seekTo(k.from * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); val begin = x.sampleTime.coerceAtLeast(0); val b = ByteBuffer.allocate(maxOf(4_000_000, if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0)); val i = MediaCodec.BufferInfo(); var last = 0L
                    while (true) { val n = x.readSampleData(b, 0); val at = x.sampleTime; if (n < 0 || at > k.to * 1000) break
                        i.set(0, n, base + at - begin, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0); mux!!.writeSampleData(out, b, i); last = maxOf(last, at - begin); progress(((base + at - begin).toFloat() / total).coerceIn(0f, 1f)); x.advance() }
                    base += last + 33_000
                } finally { x.release() } }
            return null
        } catch (e: Exception) { return "The video could not be made: ${e.message}. Is the phone full?" }
        finally { try { if (started) mux?.stop() } catch (e: Exception) { }; mux?.release() }
    }
    private fun same(a: MediaFormat, b: MediaFormat, k: String): Boolean { val x = if (a.containsKey(k)) a.getByteBuffer(k) else null; val y = if (b.containsKey(k)) b.getByteBuffer(k) else null; return x?.duplicate()?.apply { rewind() } == y?.duplicate()?.apply { rewind() } }
}

/** Plays a saved video. Clips can be trimmed and put together, and the original is never changed. */
@Composable
internal fun VideoScreen(first: Saved, others: List<Saved>, back: (String?) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); val clips = remember { mutableStateListOf<Clip>() }; var now by remember { mutableIntStateOf(0) }; var problem by remember { mutableStateOf<String?>(null) }; var part by remember { mutableStateOf<Float?>(null) }; var add by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<VideoView?>(null) }; var playing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { VideoEdit.open(c, first.uri, first.name) }?.let { clips += it } ?: run { problem = "This video could not be opened." } }
    BackHandler { if (part == null) back(null) }
    val k = clips.getOrNull(now)
    LaunchedEffect(k?.uri, view) { val v = view ?: return@LaunchedEffect; k?.let { v.setVideoURI(it.uri); v.setOnPreparedListener { _ -> v.seekTo(it.from.toInt().coerceAtLeast(1)) } } }
    // Stops at the end of the part that is being kept.
    LaunchedEffect(playing, k) { while (playing && k != null) { val v = view ?: break; if (v.currentPosition >= k.to) { v.pause(); v.seekTo(k.from.toInt()); playing = false }; delay(100) } }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton({ back(null) }, enabled = part == null) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }; Text(k?.name ?: first.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
            TextButton({ try { c.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("video/*").putExtra(android.content.Intent.EXTRA_STREAM, (k?.uri ?: first.uri)).addFlags(1), "Share")) } catch (e: Exception) { problem = "No app on this phone can share it." } }) { Text("Share") } }
        AndroidView({ x -> VideoView(x).also { v -> view = v; v.setOnErrorListener { _, _, _ -> problem = "This phone cannot play this video, but it can still be trimmed and shared."; true }; v.setOnCompletionListener { playing = false } } }, Modifier.weight(1f).fillMaxWidth().background(Color.Black))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold) }
            if (k != null) {
                if (clips.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { clips.forEachIndexed { i, x -> FilterChip(now == i, { playing = false; view?.pause(); now = i }, { Text("${i + 1}. ${Fmt.time((x.to - x.from) / 1000.0)}") }) } }
                Row(verticalAlignment = Alignment.CenterVertically) { Button({ val v = view; if (v != null) { if (playing) v.pause() else { if (v.currentPosition < k.from || v.currentPosition >= k.to - 100) v.seekTo(k.from.toInt()); v.start() }; playing = !playing } }) { Text(if (playing) "Pause" else "Play") }; Text("${Fmt.time(k.from / 1000.0)} to ${Fmt.time(k.to / 1000.0)}", Modifier.padding(start = 12.dp), fontWeight = FontWeight.Bold) }
                RangeSlider(k.from.toFloat()..k.to.toFloat(), { r -> val a = r.start.toLong(); val b = r.endInclusive.toLong(); if (b - a >= 500) { if (a != k.from) view?.seekTo(a.toInt()) else view?.seekTo(b.toInt()); clips[now] = k.cut(a, b) } }, Modifier.padding(horizontal = 24.dp).systemGestureExclusion().semantics { contentDescription = "Part to keep" }, enabled = part == null, valueRange = 0f..k.length.toFloat())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (others.size > 1) FilledTonalButton({ add = true }, enabled = part == null) { Text("Add another video") }
                    if (clips.size > 1) TextButton({ clips.removeAt(now); now = 0 }, enabled = part == null) { Text("Remove this one") }
                    Button({ playing = false; view?.pause(); part = 0f; problem = null; scope.launch { val f = File(c.cacheDir, "EDIT_${System.currentTimeMillis()}.mp4"); val all = clips.toList(); val e = withContext(Dispatchers.IO) { VideoEdit.join(c, all, f) { part = it } ?: Phone.keep(c, f) }; part = null; if (e != null) { f.delete(); problem = e } else back("Your new video is saved. The original is unchanged.") } },
                        enabled = part == null && (clips.size > 1 || k.from > 0 || k.to < k.length)) { Text("Save as a new video") } }
                part?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
            }
        }
    }
    if (add) AlertDialog({ add = false }, {}, dismissButton = { TextButton({ add = false }) { Text("Cancel") } }, title = { Text("Add a video to the end") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { others.forEach { o -> TextButton({ add = false; scope.launch { withContext(Dispatchers.IO) { VideoEdit.open(c, o.uri, o.name) }?.let { clips += it; now = clips.size - 1 } ?: run { problem = "That video could not be opened." } } }) { Text(o.name) } } } })
}
