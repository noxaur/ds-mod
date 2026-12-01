package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.activity.Activities
import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.api.dragon.DragonFight
import io.github.noxaur.dragen.api.dragon.Dragons
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.world.World

public class GameApi internal constructor(
    public val clock: GameClock,
    public val dragon: DragonFight,
    public val world: World,
    public val diagnostics: Diagnostics,
    private val activities: Activities,
) {
    /** @keep Null while the player is doing nothing the API can tell. */
    public val activity: Activity? get() = activities.current
}

/** @keep `bosses` names the slayer boss of a quest's mob kind, such as `Revenant Horror` for `Zombies`, from the mod's catalog, or null when the catalog doesn't know it. */
public class GameSystem(bosses: (mobs: String) -> String? = { null }, wall: () -> Long) {
    public constructor() : this(wall = System::currentTimeMillis)

    private val measured = GameClock(wall)
    private val counts = Counts()
    private val dragons = Dragons(measured, counts)
    private val activities = Activities(measured, bosses)

    public val api: GameApi = GameApi(measured, DragonFight(dragons), World(), Diagnostics(counts), activities)

    public val clock: ClockFeed = ClockFeed(measured)

    /** @keep For a tool that needs the scan without reading the dragon, such as a capture that records what the API saw. */
    public fun holdDragon(): AutoCloseable = dragons.hold()

    /** @keep Counts every read of the dragon, so the mod can tell which readouts read the game's live state. */
    public val reads: Long get() = dragons.reads

    public val feed: GameFeed = GameFeed(listOf(dragons, activities), counts)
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
