package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.Player
import io.github.noxaur.dragen.api.Vec3

/** @keep The kind is the name the server's chat gives the eye, so one the API has no constant for still arrives by that name. */
@JvmInline
public value class EyeKind internal constructor(public val name: String) {
    public companion object {
        public val SummoningEye: EyeKind = EyeKind("Summoning Eye")
        public val GoldenEye: EyeKind = EyeKind("Golden Eye")
    }
}

/** @keep The altar's frame shows that an eye sits in it, and the chat line on the same tick says who placed it and which eye.
 * An eye placed before the API saw it, or one of two placed on the same tick, has no known placer or kind, since which frame
 * each chat line filled can't be told. Its position is unknown when the API knows the eye only from chat. */
public class PlacedEye internal constructor(public val position: Known<Vec3>, public val placer: Known<Player>, public val kind: Known<EyeKind>) {
    override fun toString(): String = "Eye(${placer.orNull() ?: "unknown"}, ${kind.orNull()?.name ?: "unknown"})"
}
