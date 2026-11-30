package io.github.noxaur.dragen.core.game

data class Drop(val tier: String, val item: String) {
    val catalogName: String get() = item.replaceFirst(petLevel, "")

    private class Found(val drop: Drop, val item: IntRange, val remainder: IntRange?)

    companion object {
        val head = Regex("""[A-Z]+(?: [A-Z]+)* DROP! """)
        private val petLevel = Regex("""^\[Lvl \d+] """)
        private val announced = Regex("""([A-Z]+(?: [A-Z]+)*) DROP! (.+)""")

        /** @keep The only remainder the captures show after a bracketed item is the player's magic find, as in `(✯ 90%)`. */
        private val magicFind = Regex(""" \(✯ \d+(?:\.\d+)?%\)""")

        fun parse(line: String): Drop? = find(line)?.drop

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

        /** @keep The captures show a bare item only as one coloured run of its own that ends the line, after a pet's level. */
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
