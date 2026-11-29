@file:OptIn(ExperimentalGameApi::class)

package io.github.noxaur.dragen.debug.dragon

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.BossId
import io.github.noxaur.dragen.api.boss.dragon.Dragon
import io.github.noxaur.dragen.api.boss.dragon.Recovery
import kotlin.math.hypot
import kotlin.math.roundToInt

/** @keep `confidence` is null while the error table has no cell for the basis, and `miss` is the shot's own shortfall joined with the median error of that cell. */
data class Aimed(val part: String, val shot: Shot, val aimPoint: Vec3, val at: Box, val basis: Basis, val ahead: Int, val confidence: Double?, val miss: Double, val samples: Int)

/** @keep The server shows the arrow two flight ticks after the click, one client tick later, so a flight of n ticks arrives n - 1 client ticks from now. */
class AimTracker {
    private val forecasts = HashMap<BossId, Forecast>()
    private var seen = Long.MIN_VALUE
    private var solved: Map<BossId, List<Aimed>> = emptyMap()

    val solutions: Map<BossId, List<Aimed>> get() = solved

    fun observe(dragons: List<Dragon>, now: Tick, eye: Vec3?) {
        if (now.whole == seen) return
        seen = now.whole
        forecasts.keys.retainAll(dragons.map { it.id }.toSet())
        solved = dragons.associate { dragon ->
            val forecast = forecasts.getOrPut(dragon.id) { Forecast() }
            forecast.observe(dragon.position)
            dragon.id to if (eye == null) emptyList() else aim(dragon, forecast, Tick.of(now.whole), eye)
        }
    }

    private fun aim(dragon: Dragon, forecast: Forecast, now: Tick, eye: Vec3): List<Aimed> {
        val movement = dragon.movement.orNull() ?: return emptyList()
        val endsIn = Forecast.endsIn(now, dragon.attack?.endTick?.orNull())
        val since = (movement as? Recovery)?.let { (now - it.startTick).ticks.toInt() } ?: 0
        val path = forecast.positions(movement, endsIn, since, HORIZON)
        if (path.isEmpty()) return emptyList()
        val here = path.first()
        return listOf("body", "head").mapNotNull { name ->
            val part = dragon.hitBoxes.firstOrNull { it.part.name == name } ?: return@mapNotNull null
            val shot = Aim.solve(eye) { flight ->
                val ahead = (flight - 1).coerceIn(0.0, HORIZON - 1.0)
                val whole = ahead.toInt()
                val f = ahead - whole
                val moved = path[whole] + (path[whole + 1] - path[whole]) * f - here
                part.box.center() + moved
            }
            val ahead = (shot.flight - 1).roundToInt().coerceAtLeast(0)
            val basis = Forecast.basis(movement, endsIn, ahead)
            val cell = ErrorTable.at(basis, ahead)
            val confidence = cell?.let { if (name == "head") it.head else it.body }
            Aimed(name, shot, shot.aimPoint(eye), boxAround(shot.arrival, part.box.width(), part.box.height()), basis, ahead, confidence, hypot(shot.miss, cell?.median ?: 0.0), cell?.samples ?: 0)
        }
    }

    private companion object {
        const val HORIZON = 61
    }
}
