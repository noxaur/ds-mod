package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

data class Room(
    val decaySeconds: Float,
    val reverb: Float,
    val delaySeconds: Float,
    val echoSeconds: Float,
    val echoSpreadSeconds: Float,
    val echo: Float,
    val repeats: Float,
    val clarity: Float,
    val level: Float,
) {
    companion object {
        const val REACH_BLOCKS = 64.0

        /** @keep Blocks are taken as metres, the scale OpenAL's distances and Minecraft's sound positions share. */
        private const val SOUND_SPEED = 343.0

        fun of(wallDistances: List<Double?>, walls: Int): Room {
            val hits = wallDistances.filterNotNull().sorted()
            val enclosed = if (wallDistances.isEmpty()) 0.0 else hits.size.toDouble() / wallDistances.size
            val size = if (hits.isEmpty()) REACH_BLOCKS else hits.average()
            val blocked = walls.coerceIn(0, MAX_WALLS)
            val nearest = hits.firstOrNull()
            val farthest = hits.lastOrNull()
            return Room(
                decaySeconds = (1.6 + 2.4 * enclosed * (size / 24).coerceIn(0.25, 1.0)).toFloat(),
                reverb = (0.18 + 0.27 * enclosed).toFloat(),
                delaySeconds = (2 * size / SOUND_SPEED).coerceAtMost(0.3).toFloat(),
                echoSeconds = ((nearest ?: 0.0) * 2 / SOUND_SPEED).coerceAtMost(MAX_ECHO).toFloat(),
                echoSpreadSeconds = (((farthest ?: 0.0) - (nearest ?: 0.0)) * 2 / SOUND_SPEED).coerceAtMost(MAX_ECHO_SPREAD).toFloat(),
                echo = if (nearest == null) 0f else (0.2 + 0.25 * enclosed).toFloat(),
                repeats = (0.15 + 0.35 * enclosed).toFloat(),
                clarity = Math.pow(0.4, blocked.toDouble()).coerceAtLeast(0.05).toFloat(),
                level = (1 - 0.12 * blocked).coerceAtLeast(0.35).toFloat(),
            )
        }

        private const val MAX_WALLS = 5
        private const val MAX_ECHO = 0.207
        private const val MAX_ECHO_SPREAD = 0.404
    }
}
