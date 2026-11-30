package io.github.noxaur.dragen.core.contribute

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContractTest {
    private val paths = Json.parseToJsonElement(Path.of("../api/openapi.json").readText()).jsonObject.getValue("paths").jsonObject

    private fun payload(path: String) = paths.getValue(path).jsonObject.getValue("post").jsonObject
        .at("requestBody", "content", "application/json", "schema", "properties")

    private fun JsonElement.at(vararg keys: String): JsonElement = keys.fold(this) { node, key -> node.jsonObject.getValue(key) }

    private fun JsonElement.max(key: String) = jsonObject.getValue(key).jsonPrimitive.int

    private fun within(mod: Int, contract: Int, what: String) = assertTrue(mod <= contract, "$what: the mod keeps $mod, the contract takes $contract")

    @Test
    fun `an item sighting the mod keeps fits the contract`() {
        val items = payload("/v1/contrib/items").at("items")
        within(Batch.MAX_BATCH, items.max("maxItems"), "items")
        val fields = items.at("items", "properties")
        for (id in listOf("entry", "material", "itemModel", "skinId")) within(ItemSightings.MAX_ID, fields.at(id).max("maxLength"), id)
        within(ItemSightings.MAX_TEXTURE, fields.at("skullTexture").max("maxLength"), "skullTexture")
        within(ItemSightings.MAX_LORE, fields.at("lore").max("maxItems"), "lore")
        for (line in listOf(fields.at("name"), fields.at("lore", "items"))) {
            within(ItemSightings.MAX_LINE_SPANS, line.max("maxItems"), "spans")
            within(ItemSightings.MAX_SPAN_TEXT, line.at("items", "properties", "text").max("maxLength"), "span text")
        }
    }

    /** @keep Reads the contract's schema into the mod's own shape, and fails on a keyword the shape can't hold, so a bound
     * the backend adds can't pass unseen. */
    private fun shape(node: JsonElement): Shape {
        val schema = node.jsonObject
        val int = { key: String -> schema[key]?.jsonPrimitive?.int }
        schema["anyOf"]?.let { options -> return Shape.AnyOf(options.jsonArray.map(::shape)) }
        val type = schema.getValue("type").jsonPrimitive.content
        val known = mapOf(
            "string" to setOf("maxLength", "pattern"),
            "number" to emptySet(),
            "boolean" to setOf("enum"),
            "array" to setOf("items", "maxItems"),
            "object" to setOf("properties", "required", "patternProperties", "additionalProperties", "minProperties", "maxProperties"),
        )
        val unknown = schema.keys - "type" - known.getValue(type)
        assertTrue(unknown.isEmpty(), "the mod's shape has no word for $unknown in $schema")
        return when (type) {
            "string" -> Shape.Text(int("maxLength"), schema["pattern"]?.jsonPrimitive?.content)
            "number" -> Shape.Number
            "boolean" -> Shape.Flag(schema["enum"]?.jsonArray?.single()?.jsonPrimitive?.boolean)
            "array" -> Shape.Many(shape(schema.getValue("items")), int("maxItems"))
            else -> {
                assertEquals("false", schema["additionalProperties"]?.toString(), "an object that takes any key")
                Shape.Record(
                    schema["properties"]?.jsonObject.orEmpty().mapValues { (_, value) -> shape(value) },
                    schema["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }.toSet(),
                    schema["patternProperties"]?.jsonObject?.entries?.single()?.let { (pattern, value) -> pattern to shape(value) },
                    int("minProperties"),
                    int("maxProperties"),
                )
            }
        }
    }

    @Test
    fun `a candidate the mod queues is checked against every bound of the contract`() {
        val candidates = payload("/v1/contrib/candidates").at("candidates")
        within(Batch.MAX_BATCH, candidates.max("maxItems"), "candidates")
        assertEquals(shape(candidates.at("items")), Candidates.CONTRACT)
    }

    @Test
    fun `an unknown the mod keeps fits the contract`() {
        val sightings = payload("/v1/contrib/unknowns").at("sightings")
        within(Batch.MAX_BATCH, sightings.max("maxItems"), "sightings")
        val fields = sightings.at("items", "properties")
        within(Unknowns.MAX_KIND, fields.at("kind").max("maxLength"), "kind")
        within(Unknowns.MAX_SIGNATURE, fields.at("signature").max("maxLength"), "signature")
        within(Unknowns.MAX_SAMPLE, fields.at("sample").max("maxLength"), "sample")
    }
}
