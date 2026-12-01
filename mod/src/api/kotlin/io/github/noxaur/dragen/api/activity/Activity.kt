package io.github.noxaur.dragen.api.activity

import io.github.noxaur.dragen.api.feed.Area
import io.github.noxaur.dragen.api.feed.Watch

/** @keep What the player is doing, one at a time, told by what they do rather than where they stand. */
public sealed interface Activity {
    /** @keep The server's `/afk` rewards menu is open. */
    public data object Afk : Activity
}

internal class Activities : Area {
    override val name: String = "activity"

    override val wanted: Watch = Watch.NOTHING

    override val scans: Boolean = false

    private var afk = false

    val current: Activity? get() = if (afk) Activity.Afk else null

    /** @keep The server opens the menu again every second to count down in its title, as `AFK Rewards · 14:59`, and a closed menu has no title. */
    override fun container(title: String?) {
        afk = title?.startsWith(AFK_TITLE) == true
    }

    override fun worldChanged() {
        afk = false
    }

    private companion object {
        const val AFK_TITLE = "AFK Rewards · "
    }
}
