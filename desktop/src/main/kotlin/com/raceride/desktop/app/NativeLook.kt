package com.raceride.desktop.app

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.win32.StdCallLibrary
import java.awt.Color
import java.awt.Window
import javax.swing.BorderFactory
import javax.swing.UIManager
import javax.swing.plaf.ColorUIResource

/**
 * Makes the parts drawn by the OS and Swing (title bar, menu bar, menus) match the dark app.
 * Everything here is best effort: on failure the default look stays.
 */
object NativeLook {
    private val bg = Color(0x16, 0x18, 0x1D)
    private val bgHigh = Color(0x20, 0x23, 0x2A)
    private val text = Color(0xE6, 0xE1, 0xE5)
    private val muted = Color(0x8B, 0x90, 0x9A)
    private val accent = Color(0xFF, 0x5A, 0x1F)

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /** Dark Swing menus (Metal look and feel, recoloured). Call inside application {}, before the first window. */
    fun installDarkMenus() = runCatching {
        UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName())
        val b = ColorUIResource(bg); val h = ColorUIResource(bgHigh); val t = ColorUIResource(text); val m = ColorUIResource(muted)
        for (k in listOf("MenuBar", "Menu", "MenuItem", "CheckBoxMenuItem", "RadioButtonMenuItem", "PopupMenu")) {
            UIManager.put("$k.background", b)
            UIManager.put("$k.foreground", t)
            UIManager.put("$k.selectionBackground", h)
            UIManager.put("$k.selectionForeground", ColorUIResource(accent))
            UIManager.put("$k.disabledForeground", m)
            UIManager.put("$k.acceleratorForeground", m)
            UIManager.put("$k.acceleratorSelectionForeground", m)
            UIManager.put("$k.opaque", true)
        }
        UIManager.put("MenuBar.gradient", null) // Metal's Ocean theme paints the bar with a light gradient
        UIManager.put("MenuBar.borderColor", ColorUIResource(bg))
        UIManager.put("MenuBar.border", BorderFactory.createEmptyBorder(2, 4, 2, 4))
        UIManager.put("PopupMenu.border", BorderFactory.createLineBorder(bgHigh))
        UIManager.put("Separator.background", b)
        UIManager.put("Separator.foreground", h)
        UIManager.put("MenuItem.acceleratorFont", UIManager.getFont("MenuItem.font"))
    }

    /** The bar itself: Swing leaves it transparent over the frame's white background. Call once the menu bar exists. */
    fun styleMenuBar(frame: javax.swing.JFrame) {
        val bar = frame.jMenuBar ?: return
        bar.isOpaque = true
        bar.background = bg
        bar.border = BorderFactory.createEmptyBorder(2, 4, 2, 4)
        frame.rootPane.background = bg
        frame.contentPane.background = bg
        bar.repaint()
    }

    @Suppress("FunctionName")
    private interface Dwm : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attribute: Int, value: Pointer, size: Int): Int
    }

    private val dwm: Dwm? by lazy { if (isWindows) runCatching { Native.load("dwmapi", Dwm::class.java) }.getOrNull() else null }

    /** Dark title bar on Windows 10 (20H1+) and 11; Windows 11 also gets the app's own colours. */
    fun darkTitleBar(window: Window) {
        val api = dwm ?: return
        runCatching {
            val hwnd = WinDef.HWND(Native.getComponentPointer(window))
            fun set(attr: Int, value: Int) = Memory(4).let { it.setInt(0, value); api.DwmSetWindowAttribute(hwnd, attr, it, 4) }
            if (set(DWMWA_USE_IMMERSIVE_DARK_MODE, 1) != 0) set(DWMWA_USE_IMMERSIVE_DARK_MODE_OLD, 1)
            set(DWMWA_CAPTION_COLOR, colorRef(bg))
            set(DWMWA_TEXT_COLOR, colorRef(text))
            set(DWMWA_BORDER_COLOR, colorRef(bgHigh))
        }
    }

    private fun colorRef(c: Color) = (c.blue shl 16) or (c.green shl 8) or c.red

    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_OLD = 19
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36
}
