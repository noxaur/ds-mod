package io.github.noxaur.dragen.core.contribute

import io.github.noxaur.dragen.core.backend.Candidate
import io.github.noxaur.dragen.core.backend.Held
import io.github.noxaur.dragen.core.capture.PlayerNames
import io.github.noxaur.dragen.core.capture.Redactor
import io.github.noxaur.dragen.core.catalog.Catalog
import io.github.noxaur.dragen.core.catalog.Proposal
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.ServerSpan
import io.github.noxaur.dragen.core.game.ServerText
import io.github.noxaur.dragen.core.game.SystemMessage

/** @keep Every catalog file's collector proposes through here, so consent, the once-a-session rule, redaction and sending are
 * written once. A collector only finds the proposal and says how to read its line again. */
class Candidates(private val game: Game, private val own: () -> Set<String>) {
    val batch = Batch<Candidate> { it.proposal.id }

    private val held = HashMap<String, Held>()

    /** @keep Only the client thread decides, from what it already holds. Redacting runs on the game's worker, and only a
     * candidate that survived it comes back to the batch. */
    fun <T : Any> propose(line: ServerText, parse: (String) -> T?, find: (Catalog) -> Proposal?, background: (work: () -> Candidate?, done: (Candidate?) -> Unit) -> Unit) {
        if (!game.onDragSim || !game.catalogLoaded || batch.full) return
        val proposal = find(game.catalog) ?: return
        if (!batch.fresh(proposal.id)) return
        val names = HashSet(own())
        val area = game.area
        val place = game.sidebar.place
        background({ candidate(proposal, line, parse, names, area, place) }) { it?.let(batch::add) }
    }

    /** @keep An item's look comes from the player's own inventory, which the item sightings already read, so matching it to
     * a drop costs a lookup by name and no new reading. */
    fun hold(item: Item) {
        val name = item.name?.plain ?: return
        val id = item.string("item_data", "item_id") ?: return
        if (held.size >= MAX_HELD && name !in held) held.clear()
        held[name] = Held(id, item.rarity, item.string("item_data", "item_type"))
    }

    fun ready(candidates: List<Candidate>): List<Candidate> = candidates.map { candidate ->
        if (candidate.held != null || candidate.proposal.catalog != "items") candidate
        else held[candidate.proposal.key]?.let { candidate.copy(held = it) } ?: candidate
    }

    /** @keep A line is sent only when the redactor is sure of it: nothing in it reads as typed, and the redacted line still
     * reads as the same thing, so no name was taken out of what the proposal rests on. */
    private fun <T : Any> candidate(proposal: Proposal, line: ServerText, parse: (String) -> T?, own: Set<String>, area: String?, place: String?): Candidate? {
        val plain = line.plain
        if (PlayerNames.typed(plain).isNotEmpty()) return null
        val redactor = Redactor(own + PlayerNames.inText(plain).map(plain::substring))
        val redacted = (redactor.redact(SystemMessage(line)) as SystemMessage).text
        if (parse(redacted.plain) != parse(plain)) return null
        val fits = proposal.key.length <= MAX_KEY && redacted.plain.length <= MAX_LINE && redacted.spans.size <= MAX_LINE_SPANS &&
            redacted.spans.all { it.text.length <= MAX_SPAN_TEXT } && proposal.read.values.all { it.length <= MAX_READ } &&
            proposal.reason.length <= MAX_READ
        if (!fits) return null
        val where = { name: String? -> name?.let { (redactor.redact(SystemMessage(ServerText(ServerSpan(it)))) as SystemMessage).text.plain.take(MAX_PLACE) } }
        return Candidate(proposal, redacted, where(area), where(place))
    }

    internal companion object {
        const val MAX_KEY = 128
        const val MAX_LINE = 4096
        const val MAX_LINE_SPANS = 64
        const val MAX_SPAN_TEXT = 1024
        const val MAX_READ = 256
        const val MAX_PLACE = 128
        private const val MAX_HELD = 1024
    }
}
