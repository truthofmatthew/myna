package com.truthofmatthew.myna.sms

/**
 * Finds words the way people type them: تامین finds تأمین and تامين, 12 finds ۱۲, and half-spaces don't matter. From five
 * letters on, spaces don't either (الوپیک finds الو پیک); in shorter words that would match across unrelated ones.
 */
object Words {
    // The letter we keep comes first; the rest are other ways to write it.
    private val letters = listOf("اأإآٱ", "یيىئ", "کك", "وؤ", "هةۀ")
    private val same = letters.flatMap { g -> g.map { it to g } }.toMap()
    private fun ignored(c: Char) = c in '\u200b'..'\u200f' || c == 'ـ' || c in '\u064b'..'\u065f' || c == '\u0670'

    fun fold(s: String) = buildString(s.length) {
        for (c in s) when {
            ignored(c) -> {}
            c.isDigit() -> append('0' + Character.digit(c, 10))
            c.isWhitespace() -> append(' ')
            else -> append(same[c]?.first() ?: c.lowercaseChar())
        }
    }

    private fun loose(folded: String) = folded.count { it != ' ' } >= 5
    private fun squeeze(s: String) = s.replace(" ", "")

    fun has(text: String, query: String): Boolean {
        val q = fold(query.trim()); val t = fold(text)
        return t.contains(q) || loose(q) && squeeze(t).contains(squeeze(q))
    }

    /** Where [query] starts in [text], or -1. */
    fun at(text: String, query: String): Int {
        val q = squeeze(fold(query.trim()))
        return if (q.isEmpty()) -1 else text.indices.firstOrNull { !text[it].isWhitespace() && squeeze(fold(text.substring(it, minOf(text.length, it + q.length * 2 + 4)))).startsWith(q) } ?: -1
    }

    /** The same search as SQL on [column], and its argument. */
    fun sql(column: String, query: String): Pair<String, String> {
        val q = fold(query.trim())
        val bare = "replace(replace($column, char(8204), ''), char(10), ' ')"
        val pattern = (if (loose(q)) squeeze(q) else q).map { c ->
            when {
                c in '0'..'9' -> "[$c${'۰' + (c - '0')}${'٠' + (c - '0')}]"
                c in same -> "[${same[c]}]"
                c == '*' || c == '?' || c == '[' -> "[$c]"
                c.uppercaseChar() != c -> "[$c${c.uppercaseChar()}]"
                else -> "$c"
            }
        }.joinToString("", "*", "*")
        return (if (loose(q)) "replace($bare, ' ', '')" else bare) + " GLOB ?" to pattern
    }
}
