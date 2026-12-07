package org.ccmai.osyr

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * The Agenda's reminders (docs/PLAN.md, phase 2). phone_remind.py says which to tell now and when the next one
 * falls (the laptop's rule); this tells them as notifications and sets one exact alarm for the next. Asked
 * when the alarm rings, when a turn of the chat ends (the agenda may have changed), at the app's start, and
 * when the phone starts or its clock changes.
 */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val TAG = "osyr-remind"
    private val LOCK = Any()

    /** Set by the chat screen while it is on show: asks the person to allow notifications. Called on the main
     *  thread when a reminder is waiting and notifications are not allowed (Android 13 and later). */
    @Volatile var askPermission: (() -> Unit)? = null

    /** One reminder told by phone_remind.py. */
    data class Due(val title: String, val whenText: String, val missed: Boolean)

    data class Answer(val due: List<Due>, val next: Long?)

    /** The JSON line phone_remind.py prints (the last line that is an object: a library may warn on stderr). */
    fun parse(output: String): Answer? {
        val line = output.lines().lastOrNull { it.trimStart().startsWith("{") } ?: return null
        return try {
            val j = JSONObject(line)
            val arr = j.optJSONArray("due")
            val due = (0 until (arr?.length() ?: 0)).map { i ->
                val d = arr!!.getJSONObject(i)
                Due(clean(d.optString("title")), clean(d.optString("when")), d.optBoolean("missed"))
            }
            Answer(due, if (j.isNull("next")) null else j.optLong("next"))
        } catch (e: Exception) {
            null
        }
    }

    /** Asks in the background; [command] is "due" (tell what is due) or "next" (only the alarm). */
    fun check(context: Context, command: String = "due", done: (() -> Unit)? = null) {
        val app = context.applicationContext
        thread(name = "osyr-remind") {
            try {
                synchronized(LOCK) { run(app, command) }
            } catch (e: Exception) {
                Log.w(TAG, "reminders: $e")
            } finally {
                done?.invoke()
            }
        }
    }

    private fun run(context: Context, command: String) {
        val py = PythonRuntime(context)
        py.ensurePrepared()
        val pb = py.process("-u", "${py.osyrDir.path}/phone_remind.py", command)
        pb.redirectError(java.io.File(context.cacheDir, "remind.err"))  // never left to fill and block
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        val answer = parse(out) ?: run { Log.w(TAG, "phone_remind.py: ${out.takeLast(300)}"); return }
        if ((answer.next != null || answer.due.isNotEmpty()) && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { askPermission?.invoke() }
        }
        answer.due.forEachIndexed { i, d -> notify(context, d, i) }
        schedule(context, answer.next)
    }

    private fun notify(context: Context, d: Due, n: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "a reminder could not be shown: notifications are not allowed")
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Agenda reminders", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (d.missed) "Agenda (missed while off)" else "Agenda"
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText("${d.title} — ${d.whenText}")
            .setStyle(Notification.BigTextStyle().bigText("${d.title}\n${d.whenText}"))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % 100000).toInt() * 10 + n, notification)
    }

    private fun schedule(context: Context, next: Long?) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        am.cancel(pi)
        if (next == null) return
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)  // inexact: better late than never
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }
}

/** The alarm of the next reminder rang. Not exported: only this app's own alarm reaches it. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Reminders.check(context, "due") { pending.finish() }
    }
}

/** The phone started, or its clock or time zone changed: the alarm is set again (and what was missed told). */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pending = goAsync()
                Reminders.check(context, "due") { pending.finish() }
            }
        }
    }
}
