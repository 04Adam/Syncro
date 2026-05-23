package syncro

import syncro.app.persistence.PlatformIO
import java.io.File

class PlatformIOImpl : PlatformIO {
    override fun sessionFilePath(): String {
        val dir = File(System.getProperty("user.home"), ".syncro").also { it.mkdirs() }
        return File(dir, "session.json").absolutePath
    }
}
