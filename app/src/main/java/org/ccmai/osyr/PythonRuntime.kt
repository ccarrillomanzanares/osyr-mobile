package org.ccmai.osyr

import android.content.Context
import android.system.Os
import java.io.File

/**
 * The embedded Python: the standard library, the Falken host and applications and OSYR's own Python are
 * unpacked from the APK into private storage once per installed version; programs are started with the
 * launcher in the native-library folder (python3 on PATH points at it, for the Falken host's applications).
 */
class PythonRuntime(private val context: Context) {
    private val files: File = context.filesDir
    val pythonHome = File(files, "python")
    val falkenDir = File(files, "falken")
    val osyrDir = File(files, "osyr")
    private val binDir = File(files, "bin")
    /** What lasts as long as the app's process: which view is on show (Falken's runtime folder). */
    val runDir = File(files, "run")
    val home = File(files, "home")  // the person's data: ~/Notes, ~/Calendar…, private to the app
    private val nativeDir = File(context.applicationInfo.nativeLibraryDir)
    val launcher = File(nativeDir, "libpylaunch.so")

    /** [prepare], once in the life of the app's process: the agent, the views and the reminders share it, and
     *  preparing again while one of them runs would take its files from under it. */
    fun ensurePrepared() = synchronized(LOCK) {
        if (!prepared) {
            prepare()
            prepared = true
        }
    }

    /** Unpacks what this version of the APK carries, if not done yet. */
    fun prepare() {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val stamp = "${info.longVersionCode}-${info.lastUpdateTime}"
        val marker = File(files, "unpacked.stamp")
        if (!(marker.exists() && marker.readText() == stamp)) {
            for (name in listOf("python", "falken", "osyr", "osyr-lib", "vendor")) {
                File(files, name).deleteRecursively()
                unpack(name, files)
            }
            marker.writeText(stamp)
        }
        binDir.mkdirs()
        val python3 = File(binDir, "python3")
        python3.delete()
        Os.symlink(launcher.path, python3.path)
        home.mkdirs()
        resetRunDir()
        writeCaBundle()
    }

    val caBundle = File(files, "cacerts.pem")

    /** Private (0700) and empty: the view files of an earlier run are not a view on show. A holder that was
     *  still alive ends when its lock file is gone. */
    private fun resetRunDir() {
        runDir.mkdirs()
        runDir.listFiles()?.forEach { it.deleteRecursively() }  // the folder itself stays: it is watched
        Os.chmod(runDir.path, 448)  // 0700
    }

    /**
     * Android's own certificate authorities as one file for Python's OpenSSL: the folder names its files by
     * the old form of the subject hash, which OpenSSL 3 does not look up. Only the system's (the updatable
     * ones from Android 14), never those a person or an app added: Network Security Config's rule, kept for
     * Python too. Written at every start, so an update of the system's list is followed.
     */
    private fun writeCaBundle() {
        val apex = File("/apex/com.android.conscrypt/cacerts")
        val dir = if (apex.isDirectory) apex else File("/system/etc/security/cacerts")
        val pem = Regex("-----BEGIN CERTIFICATE-----[\\s\\S]+?-----END CERTIFICATE-----")
        val out = StringBuilder()
        dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
            pem.findAll(f.readText()).forEach { out.append(it.value).append('\n') }
        }
        val tmp = File(files, "cacerts.pem.new")
        tmp.writeText(out.toString())
        tmp.renameTo(caBundle)
    }

    private fun unpack(path: String, target: File) {
        val names = context.assets.list(path) ?: return
        if (names.isEmpty()) {  // a file (an empty folder is lost when packed: then it is not there to open)
            val dest = File(target, path).also { it.parentFile?.mkdirs() }
            try {
                context.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
            } catch (e: java.io.FileNotFoundException) {
                dest.mkdirs()
            }
            return
        }
        File(target, path).mkdirs()
        for (name in names) unpack("$path/$name", target)
    }

    /** A Python program, with the environment every OSYR program on the phone gets. */
    fun process(vararg args: String): ProcessBuilder {
        val pb = ProcessBuilder(listOf(launcher.path) + args)
        val env = pb.environment()
        env["PYTHONHOME"] = pythonHome.path
        env["LD_LIBRARY_PATH"] = nativeDir.path
        env["PATH"] = "${binDir.path}:/system/bin"
        env["HOME"] = home.path
        env["TMPDIR"] = context.cacheDir.path
        // osyr-lib: the OSYR agent library (package "osyr", synced by a script); vendor: tzdata
        env["PYTHONPATH"] = listOf(osyrDir, File(files, "osyr-lib"), File(files, "vendor")).joinToString(":") { it.path }
        env["SSL_CERT_FILE"] = caBundle.path
        env["PYTHONUTF8"] = "1"
        env["FALKEN_LIB"] = falkenDir.path
        env["FALKEN_APPS"] = File(falkenDir, "apps").path
        env["FALKEN_RUNTIME"] = runDir.path
        // views are drawn by the app: the "window" Falken starts is a process that only holds the view open
        env["FALKEN_VIEW_CMD"] = viewCommand(osyrDir)
        pb.directory(home)
        pb.redirectErrorStream(false)  // the protocol is only on stdout; stderr is the log
        return pb
    }

    companion object {
        private val LOCK = Any()
        @Volatile private var prepared = false

        /** FALKEN_VIEW_CMD: a JSON list; {app} is filled in by the Falken host. */
        fun viewCommand(osyrDir: File): String =
            org.json.JSONArray(listOf("python3", File(osyrDir, "phone_view.py").path, "hold", "{app}")).toString()
    }
}
