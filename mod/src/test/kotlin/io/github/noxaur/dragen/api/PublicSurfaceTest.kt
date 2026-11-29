package io.github.noxaur.dragen.api

import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readLines
import kotlin.io.path.walk
import kotlin.test.Test
import kotlin.test.fail

/** @keep The game API promises that a mod written against it keeps working, so its public surface is held to shapes that can grow without breaking a caller. Every failure names the shape to use instead. */
class PublicSurfaceTest {
    private val dump = Path.of("api/dragen.api")
    private val source = Path.of("src/api/kotlin")

    private class Shape(val name: String, val instead: String)

    private val dataClass = Shape("a data class", "Write a final class with explicit equals, hashCode and toString, because a data class's copy() and componentN() freeze its fields in order.")
    private val enumClass = Shape("an enum class", "Use a @JvmInline value class over a String with its constants in a companion object, because a new enum entry breaks a caller's exhaustive when and a value class does not.")
    private val readable = Shape("an interface", "Use an abstract class with an internal constructor, because callers read it and must not implement it, and an interface method added later would break them.")
    private val sealedType = Shape("a sealed type other than Known", "Use an abstract class with an internal constructor and make callers write an else branch, because a new subclass of a sealed type breaks every exhaustive when.")
    private val defaulted = Shape("a default argument", "Write an overload for each shorter call, because a default argument compiles into a synthetic method that changes whenever the default does.")
    private val inlined = Shape("a public inline fun", "Make it a plain fun, because an inline body is copied into every caller and can never change.")
    private val loose = Shape("a top-level or extension public fun", "Make it a member of the class that owns it, or a function in its companion object, because a file's top-level functions become a Kt class named after the file.")
    private val minecraft = Shape("a net.minecraft type", "Hand back Vec3, Box, Known or a value class from this API and keep the Minecraft type in the main source set, because Minecraft changes with every game version.")

    private fun entries() = dump.readLines().filter { it.isNotBlank() }

    @Test
    fun `the public surface keeps only shapes that can grow without breaking a caller`() {
        val found = LinkedHashMap<Shape, MutableList<String>>()
        fun flag(shape: Shape, where: String) {
            found.getOrPut(shape) { ArrayList() } += where
        }

        var owner = ""
        for (line in entries()) {
            val header = Regex("""^public (?:\w+ )*(class|interface class) (\S+)(?: : (.*))? \{$""").find(line)
            if (header != null) {
                owner = header.groupValues[2]
                val parents = header.groupValues[3]
                if (line.startsWith("public abstract interface class") && "java/lang/annotation/Annotation" !in parents) flag(readable, owner)
                if ("java/lang/Enum" in parents) flag(enumClass, owner)
                if (owner.endsWith("Kt")) flag(loose, owner)
                continue
            }
            if (Regex("""\bfun (copy|component\d+)\b""").containsMatchIn(line) && !line.contains("static")) flag(dataClass, "$owner: ${line.trim()}")
            if ("\$default " in line || "DefaultConstructorMarker" in line) flag(defaulted, "$owner: ${line.trim()}")
            if ("net/minecraft" in line) flag(minecraft, "$owner: ${line.trim()}")
        }
        if (entries().none { it.startsWith("public") }) fail("The ABI dump $dump is empty, so nothing was checked. Run ./gradlew updateKotlinAbi.")

        for (file in source.walk().filter { it.extension == "kt" }) {
            file.readLines().forEachIndexed { index, text ->
                val where = "$file:${index + 1}"
                val line = text.trim()
                if (Regex("""^public\b.*\bsealed (class|interface) (\w+)""").find(line)?.groupValues?.get(2).let { it != null && it != "Known" }) flag(sealedType, where)
                if (Regex("""^public\b.*\binline fun\b""").containsMatchIn(line)) flag(inlined, where)
                if (Regex("""^public\b.*\bfun (<[^>]*> )?[A-Z][\w<>?*, ]*\.\w+\(""").containsMatchIn(line)) flag(loose, where)
                if (Regex("""^public fun \w+""").containsMatchIn(text) && !text.startsWith(" ")) flag(loose, where)
            }
        }

        if (found.isNotEmpty()) {
            fail(found.entries.joinToString("\n\n", "The game API's public surface must not hold:\n\n") { (shape, places) ->
                "${shape.name}\n  Use instead: ${shape.instead}\n" + places.distinct().joinToString("\n") { "  $it" }
            })
        }
    }
}
