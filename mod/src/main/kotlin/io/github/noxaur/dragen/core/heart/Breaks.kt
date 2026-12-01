package io.github.noxaur.dragen.core.heart

import kotlin.math.max
import kotlin.math.roundToInt

/** @keep From dragsim.co/wiki/article/mining-formulas and the strengths on /wiki/reference/mining. An ore's instant
 * threshold is twice a plain block's. */
object Breaks {
    private val STRENGTHS = mapOf(
        "minecraft:netherrack" to 8,
        "minecraft:stone" to 15,
        "minecraft:cobblestone" to 20,
        "minecraft:end_stone" to 30,
        "minecraft:small_amethyst_bud" to 200,
        "minecraft:medium_amethyst_bud" to 300,
        "minecraft:large_amethyst_bud" to 400,
        "minecraft:amethyst_cluster" to 400,
        "minecraft:obsidian" to 500,
        "minecraft:amethyst_block" to 600,
        "minecraft:crying_obsidian" to 800,
    )

    fun strength(block: String): Int? = STRENGTHS[block]

    fun serverTicks(strength: Int, speed: Double, ore: Boolean = false): Int = when {
        speed <= 0 -> 200
        speed >= strength * if (ore) 60.0 else 30.0 -> 0
        else -> max(4, (strength * 30 / speed).roundToInt())
    }
}
