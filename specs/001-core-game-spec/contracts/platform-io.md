# Contract: PlatformIO

**Layer boundary**: `domain` (expect declaration) ← `composeApp/desktopMain` + `composeApp/androidMain` (actuals)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/persistence/`

## Purpose

Abstracts platform-specific file-system paths so that session persistence logic in `domain`
has no platform imports.

## Expect declaration

```kotlin
// commonMain
expect object PlatformIO {
    /** Absolute path to the session save file. Directory is guaranteed to exist on first call. */
    fun sessionFilePath(): String
}
```

## Actual implementations

```kotlin
// desktopMain
actual object PlatformIO {
    actual fun sessionFilePath(): String {
        val dir = File(System.getProperty("user.home"), ".syncro").also { it.mkdirs() }
        return File(dir, "session.json").absolutePath
    }
}

// androidMain
actual object PlatformIO {
    private lateinit var appContext: Context
    fun init(context: Context) { appContext = context.applicationContext }

    actual fun sessionFilePath(): String =
        File(appContext.filesDir, "session.json").absolutePath
}
```

## Save protocol (in `domain/persistence/SessionRepository`)

```kotlin
suspend fun save(state: SessionState) = withContext(Dispatchers.IO) {
    val target = File(PlatformIO.sessionFilePath())
    val tmp    = File(target.parent, "session.tmp")
    tmp.writeText(Json.encodeToString(SessionState.serializer(), state))
    tmp.renameTo(target)   // atomic on POSIX; best-effort on Windows
}

suspend fun load(): SessionState? = withContext(Dispatchers.IO) {
    val f = File(PlatformIO.sessionFilePath())
    if (!f.exists()) return@withContext null
    runCatching { Json.decodeFromString(SessionState.serializer(), f.readText()) }.getOrNull()
}
```

## Constraints

- Save MUST be called on `Dispatchers.IO`; never on `Main` or `Default`.
- A failed save MUST log a warning but MUST NOT crash the game.
- A corrupt/unreadable save file MUST be silently discarded (return `null` from `load()`).
