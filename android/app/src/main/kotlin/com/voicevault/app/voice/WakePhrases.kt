package com.voicevault.app.voice

import java.util.Locale

/**
 * The phrases that open the assistant while the app is visible, the way "OK Google" does on
 * a phone. "vault" on its own opens the assistant; anything said after a phrase is passed on
 * as the assistant's first command, so "vault find god photos" runs that search right away.
 *
 * Kept free of Android imports so it can be unit-tested on the JVM.
 */
object WakePhrases {
    /** Longest first, so "hey voicevault" is never mistaken for the shorter "vault". */
    private val PHRASES = listOf(
        "hey voicevault", "hey voice vault",
        "voicevault", "voice vault",
        "hello vault", "okay vault",
        "open vault", "start vault",
        "hey vault", "ok vault",
        "vault",
    ).sortedByDescending { it.length }

    private val SPACES = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    private fun wordsOf(text: String): List<String> =
        text.lowercase(Locale.ROOT).replace(SPACES, " ").trim().split(' ').filter { it.isNotEmpty() }

    /** Where [phrase] appears in [words] as whole words, or -1 when it does not. */
    private fun findPhrase(words: List<String>, phrase: List<String>): Int {
        for (at in 0..words.size - phrase.size) {
            if ((at until at + phrase.size).all { words[it] == phrase[it - at] }) return at
        }
        return -1
    }

    /**
     * The command that followed a wake phrase in what the recogniser heard, or null when no
     * wake phrase was said. An empty string means the phrase came alone: open the assistant
     * and start listening there.
     */
    fun commandAfter(heard: String): String? {
        val words = wordsOf(heard)
        if (words.isEmpty()) return null
        for (phrase in PHRASES) {
            val parts = phrase.split(' ')
            val at = findPhrase(words, parts)
            if (at >= 0) return words.drop(at + parts.size).joinToString(" ")
        }
        return null
    }
}
