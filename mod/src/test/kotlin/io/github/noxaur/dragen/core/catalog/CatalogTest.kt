package io.github.noxaur.dragen.core.catalog

import io.github.noxaur.dragen.core.capture.readCaptureLine
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.Drop
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.SlotChanged
import io.github.noxaur.dragen.core.game.SystemMessage
import kotlinx.serialization.SerializationException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.extension
import kotlin.io.path.readLines
import kotlin.streams.asSequence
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
        val events = Files.walk(Path.of("src/test/resources/features")).use { files ->
            files.asSequence().filter { it.extension == "jsonl" }.toList()
        }.flatMap { it.readLines() }.mapNotNull { readCaptureLine(it)?.event }
        Evidence(
            events.filterIsInstance<SystemMessage>().mapNotNull { Drop.parse(it.text.plain) }.toSet(),
            events.filterIsInstance<SlotChanged>().mapNotNull { it.item },
        )
    }

    private fun unevidenced(catalog: Catalog, seen: Evidence): List<String> = catalog.items.flatMap { (name, entry) ->
        val one = Catalog(mapOf(name to CatalogItem()))
        val dropped = seen.drops.filter { one.knows(it.item) }
        val held = seen.items.filter { item -> item.name?.plain?.let(one::knows) == true }
        val shown = { field: String, value: String?, read: (Item) -> String? ->
            if (value != null && held.none { read(it) == value }) listOf("$name.$field: $value, which no item of that name in the fixtures has") else emptyList()
        }
        val tiers = dropped.map { it.tier }.toSet()
        listOfNotNull(
            "$name: no drop line or inventory item in the fixtures names it".takeIf { dropped.isEmpty() && held.isEmpty() },
            "$name.drops: ${entry.drops}, where the fixtures' drop lines show $tiers".takeIf { entry.drops.toSet() != tiers },
        ) + shown("id", entry.id) { it.string("item_data", "item_id") } + shown("rarity", entry.rarity) { it.rarity } +
            shown("type", entry.type) { it.string("item_data", "item_type") }
    }

    private fun only(name: String, item: CatalogItem) = Catalog(mapOf(name to item))

    private fun items(text: String) = Catalog.read(mapOf("items.json" to text)::get)

    private fun gameReading(text: String) = Game(emptyList(), worker = Runnable::run, readCatalog = { items(text) }).also { it.tick(0) }

    @Test
    fun the_bundled_catalog_knows_the_items_of_the_drops_in_the_fixtures_and_not_others() {
        val catalog = Catalog.bundled()
        assertTrue(fixtures.drops.isNotEmpty())
        for (drop in fixtures.drops) assertTrue(catalog.knows(drop.item), "${drop.item} dropped in a fixture but is not in the catalog")
        assertTrue(catalog.knows("[Lvl 1] Enderman"))
        assertFalse(catalog.knows("Zealot Hat"))
        assertFalse(catalog.knows("summoning eye"))
    }

    @Test
    fun every_entry_and_field_of_the_bundled_catalog_is_shown_by_a_fixture() {
        assertEquals(emptyList(), unevidenced(Catalog.bundled(), fixtures), "Each entry and field needs Dragen's own evidence, a fixture that shows it")
    }

    @Test
    fun a_field_the_fixtures_do_not_show_is_refused() {
        assertEquals(
            listOf(
                "Golden Eye.drops: [RARE], where the fixtures' drop lines show [EPIC]",
                "Golden Eye.id: golden_eyes, which no item of that name in the fixtures has",
                "Golden Eye.rarity: EPIC, which no item of that name in the fixtures has",
                "Golden Eye.type: ACCESSORY, which no item of that name in the fixtures has",
            ),
            unevidenced(only("Golden Eye", CatalogItem("golden_eyes", "EPIC", "ACCESSORY", listOf("RARE"))), fixtures),
        )
        assertEquals(listOf("Zealot Hat: no drop line or inventory item in the fixtures names it"), unevidenced(only("Zealot Hat", CatalogItem()), fixtures))
    }

    @Test
    fun an_item_seen_only_in_an_inventory_is_evidence() {
        assertEquals(emptyList(), unevidenced(only("Defender Talisman", CatalogItem("defender_talisman", "RARE", "ACCESSORY")), fixtures))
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
}
