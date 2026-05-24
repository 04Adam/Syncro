package syncro.app.util

object GameLogger {
    var output: (tag: String, msg: String) -> Unit = { _, _ -> }

    fun log(tag: String, msg: String) = output(tag, msg)
}
