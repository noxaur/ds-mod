package io.github.noxaur.dragen.core.capture

import io.github.noxaur.dragen.api.ClockFeed
import io.github.noxaur.dragen.api.GameSystem
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.feed.SeenBossBar
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.api.world.BlockArea
import io.github.noxaur.dragen.core.game.Boss

/** @keep The client thread only keeps what was handed, which the edge never changes after the call, and the writer's thread encodes it. */
class Feeds(private val feed: GameFeed, private val clock: ClockFeed, private val wall: () -> Long) {
    constructor(system: GameSystem, wall: () -> Long) : this(system.feed, system.clock, wall)

    companion object {
        /** @keep The API reads which slayer boss the player's quest spawned from the name over it, and only while that boss is due. */
        val ENTITIES = listOf(Boss.SLAYERS)
    }

    private var journaled: Map<String, Watch>? = null
    private var handed = false

    var journal: Journal? = null
        set(value) {
            field = value
            journaled = null
            value?.record(wall(), JournalRecord.Opened(JournalRecord.FORMAT, handed))
            if (value != null) wanted
        }

    private inline fun record(make: () -> Observation) {
        handed = true
        val journal = journal ?: return
        journal.record(wall(), make())
    }

    val wanted: Watch
        get() {
            val watch = feed.wanted
            val by = feed.wantedBy
            val journal = journal
            if (by !== journaled && journal != null) {
                journaled = by
                journal.record(wall(), JournalRecord.watched(by))
            }
            return watch
        }

    fun time(gameTime: Long) {
        record { Observation.Time(gameTime) }
        clock.time(gameTime)
    }

    fun clockTick(gameTime: Long) {
        record { Observation.ClockTick(gameTime) }
        clock.tick(gameTime)
    }

    fun clear() {
        record { Observation.Clear }
        clock.clear()
    }

    fun block(x: Int, y: Int, z: Int, state: String) {
        record { Observation.Block(x, y, z, state) }
        feed.block(x, y, z, state)
    }

    fun chat(text: String) {
        record { Observation.Chat(text) }
        feed.chat(text)
    }

    fun self(name: String) {
        record { Observation.Self(name) }
        feed.self(name)
    }

    fun tabList(rows: List<String>) {
        record { Observation.TabList(rows) }
        feed.tabList(rows)
    }

    fun sidebar(lines: List<String>) {
        record { Observation.Sidebar(lines) }
        feed.sidebar(lines)
    }

    fun container(title: String?) {
        record { Observation.Container(title) }
        feed.container(title)
    }

    fun hit(entity: String) {
        record { Observation.Hit(entity) }
        feed.hit(entity)
    }

    fun kill(name: String) {
        record { Observation.Kill(name) }
        feed.kill(name)
    }

    fun slayerBoss(name: String) {
        record { Observation.SlayerBoss(name) }
        feed.slayerBoss(name)
    }

    fun bossBars(bars: List<SeenBossBar>) {
        record { Observation.BossBars(bars) }
        feed.bossBars(bars)
    }

    fun entities(seen: List<SeenEntity>) {
        record { Observation.Entities(seen) }
        feed.entities(seen)
    }

    fun tick() {
        record { Observation.Tick }
        feed.tick()
    }

    fun forget(area: BlockArea) {
        record { Observation.Forget(area) }
        feed.forget(area)
    }

    fun worldChanged() {
        record { Observation.World }
        feed.worldChanged()
    }
}
