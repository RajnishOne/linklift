package com.rjnsdev.linklift.engine.download

/**
 * Free space a merge job needs: downloaded streams plus the output (~2x the media size), plus a
 * margin. Null when no size is known, so unknown-size downloads are never blocked.
 */
fun requiredFreeBytes(videoSize: Long, audioSize: Long): Long? {
    val media = videoSize.coerceAtLeast(0L) + audioSize.coerceAtLeast(0L)
    if (media <= 0L) return null
    return media * 2 + FREE_SPACE_MARGIN_BYTES
}

private const val FREE_SPACE_MARGIN_BYTES = 20L * 1024 * 1024

fun convertVttToSrt(vtt: String): String {
    val lines = vtt.lines()
    val out = StringBuilder()
    var cueIndex = 1
    var i = 0
    // Skip WEBVTT header and header comments/styles
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.contains("-->")) break
        i++
    }

    var inCue = false
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.contains("-->")) {
            val parts = line.split("-->")
            if (parts.size >= 2) {
                val start = normalizeVttTimestamp(parts[0].trim())
                val endPart = parts[1].trim()
                val end = normalizeVttTimestamp(endPart.substringBefore(" ").trim())
                if (out.isNotEmpty()) out.append("\n")
                out.append(cueIndex++).append("\n")
                out.append("$start --> $end\n")
                inCue = true
            }
        } else if (line.isBlank()) {
            if (inCue) {
                out.append("\n")
                inCue = false
            }
        } else if (inCue) {
            val cleaned = line.replace(Regex("<[^>]+>"), "")
            out.append(cleaned).append("\n")
        }
        i++
    }
    return out.toString().trim() + "\n"
}

private fun normalizeVttTimestamp(raw: String): String {
    val comma = raw.replace('.', ',')
    val parts = comma.split(":")
    return when (parts.size) {
        2 -> "00:${parts[0].padStart(2, '0')}:${parts[1]}"
        3 -> "${parts[0].padStart(2, '0')}:${parts[1]}:${parts[2]}"
        else -> comma
    }
}
