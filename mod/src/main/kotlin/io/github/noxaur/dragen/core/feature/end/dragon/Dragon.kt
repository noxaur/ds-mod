package io.github.noxaur.dragen.core.feature.end.dragon

import io.github.noxaur.dragen.core.config.Groups
import io.github.noxaur.dragen.core.feature.end.dragon.dragontimer.DragonTimer
import io.github.noxaur.dragen.core.feature.end.dragon.eyeguard.EyeGuard
import io.github.noxaur.dragen.core.feature.end.dragon.fireballalert.FireballAlert
import io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices.ImmersiveVoices

internal fun Groups.dragon() = group("Dragon") {
    feature(DragonTimer(c))
    feature(FireballAlert(c))
    feature(EyeGuard(c))
    feature(ImmersiveVoices(c))
}
