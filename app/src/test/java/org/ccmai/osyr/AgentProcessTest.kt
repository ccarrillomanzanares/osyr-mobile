package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A stream in memory: the test plays the Python side. */
class FakeChannel : Channel {
    val fromPython = LinkedBlockingQueue<String>()  // "\u0000EOF" ends the stream
    val toPython = LinkedBlockingQueue<String>()
    @Volatile var closed = false
    override fun readLine(): String? = fromPython.take().let { if (it == EOF) null else it }
    override fun writeLine(line: String) { toPython.put(line) }
    override fun close() { closed = true; fromPython.put(EOF) }
    companion object { const val EOF = "\u0000EOF" }
}

class RecordingListener : AgentListener {
    val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    val exited = CountDownLatch(1)
    override fun onReady() { log.add("ready") }
    override fun onSay(line: String) { log.add("say:$line") }
    override fun onText(piece: String) { log.add("text:$piece") }
    override fun onAsk(question: String, always: Boolean) { log.add("ask:$question:$always") }
    override fun onDone() { log.add("done") }
    override fun onError(message: String) { log.add("error:$message") }
    override fun onExit(reason: String) { log.add("exit"); exited.countDown() }
}

class AgentProcessTest {
    private val provider = ProviderConfig("https://h", "k", "m")

    @Test fun routesEventsInOrderAndSendsStartFirst() {
        val ch = FakeChannel()
        val l = RecordingListener()
        val p = AgentProcess({ ch }, { it() }, l)
        p.start(provider)
        assertTrue(ch.toPython.poll(2, TimeUnit.SECONDS)!!.contains("\"start\""))
        for (line in listOf(
            """{"t":"ready"}""",
            """{"t":"say","line":"ran‮ notes"}""",
            """{"t":"text","piece":"Hel"}""",
            """{"t":"text","piece":"lo"}""",
            """{"t":"event","kind":"x","data":{}}""",
            "garbage",
            """{"t":"ask","question":"Delete note?","always":true}""",
            """{"t":"error","message":"oops"}""",
            """{"t":"done"}""",
        )) ch.fromPython.put(line)
        ch.fromPython.put(FakeChannel.EOF)
        assertTrue(l.exited.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf("ready", "say:ran notes", "text:Hel", "text:lo", "ask:Delete note?:true", "error:oops", "done", "exit"),
            l.log.toList(),
        )
    }

    @Test fun writesGoOutInOrder() {
        val ch = FakeChannel()
        val p = AgentProcess({ ch }, { it() }, RecordingListener())
        p.start(provider)
        p.send(Protocol.message("one"))
        p.send(Protocol.answer("yes"))
        val got = (1..3).map { ch.toPython.poll(2, TimeUnit.SECONDS) }
        assertTrue(got[0]!!.contains("start"))
        assertTrue(got[1]!!.contains("one"))
        assertTrue(got[2]!!.contains("answer"))
        p.stop()
    }

    @Test fun openFailureIsReportedAsExit() {
        val l = RecordingListener()
        AgentProcess({ throw RuntimeException("no python") }, { it() }, l).start(provider)
        assertTrue(l.exited.await(2, TimeUnit.SECONDS))
    }

    @Test fun stopSilencesEverything() {
        val ch = FakeChannel()
        val l = RecordingListener()
        val p = AgentProcess({ ch }, { it() }, l)
        p.start(provider)
        ch.toPython.poll(2, TimeUnit.SECONDS)
        p.stop()
        p.route("""{"t":"text","piece":"late"}""")
        Thread.sleep(100)
        assertTrue(ch.closed)
        assertFalse(l.log.contains("text:late"))
        assertFalse(l.log.contains("exit"))
    }

    @Test fun chatSessionFollowsTheTurn() {
        val ch = FakeChannel()
        val s = ChatSession { listener -> AgentProcess({ ch }, { it() }, listener) }
        s.start(provider)
        assertEquals(ChatSession.State.STARTING, s.state)
        s.onReady()
        assertTrue(s.canSend)
        s.send("hi")
        assertFalse(s.canSend)  // until done
        s.onText("Hel"); s.onText("lo")
        s.onSay("did a thing")
        s.onText("more")
        s.onAsk("Sure?", false)
        assertEquals("Sure?" to false, s.pendingAsk)
        s.answer("no")
        assertEquals(null, s.pendingAsk)
        assertFalse(s.canSend)
        s.onDone()
        assertTrue(s.canSend)
        assertEquals(
            listOf("PERSON:hi", "OSYR:Hello", "SAY:did a thing", "OSYR:more"),
            s.items.map { "${it.kind}:${it.text}" },
        )
        val sent = generateSequence { ch.toPython.poll(1, TimeUnit.SECONDS) }.take(3).toList()
        assertTrue(sent[2].contains("\"no\""))
        s.onExit("died")
        assertEquals(ChatSession.State.DEAD, s.state)
        assertFalse(s.canSend)
        assertEquals(ChatItem.Kind.ERROR, s.items.last().kind)
        s.shutdown()
    }
}
