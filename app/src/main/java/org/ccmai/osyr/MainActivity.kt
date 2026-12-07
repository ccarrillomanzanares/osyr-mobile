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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
    }

    override fun onStop() {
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

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "New conversation")
        menu.add(0, 2, 1, "Provider settings")
        menu.add(0, 3, 2, "Restart the assistant")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> session.newConversation()
            2 -> startActivity(Intent(this, SettingsActivity::class.java))
            3 -> startAgent()
        }
        return true
    }

    override fun render() {
        if (list.childCount > session.items.size) list.removeAllViews()
        while (list.childCount < session.items.size) list.addView(itemView(session.items[list.childCount]))
        (list.getChildAt(list.childCount - 1) as? TextView)?.let { it.text = session.items.last().text }
        val s = session.state
        sendButton.isEnabled = s == ChatSession.State.READY
        restartButton.visibility = if (s == ChatSession.State.DEAD) View.VISIBLE else View.GONE
        status.text = when (s) {
            ChatSession.State.STARTING -> "Starting the assistant..."
            ChatSession.State.BUSY -> "OSYR is working..."
            ChatSession.State.DEAD -> "The assistant is not running."
            else -> ""
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun itemView(item: ChatItem): TextView = TextView(this).apply {
        text = item.text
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

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
