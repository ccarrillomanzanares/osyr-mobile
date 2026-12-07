package org.ccmai.osyr

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan

/** The little of Markdown the model writes in a chat answer: **bold**, *italic* and `code` as plain styles;
 *  everything else stays as written. */
object Markup {
    private val SPEED = Regex("""^\[\d+ tokens?, [\d.]+ tok/s]$""")
    private val INLINE = Regex("""\*\*(.+?)\*\*|(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])|`([^`]+)`""")

    fun isSpeedLine(line: String) = SPEED.matches(line.trim())

    /** The text without the marks, and where each style goes: (start, end, kind) with kind b, i or c. */
    fun parse(text: String): Pair<String, List<Triple<Int, Int, Char>>> {
        val out = StringBuilder()
        val styles = mutableListOf<Triple<Int, Int, Char>>()
        var last = 0
        for (m in INLINE.findAll(text)) {
            out.append(text, last, m.range.first)
            val (inner, kind) = when {
                m.groups[1] != null -> m.groupValues[1] to 'b'
                m.groups[2] != null -> m.groupValues[2] to 'i'
                else -> m.groupValues[3] to 'c'
            }
            styles += Triple(out.length, out.length + inner.length, kind)
            out.append(inner)
            last = m.range.last + 1
        }
        out.append(text.substring(last))
        return out.toString() to styles
    }

    fun spans(text: String): CharSequence {
        val (plain, styles) = parse(text)
        val sb = SpannableStringBuilder(plain)
        for ((start, end, kind) in styles) {
            val span: Any = when (kind) {
                'b' -> StyleSpan(Typeface.BOLD)
                'i' -> StyleSpan(Typeface.ITALIC)
                else -> android.text.style.TypefaceSpan("monospace")
            }
            sb.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }
}
