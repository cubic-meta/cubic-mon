package de.cubicmeta.mon

import de.cubicmeta.mon.ui.licenseParagraphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicenseTextTest {
    // Unit tests run in the module directory.
    private val shipped = File("src/main/res/raw/gpl_3_0.txt")

    @Test
    fun `the license in the app is the LICENSE file of the source`() {
        assertEquals(File("../LICENSE").readText(), shipped.readText())
    }

    @Test
    fun `paragraphs are joined again and none is lost`() {
        val text = shipped.readText()
        val paragraphs = licenseParagraphs(text)
        assertEquals("GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007", paragraphs.first())
        assertTrue(paragraphs.none { it.contains('\n') || it.isBlank() })
        // Nothing but whitespace changed.
        assertEquals(text.filterNot(Char::isWhitespace), paragraphs.joinToString("").filterNot(Char::isWhitespace))
    }

    @Test
    fun `blank lines with spaces and Windows line ends separate paragraphs too`() {
        assertEquals(listOf("a b", "c"), licenseParagraphs("a\r\n  b\r\n \r\nc\r\n"))
    }
}
