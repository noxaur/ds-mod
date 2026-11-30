package io.github.noxaur.dragen.core.feature.contribute.reportgamedata

import io.github.noxaur.dragen.core.catalog.proposal
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.contribute.Candidates
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.Drop

class ReportGameData(config: DragenConfig) : HasFeature {
    override val feature = Feature(
        config, "report-game-data", Area.ANYWHERE, Store.CONTRIBUTE, "Send game data new to Dragen to its developers, names removed.", default = false,
    )

    /** @keep The contribute layer sets it, since it owns what is sent. The switch hears the lines itself, so a drop is
     * read while the switch is on, whatever other feature is off. */
    var candidates: Candidates? = null

    init {
        feature.line(Drop.head) { text, _ ->
            val drop = Drop.parse(text.plain) ?: return@line
            candidates?.propose(text, Drop::parse, { it.proposal(drop) }) { work, done -> feature.background(work, done) }
        }
    }
}
