package org.ccmai.osyr

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The problem report: gathers what the phone knows, hands it to phone_diag.py (which builds the .tar.gz and keeps
 * the closed list of what goes in, see its header) and, when the person says so, sends it. The API key is never
 * put in the report: it is only given to the Python side as something to remove should it appear anywhere.
 */
object DiagReport {
    /** Reports can be sent only when the build carries the receiver's token (scripts/diag-token.sh). */
    val configured get() = BuildConfig.DIAG_TOKEN.isNotEmpty()

    private const val DIR = "diag"

    fun cleanOld(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    /** Collects and packs. [chat] is null unless the person ticked the box. Blocking: not for the main thread. */
    fun prepare(
        context: Context, runtime: PythonRuntime, provider: ProviderConfig?, state: String,
        description: String, chat: List<ChatItem>?, agentStderr: String,
    ): ReportBundle {
        runtime.ensurePrepared()
        cleanOld(context)
        val dir = File(context.cacheDir, DIR).also { it.mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "osyr-diag-${DiagUpload.hostHeader(Build.MODEL)}-$stamp"
        val out = File(dir, "$name.tar.gz")
        val connection = if (provider == null) listOf("No model server is set up.") else ConnectionCheck.run(runtime, provider)
        val req = JSONObject()
            .put("out", out.path).put("name", name).put("description", description)
            .put("facts", facts(context, runtime, provider, state))
            .put("connection", JSONArray(connection))
            .put("logcat", logcat())
            .put("agent_stderr", agentStderr)
            .put("secrets", JSONArray(listOfNotNull(provider?.apiKey?.takeIf { it.isNotEmpty() })))
        if (chat != null) {
            req.put("chat", JSONArray(chat.map { JSONObject().put("kind", it.kind.name).put("text", it.text) }))
        }
        val pb = runtime.process("-u", "${runtime.osyrDir.path}/phone_diag.py", "bundle")
        pb.redirectError(File(dir, "bundle.err"))
        val proc = pb.start()
        proc.outputStream.bufferedWriter().use { it.write(req.toString()) }
        val output = proc.inputStream.bufferedReader().readText()
        val rc = proc.waitFor()
        val files = DiagUpload.parseFiles(output)
        if (rc != 0 || files == null || !out.exists()) {
            val err = File(dir, "bundle.err").takeIf { it.exists() }?.readText()?.takeLast(300).orEmpty()
            throw IllegalStateException("could not build the report (exit $rc) ${clean(err)}".trim())
        }
        File(dir, "bundle.err").delete()
        return ReportBundle(out, files)
    }

    /** The app's own log lines (this process only). */
    private fun logcat(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${android.os.Process.myPid()}")
            .redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        text
    } catch (e: Exception) {
        "logcat could not be read (${e.javaClass.simpleName})\n"
    }

    /** Facts about the phone and the app. Never the key, never a name or a title. */
    private fun facts(context: Context, runtime: PythonRuntime, provider: ProviderConfig?, state: String): JSONObject {
        val f = JSONObject()
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        f.put("app", "${info.versionName} (versionCode ${info.longVersionCode})")
        f.put("unpacked stamp", File(context.filesDir, "unpacked.stamp").takeIf { it.exists() }?.readText()?.take(80) ?: "none")
        f.put("assistant state", state)
        f.put("report time", SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
        f.put("android", "${Build.VERSION.RELEASE} (api ${Build.VERSION.SDK_INT}, patch ${Build.VERSION.SECURITY_PATCH})")
        f.put("phone", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        f.put("abi", Build.SUPPORTED_ABIS.joinToString(", "))
        val fs = StatFs(context.filesDir.path)
        f.put("storage free", "${fs.availableBytes / MB} MB of ${fs.totalBytes / MB} MB")
        val mem = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mem)
        f.put("ram", "${mem.availMem / MB} MB free of ${mem.totalMem / MB} MB, low memory: ${mem.lowMemory}")
        val nm = context.getSystemService(NotificationManager::class.java)
        f.put("notifications", if (nm.areNotificationsEnabled()) "allowed" else "not allowed")
        if (Build.VERSION.SDK_INT >= 33) {
            f.put("notification permission", if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED) "granted" else "not granted")
        }
        val am = context.getSystemService(AlarmManager::class.java)
        f.put("exact alarms", if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) "allowed" else "not allowed")
        if (provider == null) {
            f.put("provider", "none")
        } else {
            f.put("provider host", try { URI(provider.url).host ?: "?" } catch (e: Exception) { "?" })
            f.put("key header", provider.keyHeader)  // the name only
            f.put("key set", if (provider.apiKey.isEmpty()) "no" else "yes")
        }
        return f
    }

    private const val MB = 1024L * 1024L
}
