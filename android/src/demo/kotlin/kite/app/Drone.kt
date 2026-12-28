package kite.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kite.core.*

/** The demo build has no DJI code, so it runs on any phone or emulator. */
object Drone {
    const val REAL = false
    fun attach(app: Application) = Unit
    fun permissions(): Array<String> = emptyArray()
    fun start(context: Context) = Unit
    fun plugged(context: Context, intent: android.content.Intent) = Unit
    val needsKey get() = false; val hasKey get() = false
    fun useKey(context: Context, key: String): String? = null
    fun real(): DroneLink? = null
    val streaming: String? get() = null
    fun stream(url: String, say: (String) -> Unit) = say("The demo has no real camera to stream.")
    fun stopStream() = Unit
    fun picture(width: Int): android.graphics.Bitmap? = null
    val status: String get() = "Demo build: simulated drone only."
}

@Composable fun RealVideo(modifier: Modifier) = Unit
