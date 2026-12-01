package io.github.noxaur.dragen.core.catalog

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

@Serializable
class CatalogItem(val id: String? = null, val rarity: String? = null, val type: String? = null, val drops: List<String> = emptyList())

@Serializable
class CatalogSlayer(val boss: String? = null)

class Catalog(val items: Map<String, CatalogItem>, val skipped: List<Exception> = emptyList(), val slayers: Map<String, CatalogSlayer> = emptyMap()) {
    fun knows(name: String): Boolean = name in items

    companion object {
        val EMPTY = Catalog(emptyMap())

        private const val ROOT = "/assets/dragen/catalog/"
        private val json = Json { ignoreUnknownKeys = true }

        fun bundled(): Catalog = read { file -> Catalog::class.java.getResourceAsStream(ROOT + file)?.use { it.readBytes().decodeToString() } }

        fun read(file: (name: String) -> String?): Catalog {
            val skipped = ArrayList<Exception>()
            val items = entries(checkNotNull(file("items.json")) { "The catalog has no items.json" }, "items.json", CatalogItem.serializer(), skipped) { name, item ->
                require(item.id?.isNotBlank() != false) { "items.json gives $name a blank id" }
                require(item.drops.none(String::isBlank)) { "items.json gives $name a blank drop tier" }
            }
            val slayers = file("slayers.json")?.let { text ->
                entries(text, "slayers.json", CatalogSlayer.serializer(), skipped) { mobs, slayer -> require(slayer.boss?.isNotBlank() != false) { "slayers.json gives $mobs a blank boss" } }
            }
            return Catalog(items, skipped, slayers ?: emptyMap())
        }

        private fun <T> entries(text: String, file: String, serializer: KSerializer<T>, skipped: MutableList<Exception>, check: (name: String, entry: T) -> Unit): Map<String, T> {
            val read = HashMap<String, T>()
            for ((name, entry) in json.decodeFromString(MapSerializer(String.serializer(), JsonElement.serializer()), text)) {
                try {
                    val value = json.decodeFromJsonElement(serializer, entry)
                    require(name.isNotBlank() && name.trim() == name) { "$file names an entry \"$name\", which is blank or padded" }
                    check(name, value)
                    read[name] = value
                } catch (e: IllegalArgumentException) {
                    skipped += e
                }
            }
            return read
        }
    }
}
