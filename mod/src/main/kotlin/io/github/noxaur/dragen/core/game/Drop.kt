package io.github.noxaur.dragen.core.game

data class Drop(val tier: String, val item: String) {
    val catalogName: String get() = item.replaceFirst(petLevel, "")

    companion object {
        val head = Regex("""[A-Z]+(?: [A-Z]+)* DROP! """)
        private val petLevel = Regex("""^\[Lvl \d+] """)
        private val announced = Regex("""([A-Z]+(?: [A-Z]+)*) DROP! (?:\((.+?)\)( \(.*\))?|(.+))""")

        /** @keep The only remainder the captures show after a bracketed item is the player's magic find, as in `(✯ 90%)`. */
        private val magicFind = Regex(""" \(✯ \d+(?:\.\d+)?%\)""")

        fun parse(line: String): Drop? {
            val (tier, parenthesised, _, bare) = announced.matchEntire(line)?.destructured ?: return null
            return Drop(tier, parenthesised.ifEmpty { bare })
        }

        /** @keep What of the line the grammar read and the server wrote: the tier, the item, and a remainder only in a form
         * the server writes. Anything else after the item is left out, since it could hold anything. */
        fun read(line: String): List<IntRange>? {
            val match = announced.matchEntire(line) ?: return null
            val remainder = match.groups[3] ?: return listOf(line.indices)
            return listOf(0 until remainder.range.first) + listOfNotNull(remainder.range.takeIf { magicFind.matches(remainder.value) })
        }
    }
}
