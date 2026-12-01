package io.github.noxaur.dragen.core.feature.end.trackers.zealottracker

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.Drop
import io.github.noxaur.dragen.core.game.Killed
import io.github.noxaur.dragen.core.hud.HudBlock
import kotlinx.serialization.Serializable
import io.github.noxaur.dragen.core.text.fixed
import io.github.noxaur.dragen.core.text.perHour

@Serializable
data class ZealotDrops(val drops: Map<String, Int> = emptyMap(), val kills: Int = 0)

class ZealotTracker(config: DragenConfig) : HasFeature {
    override val feature = Feature(
        config, "zealot-tracker", Area.END, Store.END, "Count your Summoning Eyes and zealot kills, per hour and all-time.", hud = ::hud,
        activity = Activity.Zealots::class,
    )

    private val allTime = feature.profiled(ZealotDrops())
    private var session = emptyMap<String, Int>()
    private var kills = 0

    init {
        feature.on<Killed> { killed, _ ->
            if (!Activity.Zealots.isZealot(killed.name.plain)) return@on
            kills++
            allTime.value = allTime.value.copy(kills = allTime.value.kills + 1)
        }
        feature.line(Drop.head, Drop::parse) { drop, _ ->
            val name = drop.item
            session += name to (session[name] ?: 0) + 1
            allTime.value = allTime.value.copy(drops = allTime.value.drops.let { it + (name to (it[name] ?: 0) + 1) })
        }
    }

    fun hud(now: Long): HudBlock? {
        val eyes = session[EYE] ?: 0
        val grinding = feature.heldMillis(now)
        return feature.block {
            row("Eyes") { value(eyes.toLong()) }
            row("Eyes per Hour") { value(if (grinding >= MIN_RATE_MILLIS) fixed(perHour(eyes.toDouble(), grinding), 1) else "-") }
            row("All-Time Eyes") { value((allTime.value.drops[EYE] ?: 0).toLong()) }
            if (kills > 0) {
                row("Kills") { value(kills.toLong()); muted(" (${allTime.value.kills} all-time)") }
                if (eyes > 0) row("Kills per Eye") { value(fixed(kills.toDouble() / eyes, 1)) }
            }
            for ((name, count) in session) {
                if (name == EYE) continue
                row(name) {
                    value(count.toLong())
                    muted(" (${allTime.value.drops.getValue(name)} all-time)")
                }
            }
        }
    }

    private companion object {
        const val EYE = "Summoning Eye"
        const val MIN_RATE_MILLIS = 60_000L
    }
}
