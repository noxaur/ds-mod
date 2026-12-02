package io.github.noxaur.dragen.core.game

/** @keep The server names no killer, but sends the Combat XP action bar right behind the death of a mob the player
 * killed, within KILL_WINDOW_MILLIS: in a capture of 430 kills in a crowd, all but five came within 5 ms. The bar
 * repeats the last gain for about a second, so another player's kill just ahead of a repeat is counted too. */
internal class OwnKills {
    private val died = arrayOfNulls<EntityDied>(8)
    private val diedAt = LongArray(died.size)
    private var next = 0

    fun read(time: Long, event: GameEvent): List<EntityDied> {
        if (event is EntityDied) {
            died[next] = event
            diedAt[next] = time
            next = (next + 1) % died.size
            return emptyList()
        }
        if (event !is ActionBar || MARK !in event.text.plain) return emptyList()
        var kills: ArrayList<EntityDied>? = null
        for (step in died.indices) {
            val i = (next + step) % died.size
            val death = died[i] ?: continue
            if (time - diedAt[i] !in 0..KILL_WINDOW_MILLIS) continue
            died[i] = null
            (kills ?: ArrayList<EntityDied>(2).also { kills = it }) += death
        }
        return kills ?: emptyList()
    }

    fun clear() = died.fill(null)

    private companion object {
        const val MARK = " Combat ("
        const val KILL_WINDOW_MILLIS = 20L
    }
}
