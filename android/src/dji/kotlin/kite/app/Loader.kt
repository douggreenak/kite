package kite.app

import android.app.Application
import androidx.multidex.MultiDex

/**
 * Unlocks DJI's classes. This must run before Android looks at any class that mentions them, because Android remembers
 * a class it could not find. So nothing here may use DJI's types, and nothing else that does may be touched first.
 */
object Loader {
    /** Why DJI's SDK cannot run on this phone, or null when it can. */
    var problem: String? = "DJI's SDK has not started."; private set

    fun load(app: Application) {
        MultiDex.install(app)
        // DJI's libraries cannot load on some phones, and their loader hides its own failure. Kite must still open so missions can be planned.
        problem = try { com.cySdkyc.clx.Helper.install(app); Class.forName("dji.sdk.sdkmanager.DJISDKManager\$SDKManagerCallback", false, app.classLoader); null }
        catch (e: Throwable) { "DJI's SDK cannot run on this phone, so Kite can only use the simulator (${e.javaClass.simpleName})." }
    }
}
