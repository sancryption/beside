package com.beside.android.audio

import java.util.Locale

/** Encodes detector vocabulary using only pieces present in the staged English model. */
internal class RecognitionHotwords(tokenLines: List<String>) {
    private val piecesByStart = tokenLines.map { it.substringBefore(' ') }
        .filter { it.isNotEmpty() && it.all { character -> character == '▁' || character in 'A'..'Z' } }
        .groupBy(String::first)

    private fun encodeWord(word: String): List<String>? {
        val text = "▁$word"
        val best = arrayOfNulls<List<String>>(text.length + 1)
        best[text.length] = emptyList()
        for (offset in text.indices.reversed()) {
            for (piece in piecesByStart[text[offset]].orEmpty()) {
                if (!text.startsWith(piece, offset)) continue
                val tail = best[offset + piece.length] ?: continue
                if (best[offset]?.size?.let { it <= tail.size + 1 } == true) continue
                best[offset] = listOf(piece) + tail
            }
        }
        return best.first()
    }

    fun encode(labels: List<String>): String = labels.take(160).mapNotNull { label ->
        if (label.length !in 2..36 || label.any { it !in 'a'..'z' && it != ' ' }) return@mapNotNull null
        val pieces = label.uppercase(Locale.ROOT).split(' ').flatMap { encodeWord(it) ?: return@mapNotNull null }
        // This small token bonus competes with acoustics. The recognizer's existing control phrases retain their scores.
        pieces.joinToString(" ") + " :0.8"
    }.distinct().joinToString("/")
}
