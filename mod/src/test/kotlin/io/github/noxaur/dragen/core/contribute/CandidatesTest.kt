package io.github.noxaur.dragen.core.contribute

import io.github.noxaur.dragen.core.backend.Candidate
import io.github.noxaur.dragen.core.backend.toJson
import io.github.noxaur.dragen.core.catalog.Catalog
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.feature.contribute.reportgamedata.ReportGameData
import io.github.noxaur.dragen.core.feature.general.dragen.dragsimonly.DragSimOnly
import io.github.noxaur.dragen.core.game.Drop
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.ServerSpan
import io.github.noxaur.dragen.core.game.Sidebar
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.harness.chat
import io.github.noxaur.dragen.harness.fixtureEvents
import io.github.noxaur.dragen.harness.lines
import io.github.noxaur.dragen.harness.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CandidatesTest {
    private val fixtureDrops by lazy { fixtureEvents.filterIsInstance<SystemMessage>().filter { Drop.parse(it.text.plain) != null } }

    /** @keep Spans as the server colours a drop line in the rare-drop-alert fixture. */
    private fun dropLine(tier: String, item: String, after: String = "✯ 90%") = SystemMessage(
        text(
            ServerSpan("$tier DROP! ", 0xFFAA00, bold = true),
            ServerSpan("(", 0xAAAAAA),
            ServerSpan(item, 0xAA00AA),
            ServerSpan(") (", 0xAAAAAA),
            ServerSpan(after, 0x55FFFF),
            ServerSpan(")", 0xAAAAAA),
        ),
    )

    /** @keep A bracketed drop with no magic find, ending in what the test puts after the item. */
    private fun bracketed(item: String, after: String = ")", font: String? = null) = SystemMessage(
        text(ServerSpan("RARE DROP! ", 0xFFAA00, bold = true), ServerSpan("(", 0xAAAAAA), ServerSpan(item, 0xAA00AA, font = font), ServerSpan(after, 0xAAAAAA)),
    )

    /** @keep A bare drop as the zealot-tracker fixture colours it, with the runs the test puts after the item. */
    private fun bare(item: String, vararg after: ServerSpan) = SystemMessage(text(ServerSpan("EPIC DROP! ", 0xAA00AA, bold = true), ServerSpan(item, 0xFFAA00), *after))

    private class Run(
        catalog: () -> Catalog = Catalog::bundled,
        var dragSim: Boolean = true,
        var reached: Boolean? = null,
        report: Boolean = true,
        dragSimOnly: Boolean = true,
        var tab: Set<String> = emptySet(),
        worker: Executor = Executor(Runnable::run),
    ) {
        val config = DragenConfig()
        val reportGameData = ReportGameData(config).also { it.feature.enabled = report }
        private val only = DragSimOnly(config).also { it.feature.enabled = dragSimOnly }
        val game = Game(listOf(reportGameData.feature, only.feature), worker = worker, readCatalog = catalog, reached = { reached ?: dragSim }, connected = { dragSim })
        val candidates = Candidates(game, { tab }, reportGameData.feature.session { HashMap() }).also { reportGameData.candidates = it }
        var now = 0L

        fun tick() = game.tick(++now)

        fun hear(vararg lines: SystemMessage) {
            for (line in lines) game.post(++now, line)
            tick()
        }

        fun hold(name: String, data: String) {
            val item = Item("minecraft:player_head", 1, text(name), data = Json.parseToJsonElement(data) as JsonObject)
            ItemSightings(candidates::hold) { emptySet() }.see(item)
        }

        fun sent(): List<Candidate> = candidates.ready(candidates.batch.take())
    }

    private fun loaded() = Run().also { it.tick() }

    /** @keep The worker runs only what a test lets it, after the catalog it read first. */
    private fun onQueuedWorker(queued: MutableList<Runnable>) = Run(worker = Executor(queued::add)).also {
        queued.removeFirst().run()
        it.tick()
    }

    private val zealotHat = """{"item_data":{"item_id":"zealot_hat","rarity":"LEGENDARY","item_type":"HELMET","uuid":"x"}}"""

    private fun inventory(candidate: Candidate) = (candidate.toJson()["evidence"] as JsonObject)["inventory"]

    @Test
    fun `a drop the fixtures recorded is known, so nothing is proposed`() {
        val run = loaded()
        assertTrue(fixtureDrops.isNotEmpty())
        run.hear(*fixtureDrops.toTypedArray())
        assertEquals(emptyList(), run.sent())
    }

    @Test
    fun `an item the catalog lacks is proposed once a session, however often it drops`() {
        val run = loaded()
        run.hear(dropLine("RARE", "Zealot Hat"))
        run.hear(dropLine("RARE", "Zealot Hat", "✯ 120%"))
        val sent = run.sent()
        assertEquals(1, sent.size)
        assertEquals(
            """{"catalog":"items","key":"Zealot Hat","proposed":{"drops":["RARE"]},""" +
                """"evidence":{"source":"drop","line":{"text":"RARE DROP! (Zealot Hat) (✯ 90%)","spans":[{"text":"RARE DROP! ","color":"#FFAA00","bold":true},""" +
                """{"text":"(","color":"#AAAAAA"},{"text":"Zealot Hat","color":"#AA00AA"},{"text":") (","color":"#AAAAAA"},{"text":"✯ 90%","color":"#55FFFF"},""" +
                """{"text":")","color":"#AAAAAA"}]},"read":{"tier":"RARE","item":"Zealot Hat"}},"context":{}}""",
            sent.single().toJson().toString(),
        )
        run.hear(dropLine("RARE", "Zealot Hat"))
        assertFalse(run.candidates.batch.waiting, "once sent, the same proposal is not collected again this session")
    }

    @Test
    fun `a known item seen with a tier the catalog lacks proposes that tier`() {
        val run = loaded()
        run.hear(dropLine("RARE", "Golden Eye"))
        val sent = run.sent().single()
        assertEquals("Golden Eye", sent.proposal.key)
        assertEquals("""{"drops":["RARE"]}""", sent.proposal.fields.toString())
    }

    @Test
    fun `a pet is proposed under its catalog name, and the line keeps its level`() {
        val run = loaded()
        run.hear(SystemMessage(text(ServerSpan("RNGESUS DROP! ", 0xFF55FF, bold = true), ServerSpan("[Lvl 7] ", 0xAAAAAA), ServerSpan("Zealot Pet", 0xFFAA00))))
        val json = run.sent().single().toJson()
        assertEquals("Zealot Pet", (json["key"] as JsonPrimitive).content)
        assertEquals("""{"tier":"RNGESUS","item":"[Lvl 7] Zealot Pet"}""", (json["evidence"] as JsonObject)["read"].toString())
    }

    @Test
    fun `a name nobody told the redactor about is never sent, because only what the grammar read goes`() {
        val run = loaded()
        run.hear(dropLine("RARE", "Zealot Hat", "Steve's luck"))
        val json = run.sent().single().toJson()
        assertEquals(
            """{"catalog":"items","key":"Zealot Hat","proposed":{"drops":["RARE"]},""" +
                """"evidence":{"source":"drop","line":{"text":"RARE DROP! (Zealot Hat)","spans":[{"text":"RARE DROP! ","color":"#FFAA00","bold":true},""" +
                """{"text":"(","color":"#AAAAAA"},{"text":"Zealot Hat","color":"#AA00AA"},{"text":")","color":"#AAAAAA"}],"trimmed":true},""" +
                """"read":{"tier":"RARE","item":"Zealot Hat"}},"context":{}}""",
            json.toString(),
        )
    }

    @Test
    fun `a bracketed item with a suffix the mod does not know goes trimmed, without the suffix`() {
        val run = loaded()
        run.hear(bracketed("Zealot Hat", ") for Alice"))
        assertEquals(
            """{"catalog":"items","key":"Zealot Hat","proposed":{"drops":["RARE"]},""" +
                """"evidence":{"source":"drop","line":{"text":"RARE DROP! (Zealot Hat)","spans":[{"text":"RARE DROP! ","color":"#FFAA00","bold":true},""" +
                """{"text":"(","color":"#AAAAAA"},{"text":"Zealot Hat","color":"#AA00AA"},{"text":")","color":"#AAAAAA"}],"trimmed":true},""" +
                """"read":{"tier":"RARE","item":"Zealot Hat"}},"context":{}}""",
            run.sent().single().toJson().toString(),
        )
    }

    @Test
    fun `a bare item with text after it, in its own run or the item's, is not sent`() {
        val run = loaded()
        for (colour in listOf(0xFFFFFF, 0xFFAA00)) run.hear(bare("Golden Eye", ServerSpan(" for Alice", colour)))
        run.hear(SystemMessage(text("EPIC DROP! Zealot Hat for Alice")))
        assertEquals(emptyList(), run.sent())
    }

    @Test
    fun `a candidate over a bound the backend enforces is not queued, and the rest of the batch still goes`() {
        val run = loaded()
        val font = "minecraft:" + "a".repeat(200)
        run.hear(bracketed("Zealot Hat", font = font), bracketed("Odd Hat", font = "Not A Font"))
        run.hear(dropLine("RARE", "x".repeat(129)))
        run.hear(dropLine("RARE", "Plain Hat"))
        assertEquals(listOf("Plain Hat"), run.sent().map { it.proposal.key })
    }

    @Test
    fun `typed text after the item is trimmed, and a line whose item reads as typed or names a player is not sent`() {
        val run = Run(tab = setOf("Steve")).also { it.tick() }
        run.hear(dropLine("RARE", "Zealot Hat", "Ann: meet me at spawn"))
        val trimmed = run.sent().single().toJson().toString()
        assertFalse(listOf("Ann", "spawn").any(trimmed::contains), trimmed)

        run.hear(chat("RARE DROP! Ann: my secret"))
        run.hear(dropLine("RARE", "Steve Hat"))
        assertEquals(emptyList(), run.sent())
    }

    @Test
    fun `a line refused once is proposed when it is seen clean later`() {
        val run = Run(tab = setOf("Steve")).also { it.tick() }
        run.hear(dropLine("RARE", "Steve Hat"))
        assertEquals(emptyList(), run.sent())
        run.tab = emptySet()
        run.hear(dropLine("RARE", "Steve Hat"))
        assertEquals("Steve Hat", run.sent().single().proposal.key)
    }

    @Test
    fun `an area or place goes only when it is one the mod knows the server by`() {
        val run = loaded()
        run.game.post(1, TabList(lines("Area: The End")))
        run.game.post(2, Sidebar(text("DragSim"), lines("⏣ Steve's Island")))
        run.hear(dropLine("RARE", "Zealot Hat"))
        assertEquals("""{"area":"The End"}""", run.sent().single().toJson()["context"].toString())

        run.game.post(3, TabList(lines("Area: Steve's Realm")))
        run.game.post(4, Sidebar(text("DragSim"), lines("⏣ Void Sepulture")))
        run.hear(dropLine("RARE", "Ember Rod"))
        assertEquals("""{"place":"Void Sepulture"}""", run.sent().single().toJson()["context"].toString())

        run.game.post(5, TabList(lines("Area: Steve's Realm")))
        run.game.post(6, Sidebar(text("DragSim"), lines("⏣ The Catacombs (F7)")))
        run.hear(dropLine("RARE", "Bonzo Mask"))
        assertEquals("""{"place":"The Catacombs (F7)"}""", run.sent().single().toJson()["context"].toString())
    }

    @Test
    fun `the item the inventory showed under that name goes with it, when its fields have the server's shape`() {
        val run = loaded()
        run.hear(dropLine("RARE", "Zealot Hat"), dropLine("RARE", "Odd Hat"), dropLine("RARE", "Plain Hat"))
        run.hold("Zealot Hat", zealotHat)
        run.hold("Odd Hat", """{"item_data":{"item_id":"Steve's hat","rarity":"LEGENDARY"}}""")
        run.hold("Plain Hat", """{"item_data":{"item_id":"plain_hat","rarity":"legendary §c","item_type":"HELMET"}}""")
        val byKey = run.sent().associateBy { it.proposal.key }
        assertEquals("""{"id":"zealot_hat","rarity":"LEGENDARY","type":"HELMET"}""", inventory(byKey.getValue("Zealot Hat")).toString())
        assertNull(inventory(byKey.getValue("Odd Hat")))
        assertEquals("""{"id":"plain_hat","type":"HELMET"}""", inventory(byKey.getValue("Plain Hat")).toString())
    }

    @Test
    fun `an item held on another server, or before the player left, is not taken for a drop on dragsim co`() {
        val run = Run(dragSim = false, dragSimOnly = false).also { it.tick() }
        run.hold("Zealot Hat", zealotHat)
        run.dragSim = true
        run.hear(dropLine("RARE", "Zealot Hat"))
        assertNull(inventory(run.sent().single()))

        val left = loaded()
        left.hold("Zealot Hat", zealotHat)
        left.game.post(++left.now, LeftServer)
        left.hear(dropLine("RARE", "Zealot Hat"))
        assertNull(inventory(left.sent().single()))
    }

    @Test
    fun `nothing is proposed with the switch off, off dragsim co, or before the catalog is read`() {
        val off = Run(report = false).also { it.tick() }
        off.hear(dropLine("RARE", "Zealot Hat"))
        assertEquals(emptyList(), off.sent())

        for (dragSimOnly in listOf(true, false)) {
            val elsewhere = Run(dragSim = false, dragSimOnly = dragSimOnly).also { it.tick() }
            elsewhere.hear(dropLine("RARE", "Zealot Hat"))
            assertEquals(emptyList(), elsewhere.sent(), "Run Dragen only on dragsim.co: $dragSimOnly")
        }

        val loading = Run()
        loading.game.post(1, dropLine("RARE", "Zealot Hat"))
        loading.tick()
        assertTrue(loading.game.catalogLoaded)
        assertEquals(emptyList(), loading.sent(), "a line heard before the catalog was taken proposes nothing")

        val unreadable = Run(catalog = { error("unreadable") }).also { it.tick() }
        unreadable.hear(dropLine("RARE", "Zealot Hat"))
        assertEquals(emptyList(), unreadable.sent(), "an empty catalog that failed to load would propose every item")
    }

    @Test
    fun `the debug build's every-server switch never makes another server count as dragsim co`() {
        for (dragSimOnly in listOf(true, false)) {
            val elsewhere = Run(reached = false, dragSimOnly = dragSimOnly).also { it.tick() }
            assertTrue(elsewhere.game.active)
            elsewhere.hold("Zealot Hat", zealotHat)
            elsewhere.hear(dropLine("RARE", "Zealot Hat"))
            assertEquals(emptyList(), elsewhere.sent(), "Run Dragen only on dragsim.co: $dragSimOnly")
        }
    }

    @Test
    fun `the client thread only decides, and the line is redacted on the worker`() {
        val queued = ArrayList<Runnable>()
        val run = onQueuedWorker(queued)
        assertTrue(run.game.catalogLoaded)

        run.hear(dropLine("RARE", "Zealot Hat"))
        assertFalse(run.candidates.batch.waiting, "nothing reaches the batch until the worker redacted it")
        assertEquals(1, queued.size)
        queued.removeFirst().run()
        run.tick()
        assertEquals(1, run.sent().size)
    }

    @Test
    fun `many candidates finishing on the worker at once never fill a batch past what one request carries`() {
        val queued = ArrayList<Runnable>()
        val run = onQueuedWorker(queued)

        val items = (1..80).map { "Item $it" }
        run.hear(*items.map { dropLine("RARE", it) }.toTypedArray())
        queued.forEach(Runnable::run)
        queued.clear()
        run.tick()
        val first = run.sent()
        assertEquals(Batch.MAX_BATCH, first.size)
        run.candidates.batch.finished(first)

        run.hear(*items.map { dropLine("RARE", it) }.toTypedArray())
        queued.forEach(Runnable::run)
        run.tick()
        assertEquals((items - first.map { it.proposal.key }.toSet()).toSet(), run.sent().map { it.proposal.key }.toSet())
    }

    @Test
    fun `a batch takes no more than one request carries, whoever adds to it`() {
        val batch = Batch<Int> { it }
        repeat(Batch.MAX_BATCH + 10) { batch.add(it) }
        assertEquals(Batch.MAX_BATCH, batch.take().size)
    }
}
