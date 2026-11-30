package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.ByteBuf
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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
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
private const val ROLLED: Byte = 6
private const val FLUSH_MILLIS = 1_000L
private const val IDLE_NANOS = 2_000_000L
const val ARCHIVE_SUFFIX = ".packets.gz"
const val CONFIGURATION = "configuration"

/** @keep On a 64-bit JVM a queued record's object, its array's header and the queue's node take about this much heap beyond the frame's bytes. */
const val RECORD_BYTES = 64L

private val json = Json { ignoreUnknownKeys = true }

@Serializable
data class ArchiveHeader(
    val minecraft: String,
    val protocol: Int,
    val dataVersion: Int,
    val mod: String,
    val server: String,
    val startedAt: Long,
    val part: Int = 1,
    val carried: Int = 0,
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

    /** @keep The part ended here and the session went on in the next, which holds the notes of frames here that the client had not handled yet. */
    data object Rolled : ArchiveRecord
}

private sealed interface Queued {
    val cost: Long

    class Frame(val seq: Int, val millis: Long, val phase: String, val bytes: ByteArray, val gap: Int) : Queued {
        override val cost = bytes.size + RECORD_BYTES
    }

    class Note(val note: ArchiveRecord.Note, val gap: Int) : Queued {
        override val cost = RECORD_BYTES
    }
}

class ArchiveOutput(file: Path, header: ArchiveHeader) : AutoCloseable {
    private val out = DataOutputStream(GZIPOutputStream(BufferedOutputStream(Files.newOutputStream(file), 1 shl 16), 1 shl 16, true))
    private var phase: String? = null

    val size get() = out.size()

    init {
        out.write(MAGIC.toByteArray())
        out.writeInt(FORMAT)
        out.writeUTF(Json.encodeToString(ArchiveHeader.serializer(), header))
    }

    fun frame(seq: Int, millis: Long, phase: String, bytes: ByteArray) {
        if (phase != this.phase) {
            out.writeByte(PHASE.toInt())
            out.writeUTF(phase)
            out.writeLong(millis)
            this.phase = phase
        }
        out.writeByte(FRAME.toInt())
        out.writeInt(seq)
        out.writeLong(millis)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    fun note(note: ArchiveRecord.Note) {
        out.writeByte(NOTE.toInt())
        out.writeInt(note.seq)
        out.writeInt(note.tick)
        out.writeInt(note.ordinal)
    }

    fun gap(frames: Int, notes: Int) {
        if (frames == 0 && notes == 0) return
        out.writeByte(GAP.toInt())
        out.writeInt(frames)
        out.writeInt(notes)
    }

    fun flush() = out.flush()

    fun end(rolled: Boolean = false) {
        if (rolled) out.writeByte(ROLLED.toInt())
        out.writeByte(END.toInt())
        out.close()
    }

    override fun close() = out.close()
}

private fun partSuffix(part: Int) = "_p%04d".format(part) + ARCHIVE_SUFFIX

fun partFile(first: Path, part: Int): Path =
    if (part == 1) first else first.resolveSibling(first.name.removeSuffix(ARCHIVE_SUFFIX) + partSuffix(part))

fun firstPart(file: Path, part: Int): Path =
    if (part == 1) file else file.resolveSibling(file.name.removeSuffix(partSuffix(part)) + ARCHIVE_SUFFIX)

/** @keep Frames come from the connection's one Netty thread and notes from the client thread, and only the writer thread compresses and writes. */
class ArchiveWriter(
    private val first: Path,
    private val header: ArchiveHeader,
    private val budget: Long = 64L shl 20,
    private val keep: Long = 2L shl 30,
    private val partBytes: Long = 256L shl 20,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tell: (String) -> Unit = {},
) : AutoCloseable {
    private val queue = ConcurrentLinkedQueue<Queued>()
    private val queued = AtomicLong()
    private val inFlight = AtomicInteger()
    private val droppedFrames = AtomicInteger()
    private val droppedNotes = AtomicInteger()
    private var seq = 0

    @Volatile
    private var closed = false

    @Volatile
    var file: Path = first
        private set

    @Volatile
    var failure: Throwable? = null
        private set

    var lastSeq = -1
        private set

    private var out: ArchiveOutput? = null
    private var configuring = false
    private var played = false
    private var part = 0
    private val carried = mutableListOf<Queued.Frame>()
    private var flushed = 0L
    private var dirty = false

    private val thread = Thread(::run, "dragen-archive").apply {
        isDaemon = true
        start()
    }

    fun frame(phase: String, bytes: ByteBuf): Boolean {
        lastSeq = seq++
        val size = bytes.readableBytes()
        if (!enter()) return false.also { droppedFrames.incrementAndGet() }
        try {
            val cost = size + RECORD_BYTES
            if (queued.addAndGet(cost) > budget && phase != CONFIGURATION) {
                queued.addAndGet(-cost)
                droppedFrames.incrementAndGet()
                return false
            }
            val copy = ByteArray(size)
            bytes.getBytes(bytes.readerIndex(), copy)
            queue.add(Queued.Frame(lastSeq, clock() - header.startedAt, phase, copy, droppedFrames.getAndSet(0)))
            return true
        } finally {
            inFlight.decrementAndGet()
        }
    }

    fun note(note: ArchiveRecord.Note) {
        if (!enter()) return lostNote()
        try {
            if (queued.addAndGet(RECORD_BYTES) > budget) {
                queued.addAndGet(-RECORD_BYTES)
                return lostNote()
            }
            queue.add(Queued.Note(note, droppedNotes.getAndSet(0)))
        } finally {
            inFlight.decrementAndGet()
        }
    }

    fun lostNote() {
        droppedNotes.incrementAndGet()
    }

    private fun enter(): Boolean {
        inFlight.incrementAndGet()
        if (!closed && failure == null) return true
        inFlight.decrementAndGet()
        return false
    }

    override fun close() {
        closed = true
        LockSupport.unpark(thread)
    }

    fun awaitClosed(millis: Long): Boolean {
        thread.join(millis)
        return !thread.isAlive
    }

    private fun run() {
        open()
        while (true) {
            val item = queue.poll()
            if (item != null) {
                write(item)
                continue
            }
            if (closed && inFlight.get() == 0) {
                generateSequence(queue::poll).forEach(::write)
                break
            }
            if (dirty && clock() - flushed >= FLUSH_MILLIS) attempt { flush() }
            LockSupport.parkNanos(this, IDLE_NANOS)
        }
        attempt {
            val out = out ?: return@attempt
            out.gap(droppedFrames.getAndSet(0), droppedNotes.getAndSet(0))
            this.out = null
            out.end()
        }
    }

    private fun open() = attempt {
        part++
        val path = partFile(first, part)
        Files.createDirectories(path.parent)
        val session = first.name.removeSuffix(ARCHIVE_SUFFIX)
        prune(path.parent, keep - partBytes, except = path).filter { it.name.startsWith(session) }.forEach {
            tell("Deleted ${it.name}, an earlier part of this session, to keep the archives under ${keep shr 20} MiB.")
        }
        val output = ArchiveOutput(path, header.copy(part = part, carried = carried.size))
        out = output
        file = path
        carried.forEach { output.frame(it.seq, it.millis, it.phase, it.bytes) }
        played = false
        flushed = clock()
    }

    private fun write(item: Queued) {
        queued.addAndGet(-item.cost)
        if (out == null) return
        attempt {
            if (item is Queued.Frame && item.phase != CONFIGURATION && played && !configuring && (out?.size ?: 0) >= partBytes) roll()
            val out = out ?: return@attempt
            when (item) {
                is Queued.Frame -> {
                    out.gap(item.gap, 0)
                    out.frame(item.seq, item.millis, item.phase, item.bytes)
                    if (item.phase == CONFIGURATION) {
                        if (!configuring) carried.clear()
                        carried += item
                    }
                    configuring = item.phase == CONFIGURATION
                    played = played || !configuring
                }
                is Queued.Note -> {
                    out.gap(0, item.gap)
                    out.note(item.note)
                }
            }
            dirty = true
            if (clock() - flushed >= FLUSH_MILLIS) flush()
        }
    }

    private fun roll() {
        val out = out ?: return
        this.out = null
        out.end(rolled = true)
        open()
    }

    private fun flush() {
        out?.flush()
        flushed = clock()
        dirty = false
    }

    private fun attempt(work: () -> Unit) {
        try {
            work()
        } catch (e: IOException) {
            if (failure == null) {
                failure = e
                tell("Stopped writing $file: $e. It keeps what came before, and nothing more is recorded until the next join.")
            }
            runCatching { out?.close() }
            out = null
        }
    }
}

class ArchiveReader(private val file: Path) : AutoCloseable {
    private val input = DataInputStream(BufferedInputStream(GZIPInputStream(Files.newInputStream(file), 1 shl 16), 1 shl 16))
    val header: ArchiveHeader

    /** @keep Set once the end marker is read and gzip's trailer checks out past it, which a reader reaches only by reading on. */
    var complete = false
        private set

    var problem: String? = null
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
                    ROLLED -> ArchiveRecord.Rolled
                    END -> null.also { end() }
                    else -> null.also { problem = "it holds a record of unknown kind $tag, so it is damaged" }
                }
            } catch (_: EOFException) {
                null.also { problem = "it ends early, as when the game stopped without closing it" }
            } catch (e: IOException) {
                null.also { problem = "it is damaged: $e" }
            }
            yield(record ?: break)
        }
    }

    private fun end() {
        problem = try {
            if (input.read() == -1) null else "it holds data after its end marker"
        } catch (e: IOException) {
            "its end does not check out: $e"
        }
        complete = problem == null
    }

    override fun close() = input.close()
}

fun prune(dir: Path, keep: Long, except: Path): List<Path> {
    val archives = dir.listDirectoryEntries("*$ARCHIVE_SUFFIX").filter { it != except }.sortedByDescending { it.name }
    var total = except.takeIf(Files::exists)?.fileSize() ?: 0L
    return archives.filter { archive ->
        total += archive.fileSize()
        total > keep && Files.deleteIfExists(archive)
    }
}

/** @keep The client handles scheduled packets in the order the Netty thread scheduled them, one at a time from the head. A link the client never
 * matched, as when it handled the packet before the link was published, is passed over by the next packet that matches within REACH links of the head,
 * and each link passed over is a lost note. */
class Dispatch(capacity: Int = 1 shl 16, private val lost: () -> Unit = {}) {
    private val mask = capacity - 1
    private val hashes = IntArray(capacity)
    private val seqs = IntArray(capacity)

    @Volatile
    private var head = 0L

    @Volatile
    private var tail = 0L

    private var first = -1
    private var tick = 0
    private var last = -1
    private var ordinal = 0

    init {
        require(capacity > 0 && capacity and mask == 0) { "The capacity $capacity is no power of two." }
    }

    fun scheduled(packet: Any, seq: Int): Boolean {
        val at = tail
        if (at - head > mask) return false
        val slot = (at and mask.toLong()).toInt()
        hashes[slot] = System.identityHashCode(packet)
        seqs[slot] = seq
        tail = at + 1
        return true
    }

    fun handling(packet: Any): Int {
        val at = head
        val end = minOf(tail, at + REACH)
        val hash = System.identityHashCode(packet)
        var probe = at
        while (probe < end) {
            val slot = (probe and mask.toLong()).toInt()
            if (hashes[slot] == hash) {
                repeat((probe - at).toInt()) { lost() }
                head = probe + 1
                return seqs[slot]
            }
            probe++
        }
        return -1
    }

    fun tick() {
        tick++
    }

    fun note(seq: Int): ArchiveRecord.Note {
        if (first < 0) first = tick
        if (tick != last) {
            last = tick
            ordinal = 0
        }
        return ArchiveRecord.Note(seq, tick - first, ordinal++)
    }

    private companion object {
        const val REACH = 8
    }
}
