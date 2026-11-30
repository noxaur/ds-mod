package io.github.noxaur.dragen.core.contribute

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchTest {
    @Test
    fun `a request that failed is sent again whole, however much was added while it was on its way`() {
        val batch = Batch<Int> { it }
        batch.add(0)
        val first = batch.take()
        repeat(Batch.MAX_BATCH) { batch.add(it + 1) }
        batch.finished(first, IOException("offline"))
        val next = batch.take()
        assertTrue(0 in next, "the failed report was dropped: $next")
        assertTrue(next.size <= Batch.MAX_BATCH, "the next request carries ${next.size}")
    }

    @Test
    fun `room comes back once the request on its way is answered`() {
        val batch = Batch<Int> { it }
        repeat(Batch.MAX_BATCH) { batch.add(it) }
        val first = batch.take()
        assertTrue(batch.full, "a request on its way holds its room")
        batch.finished(first)
        assertTrue(batch.add(Batch.MAX_BATCH))
        assertEquals(listOf(Batch.MAX_BATCH), batch.take())
    }
}
