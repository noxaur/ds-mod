package io.github.noxaur.dragen.api.activity

import io.github.noxaur.dragen.api.GameClock
import io.github.noxaur.dragen.api.dragon.CODES
import io.github.noxaur.dragen.api.feed.Area
import io.github.noxaur.dragen.api.feed.Watch

/** @keep What the player is doing, one at a time, told by what they do rather than where they stand. */
public sealed interface Activity {
    /** @keep The server's `/afk` rewards menu is open. */
    public data object Afk : Activity

    /** @keep The player takes part in a dragon fight, by placing an eye or hitting the dragon. The fight itself is `api.dragon`. */
    public data object Dragon : Activity

    /** @keep The player kills zealots. A Zealot Bruiser is not a zealot here. */
    public data object Zealots : Activity {
        /** @keep The server names a zealot `[Lv55] Zealot 0/13000`. */
        public fun isZealot(name: String): Boolean = "Zealot" in name && "Bruiser" !in name
    }
}

/** @keep Each activity but AFK keeps the time of its latest evidence, and the current one is the highest ranked whose evidence is under a minute old, so a lower one still live takes over again when a higher one ends. */
internal class Activities(private val clock: GameClock) : Area {
    override val name: String = "activity"

    override val wanted: Watch = Watch.NOTHING

    override val scans: Boolean = false

    private var afk = false

    private val seen = arrayOfNulls<Activity>(RANKED.size)
    private val seenAt = LongArray(RANKED.size)

    val current: Activity?
        get() {
            if (afk) return Activity.Afk
            val now = clock.wallMillis()
            for (i in seen.indices) if (seen[i] != null && now - seenAt[i] < ENDS_AFTER_MILLIS) return seen[i]
            return null
        }

    private fun saw(activity: Activity) {
        val rank = RANKED.indexOf(activity::class)
        seen[rank] = activity
        seenAt[rank] = clock.wallMillis()
    }

    /** @keep The server opens the menu again every second to count down in its title, as `AFK Rewards · 14:59`, and a closed menu has no title. */
    override fun container(title: String?) {
        afk = title?.startsWith(AFK_TITLE) == true
    }

    override fun chat(text: String) {
        if (text.replace(CODES, "").startsWith(OWN_EYE)) saw(Activity.Dragon)
    }

    override fun hit(entity: String) {
        if (entity == DRAGON) saw(Activity.Dragon)
    }

    override fun kill(name: String) {
        if (Activity.Zealots.isZealot(name)) saw(Activity.Zealots)
    }

    override fun worldChanged() {
        afk = false
        seen.fill(null)
    }

    private companion object {
        const val AFK_TITLE = "AFK Rewards · "
        const val ENDS_AFTER_MILLIS = 60_000L
        const val DRAGON = "minecraft:ender_dragon"

        /** @keep The server writes the player's own eye as `» You placed a Summoning Eye! (1/8)`, and another player's with their name. */
        const val OWN_EYE = "» You placed a"

        /** @keep Highest first. AFK outranks them all and is left out, since it ends when its menu closes rather than on a clock. */
        val RANKED = listOf(Activity.Dragon::class, Activity.Zealots::class)
    }
}
