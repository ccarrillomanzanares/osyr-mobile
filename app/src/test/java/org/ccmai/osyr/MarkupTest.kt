package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkupTest {
    @Test fun boldWithoutMarks() {
        val (plain, styles) = Markup.parse("Cambiado: **Medicación** hoy a las 12:59.")
        assertEquals("Cambiado: Medicación hoy a las 12:59.", plain)
        assertEquals(listOf(Triple(10, 20, 'b')), styles)
    }

    @Test fun italicAndCode() {
        val (plain, styles) = Markup.parse("a *b* and `c`")
        assertEquals("a b and c", plain)
        assertEquals(listOf(Triple(2, 3, 'i'), Triple(8, 9, 'c')), styles)
    }

    @Test fun aloneStarStays() {
        assertEquals("2 * 3 = 6", Markup.parse("2 * 3 = 6").first)
    }

    @Test fun speedLine() {
        assertTrue(Markup.isSpeedLine("[30 tokens, 5.3 tok/s]"))
        assertFalse(Markup.isSpeedLine("[osyr agenda change --event=8950db]"))
    }
}
