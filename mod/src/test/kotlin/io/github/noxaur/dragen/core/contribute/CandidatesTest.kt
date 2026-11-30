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

    private class Run(
        catalog: () -> Catalog = Catalog::bundled,
        dragSim: Boolean = true,
        report: Boolean = true,
        dragSimOnly: Boolean = true,
        tab: Set<String> = emptySet(),
        worker: Executor = Executor(Runnable::run),
    ) {
        val config = DragenConfig()
        val reportGameData = ReportGameData(config).also { it.feature.enabled = report }
        private val only = DragSimOnly(config).also { it.feature.enabled = dragSimOnly }
        val game = Game(listOf(reportGameData.feature, only.feature), worker = worker, readCatalog = catalog, connected = { dragSim })
        val candidates = Candidates(game) { tab }.also { reportGameData.candidates = it }
        var now = 0L

        fun tick() = game.tick(++now)

        fun hear(vararg lines: SystemMessage) {
            for (line in lines) game.post(++now, line)
            tick()
        }

        fun sent(): List<Candidate> = candidates.ready(candidates.batch.take())
    }

    private fun loaded() = Run().also { it.tick() }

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
            """{"catalog":"items","key":"Zealot Hat","proposed":{"drops":["RARE"]},"reason":"This item is not in catalog/items.json.",""" +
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
        assertEquals("catalog/items.json has this item without the drop tier RARE.", sent.proposal.reason)
    }

    @Test
    fun `a pet is proposed under its catalog name, and the line keeps its level`() {
        val run = loaded()
        run.hear(dropLine("RARE", "[Lvl 1] Enderman"))
        val json = run.sent().single().toJson()
        assertEquals("Enderman", (json["key"] as JsonPrimitive).content)
        assertEquals("""{"tier":"RARE","item":"[Lvl 1] Enderman"}""", (json["evidence"] as JsonObject)["read"].toString())
    }

    @Test
    fun `the area, the place and the item the inventory showed under that name go with it`() {
        val run = loaded()
        run.game.post(1, TabList(lines("Area: The End")))
        run.game.post(2, Sidebar(text("DragSim"), lines("⏣ Dragon's Nest")))
        run.hear(dropLine("RARE", "Zealot Hat"))
        val data = Json.parseToJsonElement("""{"item_data":{"item_id":"zealot_hat","rarity":"LEGENDARY","item_type":"HELMET","uuid":"x"}}""") as JsonObject
        ItemSightings(run.candidates::hold) { emptySet() }.see(Item("minecraft:player_head", 1, text("Zealot Hat"), data = data))
        val json = run.sent().single().toJson()
        assertEquals("""{"area":"The End","place":"Dragon's Nest"}""", json["context"].toString())
        assertEquals("""{"id":"zealot_hat","rarity":"LEGENDARY","type":"HELMET"}""", (json["evidence"] as JsonObject)["inventory"].toString())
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
    fun `a player's name in the line is an alias in what is sent`() {
        val run = Run(tab = setOf("Steve")).also { it.tick() }
        run.hear(dropLine("RARE", "Zealot Hat", "Steve's luck"))
        val line = run.sent().single().line
        assertEquals("RARE DROP! (Zealot Hat) (Player1's luck)", line.plain)
        assertEquals(6, line.spans.size, "the styling is kept")
    }

    @Test
    fun `a line with typed text, or one whose item the redactor would change, is not sent`() {
        val run = Run(tab = setOf("Steve")).also { it.tick() }
        run.hear(dropLine("RARE", "Zealot Hat", "Ann: meet me at spawn"))
        run.hear(chat("RARE DROP! Ann: my secret"))
        run.hear(dropLine("RARE", "Steve Hat"))
        assertEquals(emptyList(), run.sent())
    }

    @Test
    fun `the client thread only decides, and the line is redacted on the worker`() {
        val queued = ArrayList<Runnable>()
        val run = Run(worker = Executor(queued::add))
        queued.removeFirst().run()
        run.tick()
        assertTrue(run.game.catalogLoaded)

        run.hear(dropLine("RARE", "Zealot Hat"))
        assertFalse(run.candidates.batch.waiting, "nothing reaches the batch until the worker redacted it")
        assertEquals(1, queued.size)
        queued.removeFirst().run()
        run.tick()
        assertEquals(1, run.sent().size)
    }
}
