package org.ccmai.osyr

/** One line of the conversation as shown. */
data class ChatItem(val kind: Kind, var text: String) {
    enum class Kind { PERSON, OSYR, SAY, ERROR, NOTICE }
}

/** What the chat screen implements; called on the main thread. */
interface ChatView {
    fun render()
    fun showAsk(question: String, always: Boolean)
    fun hideAsk()
}

/**
 * The conversation and the state of the agent process, kept outside the Activity so that a rotation or a
 * visit to the settings does not lose it. All methods are called on the main thread.
 */
class ChatSession(
    private val newProcess: (AgentListener) -> AgentProcess,
) : AgentListener {
    enum class State { STOPPED, STARTING, READY, BUSY, DEAD }

    val items = mutableListOf<ChatItem>()
    var state = State.STOPPED
        private set
    var pendingAsk: Pair<String, Boolean>? = null
        private set
    private var process: AgentProcess? = null
    private var streaming = false  // the last item is an answer still arriving
    private var view: ChatView? = null
    /** Called after every turn: what the assistant shows may have changed. */
    var onTurnDone: (() -> Unit)? = null

    val canSend get() = state == State.READY

    fun attach(v: ChatView) {
        view = v
        v.render()
        pendingAsk?.let { v.showAsk(it.first, it.second) }
    }

    fun detach(v: ChatView) {
        if (view === v) view = null
    }

    /** Starts (or restarts, when the provider changed or the process died) the agent. */
    fun start(provider: ProviderConfig) {
        process?.stop()
        items.clear()
        streaming = false
        clearAsk()
        state = State.STARTING
        // The listener of a stopped process is never called again, so a late event cannot reach the new one.
        val p = newProcess(this)
        process = p
        p.start(provider)
        view?.render()
    }

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || !canSend) return
        items.add(ChatItem(ChatItem.Kind.PERSON, t))
        streaming = false
        state = State.BUSY
        process?.send(Protocol.message(t))
        view?.render()
    }

    fun newConversation() {
        if (state != State.READY) return
        items.clear()
        streaming = false
        process?.send(Protocol.newConversation())
        view?.render()
    }

    /** answer: "yes", "no" or "always". */
    fun answer(answer: String) {
        if (pendingAsk == null) return
        pendingAsk = null
        process?.send(Protocol.answer(answer))
    }

    private fun clearAsk() {
        if (pendingAsk != null) {
            pendingAsk = null
            view?.hideAsk()
        }
    }

    override fun onReady() {
        if (state == State.STARTING) state = State.READY
        view?.render()
    }

    override fun onSay(line: String) {
        if (Markup.isSpeedLine(line)) return  // "[30 tokens, 5.3 tok/s]": the laptop's measure, noise here
        items.add(ChatItem(ChatItem.Kind.SAY, line))
        streaming = false
        view?.render()
    }

    override fun onText(piece: String) {
        if (streaming) {
            items.last().text += piece
        } else {
            items.add(ChatItem(ChatItem.Kind.OSYR, piece))
            streaming = true
        }
        view?.render()
    }

    override fun onAsk(question: String, always: Boolean) {
        pendingAsk = question to always
        view?.showAsk(question, always)
    }

    override fun onDone() {
        streaming = false
        if (state == State.BUSY || state == State.STARTING) state = State.READY
        view?.render()
        onTurnDone?.invoke()
    }

    override fun onError(message: String) {
        items.add(ChatItem(ChatItem.Kind.ERROR, message))
        streaming = false
        view?.render()
    }

    override fun onExit(reason: String) {
        state = State.DEAD
        streaming = false
        clearAsk()
        items.add(ChatItem(ChatItem.Kind.ERROR, "The assistant stopped ($reason). Restart it from the menu or the button."))
        view?.render()
    }

    fun shutdown() {
        process?.stop()
        process = null
        state = State.STOPPED
    }
}
