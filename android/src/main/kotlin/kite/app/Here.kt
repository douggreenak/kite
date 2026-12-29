package kite.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.*
import android.location.*
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Surface
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kite.core.*
import kotlin.math.*

/** Works something out on every tick, but redraws only when the answer is different. This keeps the flying screen light. */
@Composable internal fun <T> live(f: () -> T): T { val now by rememberUpdatedState(f); return remember { derivedStateOf { Model.frame; now() } }.value }

/** Where the pilot stands and which way they face. Runs only while a flying screen is open. Nothing leaves the phone. */
internal object Here : LocationListener, SensorEventListener {
    var place: GeoPoint? = null; private set
    /** True compass direction of the phone, or null when it has no compass. */
    var facing: Double? = null; private set
    private var accuracy = 999f; private var at = 0L; private var turn = 0.0; private var sideX = 0.0; private var sideY = 1.0
    /** Good enough to bring the drone back to. */
    val good: GeoPoint? get() = place?.takeIf { accuracy <= 20 && Clock.now() - at < 15_000 }

    private var screen: android.view.Display? = null
    fun start(c: Context) {
        @Suppress("DEPRECATION") screen = (c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
        val s = c.getSystemService(Context.SENSOR_SERVICE) as SensorManager; s.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { s.registerListener(this, it, 100_000) }
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val m = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) try { if (p in m.allProviders) m.requestLocationUpdates(p, 1000L, 0f, this) } catch (e: Exception) { }
    }
    fun stop(c: Context) { (c.getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this); (c.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this); facing = null }
    /** Which side of the phone is the top of the picture. */
    private fun aim(rotation: Int) { sideX = when (rotation) { Surface.ROTATION_90 -> 1.0; Surface.ROTATION_270 -> -1.0; else -> 0.0 }; sideY = when (rotation) { Surface.ROTATION_0 -> 1.0; Surface.ROTATION_180 -> -1.0; else -> 0.0 } }

    override fun onLocationChanged(l: Location) {
        // A rough fix from phone masts must not replace a good one from GPS.
        if (l.accuracy > accuracy * 2 && Clock.now() - at < 10_000) return
        place = GeoPoint(l.latitude, l.longitude); accuracy = l.accuracy; at = Clock.now()
        turn = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination.toDouble()
    }
    override fun onProviderEnabled(p: String) = Unit; override fun onProviderDisabled(p: String) = Unit
    @Deprecated("Android 9 and older still call it") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) = Unit
    private val m = FloatArray(9)
    override fun onSensorChanged(e: SensorEvent) {
        aim(screen?.rotation ?: 0) // asked each time, because Android says nothing when a phone is turned from one side to the other
        SensorManager.getRotationMatrixFromVector(m, e.values); val new = wrapDeg(Dial.facing(m.map { it.toDouble() }, sideX, sideY) + turn)
        facing = facing?.let { wrapDeg(it + wrapDeg(new - it) * .4) } ?: new // calms a shaking needle
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
}

/** Reads important things out loud. */
internal class Speaker(c: Context) : Voice {
    private var ready = false; private val waiting = ArrayList<String>()
    private val tts: TextToSpeech = TextToSpeech(c.applicationContext) { ok -> if (ok == TextToSpeech.SUCCESS) begin() }
    private fun begin() { ready = true; tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()); try { tts.language = java.util.Locale.US } catch (e: Exception) { }; waiting.forEach(::say); waiting.clear() }
    override fun say(text: String) { if (ready) tts.speak(text, if (text.startsWith("Stopped")) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, text) else if (waiting.size < 5) waiting += text }
    fun close() { try { tts.stop(); tts.shutdown() } catch (e: Exception) { } }
}

/** Turns on what only a flying screen needs: the pilot's place, the compass and the voice. */
@Composable internal fun Flying() {
    val c = LocalContext.current; val s = Model.session; val on = Model.voice
    DisposableEffect(c) { Here.start(c); onDispose { Here.stop(c) } }
    DisposableEffect(s, on) { val v = if (on) Speaker(c) else null; s?.voice = v; onDispose { s?.voice = null; v?.close() } }
}

/** The round dial: where the drone and home are around the pilot, which way the drone points, and how it leans. */
@Composable internal fun DialView(m: Modifier) {
    val s = Model.session ?: return; val ink = rememberTextMeasurer()
    class Seen(val d: Dial, val roll: Int, val pitch: Int, val key: List<Int>) { override fun equals(other: Any?) = other is Seen && other.key == key; override fun hashCode() = key.hashCode() }
    val v = live { val t = s.telemetry; val d = Dial.of(t, Here.place, Here.facing); fun r(x: Vec2?) = listOf(((x?.e ?: 9.0) * 100).roundToInt(), ((x?.n ?: 9.0) * 100).roundToInt())
        Seen(d, t.roll.roundToInt(), t.pitch.roundToInt(), r(d.drone) + r(d.home) + listOf(d.nose.roundToInt() / 2, d.north.roundToInt() / 2, d.metres.toInt(), t.roll.roundToInt(), t.pitch.roundToInt())) }
    val d = v.d
    val words = "Direction dial. " + (d.drone?.takeIf { it.length > .03 }?.let { val a = it.bearing(); "The drone is " + (if (abs(a) < 30) "ahead" else if (abs(a) > 150) "behind" else if (a > 0) "to the right" else "to the left") + if (Here.facing == null) ", with north ahead." else " of you." } ?: "The drone is here.")
    Canvas(m.clip(CircleShape).background(Color(0xCC16303F)).semantics { contentDescription = words }) {
        val r = size.minDimension / 2; val c = center
        // The dark half is the ground, as the drone sees it.
        rotate(-v.roll.toFloat(), c) { drawRect(Color(0xCC0B1218), Offset(c.x - r * 2, c.y + v.pitch / 45f * r), Size(r * 4, r * 3)) }
        drawCircle(Color.White.copy(.25f), r / 2, c, style = Stroke(1f)); drawCircle(Color.White.copy(.6f), r - 1.5f, c, style = Stroke(3f))
        fun at(x: Vec2) = c + Offset((x.e * (r - 9.dp.toPx())).toFloat(), (-x.n * (r - 9.dp.toPx())).toFloat())
        fun word(x: String, p: Offset, k: Color, z: TextUnit = 10.sp) { val q = ink.measure(x, TextStyle(k, z, FontWeight.Black)); drawText(q, topLeft = p - Offset(q.size.width / 2f, q.size.height / 2f)) }
        word("N", at(headingVector(d.north)), Color(0xFFFF8A80))
        if (d.aroundPilot) { drawCircle(Color(0xFF5BC8FF), 4.dp.toPx(), c); d.home?.let { drawCircle(Color(0xFF2E9E5B), 7.dp.toPx(), at(it)); word("H", at(it), Color.White, 9.sp) } }
        else { drawCircle(Color(0xFF2E9E5B), 7.dp.toPx(), c); word("H", c, Color.White, 9.sp) }
        d.drone?.let { p -> val q = at(p); val z = 8.dp.toPx(); rotate(d.nose.toFloat(), q) { val a = Path().apply { moveTo(q.x, q.y - z); lineTo(q.x + z * .75f, q.y + z * .8f); lineTo(q.x, q.y + z * .35f); lineTo(q.x - z * .75f, q.y + z * .8f); close() }; drawPath(a, Color(0xFFFFC857)); drawPath(a, Color.Black.copy(.5f), style = Stroke(1.5f)) } }
    }
}
