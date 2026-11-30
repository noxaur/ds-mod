package io.github.noxaur.dragen.core.contribute

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** @keep A JSON shape in the words `api/openapi.json` uses, so a test reads the contract into one and compares the two
 * whole. The backend refuses a request for good when one entry breaks it, so the mod checks each entry before queuing it. */
internal sealed interface Shape {
    fun fits(json: JsonElement): Boolean

    data class Text(val maxLength: Int? = null, val pattern: String? = null) : Shape {
        private val regex = pattern?.let(::likeJavaScript)

        override fun fits(json: JsonElement) = json is JsonPrimitive && json.isString &&
            (maxLength == null || json.content.length <= maxLength) && regex?.containsMatchIn(json.content) != false
    }

    data object Number : Shape {
        override fun fits(json: JsonElement) = json is JsonPrimitive && !json.isString && json.doubleOrNull?.isFinite() == true
    }

    data class Flag(val only: Boolean? = null) : Shape {
        override fun fits(json: JsonElement) = json is JsonPrimitive && !json.isString && json.booleanOrNull.let { it != null && (only == null || it == only) }
    }

    data class Many(val items: Shape, val maxItems: Int? = null) : Shape {
        override fun fits(json: JsonElement) = json is JsonArray && (maxItems == null || json.size <= maxItems) && json.all(items::fits)
    }

    /** @keep Every object in the contract refuses keys it does not name, so this one does too. */
    data class Record(
        val properties: Map<String, Shape> = emptyMap(),
        val required: Set<String> = emptySet(),
        val keys: Pair<String, Shape>? = null,
        val minProperties: Int? = null,
        val maxProperties: Int? = null,
    ) : Shape {
        private val key = keys?.let { (pattern, shape) -> likeJavaScript(pattern) to shape }

        override fun fits(json: JsonElement) = json is JsonObject && json.keys.containsAll(required) &&
            (minProperties == null || json.size >= minProperties) && (maxProperties == null || json.size <= maxProperties) &&
            json.all { (name, value) ->
                properties[name]?.fits(value) ?: key?.let { (pattern, shape) -> pattern.containsMatchIn(name) && shape.fits(value) } ?: false
            }
    }

    data class AnyOf(val options: List<Shape>) : Shape {
        override fun fits(json: JsonElement) = options.any { it.fits(json) }
    }
}

/** @keep The backend tests patterns as JavaScript does with the `u` flag, where `$` matches only at the very end and `\s`
 * also takes U+FEFF. Java's `$` also matches before a final line break. What is left differs only where Java is the
 * stricter, so the mod may keep back a candidate the backend would take, never send one it refuses. */
private fun likeJavaScript(pattern: String) = Regex(
    "(?U)" + JS_ONLY.replace(pattern) {
        when (it.value) {
            "\\S" -> "[^\\s\\x{FEFF}]"
            "\\s" -> "[\\s\\x{FEFF}]"
            else -> "\\z"
        }
    },
)

private val JS_ONLY = Regex("""\\[sS]|(?<!\\)\$$""")
