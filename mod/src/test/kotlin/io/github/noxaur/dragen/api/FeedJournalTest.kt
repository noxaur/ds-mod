package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonFight
import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.debug.capture.JournalReplay
import io.github.noxaur.dragen.debug.capture.cutJournal
import io.github.noxaur.dragen.debug.capture.journalLines
import java.nio.file.Path
import kotlin.io.path.createTempFile
import kotlin.io.path.readText
import kotlin.io.path.writeLines
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeedJournalTest {
    /** @keep A reader that says what it sees each tick: the phase, the dragons by identity and the dragons it heard spawn. */
    private class Reader(private val rig: DragonRig) {
        private var fight: DragonFight? = null
        private var spawns: AutoCloseable? = null
        val heard = ArrayList<String>()

        val open get() = fight != null

        fun open() {
            fight = rig.api.watch()
            spawns = rig.api.events.onSpawned { heard += "${it.tick.whole}: spawned ${it.dragon.id}" }
        }

        fun close() {
            fight?.close()
            spawns?.close()
            fight = null
            spawns = null
        }

        fun follow(watch: Watch?) = if (watch == null) close() else if (!open) open() else Unit

        fun state(tick: Long): String {
            val phase = fight?.phase?.orNull()
            val dragons = (phase as? DragonPhase.Fighting)?.dragons?.joinToString { it.id.toString() }
            return "$tick at ${rig.system.api.clock.tick.whole}: ${phase?.javaClass?.simpleName ?: "Unknown"} $dragons, tps ${rig.system.api.clock.tps.orNull()}"
        }
    }

    /** @keep Feeds the API as the edge does, through a journal, so the test can replay what was written. */
    private class Recorded(before: (Feeds) -> Unit = {}) {
        val rig = DragonRig()
        val reader = Reader(rig)
        val feeds = Feeds(rig.system) { rig.wall }
        val lines = ArrayList<String>()
        var tick = 0
        val seen = ArrayList<String>()

        init {
            before(feeds)
            feeds.journal = journalLines(lines) { tick }
        }

        fun tick(gameTime: Long, at: Long, visible: List<SeenEntity> = emptyList()) {
            rig.wall = at
            feeds.clockTick(gameTime)
            val watch = feeds.wanted
            if (watch.entities.isNotEmpty()) feeds.entities(visible.filter { it.type in watch.entities })
            feeds.tick()
            seen += reader.state(tick.toLong())
            tick++
        }

        fun file(): Path = createTempFile("journal", ".jsonl").also { it.writeLines(lines) }
    }

    private val dragon = SeenEntity(9, "minecraft:ender_dragon", Vec3(0.0, 60.0, 0.0), 0.0, 0.0, "Strong Dragon", emptyList())

    private fun replay(file: Path, follow: Boolean = true): Pair<List<String>, Reader> {
        val rig = DragonRig()
        val reader = Reader(rig)
        if (!follow) reader.open()
        val seen = ArrayList<String>()
        rig.replay(onTick = { tick -> seen += reader.state(tick) }, onWatch = { if (follow) reader.follow(it["dragon"]) }).play(file)
        return seen to reader
    }

    @Test
    fun `quiet ticks, time packets and a world change replay as they were fed`() {
        val recorded = Recorded()
        recorded.reader.open()
        val feeds = recorded.feeds
        for (second in 0..2) {
            recorded.rig.wall = second * 1000L
            feeds.time(second * 20L)
        }
        feeds.tabList(listOf("Area: The End", "Eyes Placed: 3/8"))
        recorded.tick(40, 2000)
        recorded.tick(41, 2050)
        recorded.tick(42, 2100)
        feeds.worldChanged()
        feeds.clear()
        recorded.tick(7, 2150)

        assertTrue(recorded.seen[0].endsWith("tps 20.0"), recorded.seen[0])
        assertTrue(recorded.seen[3].endsWith("tps null"), recorded.seen[3])
        assertEquals(recorded.seen, replay(recorded.file()).first)
    }

    @Test
    fun `a watch that closes and reopens forgets the dragon in replay as it did live`() {
        val recorded = Recorded()
        val reader = recorded.reader
        reader.open()
        recorded.feeds.chat("☠ The Strong Dragon has spawned!")
        for (tick in 1..3) recorded.tick(tick.toLong(), tick * 50L, listOf(dragon))
        reader.close()
        recorded.tick(4, 200, listOf(dragon))
        reader.open()
        for (tick in 5..6) recorded.tick(tick.toLong(), tick * 50L, listOf(dragon))

        assertEquals(listOf("1: spawned #0", "5: spawned #1"), reader.heard, "Live, the dragon seen again after the watch reopened is a new one")
        val (seen, replayed) = replay(recorded.file())
        assertEquals(recorded.seen, seen)
        assertEquals(reader.heard, replayed.heard)
        val kept = assertFailsWith<IllegalStateException> { replay(recorded.file(), follow = false) }
        assertTrue("stopped watching" in kept.message.orEmpty(), kept.message)
    }

    @Test
    fun `a capture started mid-session says what the API read is missing until the world changes`() {
        val recorded = Recorded { it.clockTick(1) }
        recorded.reader.open()
        recorded.tick(2, 0)
        recorded.feeds.worldChanged()
        recorded.feeds.clear()
        recorded.tick(3, 50)
        val rig = DragonRig()
        val missing = ArrayList<Boolean>()
        lateinit var replay: JournalReplay
        replay = rig.replay(onTick = { missing += replay.missing })
        replay.play(recorded.file())
        assertEquals(listOf(true, false), missing)

        val fresh = Recorded()
        fresh.tick(1, 0)
        assertTrue("\"fedBefore\":false" in fresh.lines.first(), fresh.lines.first())
    }

    @Test
    fun `a file with no journal marker fails the replay rather than replaying nothing`() {
        val legacy = createTempFile("legacy", ".jsonl").also { it.writeText("""{"t":0,"tick":0,"type":"system","data":{}}""" + "\n") }
        for (file in listOf(createTempFile("empty", ".jsonl"), legacy)) {
            val failed = assertFailsWith<IllegalStateException> { DragonRig().replay().play(file) }
            assertTrue("no feed journal" in failed.message.orEmpty(), "${file.readText()}: ${failed.message}")
        }
        assertFalse(Recorded().lines.isEmpty())
    }

    @Test
    fun `a journal attached again says the feeds were handed what the first one held`() {
        val rig = DragonRig()
        val feeds = Feeds(rig.system) { rig.wall }
        val first = ArrayList<String>()
        feeds.journal = journalLines(first) { 0 }
        feeds.chat("held by the first journal only")
        feeds.journal = null
        val second = ArrayList<String>()
        feeds.journal = journalLines(second) { 0 }
        assertTrue("\"fedBefore\":true" in second.first(), second.first())
    }

    @Test
    fun `a cut at a warp replays what the world showed after it, and the API's own ids restart with the journal`() {
        val recorded = Recorded()
        recorded.reader.open()
        recorded.feeds.chat("☠ The Strong Dragon has spawned!")
        recorded.tick(1, 50, listOf(dragon))
        recorded.rig.wall = 1000
        recorded.feeds.worldChanged()
        recorded.feeds.clear()
        recorded.feeds.chat("☠ The Strong Dragon has spawned!")
        recorded.tick(2, 1050, listOf(SeenEntity(10, "minecraft:ender_dragon", Vec3(0.0, 60.0, 0.0), 0.0, 0.0, "Strong Dragon", emptyList())))
        recorded.tick(3, 1100)
        assertEquals(listOf("1: spawned #0", "2: spawned #1"), recorded.reader.heard, "Live, ids run on across the warp")

        val fixture = createTempFile("warp", ".jsonl")
        cutJournal(recorded.file(), fixture, 1.0..10.0)
        val rig = DragonRig()
        val reader = Reader(rig)
        lateinit var replay: JournalReplay
        val missing = ArrayList<Boolean>()
        replay = rig.replay(onWatch = { reader.follow(it["dragon"]) }, onTick = { missing += replay.missing })
        replay.play(fixture)
        assertEquals(listOf("2: spawned #0"), reader.heard, "The cut holds what the world showed since the warp, and its ids restart")
        assertEquals(listOf(false, false), missing, "Nothing the API read from the world is missing")
    }
}
