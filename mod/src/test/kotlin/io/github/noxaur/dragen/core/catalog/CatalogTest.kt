package io.github.noxaur.dragen.core.catalog

import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.Drop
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
    private fun drops(): Set<Drop> = Files.walk(Path.of("src/test/resources/features")).use { files ->
        files.asSequence().filter { it.extension == "jsonl" }.flatMap { it.readLines() }
            .flatMap { PLAIN.findAll(it).map { match -> match.groupValues[1] } }
            .mapNotNull(Drop::parse).toSet()
    }

    @Test
    fun the_bundled_catalog_knows_the_items_of_the_drops_in_the_fixtures_and_not_others() {
        val catalog = Catalog.bundled()
        val seen = drops()
        assertTrue(seen.isNotEmpty())
        for (drop in seen) assertTrue(catalog.knows(drop.item), "${drop.item} dropped in a fixture but is not in the catalog")
        assertTrue(catalog.knows("Summoning Eye"))
        assertTrue(catalog.knows("[Lvl 1] Enderman"))
        assertFalse(catalog.knows("Zealot Hat"))
        assertFalse(catalog.knows("summoning eye"))
    }

    @Test
    fun every_bundled_item_is_named_by_a_drop_line_in_the_fixtures() {
        val seen = drops()
        val unseen = Catalog.bundled().items.keys.filter { name -> seen.none { Catalog(mapOf(name to CatalogItem())).knows(it.item) } }
        assertEquals(emptyList(), unseen, "Each entry needs Dragen's own evidence, a fixture that shows it")
    }

    @Test
    fun the_bundled_catalog_records_the_server_ids_the_fixtures_show() {
        val items = Catalog.bundled().items
        assertEquals("summoning_eye", items.getValue("Summoning Eye").id)
        assertEquals(listOf("RARE"), items.getValue("Summoning Eye").drops)
        assertEquals(null, items.getValue("Golden Ghoul Talisman").id)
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
        assertTrue(Catalog.read(mapOf("items.json" to """{"Golden Ghoul Talisman": {}}""")::get).knows("Golden Ghoul Talisman"))
    }

    @Test
    fun a_catalog_that_breaks_what_the_reader_understands_is_refused() {
        assertFailsWith<SerializationException> { Catalog.read(mapOf("items.json" to """{"Summoning Eye": {"drops": "RARE"}}""")::get) }
        assertFailsWith<SerializationException> { Catalog.read(mapOf("items.json" to """["Summoning Eye"]""")::get) }
        assertFailsWith<IllegalArgumentException> { Catalog.read(mapOf("items.json" to """{" ": {}}""")::get) }
        assertFailsWith<IllegalArgumentException> { Catalog.read(mapOf("items.json" to """{"Golden Eye": {"id": ""}}""")::get) }
        assertFailsWith<IllegalStateException> { Catalog.read(emptyMap<String, String>()::get) }
    }

    @Test
    fun an_invalid_catalog_leaves_the_game_an_empty_one_and_records_the_failure() {
        val game = Game(emptyList(), worker = Runnable::run, readCatalog = { Catalog.read(mapOf("items.json" to "{")::get) })
        game.tick(0)
        assertSame(Catalog.EMPTY, game.catalog)
        assertNotNull(game.metrics.snapshot().failures["catalog"])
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

    private companion object {
        val PLAIN = Regex(""""plain":"([A-Z]+(?: [A-Z]+)* DROP! [^"]*)"""")
    }
}
