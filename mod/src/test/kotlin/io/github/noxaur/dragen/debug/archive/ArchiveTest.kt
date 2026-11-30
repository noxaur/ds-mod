package io.github.noxaur.dragen.debug.archive

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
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

    private fun write(file: Path = dir.resolve("a$ARCHIVE_SUFFIX"), budget: Long = 64L shl 20, work: ArchiveWriter.() -> Unit): Path {
        var now = header.startedAt
        val writer = ArchiveWriter(file, header, budget, clock = { now++ })
        writer.work()
        writer.close()
        assertTrue(writer.awaitClosed(10_000), "The writer did not close")
        assertNull(writer.failure)
        return file
    }

    private fun read(file: Path): Triple<ArchiveHeader, List<ArchiveRecord>, Boolean> = ArchiveReader(file).use { reader ->
        val records = reader.records().toList()
        Triple(reader.header, records, reader.complete)
    }

    private fun List<ArchiveRecord>.shape() = map {
        when (it) {
            is ArchiveRecord.Frame -> "frame ${it.seq} ${it.phase} ${it.bytes.toList()}"
            is ArchiveRecord.Phase -> "phase ${it.phase}"
            is ArchiveRecord.Note -> "note ${it.seq} tick ${it.tick} #${it.ordinal}"
            is ArchiveRecord.Gap -> "gap ${it.frames} frames ${it.notes} notes"
        }
    }

    @Test
    fun `an archive reads back its header, frames, phase marks and notes in order`() {
        val file = write {
            frame("login", byteArrayOf(1))
            frame("configuration", byteArrayOf(2, 3))
            frame("configuration", byteArrayOf(4))
            note(ArchiveRecord.Note(1, 0, 0))
            frame("play", ByteArray(0))
            note(ArchiveRecord.Note(3, 1, 0))
        }
        val (read, records, complete) = read(file)
        assertEquals(header, read)
        assertTrue(complete, "A closed archive did not end with its end marker")
        assertEquals(
            listOf(
                "phase login", "frame 0 login [1]",
                "phase configuration", "frame 1 configuration [2, 3]", "frame 2 configuration [4]", "note 1 tick 0 #0",
                "phase play", "frame 3 play []", "note 3 tick 1 #0",
            ),
            records.shape(),
        )
        val frames = records.filterIsInstance<ArchiveRecord.Frame>()
        assertTrue(frames.zipWithNext().all { (a, b) -> a.millis <= b.millis }, "Frame times went backwards: ${frames.map { it.millis }}")
    }

    @Test
    fun `a full queue drops frames and notes and writes a gap with their counts`() {
        val file = write(budget = 10) {
            frame("play", byteArrayOf(1, 2, 3, 4))
            frame("play", ByteArray(100))
            frame("play", ByteArray(100))
            note(ArchiveRecord.Note(0, 0, 0))
            frame("play", byteArrayOf(5, 6, 7, 8))
            note(ArchiveRecord.Note(3, 0, 1))
        }
        assertEquals(
            listOf("phase play", "frame 0 play [1, 2, 3, 4]", "gap 2 frames 0 notes", "frame 3 play [5, 6, 7, 8]", "gap 0 frames 2 notes"),
            read(file).second.shape(),
            "A note is 16 bytes against a budget of 10, so both notes drop and the end says so",
        )
    }

    @Test
    fun `an archive cut short by a crash reads up to the cut and says it is incomplete`() {
        val file = write { repeat(200) { frame("play", ByteArray(64) { b -> (it + b).toByte() }) } }
        val bytes = file.readBytes()
        val cut = dir.resolve("cut$ARCHIVE_SUFFIX").apply { writeBytes(bytes.copyOf(bytes.size / 2)) }
        val (_, records, complete) = read(cut)
        assertFalse(complete)
        val frames = records.filterIsInstance<ArchiveRecord.Frame>()
        assertTrue(frames.size in 1..199, "Read ${frames.size} of 200 frames from half the file")
        assertContentEquals(ByteArray(64) { b -> b.toByte() }, frames.first().bytes)
    }

    @Test
    fun `pruning keeps the newest archives within the cap and never the one being written`() {
        val names = listOf("2026-01-01T00-00-00Z", "2026-01-02T00-00-00Z", "2026-01-03T00-00-00Z", "2026-01-04T00-00-00Z")
        val files = names.map { dir.resolve(it + ARCHIVE_SUFFIX).apply { writeBytes(ByteArray(100)) } }
        val other = dir.resolve("notes.txt").apply { writeBytes(ByteArray(1_000)) }
        prune(dir, keep = 250, except = files[1])
        assertEquals(listOf(false, true, true, true), files.map { it.exists() }, "The cap holds the two newest, and the open archive stays")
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
    fun `dispatch notes skip packets handled elsewhere and count ordinals within a tick`() {
        val dispatch = Dispatch()
        val (keepAlive, chat, child1, child2, later) = List(5) { Any() }
        dispatch.decoded(0, keepAlive)
        dispatch.decoded(1, chat)
        dispatch.decoded(2, child1)
        dispatch.decoded(3, child2)
        dispatch.decoded(4, later)
        dispatch.tick()
        assertNull(dispatch.handled(Any()), "A packet no frame decoded got a note")
        assertEquals(ArchiveRecord.Note(1, 0, 0), dispatch.handled(chat), "The keep-alive, handled on the Netty thread, should be skipped")
        assertEquals(ArchiveRecord.Note(2, 0, 1), dispatch.handled(child1))
        assertEquals(ArchiveRecord.Note(3, 0, 2), dispatch.handled(child2))
        dispatch.tick()
        dispatch.tick()
        assertEquals(ArchiveRecord.Note(4, 2, 0), dispatch.handled(later))
        assertNull(dispatch.handled(keepAlive), "A skipped packet was still pending")
    }

    @Test
    fun `one packet object decoded twice is noted once per frame, in order`() {
        val dispatch = Dispatch()
        val singleton = Any()
        dispatch.decoded(0, singleton)
        dispatch.decoded(1, singleton)
        assertEquals(0, dispatch.handled(singleton)?.seq)
        assertEquals(1, dispatch.handled(singleton)?.seq)
    }
}
