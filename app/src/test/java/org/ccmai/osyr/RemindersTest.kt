package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemindersTest {
    @Test fun parsesDueAndNext() {
        val a = Reminders.parse("""{"due": [{"title": "Dentist", "when": "Tue 2026-12-08 17:00-18:00", "missed": false}], "next": 1765210000000}""")!!
        assertEquals(listOf(Reminders.Due("Dentist", "Tue 2026-12-08 17:00-18:00", false)), a.due)
        assertEquals(1765210000000L, a.next)
    }

    @Test fun nothingNext() {
        val a = Reminders.parse("""{"due": [], "next": null}""")!!
        assertEquals(0, a.due.size)
        assertNull(a.next)
    }

    @Test fun takesTheLastObjectLine() {
        val a = Reminders.parse("some warning\n{\"due\": [], \"next\": 5}\n")!!
        assertEquals(5L, a.next)
    }

    @Test fun cleansWhatItShows() {
        val a = Reminders.parse("{\"due\": [{\"title\": \"A\u202eB\", \"when\": \"x\", \"missed\": true}], \"next\": null}")!!
        assertEquals("AB", a.due[0].title)
    }

    @Test fun garbageIsNull() {
        assertNull(Reminders.parse("Traceback ..."))
    }
}
