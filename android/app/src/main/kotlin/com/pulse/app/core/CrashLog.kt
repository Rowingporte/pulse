package com.pulse.app.core

import android.content.Context
import android.os.Build
import com.pulse.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash reports in a private file so the user can copy them from Réglages (no adb needed).
 * Installs itself as the default uncaught-exception handler and always delegates to the previous one.
 */
object CrashLog {
    private const val MAX_BYTES = 60_000
    private var file: File? = null

    fun install(context: Context) {
        file = File(context.filesDir, "crash.log")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { append(thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Also used for background failures we survive (logged, not fatal). */
    fun record(where: String, error: Throwable) { runCatching { append(where, error) } }

    private fun append(where: String, error: Throwable) {
        val f = file ?: return
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        val entry = buildString {
            append("=== $stamp · Pulse ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.SDK_INT} · ${Build.MODEL} · thread=$where\n")
            append(android.util.Log.getStackTraceString(error)).append('\n')
        }
        val old = if (f.exists()) f.readText() else ""
        f.writeText((entry + old).take(MAX_BYTES))  // newest first, bounded
    }

    fun read(): String? = file?.takeIf { it.exists() && it.length() > 0 }?.readText()
    fun clear() { file?.delete() }
}

/** Background coroutine failures are recorded and survived: a stray exception must not kill playback or the UI. */
val safeHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
    CrashLog.record("coroutine", t)
    Plog.e("uncaught coroutine failure", t)
}
