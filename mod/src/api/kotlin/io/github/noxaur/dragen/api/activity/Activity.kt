package io.github.noxaur.dragen.api.activity

import io.github.noxaur.dragen.api.GameClock
import io.github.noxaur.dragen.api.dragon.CODES
import io.github.noxaur.dragen.api.feed.Area
import io.github.noxaur.dragen.api.feed.Watch

private val ROMAN = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")

/** @keep What the player is doing, one at a time, told by what they do rather than where they stand. */
public sealed interface Activity {
    /** @keep The server's `/afk` rewards menu is open. */
    public data object Afk : Activity

    /** @keep The player takes part in a dragon fight, by placing an eye or hitting the dragon. The fight itself is `api.dragon`. */
    public data object Dragon : Activity

    /** @keep The player is on a slayer quest. Its boss, such as `Revenant Horror`, is null when the quest's mob kind is not in the catalog, and its tier until the boss spawns. */
    public data class Slayer(val boss: String?, val tier: Int?) : Activity {
        /** @keep The boss as the server names it, with its tier once known, as `Revenant Horror IV`. */
        public val name: String? get() = boss?.let { if (tier == null) it else "$it ${ROMAN[tier - 1]}" }
    }

    /** @keep The player kills zealots. A Zealot Bruiser is not a zealot here. */
    public data object Zealots : Activity {
        /** @keep The server names a zealot `[Lv55] Zealot 0/13000`. */
        public fun isZealot(name: String): Boolean = "Zealot" in name && "Bruiser" !in name
    }
}

/** @keep Each activity but AFK keeps the time of its latest evidence, and the current one is the highest ranked whose evidence is under a minute old, so a lower one still live takes over again when a higher one ends. */
internal class Activities(private val clock: GameClock, private val bosses: (mobs: String) -> String?) : Area {
    override val name: String = "activity"

    override val wanted: Watch = Watch.NOTHING

    override val scans: Boolean = false

    private var afk = false

    private val seen = arrayOfNulls<Activity>(RANKED.size)
    private val seenAt = LongArray(RANKED.size)

    private var questRunning = false
    private var spawningAt: Long? = null

    val current: Activity?
        get() {
            if (afk) return Activity.Afk
            val now = clock.wallMillis()
            for (i in seen.indices) if (seen[i] != null && (now - seenAt[i] < ENDS_AFTER_MILLIS || i == SLAYER && questRunning)) return seen[i]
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

    /** @keep The server indents a quest's lines, which a player's chat line never is, and tells only the quest's owner that its boss spawns or is slain. */
    override fun chat(text: String) {
        val line = text.replace(CODES, "")
        val slayer = seen[SLAYER] as Activity.Slayer?
        when {
            line.startsWith(OWN_EYE) -> saw(Activity.Dragon)
            line == QUEST_STARTED -> quest(Activity.Slayer(null, null), running = true)
            line == SPAWNING -> {
                quest(slayer ?: Activity.Slayer(null, null), running = true)
                spawningAt = clock.wallMillis()
            }
            line == SLAIN || line == COMPLETE || line == FAILED -> quest(slayer ?: Activity.Slayer(null, null), running = false)
            else -> QUEST.matchEntire(line)?.let { quest(Activity.Slayer(bosses(it.groupValues[1]), null), running = true) }
        }
    }

    /** @keep The server names neither the boss's owner nor its tier in chat, so the first slayer boss in view within OWN_MILLIS of the player's spawn line is theirs, as in `slayer-boss`, where it came 1.5 s after. */
    override val slayerBosses: Boolean get() = spawningAt.let { it != null && clock.wallMillis() - it <= OWN_MILLIS }

    override fun slayerBoss(name: String) {
        if (!slayerBosses) return
        val named = BOSS.find(name.replace(CODES, "")) ?: return
        val boss = named.groupValues[1]
        val tier = ROMAN.indexOf(named.groupValues[2]) + 1
        val slayer = seen[SLAYER] as Activity.Slayer? ?: return
        if (tier == 0 || slayer.boss != null && slayer.boss != boss) return
        spawningAt = null
        saw(Activity.Slayer(boss, tier))
    }

    private fun quest(slayer: Activity.Slayer, running: Boolean) {
        saw(slayer)
        questRunning = running
        spawningAt = null
    }

    override fun hit(entity: String) {
        if (entity == DRAGON) saw(Activity.Dragon)
    }

    override fun kill(name: String) {
        if (Activity.Zealots.isZealot(name)) saw(Activity.Zealots)
    }

    override fun worldChanged() {
        afk = false
        questRunning = false
        spawningAt = null
        seen.fill(null)
    }

    private companion object {
        const val AFK_TITLE = "AFK Rewards · "
        const val QUEST_STARTED = "  SLAYER QUEST STARTED!"
        const val COMPLETE = "  SLAYER QUEST COMPLETE!"
        const val FAILED = "  SLAYER QUEST FAILED"
        const val SPAWNING = "☠ SLAYER BOSS SPAWNING!"
        const val SLAIN = "☠ NICE! SLAYER BOSS SLAIN!"
        val QUEST = Regex("""   » Slay [\d,]+ Combat XP worth of (.+)\.""")
        val BOSS = Regex("""^☠ (.+) ([IVX]+) \S+/\S+❤""")
        const val OWN_MILLIS = 5_000L
        const val ENDS_AFTER_MILLIS = 60_000L
        const val DRAGON = "minecraft:ender_dragon"

        /** @keep The server writes the player's own eye as `» You placed a Summoning Eye! (1/8)`, and another player's with their name. */
        const val OWN_EYE = "» You placed a"

        /** @keep Highest first. AFK outranks them all and is left out, since it ends when its menu closes rather than on a clock. */
        val RANKED = listOf(Activity.Dragon::class, Activity.Slayer::class, Activity.Zealots::class)
        val SLAYER = RANKED.indexOf(Activity.Slayer::class)
    }
}
