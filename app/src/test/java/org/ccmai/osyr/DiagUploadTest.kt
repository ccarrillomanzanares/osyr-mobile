package org.ccmai.osyr

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class DiagUploadTest {
    private fun bundle(): File = Files.createTempFile("report", ".tar.gz").toFile().also { it.writeBytes(ByteArray(5000) { i -> i.toByte() }) }

    /** A receiver that answers [code] with [body] and remembers what it was sent. */
    private class Fake(val code: Int, val body: String) {
        var headers: Map<String, String> = emptyMap()
        var received = 0
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/osyr-diag/upload") { ex ->
                headers = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
                received = ex.requestBody.readAllBytes().size
                val b = (body + "\n").toByteArray()
                ex.sendResponseHeaders(code, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }
            start()
        }
        val url get() = "http://127.0.0.1:${server.address.port}/osyr-diag/upload"
        fun stop() = server.stop(0)
    }

    @Test fun sendsTheBundleWithTheReceiversHeaders() {
        val f = Fake(200, "20261207-120000-android-Test-ab12cd.tar.gz")
        try {
            val r = DiagUpload.upload(bundle(), f.url, "secret-token-0123456789", "android-Test")
            assertEquals(UploadResult.Sent("20261207-120000-android-Test-ab12cd.tar.gz"), r)
            assertEquals(5000, f.received)
            assertEquals("Bearer secret-token-0123456789", f.headers["authorization"])
            assertEquals("android-Test", f.headers["x-osyr-host"])
            assertEquals("5000", f.headers["content-length"])
        } finally { f.stop() }
    }

    @Test fun refusalsAreSaidPlainly() {
        for ((code, word) in listOf(403 to "did not accept", 429 to "too many uploads", 413 to "too large", 507 to "full")) {
            val f = Fake(code, if (code == 429) "too many uploads, wait a few seconds" else "x")
            try {
                val r = DiagUpload.upload(bundle(), f.url, "t", "android-Test")
                assertTrue("$code: $r", r is UploadResult.Failed && r.reason.contains(word))
            } finally { f.stop() }
        }
    }

    @Test fun noServerIsAPlainFailure() {
        val r = DiagUpload.upload(bundle(), "http://127.0.0.1:1/osyr-diag/upload", "t", "android-Test")
        assertTrue(r is UploadResult.Failed && r.reason.startsWith("Could not reach"))
    }

    @Test fun onlyHttpsExceptLoopbackHttp() {
        assertNull(DiagUpload.urlProblem("https://ccmai.org/osyr-diag/upload"))
        assertNull(DiagUpload.urlProblem("http://127.0.0.1:8091/osyr-diag/upload"))
        assertNotNull(DiagUpload.urlProblem("http://ccmai.org/osyr-diag/upload"))
        assertNotNull(DiagUpload.urlProblem("http://192.168.1.5/osyr-diag/upload"))
        assertNotNull(DiagUpload.urlProblem("ftp://127.0.0.1/x"))
        val r = DiagUpload.upload(bundle(), "http://example.org/x", "t", "h")
        assertTrue(r is UploadResult.Failed && r.reason.contains("only https"))
    }

    @Test fun hostHeaderIsClean() {
        assertEquals("android-Pixel-8-Pro", DiagUpload.hostHeader("Pixel 8 Pro"))
        assertEquals("android-phone", DiagUpload.hostHeader("  "))
        assertEquals("android-SM-S921B", DiagUpload.hostHeader("SM-S921B"))
        assertTrue(DiagUpload.hostHeader("A very long phone model name that goes on").length <= 32)
        assertTrue(DiagUpload.hostHeader("é\n; drop").matches(Regex("[A-Za-z0-9_-]+")))
    }

    @Test fun readsTheFileListOfThePythonSide() {
        val out = "warning\n{\"files\": [{\"name\": \"description.txt\", \"bytes\": 12}, {\"name\": \"apps/summary.txt\", \"bytes\": 2048}], \"size\": 900}\n"
        assertEquals(listOf(ReportFile("description.txt", 12), ReportFile("apps/summary.txt", 2048)), DiagUpload.parseFiles(out))
        assertNull(DiagUpload.parseFiles("nothing"))
        assertEquals("1 KB", DiagUpload.kb(12))
        assertEquals("2 KB", DiagUpload.kb(2048))
    }

    /** Against OSYR's real receiver (scripts/diag-server.py) on 127.0.0.1 with a temporary token, if it is checked out. */
    @Test fun againstTheRealReceiver() {
        val script = File(System.getenv("OSYR_DIAG_SERVER") ?: (System.getProperty("user.home") + "/osyr/scripts/diag-server.py"))
        assumeTrue("no diag-server.py to run", script.isFile)
        val dir = Files.createTempDirectory("diag-recv").toFile()
        val token = File(dir, "token").also { it.writeText("test-token-0123456789abcdef\n") }
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val proc = ProcessBuilder("python3", "-I", script.path, "--port", port.toString(), "--dir", File(dir, "reports").path,
            "--token-file", token.path).redirectErrorStream(true).redirectOutput(File(dir, "server.log")).start()
        try {
            val url = "http://127.0.0.1:$port/osyr-diag/upload"
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            var r: UploadResult
            do {
                r = DiagUpload.upload(bundle(), url, "test-token-0123456789abcdef", "android-Test Phone")
                if (r is UploadResult.Sent) break
                Thread.sleep(300)
            } while (System.nanoTime() < deadline && (r as UploadResult.Failed).reason.startsWith("Could not reach"))
            assertTrue(r.toString(), r is UploadResult.Sent)
            val name = (r as UploadResult.Sent).name
            assertTrue(name, name.matches(Regex("""\d{8}-\d{6}-android-TestPhone-[0-9a-f]{6}\.tar\.gz""")))
            assertTrue(File(dir, "reports/$name").isFile)
            // the receiver's rate limit (10 s between uploads from one address) is a plain sentence too
            val again = DiagUpload.upload(bundle(), url, "test-token-0123456789abcdef", "android-Test")
            assertTrue(again.toString(), again is UploadResult.Failed && again.reason.contains("wait"))
            val bad = DiagUpload.upload(bundle(), url, "wrong-token", "android-Test")
            assertTrue(bad.toString(), bad is UploadResult.Failed && bad.reason.contains("did not accept"))
        } finally {
            proc.destroy()
            dir.deleteRecursively()
        }
    }
}
