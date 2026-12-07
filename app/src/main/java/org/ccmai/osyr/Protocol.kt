package org.ccmai.osyr

import org.json.JSONObject

/** Removes what must never reach the screen from a string that came from Python: control characters (except
 *  newline and tab) and the Unicode bidi override/isolate/mark characters that can disguise text. */
fun clean(s: String): String {
    val out = StringBuilder(s.length)
    for (c in s) {
        val code = c.code
        val control = (code < 0x20 && c != '\n' && c != '\t') || code in 0x7F..0x9F
        val bidi = code in 0x202A..0x202E || code in 0x2066..0x2069 ||
            code == 0x200E || code == 0x200F || code == 0x061C
        if (!control && !bidi) out.append(c)
    }
    return out.toString()
}

/** What the Python side sends, one JSON object a line (see osyr_phone.py). Every string is already clean(). */
sealed class Event {
    object Ready : Event()
    data class Say(val line: String) : Event()
    data class Text(val piece: String) : Event()
    data class Ask(val question: String, val always: Boolean) : Event()
    data class Other(val kind: String) : Event()
    object Done : Event()
    data class Error(val message: String) : Event()
    data class Invalid(val reason: String) : Event()
}

object Protocol {
    fun parse(line: String): Event {
        val j = try {
            JSONObject(line)
        } catch (e: Exception) {
            return Event.Invalid("not JSON")
        }
        return when (val t = j.optString("t")) {
            "ready" -> Event.Ready
            "say" -> Event.Say(clean(j.optString("line")))
            "text" -> Event.Text(clean(j.optString("piece")))
            "ask" -> Event.Ask(clean(j.optString("question")), j.optBoolean("always", false))
            "event" -> Event.Other(clean(j.optString("kind")))
            "done" -> Event.Done
            "error" -> Event.Error(clean(j.optString("message")))
            else -> Event.Invalid("unknown type '${clean(t)}'")
        }
    }

    fun start(p: ProviderConfig): String = JSONObject()
        .put("t", "start")
        .put("provider", JSONObject()
            .put("name", "server").put("url", p.url).put("model", p.model)
            .put("api_key", p.apiKey).put("context", p.context)
            .put("key_header", p.keyHeader))
        .toString()

    fun message(text: String): String = JSONObject().put("t", "message").put("text", text).toString()

    /** answer: "yes", "no" or "always". */
    fun answer(answer: String): String =
        JSONObject().put("t", "answer").put("answer", answer).put("said", "").toString()

    fun newConversation(): String = JSONObject().put("t", "new").toString()
}
