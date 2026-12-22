package biz.qbsystems.droidthings

import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** %APPDATA%\DroidThings on Windows and ~/.local/share/droidthings on Linux. */
internal fun dataFolder(os: String, environment: (String) -> String?, home: String): File {
    fun path(name: String) = environment(name)?.takeIf { it.isNotEmpty() }?.let(::File)
    return if (os.startsWith("Windows")) (path("APPDATA") ?: File(home, "AppData/Roaming")).resolve("DroidThings")
    else (path("XDG_DATA_HOME") ?: File(home, ".local/share")).resolve("droidthings")
}

/** Images, prompts and the shared secret are in here, so other users of the computer are kept out. */
internal fun createPrivate(folder: File) {
    folder.mkdirs()
    val path = folder.toPath()
    if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"))
    }
}

/** Held until the app ends. Null if another copy of the app has it. */
internal fun lock(folder: File): FileLock? = try {
    RandomAccessFile(File(folder, "lock"), "rw").channel.tryLock()
} catch (_: OverlappingFileLockException) {
    null
}

/** Keeps every setting in one JSON file. */
class FileStorage(private val file: File) : TextStorage {
    private val values: MutableMap<String, String> =
        runCatching { Json.decodeFromString<Map<String, String>>(file.readText()) }.getOrDefault(emptyMap()).toMutableMap()

    @Synchronized
    override fun read(key: String): String? = values[key]

    @Synchronized
    override fun write(key: String, value: String?) {
        if (values[key] == value) return
        if (value == null) values.remove(key) else values[key] = value
        // Written beside and then moved, so that a power cut can't leave half a file.
        val next = File(file.path + ".new")
        next.writeText(Json.encodeToString<Map<String, String>>(values))
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
