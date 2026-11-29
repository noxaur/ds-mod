package io.github.noxaur.dragen.core.catalog

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

@Serializable
class CatalogItem(val id: String? = null, val rarity: String? = null, val type: String? = null, val drops: List<String> = emptyList())

class Catalog(val items: Map<String, CatalogItem>, val skipped: List<Exception> = emptyList()) {
    fun knows(item: String): Boolean = item.replaceFirst(PET_LEVEL, "") in items

    companion object {
        val EMPTY = Catalog(emptyMap())

        private const val ROOT = "/assets/dragen/catalog/"
        private val PET_LEVEL = Regex("""^\[Lvl \d+] """)
        private val json = Json { ignoreUnknownKeys = true }

        fun bundled(): Catalog = read { file -> Catalog::class.java.getResourceAsStream(ROOT + file)?.use { it.readBytes().decodeToString() } }

        fun read(file: (name: String) -> String?): Catalog {
            val text = checkNotNull(file("items.json")) { "The catalog has no items.json" }
            val entries = json.decodeFromString(MapSerializer(String.serializer(), JsonElement.serializer()), text)
            val items = HashMap<String, CatalogItem>()
            val skipped = ArrayList<Exception>()
            for ((name, entry) in entries) {
                try {
                    val item = json.decodeFromJsonElement(CatalogItem.serializer(), entry)
                    require(name.isNotBlank() && name.trim() == name) { "items.json names an item \"$name\", which is blank or padded" }
                    require(item.id?.isNotBlank() != false) { "items.json gives $name a blank id" }
                    require(item.drops.none(String::isBlank)) { "items.json gives $name a blank drop tier" }
                    items[name] = item
                } catch (e: IllegalArgumentException) {
                    skipped += e
                }
            }
            return Catalog(items, skipped)
        }
    }
}
