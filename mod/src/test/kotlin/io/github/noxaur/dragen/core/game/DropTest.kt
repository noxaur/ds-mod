package io.github.noxaur.dragen.core.game

import kotlin.test.Test
import kotlin.test.assertEquals

class DropTest {
    @Test
    fun a_drop_keeps_the_item_as_the_line_shows_it_and_names_it_as_the_catalog_does() {
        assertEquals(Drop("RNGESUS", "[Lvl 1] Enderman"), Drop.parse("RNGESUS DROP! [Lvl 1] Enderman"))
        assertEquals("Enderman", Drop.parse("RNGESUS DROP! [Lvl 1] Enderman")?.catalogName)
        assertEquals("Summoning Eye", Drop.parse("RARE DROP! (Summoning Eye) (✯ 90%)")?.catalogName)
        assertEquals("Golden Eye", Drop.parse("EPIC DROP! Golden Eye")?.catalogName)
    }

    @Test
    fun a_drop_line_is_read_up_to_the_item_and_a_magic_find_remainder_only() {
        val kept = { line: String -> Drop.read(line)?.joinToString("") { line.substring(it) } }
        assertEquals("RARE DROP! (Summoning Eye) (✯ 180%)", kept("RARE DROP! (Summoning Eye) (✯ 180%)"))
        assertEquals("RARE DROP! (Summoning Eye)", kept("RARE DROP! (Summoning Eye) (Steve's luck)"))
        assertEquals("RARE DROP! (Summoning Eye)", kept("RARE DROP! (Summoning Eye)"))
        assertEquals("EPIC DROP! Golden Eye", kept("EPIC DROP! Golden Eye"))
        assertEquals(null, kept("Steve: RARE DROP! (Summoning Eye)"))
    }
}
