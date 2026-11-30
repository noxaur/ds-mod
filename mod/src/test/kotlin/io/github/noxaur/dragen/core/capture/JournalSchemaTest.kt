package io.github.noxaur.dragen.core.capture

import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals

/** @keep Each kind's line as its first format wrote it. The table only grows: a new kind adds its first shape, and no line is ever changed. */
class JournalSchemaTest {
    private val shapes = Path.of("src/test/resources/api/journal-shapes.jsonl").readLines().filter(String::isNotBlank)

    private val rule = "A field may be added to a journal record only as optional, with a default that means it was not " +
        "recorded, so every committed fixture still reads and replays to the same transcript. A field is never removed, " +
        "renamed or given a new meaning. Anything else is a new format number, shipped with a converter and a fresh review " +
        "of the transcripts it changes. See docs/internals/captures.md."

    @Test
    fun `every kind still reads as its first format wrote it`() {
        val failed = shapes.mapNotNull { line -> runCatching { readJournal(Json.parseToJsonElement(line).jsonObject) }.exceptionOrNull()?.let { "$line\n  ${it.message}" } }
        assertEquals(emptyList(), failed, "$rule\n" + failed.joinToString("\n"))
    }

    @Test
    fun `every kind has its first shape in the table`() {
        val kinds = JournalRecord.serializer().descriptor.getElementDescriptor(1).elementNames.toSet()
        val tabled = shapes.map { it.substringAfter("\"type\":\"").substringBefore('"') }.toSet()
        assertEquals(emptySet(), kinds - tabled, "Add the first shape of each new kind to src/test/resources/api/journal-shapes.jsonl. $rule")
    }
}
