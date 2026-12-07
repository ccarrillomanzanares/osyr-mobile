package org.ccmai.osyr

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/**
 * Device sync (docs/SYNC-PLAN.md): the phone joins the space a laptop made and keeps its notes, agenda, chats and
 * memory the same as the laptop's, through phone_sync.py (OSYR's own sync code). Runs when the app opens, a few
 * seconds after a chat turn, and every 15 minutes with network (JobScheduler, kept across restarts). One sync at
 * a time. A key change from another device is only taken with the person's yes, asked on the screen; with no
 * screen to ask on, it waits and a notification says so. Notifications only for that and for conflicts.
 */
object Sync {
    private const val TAG = "osyr-sync"
    private const val CHANNEL = "sync"
    private const val JOB_ID = 4101
    private const val KEY_NOTIFICATION = 4102
    private const val CONFLICT_NOTIFICATION = 4103
    private const val OPEN_EVERY_MS = 60_000L      // the app opening again within a minute: no new sync
    private const val AFTER_TURN_MS = 5_000L       // after a turn: once the files have settled
    const val PERIOD_MS = 15 * 60 * 1000L

    private val running = ReentrantLock()
    private val again = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private val afterTurn = Any()
    @Volatile private var lastOpen = 0L

    /** Set by the screen on show: asks the person a key-change question (main thread); answer(true / false /
     *  null = not now). Null when no screen is on show: the question then waits. */
    @Volatile var questioner: ((String, (Boolean?) -> Unit) -> Unit)? = null

    /** Called on the main thread after each sync (the Sync screen shows it). */
    @Volatile var onResult: ((SyncResult) -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)

    fun isJoined(c: Context) = prefs(c).getBoolean("joined", false)

    fun setJoined(c: Context, joined: Boolean) {
        prefs(c).edit().putBoolean("joined", joined).apply()
        if (joined) schedule(c) else {
            c.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
            c.getSystemService(NotificationManager::class.java).cancel(KEY_NOTIFICATION)
        }
    }

    /** The periodic sync, if joined and not set yet (also after an update of the app). */
    fun schedule(c: Context) {
        if (!isJoined(c)) return
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(c, SyncJob::class.java))
            .setPeriodic(PERIOD_MS)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        if (js.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "the periodic sync could not be scheduled")
    }

    // --- When it runs --------------------------------------------------------------------------------

    /** The app came to the front. */
    fun onOpen(c: Context) {
        val now = System.currentTimeMillis()
        if (now - lastOpen < OPEN_EVERY_MS) return
        lastOpen = now
        request(c)
    }

    /** A chat turn ended (the conversation, and maybe notes or the agenda, changed): soon, once. */
    fun afterTurn(c: Context) {
        if (!isJoined(c)) return
        val app = c.applicationContext
        main.removeCallbacksAndMessages(afterTurn)
        main.postAtTime({ request(app) }, afterTurn, android.os.SystemClock.uptimeMillis() + AFTER_TURN_MS)
    }

    fun request(c: Context) {
        val app = c.applicationContext
        if (!isJoined(app)) return
        thread(name = "osyr-sync") { runNow(app) }
    }

    /** One sync now, on this thread; null when one was already running (it runs once more when it ends). */
    fun runNow(c: Context): SyncResult? {
        if (!running.tryLock()) {
            again.set(true)
            return null
        }
        var r: SyncResult
        try {
            do {
                again.set(false)
                r = once(c)
            } while (again.get() && r.ok)
        } finally {
            running.unlock()
        }
        return r
    }

    private fun once(c: Context): SyncResult {
        var asked = false
        var waiting = false
        val r = runHelper(c, "now") { line ->
            if (line is SyncLine.Ask) {
                val said = askPerson(line.question)
                if (said != "wait") asked = true else waiting = true
                said
            } else null
        }
        if (r.code == "SYNC_OFF") setJoined(c, false)
        val nm = c.getSystemService(NotificationManager::class.java)
        if (r.keyQuestion == null) nm.cancel(KEY_NOTIFICATION)
        else if (waiting && !asked) notify(c, KEY_NOTIFICATION, "Sync: a key change waits for you",
            "Open OSYR to answer: ${r.keyQuestion} Until then this phone sends nothing.")
        SyncProtocol.conflictsText(r)?.let { notify(c, CONFLICT_NOTIFICATION, "Sync: changed on two devices", it) }
        main.post { onResult?.invoke(r) }
        return r
    }

    /** The person's answer to a key change: "yes", "no", or "wait" (no screen on show, or no answer). */
    private fun askPerson(question: String): String {
        if (questioner == null) return "wait"
        val latch = CountDownLatch(1)
        val said = AtomicReference("wait")
        main.post {
            val q = questioner
            if (q == null) latch.countDown() else q(question) { yes ->
                if (latch.count > 0) {
                    said.set(when (yes) { true -> "yes"; false -> "no"; null -> "wait" })
                    latch.countDown()
                }
            }
        }
        return if (latch.await(15, TimeUnit.MINUTES)) said.get() else "wait"
    }

    // --- The helper -----------------------------------------------------------------------------------

    /**
     * Runs phone_sync.py [command] with [request] as its first line; [answer] is called (on this thread) for
     * each line and gives the answer to a "digits" or "ask" line (null: "no" for digits, "wait" for a question).
     * [started] gets the process (to stop it). Blocks until it ends.
     */
    fun runHelper(
        c: Context, command: String, request: String = "{}",
        started: ((Process) -> Unit)? = null, answer: (SyncLine) -> String? = { null },
    ): SyncResult {
        val err = File(c.cacheDir, "sync.err")
        try {
            val py = PythonRuntime(c)
            py.ensurePrepared()
            val pb = py.process("-u", "${py.osyrDir.path}/phone_sync.py", command)
            pb.redirectError(err)  // never left to fill and block
            val proc = pb.start()
            started?.invoke(proc)
            val input = proc.outputStream.bufferedWriter()
            input.write(request + "\n")
            input.flush()
            var result: SyncResult? = null
            proc.inputStream.bufferedReader().forEachLine { raw ->
                when (val line = SyncProtocol.parseLine(raw)) {
                    is SyncLine.Done -> result = line.result
                    is SyncLine.Digits, is SyncLine.Ask -> {
                        val said = answer(line) ?: if (line is SyncLine.Digits) "no" else "wait"
                        try {
                            input.write(SyncProtocol.answer(said) + "\n")
                            input.flush()
                        } catch (e: java.io.IOException) {
                            // (the helper has gone)
                        }
                    }
                    else -> answer(line)
                }
            }
            try { input.close() } catch (e: java.io.IOException) { }
            proc.waitFor()
            return result ?: SyncResult(false, "SYNC_HELPER",
                "The sync helper stopped without an answer. " + clean(err.takeIf { it.isFile }?.readText()?.takeLast(300).orEmpty()))
        } catch (e: Exception) {
            Log.w(TAG, "phone_sync.py $command: $e")
            return SyncResult(false, "SYNC_HELPER", "The sync helper could not run: ${clean(e.toString())}")
        }
    }

    // --- What the person sees -------------------------------------------------------------------------

    /** The key-change question as a dialog on [a] (Back or leaving the screen: not now). */
    fun keyDialog(a: Activity, question: String, answer: (Boolean?) -> Unit): AlertDialog {
        var done = false
        fun once(v: Boolean?) {
            if (!done) {
                done = true
                answer(v)
            }
        }
        val d = AlertDialog.Builder(a)
            .setTitle("Sync: accept a new key?")
            .setMessage("$question\n\nSay yes only if you (or someone you trust) did this on the laptop. Until you " +
                "accept, this phone sends nothing.")
            .setPositiveButton("Yes, accept") { _, _ -> once(true) }
            .setNegativeButton("No") { _, _ -> once(false) }
            .setOnDismissListener { once(null) }
            .create()
        d.setCanceledOnTouchOutside(false)
        d.show()
        return d
    }

    private fun notify(c: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "a sync notice could not be shown: notifications are not allowed")
            return
        }
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Device sync", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            c, id, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(id, Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }
}

/** The periodic sync (JobScheduler: with network, kept across restarts). Never asks: a key change waits. */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        thread(name = "osyr-sync-job") {
            try {
                Sync.runNow(app)
            } catch (e: Exception) {
                Log.w("osyr-sync", "periodic sync: $e")
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false  // (the next period runs it again)
}
