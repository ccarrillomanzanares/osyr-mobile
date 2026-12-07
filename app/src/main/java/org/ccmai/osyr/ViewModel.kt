package org.ccmai.osyr

import org.json.JSONArray
import org.json.JSONObject

/** One block of a part of a document, as phone_view.py splits it (the markdown is never parsed here). */
data class Block(
    val kind: String,              // heading, para, item, quote, code, table, rule
    val text: String = "",
    val depth: Int = 0,            // item: the indent
    val marker: String = "",       // item: "-", "*", "1." ...
    val lines: List<String> = emptyList(),        // code
    val rows: List<List<String>> = emptyList(),   // table
    val header: Boolean = false,
)

data class Part(val ref: String, val text: String, val blocks: List<Block>)

data class Row(val ref: String, val text: String, val detail: String, val canChoose: Boolean)

/** What is on show for one application. Every string is clean(). */
data class ViewDoc(
    val app: String,
    val kind: String,              // "document" or "list"
    val title: String,
    val status: String,
    val parts: List<Part>,
    val rows: List<Row>,
    val request: String,           // the {"call","args"} on show, as JSON: to come back to it
)

/** The result of `phone_view.py fetch|choose|goto|close`. */
sealed class ViewResult {
    abstract val app: String
    data class Show(val doc: ViewDoc) : ViewResult() { override val app get() = doc.app }
    data class Closed(override val app: String) : ViewResult()
    data class Message(override val app: String, val text: String) : ViewResult()
    data class Invalid(override val app: String, val reason: String) : ViewResult()
}

object ViewParser {
    fun parse(line: String, fallbackApp: String = ""): ViewResult {
        val j = try {
            JSONObject(line)
        } catch (e: Exception) {
            return ViewResult.Invalid(fallbackApp, "not JSON")
        }
        val app = clean(j.optString("app", fallbackApp))
        if (j.optBoolean("close", false)) return ViewResult.Closed(app)
        val view = j.optJSONObject("view")
        if (view == null) {
            val m = clean(j.optString("message", "This cannot be shown."))
            return ViewResult.Message(app, m)
        }
        val kind = view.optString("kind")
        val title = clean(view.optString("title")).ifBlank { app }
        val status = clean(view.optString("status"))
        val request = j.optJSONObject("request")?.toString() ?: ""
        return when (kind) {
            "document" -> ViewResult.Show(ViewDoc(app, kind, title, status, parts(view.optJSONArray("parts")),
                emptyList(), request))
            "list" -> ViewResult.Show(ViewDoc(app, kind, title, status, emptyList(), rows(view.optJSONArray("items")),
                request))
            else -> ViewResult.Message(app, "This cannot be shown.")
        }
    }

    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun parts(a: JSONArray?): List<Part> = objects(a).map { p ->
        Part(clean(p.optString("ref")), clean(p.optString("text")), objects(p.optJSONArray("blocks")).map(::block))
    }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { clean(a.optString(it)) }

    private fun block(b: JSONObject): Block {
        val rows = b.optJSONArray("rows")?.let { r -> (0 until r.length()).map { strings(r.optJSONArray(it)) } }
        return Block(
            kind = clean(b.optString("k")),
            text = clean(b.optString("text")),
            depth = b.optInt("depth", 0),
            marker = clean(b.optString("marker")),
            lines = strings(b.optJSONArray("lines")),
            rows = rows ?: emptyList(),
            header = b.optBoolean("header", false),
        )
    }

    private fun rows(a: JSONArray?): List<Row> = objects(a).map { r ->
        val c = r.optJSONObject("choose")
        Row(clean(r.optString("ref")), clean(r.optString("text")), clean(r.optString("detail", "")),
            c != null && c.optString("call").isNotEmpty())
    }
}

/** A table as monospace text: columns padded to the widest cell, a rule under the header. */
fun tableText(rows: List<List<String>>, header: Boolean): String {
    val cols = rows.maxOfOrNull { it.size } ?: return ""
    val widths = IntArray(cols) { c -> rows.maxOf { (it.getOrNull(c) ?: "").length } }
    val out = StringBuilder()
    rows.forEachIndexed { i, r ->
        out.append((0 until cols).joinToString(" | ") { c -> (r.getOrNull(c) ?: "").padEnd(widths[c]) }.trimEnd())
        out.append('\n')
        if (i == 0 && header) out.append(widths.joinToString("-+-") { "-".repeat(it) }).append('\n')
    }
    return out.toString().trimEnd('\n')
}
