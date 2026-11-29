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
}
