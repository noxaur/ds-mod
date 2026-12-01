package io.github.noxaur.dragen.core.feature.menus.quieterafk

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.ContainerOpened

class QuieterAfk(config: DragenConfig) : HasFeature {
    override val feature = Feature(
        config, "quieter-afk", Area.ANYWHERE, Store.INVENTORY, "Dim the screen and mute audio inside the /afk menu.", activity = Activity.Afk::class,
    )

    private var menu = NONE
    private var mouseX = Int.MIN_VALUE
    private var mouseY = Int.MIN_VALUE
    private var litUntil = Long.MIN_VALUE

    init {
        // @keep The server opens the menu again every second to count down, under the same window id, so only a new id is a new visit.
        feature.on<ContainerOpened> { opened, _ ->
            if (opened.id == menu) return@on
            menu = opened.id
            mouseX = Int.MIN_VALUE
        }
        feature.whenStopped { menu = NONE }
    }

    val quiet: Boolean get() = feature.runs

    fun lit(now: Long, x: Int, y: Int): Boolean {
        if (x != mouseX || y != mouseY) {
            mouseX = x
            mouseY = y
            litUntil = now + LIT_MILLIS
        }
        return now < litUntil
    }

    companion object {
        const val LIT_MILLIS = 30_000L
        private const val NONE = -1
    }
}
