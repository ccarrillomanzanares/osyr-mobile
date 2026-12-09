package org.ccmai.osyr

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** One file of the report, as shown to the person before it is sent. */
data class ReportFile(val name: String, val bytes: Long)

/** What phone_diag.py built: the .tar.gz and what is in it. */
data class ReportBundle(val file: File, val files: List<ReportFile>)

/** The result of an upload: the report's name on success, otherwise a plain reason. */
sealed class UploadResult {
    data class Sent(val name: String) : UploadResult()
    data class Failed(val reason: String) : UploadResult()
}

/** Sending the report to the diagnostics receiver (the laptop's osyr-diag does the same with curl). */
object DiagUpload {
    const val MAX_BYTES = 64L * 1024 * 1024  // the receiver's limit

    /** Null if the address is acceptable: https, or http only to 127.0.0.1 (a receiver started for a test). */
    fun urlProblem(raw: String): String? {
        val uri = try { URI(raw.trim()) } catch (e: Exception) { return "not a valid address" }
        val host = uri.host ?: return "the address has no host"
        return when (uri.scheme?.lowercase()) {
            "https" -> null
            "http" -> if (host == "127.0.0.1") null else "only https is allowed"
            else -> "only https is allowed"
        }
    }

    /** X-OSYR-Host: "android-" and the phone's model, letters, digits, "-" and "_" only (the receiver keeps 32). */
    fun hostHeader(model: String): String {
        val clean = model.trim().replace(Regex("[^A-Za-z0-9_]+"), "-").trim('-')
        return ("android-" + clean.ifEmpty { "phone" }).take(32).trimEnd('-')
    }

    /** The "files" of the JSON line phone_diag.py prints. Null if it is not that line. */
    fun parseFiles(output: String): List<ReportFile>? {
        val line = output.lines().lastOrNull { it.trimStart().startsWith("{") } ?: return null
        return try {
            val arr = JSONObject(line).getJSONArray("files")
            (0 until arr.length()).map { arr.getJSONObject(it).let { f -> ReportFile(f.getString("name"), f.getLong("bytes")) } }
        } catch (e: Exception) {
            null
        }
    }

    /** "12 KB", at least 1. */
    fun kb(bytes: Long): String = "${maxOf(1L, (bytes + 1023) / 1024)} KB"

    /** What the receiver's refusal means, in plain words. [body] is its one-line text. */
    fun failure(code: Int, body: String): String {
        val said = body.trim().take(200)
        return when (code) {
            403 -> "The report server did not accept this app's key to send reports. This build of the app may be out of date."
            411, 400 -> "The report server did not understand the upload ($code: $said). Try again."
            413 -> "The report is too large for the server (the limit is 64 MB)."
            429 -> "The report server says: ${said.ifEmpty { "too many reports" }}. Try again later."
            507 -> "The report server is full. Tell the owner, it needs space."
            in 500..599 -> "The report server had a problem ($code). Try again later."
            else -> "The report server answered $code${if (said.isEmpty()) "" else ": $said"}."
        }
    }

    /** What a network failure means, in plain words. */
    fun networkFailure(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Could not find the report server: is the phone online?"
        is java.net.SocketTimeoutException -> "The report server did not answer in time. Check the connection and try again."
        is javax.net.ssl.SSLException -> "Could not make a safe connection to the report server (${e.javaClass.simpleName})."
        else -> "Could not reach the report server (${e.javaClass.simpleName}). Check the connection and try again."
    }

    /** Sends [file]. The token goes in a header only, never in the address or a log. Blocking: not for the main thread. */
    fun upload(file: File, url: String, token: String, host: String): UploadResult {
        urlProblem(url)?.let { return UploadResult.Failed("Reports cannot be sent: $it.") }
        if (file.length() > MAX_BYTES) return UploadResult.Failed(failure(413, ""))
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 20_000
                c.readTimeout = 120_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("Authorization", "Bearer $token")
                c.setRequestProperty("X-OSYR-Host", host)
                c.setRequestProperty("Content-Type", "application/gzip")
                c.setFixedLengthStreamingMode(file.length())  // the receiver wants Content-Length
                file.inputStream().use { input -> c.outputStream.use { input.copyTo(it) } }
                val code = c.responseCode
                val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code == 200 && body.isNotBlank()) UploadResult.Sent(body.trim().take(200))
                else if (code in 200..299) UploadResult.Sent("")
                else UploadResult.Failed(failure(code, body))
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            UploadResult.Failed(networkFailure(e))
        }
    }
}
