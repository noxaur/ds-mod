package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.core.text.Text

sealed interface Message {
    val feature: String
}

data class Notice(override val feature: String, val detail: Text) : Message

data class Alert(override val feature: String, val title: Text, val detail: Text) : Message

data class Voice(override val feature: String, val speaker: String, val line: String, val at: Vec3) : Message
