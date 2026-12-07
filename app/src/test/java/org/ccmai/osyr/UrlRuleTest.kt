package org.ccmai.osyr

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UrlRuleTest {
    private fun ok(u: String) = assertNull(u, UrlRule.problem(u))
    private fun bad(u: String) = assertNotNull(u, UrlRule.problem(u))

    @Test fun httpsAlwaysAllowed() {
        ok("https://ccmai.org:8443/v1")
        ok("https://203.0.113.5")
        ok("  https://example.com  ")
    }

    @Test fun httpOnlyForPrivateOrLoopback() {
        ok("http://localhost:8080")
        ok("http://127.0.0.1:8080")
        ok("http://10.1.2.3")
        ok("http://172.16.0.1")
        ok("http://172.31.255.255")
        ok("http://192.168.1.20:8080/v1")
        ok("http://169.254.1.1")
        ok("http://[::1]:8080")
        ok("http://[fd12:3456::1]")
        ok("http://[fe80::1]")
        bad("http://172.32.0.1")
        bad("http://172.15.0.1")
        bad("http://192.169.1.1")
        bad("http://8.8.8.8")
        bad("http://ccmai.org")
        bad("http://[2001:db8::1]")
        bad("http://10.0.0.1.evil.com")
        bad("http://192.168.1.1@evil.com")
        bad("http://localhost.evil.com")
    }

    @Test fun otherSchemesAndJunkRefused() {
        bad("ftp://example.com")
        bad("example.com")
        bad("")
        bad("https://")
        bad("https://user:pw@example.com")
        bad("http://999.1.1.1")
    }
}
