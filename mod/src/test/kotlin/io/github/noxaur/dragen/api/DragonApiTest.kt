package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.dragon.AttackEnded
import io.github.noxaur.dragen.api.dragon.AttackStarted
import io.github.noxaur.dragen.api.dragon.DebuffApplied
import io.github.noxaur.dragen.api.dragon.DebuffEnded
import io.github.noxaur.dragen.api.dragon.DragonDespawned
import io.github.noxaur.dragen.api.dragon.DragonSpawned
import io.github.noxaur.dragen.api.dragon.EggRespawning
import io.github.noxaur.dragen.api.dragon.EggSpawned
import io.github.noxaur.dragen.api.dragon.EyePlaced
import io.github.noxaur.dragen.api.dragon.EyeRemoved
import io.github.noxaur.dragen.api.dragon.MovementEnded
import io.github.noxaur.dragen.api.dragon.MovementStarted
import io.github.noxaur.dragen.api.dragon.ProjectileAppeared
import io.github.noxaur.dragen.api.dragon.ProjectileGone
import io.github.noxaur.dragen.api.dragon.StepReached
import io.github.noxaur.dragen.api.dragon.Strike
import io.github.noxaur.dragen.api.dragon.Summoned
import io.github.noxaur.dragen.api.dragon.Attack
import io.github.noxaur.dragen.api.dragon.AttackId
import io.github.noxaur.dragen.api.dragon.Dive
import io.github.noxaur.dragen.api.dragon.DragonPhase
import io.github.noxaur.dragen.api.dragon.Flight
import io.github.noxaur.dragen.api.dragon.Hover
import io.github.noxaur.dragen.api.dragon.Recovery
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
    private fun <T : Any> T?.said(show: (T) -> String) = this?.let(show) ?: "unknown"

    private fun Tick.said() = whole.toString()

    private fun Vec3.said() = "(${x.toInt()}, ${y.toInt()}, ${z.toInt()})"

    private fun purge(zone: ZoneName?) = when (zone) {
        ZoneName.DragonAltar -> ", the altar purge"
        ZoneName.DragonsDenSpawn -> ", the gate purge"
        else -> ""
    }

    private fun said(phase: DragonPhase?): String = when (val now = phase) {
        null -> "Unknown"
        is DragonPhase.Summoning -> "Summoning, ${now.eyesPlaced}/${now.eyesNeeded} eyes"
        is DragonPhase.Arriving -> "Arriving at ${now.spawnTick.said { it.said() }}"
        is DragonPhase.Fighting -> "Fighting " + now.dragons.joinToString { dragon ->
            val moving = when (dragon.movement) {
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
                val fight = boss
                        boss.on<EyePlaced> { say(it.tick, "An eye was placed, ${it.eyesPlaced}/${it.eyesNeeded}") }
                boss.on<EyeRemoved> { say(it.tick, "An eye was taken back, ${it.eyesPlaced}/${it.eyesNeeded}") }
                boss.on<Summoned> { say(it.tick, "The eyes summoned a dragon, due at ${it.spawnTick.said { tick -> tick.said() }}") }
                boss.on<DragonSpawned> { say(it.tick, "A ${it.dragon.type.said { type -> type.name }} Dragon spawned") }
                boss.on<AttackStarted> {
                    attacks[it.attack.id] = it.attack
                    say(it.tick, "It began ${it.attack.kind.name}, ending at ${it.attack.endTick.said { tick -> tick.said() }}")
                    for (step in it.attack.steps) say(it.tick, "Incoming: ${step.kind.name} at ${step.tick.said()}")
                }
                boss.on<StepReached> { say(it.tick, "${attacks.getValue(it.step.attackId).kind.name} reached its ${it.step.kind.name} beat") }
                boss.on<AttackEnded> { say(it.tick, "${it.attack.kind.name} ended") }
                boss.on<ProjectileAppeared> { say(it.tick, "Incoming: ${it.projectile.kind.name} thrown at ${it.projectile.velocity.length.toString().take(4)} blocks a tick") }
                boss.on<ProjectileGone> { say(it.tick, "Landed: ${it.projectile.kind.name} thrown at ${it.projectile.velocity.length.toString().take(4)} blocks a tick") }
                boss.on<Strike> { say(it.tick, "Landed: ${it.step?.kind?.name ?: "an unmatched bolt"} at ${it.tick.said()} ${it.position.said()}") }
                boss.on<DebuffApplied> { say(it.tick, "Debuff ${it.debuff.kind.name}") }
                boss.on<DebuffEnded> { say(it.tick, "Debuff ${it.debuff.kind.name} ended") }
                boss.on<MovementStarted> { event -> (event.movement as? Dive)?.let { say(event.tick, "It dove from ${it.from.said()}") } }
                boss.on<MovementEnded> { event ->
                    (event.movement as? Dive)?.let { say(event.tick, "Its dive bottomed at ${it.bottom.said { bottom -> bottom.said() }}" + purge(it.purgeZone)) }
                }
                boss.on<DragonDespawned> { say(it.tick, "The ${it.dragon.type.said { type -> type.name }} Dragon died at ${it.deathSite.said()}") }
                boss.on<EggRespawning> { say(it.tick, "The egg is rebuilding, due at ${it.eggSpawnTick.said { tick -> tick.said() }}") }
                boss.on<EggSpawned> { say(it.tick, "The egg is whole") }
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
