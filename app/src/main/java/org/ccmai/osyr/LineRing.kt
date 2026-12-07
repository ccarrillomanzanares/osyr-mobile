package org.ccmai.osyr

import java.io.File

/**
 * The last [keep] lines of something, kept in a file (the assistant's stderr, for the problem report). The file
 * grows to twice [keep] lines and is then cut back to the last [keep], so a long run does not fill the cache.
 */
class LineRing(private val file: File, private val keep: Int = 500) {
    private var count = -1  // lines in the file; counted on first use

    @Synchronized fun add(line: String) {
        try {
            if (count < 0) count = if (file.exists()) file.useLines { it.count() } else 0
            file.parentFile?.mkdirs()
            file.appendText(line.replace('\n', ' ') + "\n")
            count++
            if (count > keep * 2) {
                val last = file.readLines().takeLast(keep)
                file.writeText(last.joinToString("\n", postfix = "\n"))
                count = last.size
            }
        } catch (_: Exception) {
            // a full disk must not stop the assistant
        }
    }

    /** The last [keep] lines, oldest first. */
    @Synchronized fun read(): String = try {
        if (file.exists()) file.readLines().takeLast(keep).joinToString("\n", postfix = "\n") else ""
    } catch (_: Exception) {
        ""
    }
}
