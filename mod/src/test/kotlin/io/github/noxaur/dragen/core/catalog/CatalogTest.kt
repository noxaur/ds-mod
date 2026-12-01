package io.github.noxaur.dragen.core.catalog

import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.harness.fixtureEvents
import io.github.noxaur.dragen.harness.fixtures as harnessFixtures
import io.github.noxaur.dragen.core.game.Drop
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.SlotChanged
import io.github.noxaur.dragen.core.game.SystemMessage
import kotlinx.serialization.SerializationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CatalogTest {
    private class Evidence(val drops: Set<Drop>, val items: List<Item>)

    private val fixtures: Evidence by lazy {
        val events = fixtureEvents
        Evidence(
            events.filterIsInstance<SystemMessage>().mapNotNull { Drop.parse(it.text.plain) }.toSet(),
            events.filterIsInstance<SlotChanged>().mapNotNull { it.item },
        )
    }

    private fun unlisted(catalog: Catalog, seen: Evidence): List<String> =
        seen.drops.map { it.catalogName }.filterNot(catalog::knows).distinct().sorted().map { "$it: a fixture's drop line names it, but the catalog lacks it" }

    private fun disagreements(catalog: Catalog, seen: Evidence): List<String> = catalog.items.flatMap { (name, entry) ->
        val held = seen.items.filter { it.name?.plain == name }
        val tiers = seen.drops.filter { it.catalogName == name }.map { it.tier }.toSet()
        val agrees = { field: String, value: String?, read: (Item) -> String? ->
            val shown = held.mapNotNull(read).toSet()
            if (value != null && shown.isNotEmpty() && value !in shown) listOf("$name.$field: $value, where the fixtures show $shown") else emptyList()
        }
        listOfNotNull("$name.drops: ${entry.drops}, where the fixtures' drop lines also show ${tiers - entry.drops.toSet()}".takeIf { !entry.drops.containsAll(tiers) }) +
            agrees("id", entry.id) { it.string("item_data", "item_id") } + agrees("rarity", entry.rarity) { it.rarity } +
            agrees("type", entry.type) { it.string("item_data", "item_type") }
    }

    private fun only(name: String, item: CatalogItem) = Catalog(mapOf(name to item))

    private fun items(text: String) = Catalog.read(mapOf("items.json" to text)::get)

    private fun gameReading(text: String) = Game(emptyList(), worker = Runnable::run, readCatalog = { items(text) }).also { it.tick(0) }

    @Test
    fun the_bundled_catalog_knows_every_item_the_fixtures_drop_by_its_catalog_name_only() {
        val catalog = Catalog.bundled()
        assertTrue(fixtures.drops.isNotEmpty())
        assertEquals(emptyList(), unlisted(catalog, fixtures))
        assertTrue(catalog.knows("Enderman"))
        assertFalse(catalog.knows("[Lvl 1] Enderman"), "The catalog answers for a name, and the drop line's grammar stays in Drop")
        assertFalse(catalog.knows("Zealot Hat"))
        assertFalse(catalog.knows("summoning eye"))
    }

    @Test
    fun the_bundled_catalog_agrees_with_every_fixture() {
        assertEquals(emptyList(), disagreements(Catalog.bundled(), fixtures))
    }

    @Test
    fun a_catalog_that_lacks_an_item_a_fixture_drops_is_refused() {
        val bundled = Catalog.bundled()
        assertEquals(
            listOf("Golden Ghoul Talisman: a fixture's drop line names it, but the catalog lacks it"),
            unlisted(Catalog(bundled.items - "Golden Ghoul Talisman"), fixtures),
        )
    }

    @Test
    fun a_field_that_contradicts_a_fixture_is_refused() {
        assertEquals(
            listOf(
                "Golden Eye.drops: [RARE], where the fixtures' drop lines also show [EPIC]",
                "Golden Eye.id: golden_eyes, where the fixtures show [golden_eye]",
                "Golden Eye.rarity: EPIC, where the fixtures show [LEGENDARY]",
                "Golden Eye.type: ACCESSORY, where the fixtures show [NONE]",
            ),
            disagreements(only("Golden Eye", CatalogItem("golden_eyes", "EPIC", "ACCESSORY", listOf("RARE"))), fixtures),
        )
        assertEquals(
            listOf("Defender Talisman.rarity: EPIC, where the fixtures show [RARE]"),
            disagreements(only("Defender Talisman", CatalogItem("defender_talisman", "EPIC", "ACCESSORY")), fixtures),
        )
    }

    @Test
    fun an_entry_or_field_the_fixtures_say_nothing_about_passes() {
        assertEquals(emptyList(), disagreements(only("Zealot Hat", CatalogItem("zealot_hat", "LEGENDARY", "HELMET", listOf("RARE"))), fixtures))
        assertEquals(emptyList(), disagreements(only("Golden Eye", CatalogItem(drops = listOf("EPIC", "RNGESUS"))), fixtures))
    }

    @Test
    fun a_reader_skips_fields_and_files_it_does_not_know() {
        val files = mapOf(
            "items.json" to """{"Summoning Eye": {"id": "summoning_eye", "drops": ["RARE"], "weight": 2.5, "sources": [{"mob": "Zealot", "chance": 0.01}]}}""",
            "mobs.json" to """{"Zealot": {"health": 2000}}""",
        )
        val catalog = Catalog.read(files::get)
        assertTrue(catalog.knows("Summoning Eye"))
        assertEquals("summoning_eye", catalog.items.getValue("Summoning Eye").id)
    }

    @Test
    fun an_entry_with_no_fields_is_known() {
        assertTrue(items("""{"Golden Ghoul Talisman": {}}""").knows("Golden Ghoul Talisman"))
    }

    @Test
    fun an_entry_the_reader_cannot_read_is_skipped_and_the_rest_load() {
        val text = """{"Summoning Eye": {"drops": "RARE"}, "Golden Eye": {}, " ": {}, "Zombie Talisman": 3, "Defender Talisman": {"id": ""}}"""
        val catalog = items(text)
        assertEquals(setOf("Golden Eye"), catalog.items.keys)
        assertEquals(4, catalog.skipped.size)
    }

    @Test
    fun a_catalog_file_the_reader_cannot_read_is_refused() {
        assertFailsWith<SerializationException> { items("""["Summoning Eye"]""") }
        assertFailsWith<SerializationException> { items("{") }
        assertFailsWith<IllegalStateException> { Catalog.read(emptyMap<String, String>()::get) }
    }

    @Test
    fun an_invalid_catalog_leaves_the_game_an_empty_one_and_records_the_failure() {
        val game = gameReading("{")
        assertSame(Catalog.EMPTY, game.catalog)
        assertNotNull(game.metrics.snapshot().failures["catalog"])
    }

    @Test
    fun the_game_records_each_skipped_entry() {
        val text = """{"Summoning Eye": {"drops": "RARE"}, "Golden Eye": {}, "Zombie Talisman": 3}"""
        val game = gameReading(text)
        assertTrue(game.catalog.knows("Golden Eye"))
        assertEquals(2, game.metrics.snapshot().failures["catalog"]?.count)
    }

    @Test
    fun the_game_reads_the_catalog_on_its_worker_and_takes_it_on_a_tick() {
        val worker = Executors.newSingleThreadExecutor { Thread(it, "catalog-worker") }
        val ran = CountDownLatch(1)
        var thread = ""
        val game = Game(emptyList(), worker = worker, readCatalog = {
            thread = Thread.currentThread().name
            Catalog.bundled().also { ran.countDown() }
        })
        assertSame(Catalog.EMPTY, game.catalog, "The constructor must not wait for the catalog")
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        worker.shutdown()
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals("catalog-worker", thread)
        assertSame(Catalog.EMPTY, game.catalog, "The catalog is taken only on the tick thread")
        game.tick(0)
        assertTrue(game.catalog.knows("Golden Eye"))
    }

    private val quest = Regex("""   » Slay [\d,]+ Combat XP worth of (.+)\.""")

    private fun unproven(slayers: Map<String, CatalogSlayer>): List<String> {
        return slayers.mapNotNull { (mobs, slayer) ->
            val proven = harnessFixtures.any { events ->
                val from = events.indexOfFirst { it is SystemMessage && quest.matchEntire(it.text.plain)?.groupValues?.get(1) == mobs }
                from >= 0 && events.drop(from).any { event ->
                    val name = (event as? SystemMessage)?.text?.plain ?: (event as? EntitySeen)?.name?.plain
                    name != null && "${slayer.boss} " in name
                }
            }
            "$mobs: no fixture shows a quest for $mobs and then ${slayer.boss}".takeUnless { proven }
        }
    }

    @Test
    fun every_slayer_in_the_bundled_catalog_comes_from_a_fixture() {
        val slayers = Catalog.bundled().slayers
        assertEquals("Revenant Horror", slayers["Zombies"]?.boss)
        assertEquals(emptyList(), unproven(slayers))
    }

    @Test
    fun a_slayer_no_fixture_shows_is_refused() {
        assertEquals(
            listOf("Spiders: no fixture shows a quest for Spiders and then Tarantula Broodfather", "Zombies: no fixture shows a quest for Zombies and then Voidgloom Seraph"),
            unproven(mapOf("Spiders" to CatalogSlayer("Tarantula Broodfather"), "Zombies" to CatalogSlayer("Voidgloom Seraph"))),
        )
    }

    @Test
    fun a_slayer_entry_with_a_blank_boss_is_skipped() {
        val catalog = Catalog.read(mapOf("items.json" to "{}", "slayers.json" to """{"Zombies": {"boss": ""}, "Spiders": {}}""")::get)
        assertEquals(setOf("Spiders"), catalog.slayers.keys)
        assertEquals(1, catalog.skipped.size)
    }
}
