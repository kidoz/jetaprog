package su.kidoz.jetaprog.app.terminal

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

// Per screen. Decode only the active tab, with at most 32 MiB of RGBA pixels.
private const val MAX_BYTES = 8 * 1024 * 1024
private const val MAX_TERMINAL_PIXELS = 8_388_608L
private const val MAX_IMAGES = 32
private const val MAX_CHUNK = 4096
private const val MAX_CHUNKS = 4096
private const val MAX_CELLS = 4096
private val PNG_SIGNATURE = 0x89504E470D0A1A0AuL.toLong()
private const val IHDR = 0x49484452

/** Object identity distinguishes successive uploads even when a client reuses its image ID. */
public class TerminalPng internal constructor(
    internal val bytes: ByteArray,
    internal val pixels: Long,
)

/** An image anchored to a stable terminal line ID, with horizontal position and size in cells. */
public data class TerminalPlacement(
    val image: TerminalPng,
    val line: Long,
    val column: Int,
    val columns: Int,
    val rows: Int,
)

private class Upload(
    val id: Long,
    val column: Int,
    val row: Int,
    val columns: Int,
    val rows: Int,
) {
    private val data = ByteArrayOutputStream()
    private var chunks = 0

    fun append(payload: String): Boolean {
        chunks++
        if (payload.length !in 1..MAX_CHUNK || payload.length % 4 != 0 || chunks > MAX_CHUNKS) return false
        val bytes =
            try {
                Base64.getDecoder().decode(payload)
            } catch (_: IllegalArgumentException) {
                return false
            }
        if (data.size() + bytes.size > MAX_BYTES) return false
        data.write(bytes)
        return true
    }

    // Reject oversized rasters before scheduling a decode. Skia verifies the actual format and dimensions again.
    fun finish(): TerminalPng? {
        if (data.size() < 33) return null
        val bytes = data.toByteArray()
        val header = ByteBuffer.wrap(bytes)
        if (header.long != PNG_SIGNATURE || header.int != 13 || header.int != IHDR) return null
        val width = header.int
        val height = header.int
        val pixels = width.toLong() * height
        if (width !in 1..32768 || height !in 1..32768 || pixels > MAX_TERMINAL_PIXELS) return null
        return TerminalPng(bytes, pixels)
    }
}

/** Kitty direct PNG subset used by Codex. Coordinates are relative to the screen until snapshot time. */
internal class TerminalGraphics {
    private val images = linkedMapOf<Long, TerminalPng>()
    private val placements = mutableListOf<TerminalPlacement>()
    private var upload: Upload? = null

    val lastRow: Int get() = placements.maxOfOrNull { it.line.toInt() + it.rows - 1 } ?: -1

    fun snapshot(screenStart: Long): List<TerminalPlacement> =
        if (placements.isEmpty()) emptyList() else placements.map { it.copy(line = it.line + screenStart) }

    fun abort() {
        upload = null
    }

    fun clear() {
        abort()
        placements.clear()
        images.clear()
    }

    fun accept(
        sequence: String,
        column: Int,
        row: Int,
    ): String? {
        val pending = upload
        abort()
        val header = sequence.substringBefore(';')
        if (header.length > 256) return null
        val fields = mutableMapOf<Char, String>()
        for (pair in header.split(',')) {
            if (pair.length < 3 || pair[1] != '=' || fields.put(pair[0], pair.drop(2)) != null) return null
        }
        val payload = sequence.substringAfter(';', "")
        val more = fields['m'] ?: "0"
        if (more != "0" && more != "1") return null
        if (pending != null && 'm' in fields && fields.keys.all { it == 'm' || it == 'q' }) {
            receive(pending, payload, more == "1")
            return null
        }
        val id = fields['i']?.toLongOrNull()?.takeIf { it in 1..UInt.MAX_VALUE.toLong() }
        val direct = (fields['t'] ?: "d") == "d" && 'o' !in fields && 'U' !in fields
        when (fields['a']) {
            "q" -> {
                if (id == null || !direct || fields['q'] in listOf("1", "2")) return null
                if (fields['f'] == "24" && fields['s'] == "1" && fields['v'] == "1" &&
                    payload.length == 4 && payload.all { it in BASE64 }
                ) {
                    return "\u001b_Gi=$id;OK\u001b\\"
                }
            }

            "d" -> {
                when (fields['d'] ?: "a") {
                    "A" -> {
                        clear()
                    }

                    "a" -> {
                        placements.clear()
                    }

                    "I", "i" -> {
                        val image = images[id] ?: return null
                        placements.removeAll { it.image === image }
                        if (fields['d'] == "I") images.remove(id)
                    }
                }
            }

            "T", "p" -> {
                if (id == null || !direct || fields['C'] != "1") return null
                val columns = fields['c']?.toIntOrNull()?.takeIf { it in 1..MAX_CELLS } ?: return null
                val rows = fields['r']?.toIntOrNull()?.takeIf { it in 1..MAX_CELLS } ?: return null
                if (fields['a'] == "p") {
                    val image = images[id] ?: return null
                    if (placements.size >= MAX_IMAGES) return null
                    placements += TerminalPlacement(image, row.toLong(), column, columns, rows)
                } else if (fields['f'] == "100") {
                    receive(Upload(id, column, row, columns, rows), payload, more == "1")
                }
            }
        }
        return null
    }

    private fun receive(
        transfer: Upload,
        payload: String,
        more: Boolean,
    ) {
        if (more && payload.endsWith('=')) return
        if (!transfer.append(payload)) return
        if (more) {
            upload = transfer
            return
        }
        val png = transfer.finish() ?: return
        images.remove(transfer.id)?.let { old -> placements.removeAll { it.image === old } }
        while (images.size >= MAX_IMAGES || placements.size >= MAX_IMAGES ||
            images.values.sumOf { it.bytes.size } + png.bytes.size > MAX_BYTES ||
            images.values.sumOf { it.pixels } + png.pixels > MAX_TERMINAL_PIXELS
        ) {
            val oldest = images.keys.first()
            val old = images.remove(oldest)
            placements.removeAll { it.image === old }
        }
        images[transfer.id] = png
        placements += TerminalPlacement(png, transfer.row.toLong(), transfer.column, transfer.columns, transfer.rows)
    }

    // A scroll through the top of the primary screen also moves all existing history.
    fun shift(
        first: Int,
        last: Int,
        delta: Int,
        limit: IntRange,
    ) {
        if (placements.isEmpty()) return
        for (index in placements.indices.reversed()) {
            val placement = placements[index]
            val top = placement.line.toInt()
            val bottom = top + placement.rows - 1
            if (bottom < first || top > last) continue
            if (bottom + delta < limit.first || top + delta > limit.last || (first > 0 && top < first)) {
                removeAt(index)
            } else {
                placements[index] = placement.copy(line = placement.line + delta)
            }
        }
    }

    fun erase(
        first: Int,
        last: Int,
    ) {
        abort()
        if (first > last) return
        for (index in placements.indices.reversed()) {
            val placement = placements[index]
            if (placement.line <= last && placement.line + placement.rows > first) removeAt(index)
        }
    }

    private fun removeAt(index: Int) {
        val removed = placements.removeAt(index).image
        if (placements.none { it.image === removed }) images.values.remove(removed)
    }
}

private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
