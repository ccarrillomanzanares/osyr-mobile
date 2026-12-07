package org.ccmai.osyr

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

/** Phase 0: runs smoke.py in the embedded Python and shows what passed (docs/PLAN.md, section 9). */
class MainActivity : Activity() {
    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        out = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setPadding(32, 48, 32, 48)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply { addView(out) })
        show("OSYR phase 0 trial\n${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}\n")
        thread { trial() }
    }

    private fun show(line: String) = runOnUiThread { out.append(line + "\n") }

    private fun trial() {
        try {
            val py = PythonRuntime(this)
            var t = System.nanoTime()
            py.prepare()
            show("unpack: ${(System.nanoTime() - t) / 1_000_000} ms")
            // Twice: the first run compiles the Python it reads (kept for the next), the second is the usual speed.
            for (run in listOf("first run", "second run")) {
                show("\n== $run ==")
                smoke(py)
            }
        } catch (e: Throwable) {
            show("\nFAILED: $e")
        }
    }

    private fun smoke(py: PythonRuntime) {
        try {
            val t = System.nanoTime()
            val pb = py.process("-u", "${py.osyrDir.path}/smoke.py")
            pb.environment()["OSYR_SMOKE_TMP"] = "1"  // each run in a fresh folder of its own
            val proc = pb.start()
            proc.inputStream.bufferedReader().forEachLine { line ->
                val shown = try {
                    val j = JSONObject(line)
                    val mark = if (j.optBoolean("ok")) "PASS" else "FAIL"
                    "$mark ${j.optString("step")} (${j.optInt("ms")} ms)\n     ${j.optString("detail")}"
                } catch (e: Exception) {
                    "     $line"
                }
                show(shown)
            }
            val code = proc.waitFor()
            show("\nexit $code, ${(System.nanoTime() - t) / 1_000_000} ms in all")
        } catch (e: Throwable) {
            show("\nFAILED: $e")
        }
    }
}
