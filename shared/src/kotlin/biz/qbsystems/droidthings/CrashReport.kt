package biz.qbsystems.droidthings

import java.io.File

/** Keeps the last crash on this device, so that the person can choose to share it. */
class CrashReport(folder: File) {
    private val file = File(folder, "crash.txt")

    /** [about] names the app version and the device. */
    fun install(about: String) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(about + "\n" + error.stackTraceToString()) }
            next?.uncaughtException(thread, error)
        }
    }

    fun read(): String? = file.takeIf { it.exists() }?.readText()

    fun clear() {
        file.delete()
    }
}
