package com.f5ttsvoice

/**
 * Splits long Vietnamese scripts into short, natural sentences
 * to keep ONNX Runtime memory usage low and prevent OOM on Android.
 */
object TextChunker {
    fun splitSentences(raw: String, maxChars: Int = 140): List<String> {
        val cleaned = raw.replace("\r\n", "\n").trim()
        if (cleaned.isEmpty()) return emptyList()

        val parts = mutableListOf<String>()
        val paragraphs = cleaned.split("\n")
        for (para in paragraphs) {
            val p = para.trim()
            if (p.isEmpty()) continue
            val regex = Regex("(?<=[.!?;])\\s+")
            for (s in p.split(regex)) {
                val sentence = s.trim()
                if (sentence.isEmpty()) continue
                if (sentence.length <= maxChars) {
                    parts.add(sentence)
                } else {
                    // Further split long sentences on commas or spaces
                    val words = sentence.split(Regex("\\s+"))
                    val buf = StringBuilder()
                    for (w in words) {
                        if (buf.length + w.length + 1 > maxChars && buf.isNotEmpty()) {
                            parts.add(buf.toString().trim())
                            buf.setLength(0)
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(w)
                    }
                    if (buf.isNotEmpty()) parts.add(buf.toString().trim())
                }
            }
        }
        return parts
    }
}
