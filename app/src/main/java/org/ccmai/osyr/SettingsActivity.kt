package org.ccmai.osyr

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** The model server: address (https), API key (optional), model (optional), context size. Not exported. */
class SettingsActivity : Activity() {
    private val app get() = application as OsyrApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // (No FLAG_SECURE: the key field is masked, and a screenshot of a failed test is how a problem is sent.)
        val old = app.settings.load()
        val url = field("Server address (https://...)", old?.url ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val key = field(
            if (app.settings.hasKey()) "API key (leave empty to keep the saved one)" else "API key (optional)",
            "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val model = field("Model (optional)", old?.model ?: "", InputType.TYPE_CLASS_TEXT)
        val header = field("Key header (Authorization, or e.g. X-API-Key)", old?.keyHeader ?: "Authorization",
            InputType.TYPE_CLASS_TEXT)
        val ctx = field(
            "Context size (tokens)", (old?.context ?: ProviderConfig.DEFAULT_CONTEXT).toString(), InputType.TYPE_CLASS_NUMBER,
        )
        val save = Button(this).apply { text = "Save" }
        val test = Button(this).apply { text = "Test connection" }
        val result = TextView(this).apply { setTextIsSelectable(true) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            addView(TextView(this@SettingsActivity).apply {
                text = "The model server OSYR talks to. The key is stored encrypted on this phone and is only given to the assistant when it starts."
            })
            for (v in listOf(url, key, model, header, ctx, save, test, result)) addView(v)
        }
        setContentView(ScrollView(this).apply { addView(col); fitsSystemWindows = true })

        test.setOnClickListener {
            val address = url.text.toString().trim()
            UrlRule.problem(address)?.let { url.error = it; return@setOnClickListener }
            val typed = key.text.toString().trim()
            val p = ProviderConfig(address, if (typed.isEmpty() && old != null) old.apiKey else typed,
                model.text.toString().trim(), ProviderConfig.DEFAULT_CONTEXT,
                header.text.toString().trim().ifEmpty { "Authorization" })
            result.text = "Testing…"
            test.isEnabled = false
            Thread {
                val lines = ConnectionCheck.run(PythonRuntime(this), p)
                runOnUiThread { result.text = lines.joinToString("\n"); test.isEnabled = true }
            }.start()
        }

        save.setOnClickListener {
            val address = url.text.toString().trim()
            UrlRule.problem(address)?.let { url.error = it; return@setOnClickListener }
            val context = ctx.text.toString().trim().toIntOrNull()
            if (context == null || context < 512) { ctx.error = "A number of at least 512"; return@setOnClickListener }
            val typed = key.text.toString().trim()
            val newKey = if (typed.isEmpty() && old != null) old.apiKey else typed
            val p = ProviderConfig(address, newKey, model.text.toString().trim(), context,
                header.text.toString().trim().ifEmpty { "Authorization" })
            try {
                app.settings.save(p)
            } catch (e: Exception) {
                Toast.makeText(this, "Could not store the key safely: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (p != old) app.session.start(p)  // a changed provider restarts the assistant
            finish()
        }
    }

    private fun field(hint: String, value: String, type: Int) = EditText(this).apply {
        this.hint = hint
        setText(value)
        isSingleLine = true  // before inputType: setting it afterwards drops the password masking
        inputType = type
        if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
            transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
        }
    }
}
