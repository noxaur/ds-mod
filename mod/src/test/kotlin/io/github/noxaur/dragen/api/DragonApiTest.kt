package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.Attack
import io.github.noxaur.dragen.api.boss.AttackId
import io.github.noxaur.dragen.api.boss.dragon.Dive
import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.boss.dragon.Flight
import io.github.noxaur.dragen.api.boss.dragon.Hover
import io.github.noxaur.dragen.api.boss.dragon.Recovery
import io.github.noxaur.dragen.api.world.ZoneName
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.fail

@OptIn(ExperimentalGameApi::class)
class DragonApiTest {
    private fun <T : Any> Known<T>.said(show: (T) -> String) = when (this) {
        is Known.Value -> show(value)
        Known.Unknown -> "unknown"
    }

    private fun Tick.said() = whole.toString()

    private fun Vec3.said() = "(${x.toInt()}, ${y.toInt()}, ${z.toInt()})"

    private fun purge(zone: Known<ZoneName>) = when (zone.orNull()) {
        ZoneName.DragonAltar -> ", the altar purge"
        ZoneName.DragonsDenSpawn -> ", the gate purge"
        else -> ""
    }

    private fun said(phase: Known<DragonPhase>): String = when (val now = phase.orNull()) {
        null -> "Unknown"
        is DragonPhase.Summoning -> "Summoning, ${now.eyesPlaced}/${now.eyesNeeded} eyes"
        is DragonPhase.Arriving -> "Arriving at ${now.spawnTick.said { it.said() }}"
        is DragonPhase.Fighting -> "Fighting " + now.dragons.joinToString { dragon ->
            val moving = when (dragon.movement.orNull()) {
                is Flight -> "flying"
                is Hover -> "hovering"
                is Recovery -> "recovering"
                is Dive -> "diving"
                else -> "unknown"
            }
            "${dragon.type.said { it.name }}, $moving" + (dragon.attack?.let { ", casting ${it.kind.name}" } ?: "")
        }
        is DragonPhase.Respawning -> "Respawning, egg at ${now.eggSpawnTick.said { it.said() }}"
        else -> fail("A phase this transcript does not know: $now")
    }

    @TestFactory
    fun `the dragon API reads each fixture as its transcript says`(): List<DynamicTest> =
        Path.of("src/test/resources/api/dragon").listDirectoryEntries("*.jsonl").sorted().map { fixture ->
            dynamicTest(fixture.nameWithoutExtension) {
                val rig = DragonRig()
                val boss = rig.api
                val text = StringBuilder()
                val lines = ArrayList<String>()
                val attacks = HashMap<AttackId, Attack>()
                fun say(tick: Tick, line: String) {
                    lines += "%6d   %s".format(tick.whole, line)
                }
                val fight = boss.watch()
                val events = boss.events
                events.onEyePlaced { say(it.tick, "An eye was placed, ${it.eyesPlaced}/${it.eyesNeeded}") }
                events.onEyeRemoved { say(it.tick, "An eye was taken back, ${it.eyesPlaced}/${it.eyesNeeded}") }
                events.onSummoned { say(it.tick, "The eyes summoned a dragon, due at ${it.spawnTick.said { tick -> tick.said() }}") }
                events.onSpawned { say(it.tick, "A ${it.dragon.type.said { type -> type.name }} Dragon spawned") }
                events.onAttackStarted {
                    attacks[it.attack.id] = it.attack
                    say(it.tick, "It began ${it.attack.kind.name}, ending at ${it.attack.endTick.said { tick -> tick.said() }}")
                    for (step in it.attack.steps) say(it.tick, "Incoming: ${step.kind.name} at ${step.tick.said()}")
                }
                events.onStepReached { say(it.tick, "${attacks.getValue(it.step.attackId).kind.name} reached its ${it.step.kind.name} beat") }
                events.onAttackEnded { say(it.tick, "${it.attack.kind.name} ended") }
                events.onProjectileAppeared { say(it.tick, "Incoming: ${it.projectile.kind.name} thrown at ${it.projectile.velocity.length.toString().take(4)} blocks a tick") }
                events.onProjectileGone { say(it.tick, "Landed: ${it.projectile.kind.name} thrown at ${it.projectile.velocity.length.toString().take(4)} blocks a tick") }
                events.onStrike { say(it.tick, "Landed: ${it.step?.kind?.name ?: "an unmatched bolt"} at ${it.tick.said()} ${it.position.said()}") }
                events.onDebuffApplied { say(it.tick, "Debuff ${it.debuff.kind.name}") }
                events.onDebuffEnded { say(it.tick, "Debuff ${it.debuff.kind.name} ended") }
                events.onMovementStarted { event -> (event.movement as? Dive)?.let { say(event.tick, "It dove from ${it.from.said()}") } }
                events.onMovementEnded { event ->
                    (event.movement as? Dive)?.let { say(event.tick, "Its dive bottomed at ${it.bottom.said { bottom -> bottom.said() }}" + purge(it.purgeZone)) }
                }
                events.onDespawned { say(it.tick, "The ${it.dragon.type.said { type -> type.name }} Dragon died at ${it.deathSite.said()}") }
                events.onEggRespawning { say(it.tick, "The egg is rebuilding, due at ${it.eggSpawnTick.said { tick -> tick.said() }}") }
                events.onEggSpawned { say(it.tick, "The egg is whole") }
                var shown = ""
                rig.replay { tick ->
                    for (line in lines) text.appendLine(line)
                    lines.clear()
                    val now = said(fight.phase)
                    if (now != shown) text.appendLine("%6d %s".format(tick, now))
                    shown = now
                }.play(fixture)
                rig.system.api.diagnostics.unread.entries.filter { it.value > 0 }.sortedBy { it.key.name }.forEach { (unread, count) -> text.appendLine("${unread.name} = $count") }
                val transcript = text.toString()
                val expected = fixture.resolveSibling(fixture.nameWithoutExtension + ".txt")
                if (!expected.exists()) {
                    expected.writeText(transcript)
                    fail("Wrote $expected. Read it as a player would, and run again if it is right.")
                }
                assertEquals(expected.readText(), transcript, "The dragon API no longer reads $fixture as $expected says. If the new reading is right, delete that file and run again.")
            }
        }
}
