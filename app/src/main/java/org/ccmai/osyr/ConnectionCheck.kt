package org.ccmai.osyr

import org.json.JSONObject
import java.net.InetAddress
import java.net.URI

/** "Test connection": the server's name as Android finds it, then each step as the assistant's Python sees it
 *  (phone_check.py). Lines to show; never the key. */
object ConnectionCheck {
    /** The header the test found to work when the chosen one was refused (phone_check.py's "header" step). */
    fun workingHeader(lines: List<String>): String? =
        lines.firstOrNull { it.startsWith("PASS other header: ") }?.removePrefix("PASS other header: ")?.trim()

    fun run(py: PythonRuntime, p: ProviderConfig): List<String> {
        val out = mutableListOf<String>()
        val host = try { URI(p.url).host } catch (e: Exception) { null }
        out += try {
            "PASS name (Android): " + InetAddress.getAllByName(host).joinToString { it.hostAddress ?: "?" }
        } catch (e: Exception) {
            "FAIL name (Android): $e"
        }
        try {
            py.ensurePrepared()
            val pb = py.process("-u", "${py.osyrDir.path}/phone_check.py")
            val proc = pb.start()
            proc.outputStream.bufferedWriter().use {
                it.write(JSONObject().put("url", p.url).put("api_key", p.apiKey).put("key_header", p.keyHeader)
                    .put("model", p.model).toString() + "\n")
            }
            proc.inputStream.bufferedReader().forEachLine { line ->
                out += try {
                    val j = JSONObject(line)
                    (if (j.optBoolean("ok")) "PASS " else "FAIL ") + clean(j.optString("step")) + ": " +
                        clean(j.optString("detail"))
                } catch (e: Exception) {
                    clean(line)
                }
            }
            val err = proc.errorStream.bufferedReader().readText()
            if (proc.waitFor() != 0 && err.isNotBlank()) out += clean(err.takeLast(400))
        } catch (e: Exception) {
            out += "FAIL python: $e"
        }
        return out
    }
}
