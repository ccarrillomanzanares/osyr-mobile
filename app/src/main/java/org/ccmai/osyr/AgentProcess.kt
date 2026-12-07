package org.ccmai.osyr

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** A line-oriented connection to the agent program. */
interface Channel {
    fun readLine(): String?   // null at the end
    fun writeLine(line: String)
    fun close()
}

/** What the UI hears, always on the thread [AgentProcess] was given to deliver on. Strings are clean(). */
interface AgentListener {
    fun onReady()
    fun onSay(line: String)
    fun onText(piece: String)
    fun onAsk(question: String, always: Boolean)
    fun onDone()
    fun onError(message: String)
    /** The process ended (or could not start); nothing more comes from it. */
    fun onExit(reason: String)
}

/**
 * Runs the agent program once and talks to it in the line protocol. Reading and writing happen on background
 * threads; the listener is called through [deliver] (the main thread on the phone).
 */
class AgentProcess(
    private val open: () -> Channel,
    private val deliver: (() -> Unit) -> Unit,
    private val listener: AgentListener,
    private val log: (String) -> Unit = {},
) {
    @Volatile private var stopped = false
    @Volatile private var channel: Channel? = null
    private val opened = CountDownLatch(1)
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "osyr-agent-write").apply { isDaemon = true } }

    fun start(provider: ProviderConfig) {
        send(Protocol.start(provider))  // queued first; the writer waits until the process is open
        Thread({ run() }, "osyr-agent-read").apply { isDaemon = true }.start()
    }

    private fun run() {
        val ch = try {
            open()
        } catch (e: Throwable) {
            opened.countDown()
            exited("could not start: ${e.javaClass.simpleName}")
            return
        }
        channel = ch
        opened.countDown()
        if (stopped) { ch.close(); return }
        try {
            while (true) {
                val line = ch.readLine() ?: break
                route(line)
            }
        } catch (e: Exception) {
            if (!stopped) log("read failed: ${e.javaClass.simpleName}")
        }
        exited("the assistant's process ended")
    }

    /** Sends one line of the protocol to the listener. Public for tests with a fake channel. */
    fun route(line: String) {
        when (val e = Protocol.parse(line)) {
            is Event.Ready -> post { listener.onReady() }
            is Event.Say -> post { listener.onSay(e.line) }
            is Event.Text -> post { listener.onText(e.piece) }
            is Event.Ask -> post { listener.onAsk(e.question, e.always) }
            is Event.Done -> post { listener.onDone() }
            is Event.Error -> post { listener.onError(e.message) }
            is Event.Other -> {}
            is Event.Invalid -> log("ignored a line: ${e.reason}")
        }
    }

    private fun post(f: () -> Unit) {
        if (!stopped) deliver { if (!stopped) f() }
    }

    private fun exited(reason: String) {
        if (!stopped) deliver { if (!stopped) { stopped = true; listener.onExit(reason) } }
    }

    /** Queues one protocol line (a JSON object). Safe from any thread. */
    fun send(line: String) {
        try {
            writer.execute { write(line) }
        } catch (e: Exception) {
            // stopped
        }
    }

    private fun write(line: String) {
        try {
            opened.await()
            channel?.writeLine(line)
        } catch (e: Exception) {
            log("write failed: ${e.javaClass.simpleName}")  // the reader sees the end and reports it
        }
    }

    /** Ends the process; no more events are delivered. */
    fun stop() {
        stopped = true
        writer.shutdownNow()
        channel?.close()
    }
}
