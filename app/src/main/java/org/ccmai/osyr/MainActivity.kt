package org.ccmai.osyr

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The chat screen: the launcher. The conversation itself lives in [ChatSession]. */
class MainActivity : Activity(), ChatView {
    private val app get() = application as OsyrApp
    private val session get() = app.session

    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var restartButton: Button
    private var dialog: AlertDialog? = null
    private val views get() = app.views
    private lateinit var panel: LinearLayout
    private lateinit var panelTitle: TextView
    private lateinit var panelBack: Button
    private lateinit var panelFold: Button
    private lateinit var panelBody: LinearLayout
    private lateinit var panelScroll: ScrollView
    private var folded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(8)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        scroll = ScrollView(this).apply { addView(list) }
        status = TextView(this).apply { setPadding(pad * 2, pad / 2, pad * 2, pad / 2); setTextColor(Color.GRAY) }
        restartButton = Button(this).apply {
            text = "Restart the assistant"
            visibility = View.GONE
            setOnClickListener { startAgent() }
        }
        input = EditText(this).apply {
            hint = "Write to OSYR"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
        }
        sendButton = Button(this).apply { text = "Send"; setOnClickListener { send() } }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sendButton)
        }
        panelTitle = TextView(this).apply { textSize = 16f; setTypeface(null, Typeface.BOLD); setPadding(pad, 0, pad, 0) }
        panelBack = Button(this).apply { text = "<"; setOnClickListener { views.current?.let { views.goBack(it.app) } } }
        panelFold = Button(this).apply { text = "-"; setOnClickListener { folded = !folded; renderView() } }
        val panelClose = Button(this).apply { text = "x"; setOnClickListener { views.current?.let { views.close(it.app) } } }
        val panelHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(panelBack)
            addView(panelTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(panelFold)
            addView(panelClose)
        }
        panelBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        panelScroll = ScrollView(this).apply { addView(panelBody) }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.argb(24, 128, 128, 128))
            addView(panelHead, LinearLayout.LayoutParams(-1, -2))
            addView(panelScroll, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.4).toInt()))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panel, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(status, LinearLayout.LayoutParams(-1, -2))
            addView(restartButton, LinearLayout.LayoutParams(-1, -2))
            addView(row, LinearLayout.LayoutParams(-1, -2))
            fitsSystemWindows = true
        }
        setContentView(root)
        if (!app.settings.hasProvider()) startActivity(Intent(this, SettingsActivity::class.java))
    }

    override fun onStart() {
        super.onStart()
        if (session.state == ChatSession.State.STOPPED && app.settings.hasProvider()) startAgent()
        session.attach(this)
        views.onChange = { renderView() }
        renderView()
        Sync.onOpen(this)
    }

    override fun onStop() {
        views.onChange = null
        session.detach(this)
        dialog?.dismiss()  // shown again by attach() if the question is still open
        dialog = null
        super.onStop()
    }

    private fun startAgent() {
        val p = app.settings.load() ?: run {
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        session.start(p)
    }

    private fun send() {
        val t = input.text.toString()
        if (t.isBlank() || !session.canSend) return
        input.setText("")
        session.send(t)
    }

    private var askedNotifications = false

    override fun onResume() {
        super.onResume()
        // Asked when a reminder first needs it, never at the start; once per screen.
        Reminders.askPermission = {
            if (!askedNotifications && android.os.Build.VERSION.SDK_INT >= 33) {
                askedNotifications = true
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
        // A key change from another device is only taken with the person's yes, asked here
        Sync.questioner = { q, answer -> syncDialog?.dismiss(); syncDialog = Sync.keyDialog(this, q, answer) }
    }

    private var syncDialog: AlertDialog? = null

    override fun onPause() {
        Reminders.askPermission = null
        Sync.questioner = null
        syncDialog?.dismiss()  // not now: asked again at the next sync with the app open
        syncDialog = null
        super.onPause()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "New conversation")
        menu.add(0, 2, 1, "Provider settings")
        menu.add(0, 3, 2, "Restart the assistant")
        menu.add(0, 5, 3, "Sync")
        menu.add(0, 4, 4, "Send a problem report")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> session.newConversation()
            2 -> startActivity(Intent(this, SettingsActivity::class.java))
            3 -> startAgent()
            4 -> startActivity(Intent(this, ReportActivity::class.java))
            5 -> startActivity(Intent(this, SyncActivity::class.java))
        }
        return true
    }

    override fun render() {
        if (list.childCount > session.items.size) list.removeAllViews()
        while (list.childCount < session.items.size) list.addView(itemView(session.items[list.childCount]))
        (list.getChildAt(list.childCount - 1) as? TextView)?.let { v ->
            val last = session.items.last()
            v.text = if (last.kind == ChatItem.Kind.OSYR) Markup.spans(last.text) else last.text
        }
        val s = session.state
        sendButton.isEnabled = s == ChatSession.State.READY
        restartButton.visibility = if (s == ChatSession.State.DEAD) View.VISIBLE else View.GONE
        status.text = when (s) {
            ChatSession.State.STARTING -> "Starting the assistant..."
            ChatSession.State.BUSY -> "OSYR is working..."
            ChatSession.State.DEAD -> "The assistant is not running."
            else -> ""
        }
        // scrollTo, not fullScroll: fullScroll moves the focus to the last (selectable) line and takes the
        // keyboard away from the person typing while the assistant answers
        scroll.post { scroll.scrollTo(0, list.height) }
    }

    private fun itemView(item: ChatItem): TextView = TextView(this).apply {
        text = if (item.kind == ChatItem.Kind.OSYR) Markup.spans(item.text) else item.text
        setTextIsSelectable(true)
        val p = dp(8)
        setPadding(p, p / 2, p, p / 2)
        when (item.kind) {
            ChatItem.Kind.PERSON -> { setTypeface(null, Typeface.BOLD); textSize = 16f }
            ChatItem.Kind.OSYR -> textSize = 16f
            ChatItem.Kind.SAY -> { textSize = 12f; setTextColor(Color.GRAY) }
            ChatItem.Kind.ERROR -> { textSize = 14f; setTextColor(Color.rgb(0xB0, 0x20, 0x20)); setTypeface(null, Typeface.BOLD) }
            ChatItem.Kind.NOTICE -> textSize = 13f
        }
    }

    override fun showAsk(question: String, always: Boolean) {
        dialog?.dismiss()
        val body = TextView(this).apply {
            text = question
            textSize = 15f
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setTextIsSelectable(true)
        }
        val d = object : AlertDialog(this) {
            @Deprecated("Back is No")
            override fun onBackPressed() {
                session.answer("no")
                dismiss()
            }
        }
        d.setTitle("OSYR asks")
        d.setView(ScrollView(this).apply { addView(body) })
        d.setCancelable(false)
        d.setCanceledOnTouchOutside(false)
        d.setButton(AlertDialog.BUTTON_POSITIVE, "Yes") { _, _ -> session.answer("yes") }
        d.setButton(AlertDialog.BUTTON_NEGATIVE, "No") { _, _ -> session.answer("no") }
        if (always) d.setButton(AlertDialog.BUTTON_NEUTRAL, "Always") { _, _ -> session.answer("always") }
        d.show()
        dialog = d
    }

    override fun hideAsk() {
        dialog?.dismiss()
        dialog = null
    }

    /** The panel above the chat: what the assistant shows (a document or a list), drawn natively. */
    private fun renderView() {
        val doc = views.current
        if (doc == null) {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        panelTitle.text = if (doc.status.isEmpty()) doc.title else "${doc.title}  (${doc.status})"
        panelBack.visibility = if (views.canGoBack(doc.app)) View.VISIBLE else View.GONE
        panelFold.text = if (folded) "+" else "-"
        panelScroll.visibility = if (folded) View.GONE else View.VISIBLE
        panelBody.removeAllViews()
        if (doc.kind == "list") {
            if (doc.rows.isEmpty()) panelBody.addView(plain("(nothing here)", dim = true))
            doc.rows.forEach { panelBody.addView(rowView(doc, it)) }
        } else {
            if (doc.parts.isEmpty()) panelBody.addView(plain("(empty)", dim = true))
            doc.parts.forEach { panelBody.addView(partView(it)) }
        }
    }

    private fun plain(t: String, dim: Boolean = false) = TextView(this).apply {
        text = t
        textSize = 15f
        if (dim) setTextColor(Color.GRAY)
    }

    private fun refView(ref: String) = TextView(this).apply {
        text = ref
        textSize = 12f
        setTextColor(Color.GRAY)
        minWidth = dp(28)
        gravity = android.view.Gravity.END
        setPadding(0, 0, dp(8), 0)
    }

    private fun rowView(doc: ViewDoc, row: Row): View {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
            addView(refView(row.ref))
            addView(plain(row.text), LinearLayout.LayoutParams(0, -2, 1f))
            if (row.detail.isNotEmpty()) addView(plain(row.detail, dim = true).apply { textSize = 12f })
        }
        if (row.canChoose) line.setOnClickListener { views.choose(doc.app, row.ref) }
        return line
    }

    private fun partView(part: Part): View {
        val blocks = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            part.blocks.forEach { addView(blockView(it)) }
            if (part.blocks.isEmpty() && part.text.isNotEmpty()) addView(plain(part.text))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            addView(refView(part.ref), LinearLayout.LayoutParams(-2, -2))
            addView(blocks, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun blockView(b: Block): View = when (b.kind) {
        "heading" -> plain(b.text).apply { textSize = 19f; setTypeface(null, Typeface.BOLD) }
        "item" -> plain("\u2022 " + b.text).apply { setPadding(dp(8) + dp(12) * (b.depth / 2), 0, 0, 0) }
        "quote" -> plain(b.text).apply {
            setPadding(dp(16), 0, 0, 0)
            setTextColor(Color.DKGRAY)
            setTypeface(null, Typeface.ITALIC)
        }
        "code" -> mono(b.lines.joinToString("\n"))
        "table" -> mono(tableText(b.rows, b.header))
        "rule" -> View(this).apply {
            setBackgroundColor(Color.GRAY)
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(6), 0, dp(6)) }
        }
        else -> plain(b.text)
    }

    private fun mono(t: String) = android.widget.HorizontalScrollView(this).apply {
        addView(TextView(context).apply { text = t; typeface = Typeface.MONOSPACE; textSize = 13f })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
