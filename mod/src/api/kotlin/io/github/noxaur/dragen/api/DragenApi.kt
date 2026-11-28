package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.BossApi
import io.github.noxaur.dragen.api.boss.dragon.DragonApi
import io.github.noxaur.dragen.api.boss.dragon.DragonFeed
import io.github.noxaur.dragen.api.boss.dragon.Dragons

/** @keep One root, so a reader finds what it needs by its name: `api.clock.tps`, `api.boss.dragon.cycle`. */
public interface DragenApi {
    public val clock: Clock

    public val boss: BossApi
}

/** @keep The code that builds the system holds its feeds, and hands readers only `api`. */
public class DragenSystem(wall: () -> Long = System::currentTimeMillis) {
    private val measured = MeasuredClock(wall)
    private val dragons = Dragons(measured)

    public val api: DragenApi = object : DragenApi {
        override val clock: Clock = measured
        override val boss: BossApi = object : BossApi {
            override val dragon: DragonApi = dragons
        }
    }

    public val clock: ClockFeed get() = measured.feed

    public val dragon: DragonFeed get() = dragons
}
