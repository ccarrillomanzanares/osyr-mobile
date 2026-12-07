package org.ccmai.osyr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test fun parsesEachEvent() {
        assertEquals(Event.Ready, Protocol.parse("""{"t":"ready"}"""))
        assertEquals(Event.Say("ran notes"), Protocol.parse("""{"t":"say","line":"ran notes"}"""))
        assertEquals(Event.Text("Hel"), Protocol.parse("""{"t":"text","piece":"Hel"}"""))
        assertEquals(Event.Ask("Delete?", true), Protocol.parse("""{"t":"ask","question":"Delete?","always":true}"""))
        assertEquals(Event.Ask("Send?", false), Protocol.parse("""{"t":"ask","question":"Send?"}"""))
        assertEquals(Event.Other("tool"), Protocol.parse("""{"t":"event","kind":"tool","data":{"a":1}}"""))
        assertEquals(Event.Done, Protocol.parse("""{"t":"done"}"""))
        assertEquals(Event.Error("boom"), Protocol.parse("""{"t":"error","message":"boom"}"""))
    }

    @Test fun badLinesAreInvalid() {
        assertTrue(Protocol.parse("not json") is Event.Invalid)
        assertTrue(Protocol.parse("""{"t":"nope"}""") is Event.Invalid)
        assertTrue(Protocol.parse("{}") is Event.Invalid)
    }

    @Test fun stringsFromPythonAreCleaned() {
        val e = Protocol.parse("""{"t":"ask","question":"Pay‮ 5\u0007 euro\n\ttoday","always":false}""")
        assertEquals(Event.Ask("Pay 5 euro\n\ttoday", false), e)
    }

    @Test fun cleanRemovesControlAndBidi() {
        assertEquals("ab\n\tc", clean("a\u0000b\n\tc\u001b"))
        for (cp in listOf(0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069, 0x200E, 0x200F, 0x061C)) {
            assertEquals("xy", clean("x" + cp.toChar() + "y"))
        }
        assertEquals("hola, ñ, 日本, 😀", clean("hola, ñ, 日本, 😀"))
        assertEquals("ab", clean("a\u007F\u0085b"))
    }

    @Test fun encodesStart() {
        val p = ProviderConfig("https://h.example/v1", "sk-1", "m", 8192)
        val j = JSONObject(Protocol.start(p))
        assertEquals("start", j.getString("t"))
        val pr = j.getJSONObject("provider")
        assertEquals("server", pr.getString("name"))
        assertEquals("https://h.example/v1", pr.getString("url"))
        assertEquals("m", pr.getString("model"))
        assertEquals("sk-1", pr.getString("api_key"))
        assertEquals(8192, pr.getInt("context"))
        assertEquals(32768, ProviderConfig("u", "", "").context)
    }

    @Test fun encodesMessagesAndAnswers() {
        val m = JSONObject(Protocol.message("hi \"there\"\nline 2"))
        assertEquals("message", m.getString("t"))
        assertEquals("hi \"there\"\nline 2", m.getString("text"))
        assertTrue(!Protocol.message("a\nb").contains('\n'))  // one line each
        val a = JSONObject(Protocol.answer("always"))
        assertEquals("answer", a.getString("t"))
        assertEquals("always", a.getString("answer"))
        assertEquals("new", JSONObject(Protocol.newConversation()).getString("t"))
    }

    @Test fun keyIsNotInToString() {
        assertTrue(!ProviderConfig("https://h", "secret-key", "m").toString().contains("secret-key"))
    }
}
