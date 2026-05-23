package syncro

import android.content.Context
import syncro.app.persistence.PlatformIO
import java.io.File

class PlatformIOImpl(private val context: Context) : PlatformIO {
    override fun sessionFilePath(): String =
        File(context.filesDir, "session.json").absolutePath
}
