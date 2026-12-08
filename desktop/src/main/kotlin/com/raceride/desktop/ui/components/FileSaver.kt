package com.raceride.desktop.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.imageio.ImageIO

/** Saving files from anywhere in the UI: a native save dialog and a message when done. */
interface FileSaver {
    /** Asks where to save. Returns null if cancelled. The extension is added when missing. */
    fun chooseTarget(title: String, suggestedName: String, ext: String): File?
    fun notify(message: String)
}

val LocalFileSaver = staticCompositionLocalOf<FileSaver?> { null }

class DialogFileSaver(private val parent: () -> Frame?, private val onMessage: (String) -> Unit) : FileSaver {
    private var lastDir: String? = null

    override fun chooseTarget(title: String, suggestedName: String, ext: String): File? {
        val d = FileDialog(parent(), title, FileDialog.SAVE).apply {
            lastDir?.let { directory = it }
            file = safeName(suggestedName) + ".$ext"
            isVisible = true
        }
        val name = d.file ?: return null
        lastDir = d.directory
        val f = File(d.directory, name)
        return if (f.name.endsWith(".$ext", ignoreCase = true)) f else File(f.parentFile, f.name + ".$ext")
    }

    override fun notify(message: String) = onMessage(message)

    companion object {
        /** Removes characters Windows does not allow in file names. */
        fun safeName(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), "-").trim().ifEmpty { "export" }
    }
}

/** Saves a rendered image as PNG (off the UI thread). */
suspend fun savePng(image: ImageBitmap, target: File) = withContext(Dispatchers.IO) {
    if (!ImageIO.write(image.toAwtImage(), "png", target)) error("No PNG writer available")
}
