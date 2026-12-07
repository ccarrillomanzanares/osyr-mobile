package org.ccmai.osyr

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * "Sync": join the space the laptop made (its address and the code `osyr sync add` shows, then the 6 check
 * digits compared with the laptop's screen), or, once joined, the devices, "Sync now", the last result and
 * "Leave sync". Not exported.
 */
class SyncActivity : Activity() {
    private lateinit var intro: TextView
    private lateinit var joinBox: LinearLayout
    private lateinit var server: EditText
    private lateinit var code: EditText
    private lateinit var name: EditText
    private lateinit var joinButton: Button
    private lateinit var joinedBox: LinearLayout
    private lateinit var info: TextView
    private lateinit var devicesText: TextView
    private lateinit var nowButton: Button
    private lateinit var lastText: TextView
    private lateinit var leaveButton: Button
    private lateinit var status: TextView
    @Volatile private var joining: Process? = null
    private var dialog: AlertDialog? = null
    private var digitsLatch: CountDownLatch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Sync"
        val p = dp(16)
        intro = TextView(this).apply { textSize = 15f }
        server = EditText(this).apply {
            hint = "Server address"
            setText(SyncProtocol.DEFAULT_SERVER)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        code = EditText(this).apply {
            hint = "The code the laptop shows"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        name = EditText(this).apply {
            hint = "This phone's name"
            setText(Build.MODEL ?: "phone")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        joinButton = Button(this).apply { text = "Join"; setOnClickListener { join() } }
        joinBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Server"))
            addView(server)
            addView(label("Code (on the laptop: osyr sync add)"))
            addView(code)
            addView(label("Name of this phone"))
            addView(name)
            addView(joinButton)
        }
        info = TextView(this).apply { textSize = 15f }
        devicesText = TextView(this).apply { textSize = 15f; setTextIsSelectable(true) }
        nowButton = Button(this).apply { text = "Sync now"; setOnClickListener { syncNow() } }
        lastText = TextView(this).apply { textSize = 14f; setTextIsSelectable(true) }
        leaveButton = Button(this).apply { text = "Leave sync"; setOnClickListener { confirmLeave() } }
        joinedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(info)
            addView(label("Devices"))
            addView(devicesText)
            addView(nowButton)
            addView(label("Last sync"))
            addView(lastText)
            addView(leaveButton)
        }
        status = TextView(this).apply { textSize = 14f; setTextIsSelectable(true); setPadding(0, dp(8), 0, 0) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(p, p, p, p)
            addView(intro)
            addView(joinBox)
            addView(joinedBox)
            addView(status)
        }
        joinBox.visibility = View.GONE
        joinedBox.visibility = View.GONE
        setContentView(ScrollView(this).apply { addView(col); fitsSystemWindows = true })
        intro.text = "Reading..."
        load()
    }

    override fun onResume() {
        super.onResume()
        Sync.questioner = { q, answer -> dialog?.dismiss(); dialog = Sync.keyDialog(this, q, answer) }
        Sync.onResult = { load() }
    }

    override fun onPause() {
        Sync.questioner = null
        Sync.onResult = null
        dialog?.dismiss()  // a key question: not now (asked again at the next sync with the app open)
        dialog = null
        super.onPause()
    }

    override fun onDestroy() {
        digitsLatch?.countDown()  // a pairing left halfway: "no"
        if (isFinishing) joining?.destroy()  // the helper undoes a join that did not finish
        super.onDestroy()
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(12), 0, 0)
    }

    private fun background(work: () -> Unit) = thread(name = "osyr-sync-screen") { work() }

    private fun ui(f: () -> Unit) = runOnUiThread { if (!isDestroyed) f() }

    /** What phone_sync.py knows without the network; then the devices from the server. */
    private fun load() {
        background {
            val s = Sync.runHelper(this, "status")
            ui { render(s) }
            if (s.joined) {
                val d = Sync.runHelper(this, "devices")
                ui { if (d.ok) devicesText.text = d.lines.joinToString("\n") }
            }
        }
    }

    private fun render(s: SyncResult) {
        if (!s.ok && !s.joined && s.code.isNotEmpty() && s.code != "OK") {
            intro.text = s.text
            return
        }
        if (s.joined != Sync.isJoined(this)) Sync.setJoined(this, s.joined)
        val noCrypto = s.crypto.isNotEmpty() && s.crypto != "ok"
        if (s.joined) {
            intro.text = "This phone keeps its notes, agenda, conversations and memory the same as your other " +
                "OSYR devices, encrypted on the phone before they leave. It syncs when OSYR opens, after the " +
                "assistant answers, and every 15 minutes with network."
            joinBox.visibility = View.GONE
            joinedBox.visibility = View.VISIBLE
            info.text = "Server: ${s.server}\nThis phone: ${s.name.ifEmpty { "(not yet in the list)" }}"
            if (devicesText.text.isEmpty()) devicesText.text = s.devices.joinToString("\n")
            val last = s.last
            lastText.text = if (last == null) "Not yet." else
                SyncProtocol.describe(last, if (last.at > 0)
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last.at * 1000)) else "")
            nowButton.isEnabled = !noCrypto
        } else {
            intro.text = "Keep this phone's notes, agenda, conversations and memory the same as your laptop's, " +
                "encrypted on the phone. On the laptop run: osyr sync add. Then write here the code it shows."
            joinedBox.visibility = View.GONE
            joinBox.visibility = View.VISIBLE
            joinButton.isEnabled = !noCrypto && joining == null
        }
        if (noCrypto) {
            status.text = "This phone cannot encrypt for sync (OSYR's encryption library did not load), so sync " +
                "cannot work here. Please send a problem report.\n(${s.cryptoDetail})"
        }
    }

    // --- Join ------------------------------------------------------------------------------------------

    private fun join() {
        val srv = server.text.toString().trim()
        val c = code.text.toString().trim()
        if (srv.isEmpty() || c.isEmpty()) {
            status.text = "Write the server's address and the code the laptop shows."
            return
        }
        joinButton.isEnabled = false
        status.text = "Joining... (keep this screen open)"
        val request = SyncProtocol.joinRequest(srv, c, name.text.toString())
        background {
            val r = Sync.runHelper(this, "join", request, started = { joining = it }) { line ->
                when (line) {
                    is SyncLine.Say -> { ui { status.append("\n" + line.text) }; null }
                    is SyncLine.Digits -> askDigits(line.digits)
                    else -> null
                }
            }
            joining = null
            if (r.ok) Sync.setJoined(this, true)
            ui {
                dialog?.dismiss()
                status.text = if (r.ok) SyncProtocol.describe(r) else r.text
                joinButton.isEnabled = true
                if (r.ok) code.setText("")
                load()
            }
        }
    }

    /** The 6 digits, big, and the question; blocks the helper's thread until the person answers. */
    private fun askDigits(digits: String): String {
        val latch = CountDownLatch(1)
        val said = AtomicReference("no")
        digitsLatch = latch
        ui {
            val big = TextView(this).apply {
                text = SyncProtocol.spaced(digits)
                textSize = 40f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, dp(8))
            }
            val ask = TextView(this).apply {
                text = "Do these match the laptop's screen?\n\nSay yes on the laptop too only if they do."
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), dp(8))
            }
            dialog = AlertDialog.Builder(this)
                .setTitle("Check digits")
                .setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(big); addView(ask) })
                .setPositiveButton("Yes, they match") { _, _ -> said.set("yes"); latch.countDown() }
                .setNegativeButton("No") { _, _ -> latch.countDown() }
                .setCancelable(false)
                .show()
        }
        latch.await()
        digitsLatch = null
        return said.get()
    }

    // --- Joined ----------------------------------------------------------------------------------------

    private fun syncNow() {
        nowButton.isEnabled = false
        status.text = "Syncing..."
        background {
            val r = Sync.runNow(this)
            ui {
                nowButton.isEnabled = true
                status.text = when {
                    r == null -> "A sync is already running; its result shows here when it ends."
                    r.ok -> "Done."
                    else -> r.text
                }
                load()
            }
        }
    }

    private fun confirmLeave() {
        AlertDialog.Builder(this)
            .setTitle("Leave sync?")
            .setMessage("This phone stops syncing and its sync keys are forgotten here. Your notes, agenda and " +
                "conversations stay on the phone. Afterwards, on the laptop, run osyr sync forget with this " +
                "phone's name so the other devices change keys.")
            .setPositiveButton("Leave sync") { _, _ -> leave() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun leave() {
        leaveButton.isEnabled = false
        status.text = "Leaving..."
        background {
            val r = Sync.runHelper(this, "off", "{\"confirm\": \"yes\"}")
            if (r.ok) Sync.setJoined(this, false)
            ui {
                leaveButton.isEnabled = true
                status.text = r.text
                devicesText.text = ""
                load()
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
