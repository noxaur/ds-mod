package io.github.noxaur.dragen.core.game

import io.github.noxaur.dragen.harness.text
import kotlin.test.Test
import kotlin.test.assertEquals

class DropTest {
    /** @keep Spans as the server colours drop lines in the rare-drop-alert and zealot-tracker fixtures. */
    private fun head(tier: String) = ServerSpan("$tier DROP! ", 0xFFAA00, bold = true)
    private fun bracketed(item: String, after: String) = text(head("RARE"), ServerSpan("(", 0xAAAAAA), ServerSpan(item, 0xAA00AA), ServerSpan(after, 0xAAAAAA))

    private fun kept(line: ServerText) = Drop.read(line)?.joinToString("") { line.plain.substring(it) }

    @Test
    fun a_drop_keeps_the_item_as_the_line_shows_it_and_names_it_as_the_catalog_does() {
        assertEquals(Drop("RNGESUS", "[Lvl 1] Enderman"), Drop.parse("RNGESUS DROP! [Lvl 1] Enderman"))
        assertEquals("Enderman", Drop.parse("RNGESUS DROP! [Lvl 1] Enderman")?.catalogName)
        assertEquals("Summoning Eye", Drop.parse("RARE DROP! (Summoning Eye) (✯ 90%)")?.catalogName)
        assertEquals("Golden Eye", Drop.parse("EPIC DROP! Golden Eye")?.catalogName)
    }

    @Test
    fun an_item_in_brackets_ends_at_its_bracket_whatever_follows() {
        assertEquals(Drop("RARE", "Zealot Hat"), Drop.parse("RARE DROP! (Zealot Hat) for Alice"))
        assertEquals(Drop("RARE", "Odd (Rare) Hat"), Drop.parse("RARE DROP! (Odd (Rare) Hat) (✯ 90%)"))
        assertEquals(null, Drop.parse("RARE DROP! (Zealot Hat for Alice"))
    }

    @Test
    fun a_drop_line_is_read_up_to_the_item_and_a_magic_find_remainder_only() {
        assertEquals("RARE DROP! (Summoning Eye) (✯ 180%)", kept(bracketed("Summoning Eye", ") (✯ 180%)")))
        assertEquals("RARE DROP! (Summoning Eye)", kept(bracketed("Summoning Eye", ") (Steve's luck)")))
        assertEquals("RARE DROP! (Summoning Eye)", kept(bracketed("Summoning Eye", ")")))
        assertEquals("RARE DROP! (Zealot Hat)", kept(bracketed("Zealot Hat", ") for Alice")))
        assertEquals(null, kept(text(ServerSpan("Steve: RARE DROP! (Summoning Eye)"))))
    }

    @Test
    fun a_bare_item_is_read_only_when_it_is_the_one_coloured_run_that_ends_the_line() {
        assertEquals("EPIC DROP! Golden Eye", kept(text(head("EPIC"), ServerSpan("Golden Eye", 0xFFAA00))))
        assertEquals("RNGESUS DROP! [Lvl 1] Enderman", kept(text(head("RNGESUS"), ServerSpan("[Lvl 1] ", 0xAAAAAA), ServerSpan("Enderman", 0xFFAA00))))
        for (colour in listOf(0xFFFFFF, 0xFFAA00)) {
            assertEquals(null, kept(text(head("EPIC"), ServerSpan("Golden Eye", 0xFFAA00), ServerSpan(" for Alice", colour))), "text appended in its own run")
        }
        assertEquals(null, kept(text(head("EPIC"), ServerSpan("Golden Eye"))), "an item the server did not colour")
        assertEquals(null, kept(text(ServerSpan("EPIC DROP! Golden Eye", 0xFFAA00))), "an item not in a run of its own")
    }
}
