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
    fun real(): DroneLink? = null
    val status: String get() = "Demo build: simulated drone only."
}

@Composable fun RealVideo(modifier: Modifier) = Unit
