package org.ccmai.osyr

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * "Send a problem report": what happened (in the person's words), whether to include the latest conversation,
 * then the list of files and a question before anything leaves the phone. Not exported.
 */
class ReportActivity : Activity() {
    private val app get() = application as OsyrApp
    private lateinit var what: EditText
    private lateinit var chat: CheckBox
    private lateinit var prepare: Button
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Send a problem report"
        what = EditText(this).apply {
            hint = "What happened?"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
            gravity = android.view.Gravity.TOP
        }
        chat = CheckBox(this).apply { text = "Include the latest conversation" }  // off by default
        prepare = Button(this).apply { text = "Prepare the report" }
        result = TextView(this).apply { setTextIsSelectable(true); textSize = 15f }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            addView(TextView(this@ReportActivity).apply {
                text = "Write what you were doing, what you expected and what went wrong. Do not write passwords or other " +
                    "private data. The report holds how the app and the phone work (versions, free space, the app's own log, " +
                    "the connection test, counts of what the applications hold). It never holds your API key or the text " +
                    "of your notes, events or reminders. You will see the list of files and be asked before anything is sent."
            })
            addView(what)
            addView(chat)
            addView(prepare)
            addView(result)
        }
        setContentView(ScrollView(this).apply { addView(col); fitsSystemWindows = true })
        DiagReport.cleanOld(this)
        if (!DiagReport.configured) {
            prepare.isEnabled = false
            result.text = "Problem reports are not set up in this build of the app (it has no key to send them)."
        }
        prepare.setOnClickListener { collect() }
    }

    private fun collect() {
        val description = what.text.toString()
        val items = if (chat.isChecked) app.session.items.map { ChatItem(it.kind, it.text) } else null
        val state = app.session.state.name
        prepare.isEnabled = false
        result.text = "Collecting... (this includes a test of the connection and can take a minute)"
        Thread {
            val outcome = try {
                val b = DiagReport.prepare(this, PythonRuntime(this), app.settings.load(), state, description, items,
                    app.agentLog.read())
                Result.success(b)
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                outcome.fold({ ask(it) }, {
                    prepare.isEnabled = true
                    result.text = "The report could not be prepared: ${clean(it.message ?: it.javaClass.simpleName)}"
                })
            }
        }.start()
    }

    private fun ask(b: ReportBundle) {
        val list = b.files.joinToString("\n") { "  ${DiagUpload.kb(it.bytes).padStart(8)}  ${it.name}" }
        val text = "This is what will be sent to ${java.net.URI(BuildConfig.DIAG_URL).host} " +
            "(${DiagUpload.kb(b.file.length())} packed):\n\n$list"
        result.text = "Ready to send. Nothing has left the phone yet."
        AlertDialog.Builder(this)
            .setTitle("Send?")
            .setMessage(text)
            .setPositiveButton("Send") { _, _ -> send(b) }
            .setNegativeButton("Do not send") { _, _ ->
                b.file.delete()
                prepare.isEnabled = true
                result.text = "Not sent, and nothing was kept."
            }
            .setCancelable(false)
            .show()
    }

    private fun send(b: ReportBundle) {
        result.text = "Sending..."
        Thread {
            val r = DiagUpload.upload(b.file, BuildConfig.DIAG_URL, BuildConfig.DIAG_TOKEN, DiagUpload.hostHeader(Build.MODEL))
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                prepare.isEnabled = true
                when (r) {
                    is UploadResult.Sent -> {
                        b.file.delete()
                                result.text = if (r.name.isEmpty()) "Sent. Thank you." else
                            "Sent. Thank you.\n\nThe report's name is:\n${r.name}\n\nTell the owner this name."
                    }
                    is UploadResult.Failed -> {
                        // kept until this screen closes: "Prepare the report" makes a new one, which is shown again
                        result.text = "Not sent. ${r.reason}"
                    }
                }
            }
        }.start()
    }

    override fun onDestroy() {
        if (isFinishing) DiagReport.cleanOld(this)  // the bundle holds the person's logs: it does not outlive the screen
        super.onDestroy()
    }
}
