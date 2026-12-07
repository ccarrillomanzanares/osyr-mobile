package org.ccmai.osyr

import android.os.FileObserver
import java.io.File
import java.util.concurrent.Executors

/** The apps' view request files: view-APP.json (Falken's host.view_request_path). */
object ViewFiles {
    private val name = Regex("^view-([A-Za-z0-9_.-]+)\\.json$")

    /** The application a changed file is the request file of, or null (a temp file, a lock). */
    fun appOf(fileName: String?): String? = fileName?.let { name.matchEntire(it)?.groupValues?.get(1) }
}

/**
 * Watches files/run for the request files Falken writes when the assistant shows or hides something, and asks
 * phone_view.py what is on show. Python runs off the main thread; [deliver] hands each result to the UI.
 * One view per application; [state] is what is on show now.
 */
class ViewWatcher(
    private val runtime: PythonRuntime,
    private val deliver: (() -> Unit) -> Unit,
    private val log: (String) -> Unit = {},
) {
    private val runDir get() = runtime.runDir
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "osyr-view").apply { isDaemon = true } }
    private var observer: FileObserver? = null
    private val shown = LinkedHashMap<String, ViewDoc>()  // main thread
    private val back = HashMap<String, ArrayList<String>>()  // requests to go back to (main thread)
    var onChange: (() -> Unit)? = null

    /** The view to draw (the last one opened), or null. */
    val current: ViewDoc? get() = shown.values.lastOrNull()
    fun canGoBack(app: String) = back[app]?.isNotEmpty() == true

    fun start() {
        if (observer != null) return
        runDir.mkdirs()
        val o = object : FileObserver(runDir, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                ViewFiles.appOf(path)?.let { fetch(it) }
            }
        }
        o.startWatching()
        observer = o
    }

    fun stop() {
        observer?.stopWatching()
        observer = null
    }

    /** After a turn: the agent may have changed what is shown. */
    fun refreshOpen() {
        shown.keys.toList().forEach { fetch(it) }
    }

    fun fetch(app: String) = run(app, "fetch", app)

    fun choose(app: String, ref: String) {
        shown[app]?.request?.takeIf { it.isNotEmpty() }?.let { back.getOrPut(app) { ArrayList() }.add(it) }
        run(app, "choose", app, ref)
    }

    fun goBack(app: String) {
        val req = back[app]?.removeLastOrNull() ?: return
        run(app, "goto", app, req)
    }

    /** Closes: the request file says so and the holder ends; the panel goes at once. */
    fun close(app: String) {
        shown.remove(app)
        back.remove(app)
        onChange?.invoke()
        worker.execute {
            try {
                runtime.process("${runtime.osyrDir.path}/phone_view.py", "close", app).start().apply {
                    outputStream.close()
                    waitFor()
                }
            } catch (e: Exception) {
                log("view close: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun run(app: String, vararg args: String) {
        worker.execute {
            val result = try {
                val p = runtime.process("${runtime.osyrDir.path}/phone_view.py", *args).start()
                p.outputStream.close()
                Thread({ p.errorStream.bufferedReader().forEachLine { log(it) } }).apply { isDaemon = true }.start()
                val line = p.inputStream.bufferedReader(Charsets.UTF_8).readLine()
                p.waitFor()
                if (line == null) ViewResult.Invalid(app, "no answer") else ViewParser.parse(line, app)
            } catch (e: Exception) {
                ViewResult.Invalid(app, e.javaClass.simpleName)
            }
            deliver { apply(result) }
        }
    }

    /** Main thread. */
    fun apply(result: ViewResult) {
        when (result) {
            is ViewResult.Show -> { shown.remove(result.app); shown[result.app] = result.doc }
            is ViewResult.Closed -> { shown.remove(result.app); back.remove(result.app) }
            is ViewResult.Message, is ViewResult.Invalid -> {
                if (result is ViewResult.Invalid) log("view ${result.app}: ${result.reason}")
                // keep what is on show; nothing new could be drawn
            }
        }
        onChange?.invoke()
    }
}
