package su.kidoz.jetaprog.acp.protocol

import java.io.BufferedReader
import java.io.IOException

/** Maximum size in UTF-16 code units for a single JSON document. */
public const val MAX_ACP_FRAME_CHARS: Int = 8_388_608

/** Bounds allocation even when a peer never terminates a line. */
public fun BufferedReader.readAcpFrame(): String? {
    val line = StringBuilder()
    while (true) {
        val char = read()
        if (char < 0) return if (line.isEmpty()) null else line.toString()
        if (char == '\n'.code) return line.toString().removeSuffix("\r")
        if (line.length >= MAX_ACP_FRAME_CHARS) throw IOException("ACP frame exceeded the safety limit")
        line.append(char.toChar())
    }
}
