package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArchiveTest {
    private val dir = Files.createTempDirectory("dragen-archive")
    private val header = ArchiveHeader("26.2", 776, 4700, "0.1.0", "dragsim.co", 1_000)

    private fun bytes(vararg values: Int): ByteBuf = Unpooled.wrappedBuffer(ByteArray(values.size) { values[it].toByte() })

    private fun writer(budget: Long = 64L shl 20, keep: Long = 2L shl 30, part: Long = 256L shl 20, told: MutableList<String> = mutableListOf()): ArchiveWriter {
        var now = header.startedAt
        return ArchiveWriter(dir.resolve("2026-11-30T10-00-00Z$ARCHIVE_SUFFIX"), header, budget, keep, part, { now++ }, { told += it })
    }

    private fun ArchiveWriter.finish(): ArchiveWriter {
        close()
        assertTrue(awaitClosed(10_000), "The writer did not close")
        return this
    }

    private fun read(file: Path): Pair<ArchiveReader, List<ArchiveRecord>> = ArchiveReader(file).use { it to it.records().toList() }

    private fun List<ArchiveRecord>.shape() = map {
        when (it) {
            is ArchiveRecord.Frame -> "frame ${it.seq} ${it.phase} ${it.bytes.toList()}"
            is ArchiveRecord.Phase -> "phase ${it.phase}"
            is ArchiveRecord.Note -> "note ${it.seq} tick ${it.tick} #${it.ordinal}"
            is ArchiveRecord.Gap -> "gap ${it.frames} frames ${it.notes} notes"
            ArchiveRecord.Rolled -> "rolled"
        }
    }

    @Test
    fun `an archive reads back its header, frames, phase marks and notes in order`() {
        val writer = writer()
        writer.frame("login", bytes(1))
        writer.frame(CONFIGURATION, bytes(2, 3))
        writer.frame(CONFIGURATION, bytes(4))
        writer.note(ArchiveRecord.Note(1, 0, 0))
        writer.frame("play", bytes())
        writer.note(ArchiveRecord.Note(3, 1, 0))
        val (reader, records) = read(writer.finish().file)
        assertEquals(header, reader.header)
        assertTrue(reader.complete, "A closed archive did not end cleanly: ${reader.problem}")
        assertEquals(
            listOf(
                "phase login", "frame 0 login [1]",
                "phase configuration", "frame 1 configuration [2, 3]", "frame 2 configuration [4]", "note 1 tick 0 #0",
                "phase play", "frame 3 play []", "note 3 tick 1 #0",
            ),
            records.shape(),
        )
    }

    @Test
    fun `a full queue drops play frames and notes without copying them, counts them, and always keeps the configuration`() {
        val refused = object : io.netty.buffer.UnpooledHeapByteBuf(io.netty.buffer.UnpooledByteBufAllocator.DEFAULT, ByteArray(100), 100) {
            override fun getBytes(index: Int, dst: ByteArray): ByteBuf = error("A refused frame was copied")
        }
        val writer = writer(budget = 10)
        writer.frame(CONFIGURATION, bytes(1, 2))
        assertFalse(writer.frame("play", refused))
        assertFalse(writer.frame("play", bytes(3)), "A frame's record counts against the budget too")
        writer.note(ArchiveRecord.Note(0, 0, 0))
        writer.frame(CONFIGURATION, bytes(4))
        assertEquals(
            listOf("phase configuration", "frame 0 configuration [1, 2]", "gap 2 frames 0 notes", "frame 3 configuration [4]", "gap 0 frames 1 notes"),
            read(writer.finish().file).second.shape(),
        )
    }

    @Test
    fun `closing while a frame is offered keeps it before the end or counts it, never neither`() {
        repeat(20) {
            val writer = writer()
            val closing = AtomicBoolean()
            val before = AtomicInteger()
            val offered = AtomicInteger()
            val started = CountDownLatch(1)
            val producer = Thread {
                started.countDown()
                while (offered.get() < 200_000) {
                    val early = !closing.get()
                    writer.frame("play", bytes(offered.get() and 0x7F))
                    offered.incrementAndGet()
                    if (early) before.incrementAndGet()
                }
            }.apply { start() }
            started.await()
            Thread.sleep(1)
            closing.set(true)
            writer.finish()
            producer.join()
            val (reader, records) = read(writer.file)
            assertTrue(reader.complete, reader.problem)
            val kept = records.count { it is ArchiveRecord.Frame }
            val dropped = records.filterIsInstance<ArchiveRecord.Gap>().sumOf { it.frames }
            assertTrue(kept + dropped >= before.get(), "Of ${before.get()} frames offered before the close, only $kept were kept and $dropped counted")
            val seqs = records.filterIsInstance<ArchiveRecord.Frame>().map { it.seq }
            assertEquals(seqs.sorted(), seqs)
        }
    }

    @Test
    fun `a disk that fails stops the archive at once, says so and copies no more frames`() {
        val told = mutableListOf<String>()
        val writer = writer(part = 10, told = told)
        writer.frame(CONFIGURATION, bytes(1))
        writer.frame("play", bytes(*IntArray(20)))
        Thread.sleep(50)
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-x------"))
        try {
            writer.frame("play", bytes(2))
            val deadline = System.currentTimeMillis() + 10_000
            while (writer.failure == null && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertNotNull(writer.failure, "Rolling into an unwritable folder did not fail")
            assertEquals(1, told.size, "The developer was told ${told.size} times: $told")
            assertTrue("Stopped writing" in told.single(), told.single())
            assertFalse(writer.frame("play", bytes(3)))
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
            writer.finish()
        }
    }

    @Test
    fun `a session rolls into parts that each read alone, carrying the configuration, and prunes its own oldest part`() {
        val told = mutableListOf<String>()
        val writer = writer(part = 40, keep = 1, told = told)
        writer.frame("login", bytes(9))
        writer.frame(CONFIGURATION, bytes(1, 1))
        writer.frame(CONFIGURATION, bytes(2, 2))
        writer.frame("play", bytes(*IntArray(40) { 5 }))
        writer.frame("play", bytes(6))
        writer.finish()
        val second = partFile(dir.resolve("2026-11-30T10-00-00Z$ARCHIVE_SUFFIX"), 2)
        assertEquals(second, writer.file)
        val (reader, records) = read(second)
        assertTrue(reader.complete, reader.problem)
        assertEquals(2, reader.header.part)
        assertEquals(2, reader.header.carried)
        assertEquals(listOf("phase configuration", "frame 1 configuration [1, 1]", "frame 2 configuration [2, 2]", "phase play", "frame 4 play [6]"), records.shape())
        assertFalse(dir.resolve("2026-11-30T10-00-00Z$ARCHIVE_SUFFIX").exists(), "The earlier part outlived a cap it broke")
        assertTrue(told.any { "earlier part of this session" in it }, "The developer was not told: $told")
    }

    @Test
    fun `a note that comes after its frame's part rolled is marked at the end of that part`() {
        val writer = writer(part = 40)
        writer.frame(CONFIGURATION, bytes(1))
        writer.frame("play", bytes(*IntArray(40) { 5 }))
        writer.frame("play", bytes(6))
        writer.note(ArchiveRecord.Note(1, 0, 0))
        writer.finish()
        val first = dir.resolve("2026-11-30T10-00-00Z$ARCHIVE_SUFFIX")
        assertEquals("rolled", read(first).second.shape().last(), "The part that rolled does not say its last notes may follow in the next")
        assertEquals("note 1 tick 0 #0", read(partFile(first, 2)).second.shape().last())
    }

    @Test
    fun `the archives stay within the cap while the new part grows, counting it at its full size`() {
        val older = dir.resolve("2026-01-01T00-00-00Z$ARCHIVE_SUFFIX").apply { writeBytes(ByteArray(4_096)) }
        val writer = writer(keep = 4_096, part = 1_024)
        writer.frame("play", bytes(*IntArray(600) { it }))
        writer.finish()
        val total = Files.list(dir).use { files -> files.toList().sumOf { Files.size(it) } }
        assertFalse(older.exists(), "An older archive at the cap was kept while a new part was written beside it")
        assertTrue(total <= 4_096, "The archives hold $total bytes, over the cap of 4096")
    }

    @Test
    fun `a packet the client handles before its link is published costs one counted note, and the next is linked`() {
        val writer = writer()
        val session = ArchiveSession(writer)
        val (first, second) = List(2) { Any() }
        session.frame("play", bytes(1))
        session.decoded(first)
        session.handling(first)
        session.handled()
        session.scheduled(first)
        session.frame("play", bytes(2))
        session.decoded(second)
        session.scheduled(second)
        session.handling(second)
        session.handled()
        assertEquals(listOf("phase play", "frame 0 play [1]", "frame 1 play [2]", "gap 0 frames 1 notes", "note 1 tick 0 #0"), read(writer.finish().file).second.shape())
    }

    @Test
    fun `an archive cut short, or whose gzip trailer is missing or wrong, is not complete`() {
        val writer = writer()
        repeat(200) { writer.frame("play", bytes(*IntArray(64) { b -> it + b })) }
        val whole = writer.finish().file.readBytes()
        fun variant(name: String, bytes: ByteArray) = dir.resolve(name).apply { writeBytes(bytes) }

        val (cut, frames) = read(variant("cut", whole.copyOf(whole.size / 2)))
        assertFalse(cut.complete)
        assertTrue("ends early" in cut.problem!!, cut.problem)
        assertTrue(frames.count { it is ArchiveRecord.Frame } in 1..199)
        assertContentEquals(ByteArray(64) { it.toByte() }, (frames.first { it is ArchiveRecord.Frame } as ArchiveRecord.Frame).bytes)

        val (trailerless, _) = read(variant("trailerless", whole.copyOf(whole.size - 8)))
        assertFalse(trailerless.complete, "An archive without gzip's trailer read as complete")
        val (corrupt, _) = read(variant("corrupt", whole.copyOf().also { it[it.size - 6] = (it[it.size - 6] + 1).toByte() }))
        assertFalse(corrupt.complete, "An archive whose checksum is wrong read as complete")
        assertNotNull(corrupt.problem)
    }

    @Test
    fun `pruning keeps the newest archives within the cap, counting the one being written`() {
        val names = listOf("2026-01-01T00-00-00Z", "2026-01-02T00-00-00Z", "2026-01-03T00-00-00Z", "2026-01-04T00-00-00Z")
        val files = names.map { dir.resolve(it + ARCHIVE_SUFFIX).apply { writeBytes(ByteArray(100)) } }
        val other = dir.resolve("notes.txt").apply { writeBytes(ByteArray(1_000)) }
        assertEquals(listOf(files[0].name), prune(dir, keep = 350, except = files[1]).map { it.name })
        assertEquals(listOf(false, true, true, true), files.map { it.exists() })
        assertTrue(other.exists())
    }

    @Test
    fun `a header from another version names both versions and what to check out`() {
        assertNull(header.mismatch("26.2", 776))
        val message = assertNotNull(header.mismatch("26.3", 780))
        listOf("26.2", "776", "26.3", "780", "minecraft_version=26.2").forEach { assertTrue(it in message, "'$it' is missing from: $message") }
        assertNotNull(header.mismatch("26.2", 777), "The same name on another protocol passed")
    }

    @Test
    fun `dispatch links packets in the order they were scheduled, without a search, and refuses past its capacity`() {
        val dispatch = Dispatch(capacity = 4)
        val (chat, child1, child2, later, foreign) = List(5) { Any() }
        assertTrue(dispatch.scheduled(chat, 1) && dispatch.scheduled(child1, 2) && dispatch.scheduled(child2, 3) && dispatch.scheduled(later, 4))
        assertFalse(dispatch.scheduled(Any(), 5), "A full ring took another packet")
        dispatch.tick()
        assertEquals(-1, dispatch.handling(foreign), "A packet no frame scheduled was linked")
        assertEquals(1, dispatch.handling(chat), "A miss moved the ring on")
        assertEquals(ArchiveRecord.Note(1, 0, 0), dispatch.note(1))
        assertEquals(2, dispatch.handling(child1))
        assertEquals(ArchiveRecord.Note(2, 0, 1), dispatch.note(2))
        assertEquals(3, dispatch.handling(child2))
        assertEquals(ArchiveRecord.Note(3, 0, 2), dispatch.note(3))
        dispatch.tick()
        dispatch.tick()
        assertEquals(4, dispatch.handling(later))
        assertEquals(ArchiveRecord.Note(4, 2, 0), dispatch.note(4))
        assertEquals(-1, dispatch.handling(later))
    }
}
