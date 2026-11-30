package io.github.noxaur.dragen.core.game

data class Drop(val tier: String, val item: String) {
    val catalogName: String get() = item.replaceFirst(petLevel, "")

    /** @keep Where the item sits on the line, and what follows a bracketed one. A bare item has no remainder, since it runs
     * to the line's end. */
    private class Found(val drop: Drop, val item: IntRange, val remainder: IntRange?)

    companion object {
        val head = Regex("""[A-Z]+(?: [A-Z]+)* DROP! """)
        private val petLevel = Regex("""^\[Lvl \d+] """)
        private val announced = Regex("""([A-Z]+(?: [A-Z]+)*) DROP! (.+)""")

        /** @keep The only remainder the captures show after a bracketed item is the player's magic find, as in `(✯ 90%)`. */
        private val magicFind = Regex(""" \(✯ \d+(?:\.\d+)?%\)""")

        fun parse(line: String): Drop? = find(line)?.drop

        /** @keep An item that opens a bracket ends at the bracket that closes it, so nothing after it is ever part of the
         * item. One whose bracket never closes is not read at all. */
        private fun find(line: String): Found? {
            val match = announced.matchEntire(line) ?: return null
            val tier = match.groupValues[1]
            val start = checkNotNull(match.groups[2]).range.first
            if (line[start] != '(') return Found(Drop(tier, line.substring(start)), start until line.length, null)
            var depth = 0
            for (at in start until line.length) {
                if (line[at] == '(') depth++
                if (line[at] != ')' || --depth > 0) continue
                if (at == start + 1) return null
                return Found(Drop(tier, line.substring(start + 1, at)), start + 1 until at, at + 1 until line.length)
            }
            return null
        }

        /** @keep What of the line the grammar read and the server wrote: the tier, the item, and a remainder only in a form
         * the server writes. Anything else after a bracketed item is left out, since it could hold anything. A bare item
         * runs to the line's end, so it is read only as the captures show the server writes it: one coloured run of its
         * own that ends the line, after a pet's level. Text appended in its own run, or with no colour, refuses the line. */
        fun read(line: ServerText): List<IntRange>? {
            val plain = line.plain
            val found = find(plain) ?: return null
            val remainder = found.remainder ?: return listOf(plain.indices).takeIf { styledItem(line, found.item.first) }
            return listOf(0 until remainder.first) + listOfNotNull(remainder.takeIf { magicFind.matches(plain.substring(it)) })
        }

        private fun styledItem(line: ServerText, start: Int): Boolean {
            val spans = line.spans.filter { it.text.isNotEmpty() }
            var at = 0
            val first = spans.indexOfFirst { span -> (at == start).also { at += span.text.length } }
            if (first < 0) return false
            val run = spans.subList(first, spans.size)
            return run.last().color != null && (run.size == 1 || run.size == 2 && petLevel.matches(run.first().text))
        }
    }
}
