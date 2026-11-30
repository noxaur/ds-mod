package io.github.noxaur.dragen.debug.archive

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.fileSize
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

private const val MAGIC = "DRAGENPA"
private const val FORMAT = 1
private const val FRAME: Byte = 1
private const val PHASE: Byte = 2
private const val NOTE: Byte = 3
private const val GAP: Byte = 4
private const val END: Byte = 5
private const val NOTE_BYTES = 16L
private const val FLUSH_MILLIS = 1_000L
const val ARCHIVE_SUFFIX = ".packets.gz"

private val json = Json { ignoreUnknownKeys = true }

@Serializable
data class ArchiveHeader(
    val minecraft: String,
    val protocol: Int,
    val dataVersion: Int,
    val mod: String,
    val server: String,
    val startedAt: Long,
) {
    fun mismatch(minecraft: String, protocol: Int): String? = if (minecraft == this.minecraft && protocol == this.protocol) {
        null
    } else {
        "This archive was recorded on Minecraft ${this.minecraft} (protocol ${this.protocol}), and this reader runs Minecraft $minecraft " +
            "(protocol $protocol), whose codecs can't read it. Check out the commit whose mod/gradle.properties says " +
            "minecraft_version=${this.minecraft}, and run the reader there."
    }
}

sealed interface ArchiveRecord {
    class Frame(val seq: Int, val millis: Long, val phase: String, val bytes: ByteArray) : ArchiveRecord

    data class Phase(val phase: String, val millis: Long) : ArchiveRecord

    data class Note(val seq: Int, val tick: Int, val ordinal: Int) : ArchiveRecord

    data class Gap(val frames: Int, val notes: Int) : ArchiveRecord
}

private sealed interface Queued {
    class Frame(val seq: Int, val millis: Long, val phase: String, val bytes: ByteArray, val gap: Int) : Queued

    class Note(val note: ArchiveRecord.Note, val gap: Int) : Queued

    class End(val frames: Int, val notes: Int) : Queued
}

/** @keep Frames come from the connection's one Netty thread and notes from the client thread, and only the writer thread compresses and writes. */
class ArchiveWriter(
    val file: Path,
    private val header: ArchiveHeader,
    private val budget: Long = 64L shl 20,
    private val keep: Long = 2L shl 30,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val queue = LinkedBlockingQueue<Queued>()
    private val queued = AtomicLong()
    private val droppedFrames = AtomicInteger()
    private val droppedNotes = AtomicInteger()
    private var seq = 0

    @Volatile
    var failure: Throwable? = null
        private set

    private val thread = Thread(::run, "dragen-archive").apply {
        isDaemon = true
        start()
    }

    fun frame(phase: String, bytes: ByteArray): Int {
        val seq = seq++
        val gap = droppedFrames.getAndSet(0)
        if (!offer(bytes.size.toLong()) { Queued.Frame(seq, clock() - header.startedAt, phase, bytes, gap) }) droppedFrames.addAndGet(gap + 1)
        return seq
    }

    fun note(note: ArchiveRecord.Note) {
        val gap = droppedNotes.getAndSet(0)
        if (!offer(NOTE_BYTES) { Queued.Note(note, gap) }) droppedNotes.addAndGet(gap + 1)
    }

    private inline fun offer(size: Long, item: () -> Queued): Boolean {
        if (queued.addAndGet(size) > budget) {
            queued.addAndGet(-size)
            return false
        }
        queue.put(item())
        return true
    }

    override fun close() {
        queue.put(Queued.End(droppedFrames.getAndSet(0), droppedNotes.getAndSet(0)))
    }

    fun awaitClosed(millis: Long): Boolean {
        thread.join(millis)
        return !thread.isAlive
    }

    private fun run() {
        val out = try {
            Files.createDirectories(file.parent)
            prune(file.parent, keep, except = file)
            DataOutputStream(GZIPOutputStream(BufferedOutputStream(Files.newOutputStream(file), 1 shl 16), 1 shl 16, true)).also { writeHeader(it, header) }
        } catch (e: IOException) {
            failure = e
            null
        }
        var phase: String? = null
        var flushed = clock()
        var dirty = false
        while (true) {
            val item = queue.poll(FLUSH_MILLIS, TimeUnit.MILLISECONDS)
            if (item != null && out != null && failure == null) {
                try {
                    phase = write(out, item, phase)
                    dirty = true
                } catch (e: IOException) {
                    failure = e
                }
            }
            when (item) {
                is Queued.Frame -> queued.addAndGet(-item.bytes.size.toLong())
                is Queued.Note -> queued.addAndGet(-NOTE_BYTES)
                else -> {}
            }
            if (item is Queued.End) break
            if (dirty && out != null && failure == null && (item == null || clock() - flushed >= FLUSH_MILLIS)) {
                try {
                    out.flush()
                } catch (e: IOException) {
                    failure = e
                }
                flushed = clock()
                dirty = false
            }
        }
        try {
            out?.close()
        } catch (e: IOException) {
            if (failure == null) failure = e
        }
    }

    private fun write(out: DataOutputStream, item: Queued, phase: String?): String? {
        val (frames, notes) = when (item) {
            is Queued.Frame -> item.gap to 0
            is Queued.Note -> 0 to item.gap
            is Queued.End -> item.frames to item.notes
        }
        if (frames > 0 || notes > 0) {
            out.writeByte(GAP.toInt())
            out.writeInt(frames)
            out.writeInt(notes)
        }
        return when (item) {
            is Queued.Frame -> {
                if (item.phase != phase) {
                    out.writeByte(PHASE.toInt())
                    out.writeUTF(item.phase)
                    out.writeLong(item.millis)
                }
                out.writeByte(FRAME.toInt())
                out.writeInt(item.seq)
                out.writeLong(item.millis)
                out.writeInt(item.bytes.size)
                out.write(item.bytes)
                item.phase
            }
            is Queued.Note -> {
                out.writeByte(NOTE.toInt())
                out.writeInt(item.note.seq)
                out.writeInt(item.note.tick)
                out.writeInt(item.note.ordinal)
                phase
            }
            is Queued.End -> {
                out.writeByte(END.toInt())
                phase
            }
        }
    }
}

private fun writeHeader(out: DataOutputStream, header: ArchiveHeader) {
    out.write(MAGIC.toByteArray())
    out.writeInt(FORMAT)
    out.writeUTF(Json.encodeToString(ArchiveHeader.serializer(), header))
}

class ArchiveReader(private val file: Path) : AutoCloseable {
    private val input = DataInputStream(BufferedInputStream(GZIPInputStream(Files.newInputStream(file), 1 shl 16), 1 shl 16))
    val header: ArchiveHeader

    var complete = false
        private set

    init {
        val magic = ByteArray(MAGIC.length).also(input::readFully).decodeToString()
        if (magic != MAGIC) throw IOException("$file is no packet archive.")
        val format = input.readInt()
        if (format != FORMAT) throw IOException("$file is in archive format $format, and this reader reads format $FORMAT.")
        header = json.decodeFromString(ArchiveHeader.serializer(), input.readUTF())
    }

    fun records(): Sequence<ArchiveRecord> = sequence {
        var phase = ""
        while (true) {
            val record = try {
                when (val tag = input.readByte()) {
                    FRAME -> ArchiveRecord.Frame(input.readInt(), input.readLong(), phase, ByteArray(input.readInt()).also(input::readFully))
                    PHASE -> ArchiveRecord.Phase(input.readUTF(), input.readLong()).also { phase = it.phase }
                    NOTE -> ArchiveRecord.Note(input.readInt(), input.readInt(), input.readInt())
                    GAP -> ArchiveRecord.Gap(input.readInt(), input.readInt())
                    END -> null.also { complete = true }
                    else -> throw IOException("$file holds a record of unknown kind $tag.")
                }
            } catch (_: EOFException) {
                null
            }
            yield(record ?: break)
        }
    }

    override fun close() = input.close()
}

fun prune(dir: Path, keep: Long, except: Path) {
    val archives = dir.listDirectoryEntries("*$ARCHIVE_SUFFIX").filter { it != except }.sortedByDescending { it.name }
    var total = 0L
    for (archive in archives) {
        total += archive.fileSize()
        if (total > keep) Files.deleteIfExists(archive)
    }
}

/** @keep Packets reach the client thread in the order they were decoded, minus those handled on the Netty thread or dropped. */
class Dispatch {
    private val pending = ArrayDeque<Pair<Any, Int>>()
    private var first = -1
    private var tick = 0
    private var last = -1
    private var ordinal = 0

    fun decoded(seq: Int, packet: Any) = synchronized(pending) { pending.addLast(packet to seq) }

    fun tick() {
        tick++
    }

    fun handled(packet: Any): ArchiveRecord.Note? {
        val seq = synchronized(pending) {
            val at = pending.indexOfFirst { it.first === packet }
            if (at < 0) return null
            repeat(at) { pending.removeFirst() }
            pending.removeFirst().second
        }
        if (first < 0) first = tick
        if (tick != last) {
            last = tick
            ordinal = 0
        }
        return ArchiveRecord.Note(seq, tick - first, ordinal++)
    }
}
