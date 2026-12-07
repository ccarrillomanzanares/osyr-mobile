package org.ccmai.osyr

import org.json.JSONArray
import org.json.JSONObject

/** What phone_sync.py ends with: the outcome of one command (status, join, now, devices, off). */
data class SyncResult(
    val ok: Boolean,
    val code: String,
    val text: String,
    val sent: Int = 0,
    val received: Int = 0,
    val deleted: Int = 0,
    val conflicts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val keyQuestion: String? = null,
    val rotated: String? = null,
    val at: Long = 0,
    // status
    val joined: Boolean = false,
    val unfinished: Boolean = false,
    val server: String = "",
    val name: String = "",
    val devices: List<String> = emptyList(),
    val crypto: String = "",
    val cryptoDetail: String = "",
    val last: SyncResult? = null,
    // devices
    val lines: List<String> = emptyList(),
)

/** One line phone_sync.py writes. */
sealed class SyncLine {
    data class Say(val text: String) : SyncLine()
    data class Digits(val digits: String) : SyncLine()
    data class Ask(val question: String) : SyncLine()
    data class Done(val result: SyncResult) : SyncLine()
    object Other : SyncLine()
}

/** phone_sync.py's line protocol (pure: tested on the JVM). Everything shown is cleaned. */
object SyncProtocol {
    const val DEFAULT_SERVER = "https://ccmai.org/osyr-sync"

    fun parseLine(line: String): SyncLine {
        val j = try { JSONObject(line) } catch (e: Exception) { return SyncLine.Other }
        return when (j.optString("t")) {
            "say" -> SyncLine.Say(clean(j.optString("text")))
            "digits" -> {
                val d = j.optString("digits")
                if (Regex("[0-9]{6}").matches(d)) SyncLine.Digits(d) else SyncLine.Other
            }
            "ask" -> SyncLine.Ask(clean(j.optString("question")))
            "result" -> SyncLine.Done(result(j))
            else -> SyncLine.Other
        }
    }

    private fun strings(a: JSONArray?): List<String> =
        (0 until (a?.length() ?: 0)).map { clean(a!!.optString(it)) }.filter { it.isNotEmpty() }

    private fun opt(j: JSONObject, key: String): String? =
        if (j.has(key) && !j.isNull(key)) clean(j.optString(key)).takeIf { it.isNotEmpty() } else null

    fun result(j: JSONObject): SyncResult = SyncResult(
        ok = j.optBoolean("ok"),
        code = clean(j.optString("code")),
        text = clean(j.optString("text")),
        sent = j.optInt("sent"),
        received = j.optInt("received"),
        deleted = j.optInt("deleted"),
        conflicts = strings(j.optJSONArray("conflicts")),
        warnings = strings(j.optJSONArray("warnings")),
        keyQuestion = opt(j, "key_question"),
        rotated = opt(j, "rotated"),
        at = j.optLong("at"),
        joined = j.optBoolean("joined"),
        unfinished = j.optBoolean("unfinished"),
        server = clean(j.optString("server")),
        name = clean(j.optString("name")),
        devices = strings(j.optJSONArray("devices")),
        crypto = clean(j.optString("crypto")),
        cryptoDetail = clean(j.optString("detail")),
        last = j.optJSONObject("last")?.let { result(it) },
        lines = strings(j.optJSONArray("lines")),
    )

    /** "123 456": easier to compare with the laptop's screen. */
    fun spaced(digits: String): String = if (digits.length == 6) digits.substring(0, 3) + " " + digits.substring(3) else digits

    /** A sync's outcome in a few lines, for the Sync screen; [whenText] (the time it ran) goes first. */
    fun describe(r: SyncResult, whenText: String = ""): String {
        val head = if (whenText.isEmpty()) "" else "$whenText: "
        if (!r.ok) return head + r.text.ifEmpty { "Sync failed (${r.code})." }
        val out = mutableListOf<String>()
        val parts = mutableListOf("${r.sent} sent", "${r.received} received")
        if (r.deleted > 0) parts += "${r.deleted} deleted"
        if (r.conflicts.isNotEmpty()) parts += "${r.conflicts.size} changed on two devices"
        if (r.warnings.isNotEmpty()) parts += "${r.warnings.size} warning" + if (r.warnings.size == 1) "" else "s"
        out += head + parts.joinToString(", ") + "."
        r.rotated?.let { out += it }
        r.keyQuestion?.let { out += "Waiting for your answer: $it" }
        r.conflicts.forEach { out += "Changed on two devices, both kept: $it" }
        r.warnings.forEach { out += "Note: $it" }
        return out.joinToString("\n")
    }

    /** The notification's text for conflicts (null: none to tell). */
    fun conflictsText(r: SyncResult): String? = when (r.conflicts.size) {
        0 -> null
        1 -> "Changed on two devices, both versions kept: ${r.conflicts[0]}"
        else -> "${r.conflicts.size} items changed on two devices; both versions of each were kept."
    }

    /** The join request line: server, code and name, as the helper reads them. */
    fun joinRequest(server: String, code: String, name: String): String =
        JSONObject().put("server", server.trim()).put("code", code.trim()).put("name", name.trim()).toString()

    fun answer(word: String): String = JSONObject().put("answer", word).toString()
}
