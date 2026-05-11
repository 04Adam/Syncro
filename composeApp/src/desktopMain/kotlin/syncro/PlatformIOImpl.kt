package syncro

import java.io.File

// Resolves the per-user save path on desktop (JRE). Real persistence wiring lands in T053.
object PlatformIOImpl {
    fun sessionFilePath(): String {
        val home = System.getProperty("user.home") ?: "."
        val dir = File(home, ".syncro").also { it.mkdirs() }
        return File(dir, "session.json").absolutePath
    }
}
