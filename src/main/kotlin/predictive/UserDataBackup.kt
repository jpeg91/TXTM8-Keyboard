// src/main/kotlin/predictive/UserDataBackup.kt
package predictive

/**
 * Everything the keyboard has learned, as plain data: words the user removed, boosted or added, and word pairs.
 * The text form is the same one [PredictiveEngine.exportUserData] writes, so a backup file can be read back by the engine.
 * Used for the Back up and Restore options in Settings; it has no Android dependencies so it can be tested on its own.
 */
class UserData(
    val removed: Set<String>,
    val words: Map<String, Word>,
    val pairs: Map<Pair<String, String>, Int>,
) {
    /** A word the user has boosted ([count]) and/or typed in themselves ([added]). */
    data class Word(val count: Int, val added: Boolean)

    val isEmpty: Boolean get() = removed.isEmpty() && words.isEmpty() && pairs.isEmpty()

    /** The text for a saved file or a backup: a short header, then one line per item. Header lines start with #. */
    fun toText(withHeader: Boolean = false): String = buildString {
        if (withHeader) {
            append("# TXTM8 Keyboard dictionary backup\n")
            append("# One line per item. X = removed word, W = word (uses, 1 if you added it), B = word pair (uses).\n")
            append("# Fields are separated by tabs. Edit with care.\n")
        }
        for (w in removed) append("X\t").append(w).append("\t0\t0\n")
        for ((w, d) in words) append("W\t").append(w).append('\t').append(d.count).append('\t').append(if (d.added) 1 else 0).append('\n')
        for ((p, c) in pairs) append("B\t").append(p.first).append('\t').append(p.second).append('\t').append(c).append('\n')
    }

    companion object {
        /** Reads lines in the saved-file format. Anything that is not a well-formed X, W or B line is skipped. */
        fun parse(text: String): UserData {
            val removed = LinkedHashSet<String>()
            val words = LinkedHashMap<String, Word>()
            val pairs = LinkedHashMap<Pair<String, String>, Int>()
            for (raw in text.lineSequence()) {
                val p = raw.trimEnd('\r').split('\t')
                if (p.size < 2 || p[1].isBlank()) continue
                when {
                    p[0] == "X" -> removed.add(p[1])
                    p.size >= 4 && p[0] == "W" -> {
                        val count = p[2].toIntOrNull() ?: continue
                        if (count < 0) continue
                        words[p[1]] = Word(count, p[3].trim() == "1")
                    }
                    p.size >= 4 && p[0] == "B" -> {
                        val count = p[3].trim().toIntOrNull() ?: continue
                        if (count <= 0 || p[2].isBlank()) continue
                        pairs[p[1] to p[2]] = count
                    }
                }
            }
            // A word cannot be both removed and in use; if a file says both, the use wins.
            removed.removeAll(words.keys)
            return UserData(removed, words, pairs)
        }

        /**
         * Combines what is on the phone ([current]) with a backup. Nothing is lost: a word in both keeps the higher use
         * count, and a word you added in either is kept. If the two disagree about a word, the phone wins: a word you
         * have removed since stays removed, and a word you have typed in since stays in.
         */
        fun merge(current: UserData, backup: UserData): UserData {
            val removed = LinkedHashSet(current.removed)
            for (w in backup.removed) if (w !in current.words) removed.add(w)

            val words = LinkedHashMap(current.words)
            for ((w, b) in backup.words) {
                if (w in current.removed) continue
                val c = words[w]
                words[w] = if (c == null) b else Word(maxOf(c.count, b.count), c.added || b.added)
            }

            val pairs = LinkedHashMap(current.pairs)
            for ((key, count) in backup.pairs) {
                if (key.first in current.removed || key.second in current.removed) continue
                pairs[key] = maxOf(pairs[key] ?: 0, count)
            }
            pairs.keys.removeAll { it.first in removed || it.second in removed }
            return UserData(removed, words, pairs)
        }
    }
}
