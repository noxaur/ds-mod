package io.github.noxaur.dragen.core.contribute

import io.github.noxaur.dragen.core.backend.Candidate
import io.github.noxaur.dragen.core.backend.Held
import io.github.noxaur.dragen.core.backend.toJson
import io.github.noxaur.dragen.core.capture.PlayerNames
import io.github.noxaur.dragen.core.capture.Redactor
import io.github.noxaur.dragen.core.catalog.Catalog
import io.github.noxaur.dragen.core.catalog.Proposal
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.feature.Scoped
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.ServerText
import io.github.noxaur.dragen.core.game.SystemMessage

/** @keep Every catalog file's collector proposes through here, so consent, the once-a-session rule, redaction and sending are
 * written once. A collector only finds the proposal and says which parts of its line it read. */
class Candidates(private val game: Game, private val own: () -> Set<String>, session: Scoped<HashMap<String, Held>>) {
    val batch = Batch<Candidate> { it.proposal.id }

    /** @keep Kept for the session, so an item held before the player left, or on another server, is never matched. */
    private val held by session

    private val redacting = HashSet<Any>()

    /** @keep Only the client thread decides, from what it already holds. Redacting runs on the game's worker, and a proposal
     * counts as seen only once its candidate is in the batch, so a line refused once can still be proposed when it comes
     * clean. Work on its way holds room in the batch. */
    fun propose(line: ServerText, read: (ServerText) -> List<IntRange>?, find: (Catalog) -> Proposal?, background: (work: () -> Candidate?, done: (Candidate?) -> Unit) -> Unit) {
        if (!game.onDragSim || !game.catalogLoaded || batch.size + redacting.size >= Batch.MAX_BATCH) return
        val proposal = find(game.catalog) ?: return
        if (batch.holds(proposal.id) || !redacting.add(proposal.id)) return
        val names = HashSet(own())
        val area = game.area?.takeIf { area -> Area.entries.any { it.value == area } }
        val place = game.sidebar.place?.takeIf(::serversPlace)
        background({ candidate(proposal, line, read, names, area, place) }) { candidate ->
            redacting.remove(proposal.id)
            candidate?.let(batch::add)
        }
    }

    /** @keep An item's look comes from the player's own inventory, which the item sightings already read, so matching it to
     * a drop costs a lookup by name and no new reading. Only fields in the server's own shape are kept. */
    fun hold(item: Item) {
        if (!game.onDragSim) return
        val name = item.name?.plain ?: return
        val id = item.string("item_data", "item_id")?.takeIf(ID::matches) ?: return
        val word = { value: String? -> value?.takeIf(WORD::matches) }
        if (held.size >= MAX_HELD && name !in held) held.clear()
        held[name] = Held(id, word(item.rarity), word(item.string("item_data", "item_type")))
    }

    fun ready(candidates: List<Candidate>): List<Candidate> = candidates.map { candidate ->
        if (candidate.held != null || candidate.proposal.catalog != "items") candidate
        else held[candidate.proposal.key]?.let { candidate.copy(held = it) }?.takeIf(::fits) ?: candidate
    }

    /** @keep Only what the collector read goes, so a name nobody told the redactor about can't ride along after it. What
     * was read must hold nothing typed and nothing the redactor would change, since a name there is in the fact itself. */
    private fun candidate(proposal: Proposal, line: ServerText, read: (ServerText) -> List<IntRange>?, own: Set<String>, area: String?, place: String?): Candidate? {
        val plain = line.plain
        val kept = keep(line, read(line) ?: return null)
        if (PlayerNames.typed(kept.plain).isNotEmpty()) return null
        val redactor = Redactor(own + PlayerNames.inText(kept.plain).map(kept.plain::substring))
        if ((redactor.redact(SystemMessage(kept)) as SystemMessage).text != kept) return null
        return Candidate(proposal, kept, kept.plain != plain, area, place).takeIf(::fits)
    }

    private fun keep(line: ServerText, ranges: List<IntRange>): ServerText {
        var at = 0
        return ServerText(
            line.spans.mapNotNull { span ->
                val start = at
                at += span.text.length
                val text = span.text.filterIndexed { i, _ -> ranges.any { start + i in it } }
                if (text.isEmpty()) null else span.copy(text = text)
            },
        )
    }

    /** @keep A place goes only when the mod already knows it as one of the server's, with a dungeon's floor after it. The
     * sidebar writes a place for anyone's island too, which could name its owner. */
    private fun serversPlace(place: String) = Area.entries.any { it.place != null && (place == it.place || place.matches(Regex("${Regex.escape(it.place)} \\([A-Z]\\d{1,2}\\)"))) }

    internal companion object {
        private const val MAX_HELD = 1024
        private val ID = Regex("[a-z0-9_]{1,64}")
        private val WORD = Regex("[A-Z][A-Z_]{0,31}")

        private val scalar = listOf(Shape.Text(maxLength = 128), Shape.Number, Shape.Flag())
        private val word = Shape.Text(pattern = "^[a-z][a-z0-9-]{0,31}$")
        private val serverWord = Shape.Text(pattern = "^[A-Z][A-Z_]{0,31}$")
        private const val FIELD = "^[A-Za-z][A-Za-z0-9_]{0,31}$"
        private val span = Shape.Record(
            listOf("bold", "italic", "underlined", "strikethrough", "obfuscated").associateWith { Shape.Flag() } + mapOf(
                "text" to Shape.Text(maxLength = 1024),
                "color" to Shape.Text(pattern = "^#[0-9A-F]{6}$"),
                "font" to Shape.Text(maxLength = 128, pattern = "^[a-z0-9_.-]+:[a-z0-9_./-]+$"),
            ),
            required = setOf("text"),
        )

        /** @keep Every bound the backend puts on one candidate, written once. ContractTest reads `api/openapi.json` into
         * the same shape and compares the two, so they cannot drift apart unseen. */
        val CONTRACT = Shape.Record(
            mapOf(
                "catalog" to word,
                "key" to Shape.Text(maxLength = 128, pattern = "^\\S(?:.*\\S)?$"),
                "proposed" to Shape.Record(
                    keys = FIELD to Shape.AnyOf(scalar + Shape.Many(Shape.AnyOf(scalar), maxItems = 16)),
                    minProperties = 1,
                    maxProperties = 16,
                ),
                "evidence" to Shape.Record(
                    mapOf(
                        "source" to word,
                        "line" to Shape.Record(
                            mapOf("text" to Shape.Text(maxLength = 4096), "spans" to Shape.Many(span, maxItems = 64), "trimmed" to Shape.Flag(only = true)),
                            required = setOf("text", "spans"),
                        ),
                        "read" to Shape.Record(keys = FIELD to Shape.Text(maxLength = 256), maxProperties = 16),
                        "inventory" to Shape.Record(
                            mapOf("id" to Shape.Text(pattern = "^[a-z0-9_]{1,64}$"), "rarity" to serverWord, "type" to serverWord),
                            required = setOf("id"),
                        ),
                    ),
                    required = setOf("source", "line", "read"),
                ),
                "context" to Shape.Record(mapOf("area" to Shape.Text(maxLength = 128), "place" to Shape.Text(maxLength = 128))),
            ),
            required = setOf("catalog", "key", "proposed", "evidence", "context"),
        )

        /** @keep A candidate the backend would refuse would cost every other candidate in its request, so it is never queued. */
        private fun fits(candidate: Candidate) = CONTRACT.fits(candidate.toJson())
    }
}
