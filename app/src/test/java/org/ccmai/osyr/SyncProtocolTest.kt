package org.ccmai.osyr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncProtocolTest {
    @Test fun digitsAskAndSay() {
        assertEquals(SyncLine.Digits("042917"), SyncProtocol.parseLine("""{"t": "digits", "digits": "042917"}"""))
        assertEquals(SyncLine.Ask("'laptop' forgot 'tablet' and sends a new key. Accept it?"),
            SyncProtocol.parseLine("""{"t": "ask", "question": "'laptop' forgot 'tablet' and sends a new key. Accept it?"}"""))
        assertEquals(SyncLine.Say("Waiting"), SyncProtocol.parseLine("""{"t": "say", "text": "Waiting"}"""))
    }

    @Test fun digitsMustBeSixDigits() {
        assertEquals(SyncLine.Other, SyncProtocol.parseLine("""{"t": "digits", "digits": "12345a"}"""))
        assertEquals(SyncLine.Other, SyncProtocol.parseLine("""{"t": "digits", "digits": "1234567"}"""))
    }

    @Test fun garbageIsOther() {
        assertEquals(SyncLine.Other, SyncProtocol.parseLine("Traceback (most recent call last):"))
        assertEquals(SyncLine.Other, SyncProtocol.parseLine("""{"t": "nothing"}"""))
    }

    @Test fun nowResult() {
        val line = SyncProtocol.parseLine("""{"t": "result", "ok": true, "code": "OK", "sent": 2, "received": 3,
            "deleted": 0, "conflicts": ["note shopping.md: kept twice (from laptop)"], "warnings": ["w1"],
            "key_question": "Accept?", "at": 1765100000}""") as SyncLine.Done
        val r = line.result
        assertTrue(r.ok)
        assertEquals(2, r.sent)
        assertEquals(3, r.received)
        assertEquals(listOf("note shopping.md: kept twice (from laptop)"), r.conflicts)
        assertEquals("Accept?", r.keyQuestion)
        assertEquals(1765100000L, r.at)
        val text = SyncProtocol.describe(r, "today")
        assertTrue(text, text.startsWith("today: 2 sent, 3 received, 1 changed on two devices, 1 warning."))
        assertTrue(text.contains("Waiting for your answer: Accept?"))
        assertTrue(text.contains("Note: w1"))
    }

    @Test fun statusResult() {
        val r = SyncProtocol.result(JSONObject("""{"ok": true, "joined": true, "crypto": "ok", "server": "https://x/osyr-sync",
            "name": "phone", "devices": ["laptop", "phone"], "last": {"ok": true, "sent": 1, "received": 0}}"""))
        assertTrue(r.joined)
        assertEquals(listOf("laptop", "phone"), r.devices)
        assertEquals(1, r.last!!.sent)
        assertNull(r.keyQuestion)
    }

    @Test fun failureShowsItsText() {
        val r = SyncProtocol.result(JSONObject("""{"ok": false, "code": "SYNC_REFUSED", "text": "The sync server refused this phone."}"""))
        assertFalse(r.ok)
        assertEquals("The sync server refused this phone.", SyncProtocol.describe(r))
    }

    @Test fun nullQuestionIsNone() {
        val r = SyncProtocol.result(JSONObject("""{"ok": true, "key_question": null}"""))
        assertNull(r.keyQuestion)
    }

    @Test fun cleansWhatItShows() {
        val l = SyncProtocol.parseLine("{\"t\": \"ask\", \"question\": \"A‮B\"}") as SyncLine.Ask
        assertEquals("AB", l.question)
    }

    @Test fun conflictsNotice() {
        assertNull(SyncProtocol.conflictsText(SyncResult(true, "OK", "")))
        assertTrue(SyncProtocol.conflictsText(SyncResult(true, "OK", "", conflicts = listOf("a", "b")))!!.startsWith("2 items"))
    }

    @Test fun requestsAndSpacing() {
        val j = JSONObject(SyncProtocol.joinRequest(" https://ccmai.org/osyr-sync ", " ABCD EFGH ", "Pixel"))
        assertEquals("https://ccmai.org/osyr-sync", j.getString("server"))
        assertEquals("ABCD EFGH", j.getString("code"))
        assertEquals("yes", JSONObject(SyncProtocol.answer("yes")).getString("answer"))
        assertEquals("042 917", SyncProtocol.spaced("042917"))
    }
}
