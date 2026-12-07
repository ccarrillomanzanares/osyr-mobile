package org.ccmai.osyr

import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter

/** The agent as a real child process: protocol on stdout and stdin, stderr to logcat and to the ring file the problem report reads (never merged). */
class PythonChannel(private val process: Process, private val ring: LineRing? = null) : Channel {
    private val reader: BufferedReader = process.inputStream.bufferedReader(Charsets.UTF_8)
    private val writer: BufferedWriter = process.outputStream.bufferedWriter(Charsets.UTF_8)

    init {
        Thread({
            try {
                process.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { Log.w("osyr-python", it); ring?.add(it) }
            } catch (_: Exception) {}
        }, "osyr-agent-stderr").apply { isDaemon = true }.start()
    }

    override fun readLine(): String? = reader.readLine()

    override fun writeLine(line: String) {
        writer.write(line)
        writer.write("\n")
        writer.flush()
    }

    override fun close() {
        try { writer.close() } catch (_: Exception) {}
        process.destroy()
    }

    companion object {
        fun open(runtime: PythonRuntime, ring: LineRing? = null): Channel {
            runtime.ensurePrepared()
            val pb = runtime.process("-u", "${runtime.osyrDir.path}/osyr_phone.py")
            return PythonChannel(pb.start(), ring)
        }
    }
}
