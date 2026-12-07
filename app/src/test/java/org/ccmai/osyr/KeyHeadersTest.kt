package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyHeadersTest {
    @Test fun knownOnes() {
        assertEquals(0, KeyHeaders.indexOf("authorization"))
        assertEquals(1, KeyHeaders.indexOf("x-api-key"))
        assertEquals(KeyHeaders.OTHER, KeyHeaders.indexOf("X-Token"))
        assertEquals("X-API-Key", KeyHeaders.header(1, ""))
    }

    @Test fun otherMustBeAHeaderName() {
        assertEquals("X-Token", KeyHeaders.header(KeyHeaders.OTHER, " X-Token "))
        assertEquals("Authorization", KeyHeaders.header(KeyHeaders.OTHER, "bad: header\n"))
        assertEquals("Authorization", KeyHeaders.header(KeyHeaders.OTHER, ""))
    }

    @Test fun testFindsTheWorkingHeader() {
        assertEquals("X-API-Key", ConnectionCheck.workingHeader(listOf("FAIL server: HTTP 401", "PASS other header: X-API-Key")))
    }
}
