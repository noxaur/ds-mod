package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonBoss
import io.github.noxaur.dragen.api.boss.dragon.Dragons
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.world.World

/** @keep One root, so a reader finds what it needs by its name: `api.clock.tps`, `api.dragon.phase`. A class with an internal constructor, so no reader can build or extend one. */
public class GameApi internal constructor(
    public val clock: GameClock,
    public val dragon: DragonBoss,
    public val world: World,
    public val diagnostics: Diagnostics,
)

/** @keep The code that builds the system holds its feeds, and hands readers only `api`. */
public class GameSystem(wall: () -> Long) {
    public constructor() : this(System::currentTimeMillis)

    private val measured = GameClock(wall)
    private val counts = Counts()
    private val dragons = Dragons(measured, counts)

    public val api: GameApi = GameApi(measured, DragonBoss(dragons, dragons.events), World(), Diagnostics(counts))

    public val clock: ClockFeed = ClockFeed(measured)

    /** @keep For a tool that needs the scan without reading the dragon, such as a capture that records what the API saw. */
    public fun holdDragon(): AutoCloseable = dragons.hold()

    /** @keep Counts every read of the dragon, so the mod can tell which readouts read the game's live state. */
    public val reads: Long get() = dragons.reads

    public val feed: GameFeed = GameFeed(listOf(dragons), counts)
}

/** @keep What the API saw that it could not read or that disagreed with itself, counted so a server change shows up rather than being settled quietly. */
public class Diagnostics internal constructor(private val counts: Counts) {
    public val unread: Map<Unread, Int> get() = Unread.all.associateWith { counts.of(it) }
}

@JvmInline
public value class Unread internal constructor(public val name: String) {
    public companion object {
        public val Callout: Unread = Unread("unread.callout")
        public val TypeDisagreed: Unread = Unread("disagree.type")
        public val EyesDisagreed: Unread = Unread("disagree.eyes")
        public val HandlerFailed: Unread = Unread("handler.failed")
        public val AreaFailed: Unread = Unread("area.failed")

        internal val all: List<Unread> = listOf(Callout, TypeDisagreed, EyesDisagreed, HandlerFailed, AreaFailed)
    }
}

internal class Counts {
    private val seen = HashMap<Unread, Int>()

    fun of(unread: Unread): Int = seen[unread] ?: 0

    fun count(unread: Unread) {
        seen.merge(unread, 1, Int::plus)
    }
}

/** @keep Facts that may change in a minor release. Using one needs an opt-in, so a feature that relies on it says so. */
@RequiresOptIn(level = RequiresOptIn.Level.WARNING)
@Retention(AnnotationRetention.BINARY)
public annotation class ExperimentalGameApi

/** @keep Closing is safe twice and safe inside a listener. */
public abstract class Subscription internal constructor() : AutoCloseable {
    abstract override fun close()
}

internal class Held(private val release: () -> Unit) : Subscription() {
    private var open = true

    override fun close() {
        if (!open) return
        open = false
        release()
    }
}

/** @keep A snapshot is built at most once per fold and only when read, so this counts folds and a memo rebuilds when it moved. */
internal class Generation {
    var folds = 0L
        private set

    fun fold() {
        folds++
    }
}

internal class Memo<T : Any>(private val generation: Generation, private val build: () -> T) {
    private var at = -1L
    private var held: T? = null

    fun get(): T {
        held?.let { if (at == generation.folds) return it }
        return build().also {
            held = it
            at = generation.folds
        }
    }
}
