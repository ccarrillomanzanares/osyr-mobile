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

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        val main = Handler(Looper.getMainLooper())
        val runtime = PythonRuntime(this)
        session = ChatSession { listener ->
            AgentProcess(
                open = { PythonChannel.open(runtime) },
                deliver = { f -> main.post { f() } },
                listener = listener,
                log = { Log.w("osyr", it) },
            )
        }
    }
}
