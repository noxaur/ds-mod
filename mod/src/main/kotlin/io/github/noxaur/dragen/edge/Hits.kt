package io.github.noxaur.dragen.edge

import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.Hit
import io.github.noxaur.dragen.edge.input.InputApproved
import io.github.noxaur.dragen.edge.input.Refusals
import net.minecraft.client.Minecraft
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart
import net.minecraft.world.entity.decoration.ArmorStand

object Hits {
    private lateinit var game: Game

    fun bind(game: Game) {
        this.game = game
    }

    @InputApproved(reaches = ["Refusals.attackEntity"])
    fun register() {
        Refusals.attackEntity().register { player, level, _, aimed, _ ->
            // @keep The player hits the dragon through one of its parts, which is no living entity, so the hit counts on the dragon itself.
            val entity = (aimed as? EnderDragonPart)?.parentMob ?: aimed
            // @keep Fabric runs this on both sides in singleplayer, and only the client's own player's attack is the player's hit.
            if (level.isClientSide && player === Minecraft.getInstance().player && entity is LivingEntity && entity !is ArmorStand &&
                game.wants(Hit::class.java)
            ) {
                game.post(System.currentTimeMillis(), Hit(entity.typeId))
            }
            InteractionResult.PASS
        }
    }
}
