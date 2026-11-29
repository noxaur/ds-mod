package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.feed.Area
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.feed.SeenBossBar
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.api.world.BlockArea
import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.debug.capture.JournalReplay
import io.github.noxaur.dragen.debug.capture.journalLines
import kotlin.io.path.createTempFile
import kotlin.io.path.writeLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** @keep A second area, for the API's own tests only, so routing, containment and per-area watches are proved before a real one exists. */
private class Probe(override val name: String, var watching: Watch, private val throws: Boolean = false) : Area {
    val heard = ArrayList<String>()
    var handed: List<SeenEntity>? = null

    override val wanted: Watch get() = watching

    private fun hear(what: String) {
        if (throws) error("$name fails on $what")
        heard += what
    }

    override fun block(x: Int, y: Int, z: Int, state: String) = hear("block $x $state")

    override fun chat(text: String) = hear("chat $text")

    override fun self(name: String) = hear("self $name")

    override fun tabList(rows: List<String>) = hear("tab")

    override fun sidebar(lines: List<String>) = hear("sidebar")

    override fun bossBars(bars: List<SeenBossBar>) = hear("bars")

    override fun entities(seen: List<SeenEntity>) {
        handed = seen
        hear("entities " + seen.joinToString { it.type })
    }

    override fun tick() = hear("tick")

    override fun forget(area: BlockArea) = hear("forget")

    override fun worldChanged() = hear("world")
}

class GameFeedTest {
    private fun watch(entities: Set<String> = emptySet(), blocks: Set<String> = emptySet(), areas: List<BlockArea> = emptyList()) = Watch(blocks, areas, entities)

    private fun seen(type: String) = SeenEntity(1, type, Vec3.ZERO, 0.0, 0.0, "", emptyList())

    @Test
    fun `each area is handed only the entities and blocks its own watch asked for`() {
        val zombies = Probe("zombies", watch(setOf("minecraft:zombie"), setOf("minecraft:stone")))
        val dragon = Probe("dragon", watch(setOf("minecraft:ender_dragon"), areas = listOf(BlockArea(0, 0, 0, 10, 10, 10))))
        val feed = GameFeed(listOf(zombies, dragon), Counts())
        feed.wanted
        feed.entities(listOf(seen("minecraft:zombie"), seen("minecraft:ender_dragon")))
        feed.block(1, 1, 1, "minecraft:stone")
        feed.block(50, 1, 1, "minecraft:stone")
        feed.block(5, 5, 5, "minecraft:end_portal_frame[eye=true]")
        feed.block(50, 1, 1, "minecraft:dirt")
        assertEquals(listOf("entities minecraft:zombie", "block 1 minecraft:stone", "block 50 minecraft:stone"), zombies.heard)
        assertEquals(listOf("entities minecraft:ender_dragon", "block 1 minecraft:stone", "block 5 minecraft:end_portal_frame[eye=true]"), dragon.heard)

        val alone = Probe("dragon", watch(setOf("minecraft:ender_dragon")))
        val one = GameFeed(listOf(alone), Counts())
        one.wanted
        val list = listOf(seen("minecraft:ender_dragon"))
        one.entities(list)
        assertSame(list, alone.handed, "With one area the feed hands on what it was handed, unfiltered and uncopied")
    }

    @Test
    fun `an area that throws is counted, and the areas after it still hear`() {
        val counts = Counts()
        val broken = Probe("broken", Watch.NOTHING, throws = true)
        val after = Probe("after", Watch.NOTHING)
        val feed = GameFeed(listOf(broken, after), counts)
        feed.chat("hello")
        feed.tick()
        assertEquals(listOf("chat hello", "tick"), after.heard)
        assertEquals(2, counts.of(Unread.AreaFailed))
    }

    @Test
    fun `each area's watch is recorded by its name, so a replay follows one stopping under another's overlap`() {
        val both = watch(setOf("minecraft:ender_dragon"))
        val first = Probe("first", both)
        val second = Probe("second", watch(setOf("minecraft:ender_dragon")))
        val feed = GameFeed(listOf(first, second), Counts())
        var wall = 0L
        val feeds = Feeds(feed, ClockFeed(GameClock { wall })) { wall }
        val lines = ArrayList<String>()
        var tick = 0
        feeds.journal = journalLines(lines) { tick }
        fun tick() {
            feeds.clockTick(tick.toLong())
            feeds.wanted
            feeds.tick()
            tick++
        }
        tick()
        second.watching = Watch.NOTHING
        tick()
        second.watching = watch(setOf("minecraft:ender_dragon"))
        tick()
        val watches = lines.filter { "\"feed.watch\"" in it }
        assertEquals(3, watches.size, lines.joinToString("\n"))
        assertTrue("\"second\"" !in watches[1] && "\"first\"" in watches[1], watches[1])

        val journal = createTempFile("watches", ".jsonl").also { it.writeLines(lines) }
        fun replay(follow: Boolean) {
            val again = listOf(Probe("first", Watch.NOTHING), Probe("second", Watch.NOTHING))
            val replayed = GameFeed(again, Counts())
            JournalReplay(replayed, ClockFeed(GameClock { 0 }), {}, onWatch = { wanted ->
                for (probe in again) if (follow || wanted.containsKey(probe.name)) probe.watching = wanted[probe.name] ?: Watch.NOTHING
            }).play(journal)
        }
        replay(follow = true)
        val kept = assertFailsWith<IllegalStateException> { replay(follow = false) }
        assertTrue("second" in kept.message.orEmpty(), kept.message)
    }
}
