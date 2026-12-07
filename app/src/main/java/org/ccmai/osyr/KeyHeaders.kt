package org.ccmai.osyr

/** The ways a server takes the key: "Authorization: Bearer <key>" (OpenAI and most), X-API-Key (llama-hardened,
 *  behind Caddy), or a header of its own. */
object KeyHeaders {
    val LABELS = listOf("Authorization: Bearer <key>", "X-API-Key: <key>", "Other header…")
    private val HEADERS = listOf("Authorization", "X-API-Key")
    const val OTHER = 2

    fun indexOf(header: String): Int {
        val i = HEADERS.indexOfFirst { it.equals(header.trim(), ignoreCase = true) }
        return if (i >= 0) i else OTHER
    }

    /** The header for the choice; an empty or unusable "other" falls back to Authorization. */
    fun header(position: Int, other: String): String {
        if (position in HEADERS.indices) return HEADERS[position]
        val h = other.trim()
        return if (Regex("[A-Za-z0-9-]{1,64}").matches(h)) h else "Authorization"
    }
}
