package io.github.noxaur.dragen.debug.capture

import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.core.capture.Observation

fun Observation.handTo(feeds: Feeds) = when (this) {
    is Observation.Time -> feeds.time(gameTime)
    is Observation.ClockTick -> feeds.clockTick(gameTime)
    Observation.Clear -> feeds.clear()
    is Observation.Block -> feeds.block(x, y, z, state)
    is Observation.Chat -> feeds.chat(text)
    is Observation.Self -> feeds.self(name)
    is Observation.TabList -> feeds.tabList(rows)
    is Observation.Sidebar -> feeds.sidebar(lines)
    is Observation.Container -> feeds.container(title)
    is Observation.Hit -> feeds.hit(entity)
    is Observation.Kill -> feeds.kill(name)
    is Observation.SlayerBoss -> feeds.slayerBoss(name)
    is Observation.BossBars -> feeds.bossBars(bars)
    is Observation.Entities -> feeds.entities(seen)
    Observation.Tick -> feeds.tick()
    is Observation.Forget -> feeds.forget(area)
    Observation.World -> feeds.worldChanged()
}
