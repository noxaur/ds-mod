package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonBoss
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.debug.capture.JournalReplay

class DragonRig {
    var wall = 0L
    val system = GameSystem { wall }
    val api: DragonBoss get() = system.api.boss.dragon
    val feed: GameFeed get() = system.feed

    fun tick(gameTime: Long) {
        system.clock.tick(gameTime)
        feed.tick()
    }

    fun time(gameTime: Long, at: Long) {
        wall = at
        system.clock.time(gameTime)
    }

    fun replay(onWatch: (Map<String, Watch>) -> Unit = {}, onTick: (tick: Long) -> Unit = {}) = JournalReplay(system, { wall = it }, onWatch, onTick)
}
