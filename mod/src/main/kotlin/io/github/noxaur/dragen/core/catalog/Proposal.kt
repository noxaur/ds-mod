package io.github.noxaur.dragen.core.catalog

import io.github.noxaur.dragen.core.game.Drop
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray

/** @keep What a line showed that one catalog file lacks: a whole entry, or a value one of its fields lacks. The fields are
 * written as the catalog writes them, and a list holds the values to add, so a reviewer or a script can merge them. What
 * was read off the line goes beside them, under the words the code uses, so a reviewer sees what the proposal rests on.
 * Why it is proposed is left to the reviewer's tools, which compare it with the catalog they hold. */
class Proposal(val catalog: String, val key: String, val fields: JsonObject, val source: String, val read: Map<String, String>) {
    val id get() = Triple(catalog, key, fields)
}

fun Catalog.proposal(drop: Drop): Proposal? {
    val key = drop.catalogName
    val entry = items[key]
    if (entry != null && drop.tier in entry.drops) return null
    val fields = buildJsonObject { putJsonArray("drops") { add(drop.tier) } }
    return Proposal("items", key, fields, "drop", mapOf("tier" to drop.tier, "item" to drop.item))
}
