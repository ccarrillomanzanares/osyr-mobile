package org.ccmai.osyr

import java.net.InetAddress
import java.net.URI

/** The model server the person chose. [apiKey] lives in memory only; on disk it is encrypted (SettingsStore). */
data class ProviderConfig(
    val url: String,
    val apiKey: String,
    val model: String,
    val context: Int = DEFAULT_CONTEXT,
    /** The header the key goes in: "Authorization" (as "Bearer <key>") or another, e.g. X-API-Key. */
    val keyHeader: String = "Authorization",
) {
    companion object { const val DEFAULT_CONTEXT = 32768 }

    // The key must never reach a log through toString().
    override fun toString() = "ProviderConfig(url=$url, model=$model, context=$context, keyHeader=$keyHeader, apiKey=***)"
}

/** The rule for the server address: https, or http only to this phone's own or a private network address. */
object UrlRule {
    /** Null if the address is acceptable, otherwise the reason. */
    fun problem(raw: String): String? {
        val text = raw.trim()
        val uri = try { URI(text) } catch (e: Exception) { return "Not a valid address" }
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")
        if (host.isNullOrEmpty()) return "The address has no host"
        if (uri.userInfo != null) return "No user name or password in the address"
        return when (uri.scheme?.lowercase()) {
            "https" -> null
            "http" -> if (isPrivateHost(host)) null else "http:// is only allowed for private or local addresses; use https://"
            else -> "The address must start with https://"
        }
    }

    /** localhost, or a loopback / private / link-local address written as a number (no name lookups). */
    fun isPrivateHost(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true)) return true
        val v4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""").matchEntire(host)
        if (v4 != null) {
            val b = v4.groupValues.drop(1).map { it.toInt() }
            if (b.any { it > 255 }) return false
            return b[0] == 127 || b[0] == 10 || (b[0] == 172 && b[1] in 16..31) ||
                (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
        }
        if (host.contains(':') && host.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) {
            val bytes = try { InetAddress.getByName(host).address } catch (e: Exception) { return false }
            if (bytes.size != 16) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val loopback = bytes.take(15).all { it.toInt() == 0 } && bytes[15].toInt() == 1
            return loopback || (b0 and 0xFE) == 0xFC || (b0 == 0xFE && (b1 and 0xC0) == 0x80)
        }
        return false
    }
}
