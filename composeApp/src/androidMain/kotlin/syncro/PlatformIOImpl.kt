package syncro

import android.content.Context
import java.io.File

// Resolves the per-app save path on Android. Real persistence wiring lands in T053.
object PlatformIOImpl {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun sessionFilePath(): String {
        val ctx = checkNotNull(appContext) { "PlatformIOImpl.init() must be called before sessionFilePath()" }
        return File(ctx.filesDir, "session.json").absolutePath
    }
}
