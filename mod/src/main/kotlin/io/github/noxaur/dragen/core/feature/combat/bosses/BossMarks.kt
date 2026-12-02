package io.github.noxaur.dragen.core.feature.combat.bosses

import io.github.noxaur.dragen.api.dragon.DragonPhase
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.game.Boss
import io.github.noxaur.dragen.core.game.BossKind
import io.github.noxaur.dragen.core.world.Mark

class BossMarks(private val feature: Feature, private val claim: SlayerClaim, key: String, verb: String, private val mark: (entity: Int, label: String) -> Mark) {
    val dragons = feature.switch("${key}Dragons", "Dragons", "$verb the End's dragons.", default = true)
    val protector = feature.switch("${key}Protector", "Endstone Protector", "$verb the Endstone Protector.", default = true)
    val yourSlayer = feature.switch("${key}YourSlayer", "Your Slayer Boss", "$verb the slayer boss you spawned.", default = true)
    val otherSlayers = feature.switch("${key}OtherSlayers", "Other Slayer Bosses", "$verb slayer bosses other players spawned.", default = false)

    init {
        feature.readEntities(*Boss.FILTERS.toTypedArray())
        claim.follow(feature)
    }

    fun marks(): List<Mark> = dragonMarks() + entityMarks()

    private fun dragonMarks(): List<Mark> {
        if (!dragons.value) return emptyList()
        val fight = feature.api.dragon.phase as? DragonPhase.Fighting ?: return emptyList()
        return fight.dragons.map { dragon -> mark(dragon.entity, dragon.type?.let { "${it.name} Dragon" } ?: "Dragon") }
    }

    private fun entityMarks(): List<Mark> = feature.entities.mapNotNull(Boss::parse).filter { boss ->
        when (boss.kind) {
            BossKind.PROTECTOR -> protector.value
            BossKind.SLAYER -> if (claim.owns(feature, boss)) yourSlayer.value else otherSlayers.value
        }
    }.map { mark(it.id, it.label) }
}
