package com.raceride.app.data.storage

import android.content.Context
import android.os.StatFs
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Where .rrdf files live: app-specific external storage (no storage permission needed, removed with
 * the app, visible over USB under Android/data/<package>/files/sessions).
 */
class SessionFiles(context: Context) {
    val dir: File = (context.getExternalFilesDir("sessions") ?: File(context.filesDir, "sessions")).apply { mkdirs() }

    fun newFile(start: ZonedDateTime, type: String): File {
        val base = "${start.format(NAME_FORMAT)}_$type"
        var f = File(dir, "$base.rrdf")
        var i = 2
        while (f.exists()) f = File(dir, "${base}_${i++}.rrdf")
        return f
    }

    fun list(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".rrdf") }?.toList() ?: emptyList()

    fun freeBytes(): Long = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    companion object {
        private val NAME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
        /** ~25 MB/hour; refuse to start below this, stop cleanly below [STOP_BELOW_BYTES]. */
        const val START_MIN_BYTES = 100L * 1024 * 1024
        const val STOP_BELOW_BYTES = 20L * 1024 * 1024
    }
}
