package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.core.feature.hud.performancestats.PerformanceStats
import io.github.noxaur.dragen.core.feature.hud.performancestats.Stat
import io.github.noxaur.dragen.core.feature.hud.performancestats.StatsLayout
import io.github.noxaur.dragen.core.feature.hud.performancestats.StatsLook
import io.github.noxaur.dragen.core.text.Role
import io.github.noxaur.dragen.core.text.Text
import io.github.noxaur.dragen.core.text.fixed
import io.github.noxaur.dragen.edge.DragenClient
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import kotlin.math.abs

class PerformanceStatsTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        val performanceStats = DragenClient.feature<PerformanceStats>()
        context.runOnClient<Nothing> { performanceStats.feature.enabled = true }
        try {
            context.worldBuilder().create().use { world ->
                fun shown() = context.computeOnClient<List<Text>, Nothing> {
                    DragenClient.game.readouts.single { it.feature.id == ID }.hud?.rows?.map { it.text }.orEmpty()
                }
                fun line() = shown().joinToString(" / ") { it.plain }

                context.waitFor { SHOWN.matches(line()) }
                context.takeScreenshot("performance-stats")

                fun tps() = shown().lastOrNull()?.plain?.let(RATE::matchEntire)?.groupValues?.get(1)?.toDouble()

                context.runOnClient<Nothing> { performanceStats.layout.value = StatsLayout.COLUMN }
                context.waitFor { shown().map { it.plain.substringBefore(':') } == Stat.entries.map { it.toString() } }
                // @keep A cold start can already read low, so the slowdown counts once the reading falls a whole tick below where tick rate 5 found it, in the colour its value earns.
                val before = checkNotNull(tps()) { "TPS is not shown before the slowdown: ${line()}" }
                world.server.runCommand("tick rate 5")
                context.waitFor {
                    val now = tps() ?: return@waitFor false
                    val role = if (now < TPS_BAD) Role.BAD else if (now < TPS_WARNING) Role.WARNING else return@waitFor false
                    now <= before - 1.0 && shown().last().spans.any { it.text.trim() == fixed(now, 1) && it.rgb == role.rgb }
                }
                check(shown().map { it.plain.substringBefore(':') } == Stat.entries.map { it.toString() }) { "The column does not list FPS, Ping and TPS: ${line()}" }
                context.takeScreenshot("performance-stats-slow")
                world.server.runCommand("tick rate 20")
                world.server.runCommand("gamemode creative @a")
                // @keep Vanilla logs every answer to a ping request, so an empty log means none was asked.
                context.runOnClient<Nothing> {
                    performanceStats.look.value = StatsLook.CLEAR
                    performanceStats.values.value = listOf(Stat.FPS, Stat.TPS)
                    it.debugOverlay.pingLogger.reset()
                }
                world.server.runCommand("execute in minecraft:the_nether run tp @a 0 100 0")
                context.waitFor { shown().lastOrNull()?.plain == "TPS: -" }

                // @keep The hop clears the HUD's window, so the server's own rate is read from that tick and both cover the same span, a slow start included.
                val served = ArrayDeque<Pair<Long, Long>>()
                fun serverRate(): Double? {
                    val now = world.server.computeOnServer<Pair<Long, Long>, Nothing> { it.overworld().gameTime to System.nanoTime() }
                    served.addLast(now)
                    while (now.second - served.first().second > WINDOW_NANOS) served.removeFirst()
                    val span = now.second - served.first().second
                    if (span < MIN_SPAN_NANOS) return null
                    return ((now.first - served.first().first) * 1e9 / span).coerceIn(0.0, 20.0)
                }
                serverRate()
                var seen = ""
                val agreed = (1..WAIT_TICKS).any {
                    context.waitTick()
                    val tps = tps()
                    val server = serverRate()
                    seen = "the HUD shows ${line()} and the server ran ${server?.let { "%.2f".format(it) } ?: "too briefly to measure"} ticks a second"
                    tps != null && server != null && abs(tps - server) <= TPS_TOLERANCE
                }
                check(agreed) { "The HUD's TPS never came within $TPS_TOLERANCE of the server's own rate: $seen" }
                context.waitForScreen(null)
                context.takeScreenshot("performance-stats-clear")
                check(context.computeOnClient<Int, Nothing> { it.debugOverlay.pingLogger.size() } == 0) { "The mod asked for ping while Ping was not shown" }
                check(shown().map { it.plain.substringBefore(':') } == listOf("FPS", "TPS")) { "Ping is still shown: ${line()}" }
            }
        } finally {
            context.runOnClient<Nothing> {
                performanceStats.feature.enabled = false
                performanceStats.layout.value = StatsLayout.ROW
                performanceStats.look.value = StatsLook.PLATE
                performanceStats.values.value = Stat.entries
            }
        }
    }

    private companion object {
        const val ID = "performance-stats"
        val SHOWN = Regex("""FPS: \d+ {3}Ping: \d+ ms {3}TPS: \d+\.\d""")

        /** @keep The HUD rounds to 0.1 and stamps each time packet on a client frame, up to about 60 ms late at either end of a window of at least 5 s, which is 2.4% or under 0.5 at 20 TPS. */
        const val TPS_TOLERANCE = 0.5

        const val WINDOW_NANOS = 10_000_000_000L
        const val MIN_SPAN_NANOS = 5_000_000_000L

        const val WAIT_TICKS = 200
        val RATE = Regex("""TPS: (\d+\.\d)""")

        /** @keep The thresholds Performance Stats colours TPS by, kept private there. */
        const val TPS_WARNING = 18.0
        const val TPS_BAD = 12.0
    }
}
