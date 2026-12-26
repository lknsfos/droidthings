package biz.qbsystems.droidthings

/** The parts of [words], which are separated by commas, that this prompt does not have yet. */
private fun String.missing(words: String) =
    words.split(',').map { it.trim() }.filter { it.isNotEmpty() && !hasWord(it) }.distinctBy { it.lowercase() }

/** "ink" is in "an ink drawing", but not in "a pink car". */
private fun String.hasWord(word: String): Boolean {
    var at = indexOf(word, ignoreCase = true)
    while (at >= 0) {
        val before = getOrNull(at - 1)
        val after = getOrNull(at + word.length)
        if (before?.isLetterOrDigit() != true && after?.isLetterOrDigit() != true) return true
        at = indexOf(word, at + 1, ignoreCase = true)
    }
    return false
}

fun String.hasTriggerWords(words: String) = missing(words).isEmpty()

/** Puts the trigger words of a LoRA in front of the prompt, without the ones that are already there. */
fun String.withTriggerWords(words: String): String {
    val missing = missing(words)
    return if (missing.isEmpty()) this else (missing + trimStart()).filter { it.isNotEmpty() }.joinToString(", ")
}
