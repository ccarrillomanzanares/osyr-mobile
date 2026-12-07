package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LineRingTest {
    @Test fun keepsOnlyTheLastLines() {
        val f = Files.createTempFile("ring", ".log").toFile()
        f.delete()
        val ring = LineRing(f, keep = 5)
        for (i in 1..23) ring.add("line $i")
        val lines = ring.read().lines().filter { it.isNotEmpty() }
        assertEquals((19..23).map { "line $it" }, lines)
        assertTrue(f.readLines().size <= 10)  // the file itself stays bounded
    }

    @Test fun survivesARestart() {
        val f = Files.createTempFile("ring", ".log").toFile()
        f.delete()
        LineRing(f, keep = 5).add("before")
        val again = LineRing(f, keep = 5)
        again.add("after")
        assertEquals("before\nafter\n", again.read())
    }

    @Test fun emptyWhenNothingWasWritten() {
        val f = Files.createTempFile("ring", ".log").toFile()
        f.delete()
        assertEquals("", LineRing(f).read())
    }
}
