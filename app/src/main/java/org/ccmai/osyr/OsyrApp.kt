package org.ccmai.osyr

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Holds the conversation for the life of the app's process. */
class OsyrApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var session: ChatSession
        private set
    lateinit var views: ViewWatcher
        private set
    /** The last 500 lines the assistant's process wrote on stderr, for the problem report. */
    lateinit var agentLog: LineRing
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        agentLog = LineRing(java.io.File(cacheDir, "agent-stderr.log"))
        val main = Handler(Looper.getMainLooper())
        val runtime = PythonRuntime(this)
        views = ViewWatcher(runtime, deliver = { f -> main.post { f() } }, log = { Log.w("osyr-view", it) })
        views.start()
        session = ChatSession { listener ->
            AgentProcess(
                open = { PythonChannel.open(runtime, agentLog) },
                deliver = { f -> main.post { f() } },
                listener = listener,
                log = { Log.w("osyr", it) },
            )
        }
        session.onTurnDone = {
            views.refreshOpen()
            Reminders.check(this, "due")  // the agenda may have changed: the next alarm is set again
            Sync.afterTurn(this)  // the conversation (and maybe notes or the agenda) changed
        }
        Reminders.check(this, "due")
        Sync.schedule(this)  // (if joined: the periodic sync, set again after an update)
    }
}
