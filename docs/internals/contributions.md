# Contributions

What players send the developers: recordings for a request, how items look, lines the mod could not read, and catalog candidates. Publishing a request is in [operations/captures.md](../operations/captures.md#ask-players-for-a-capture).

## A contribution is a brief run that ends in an upload

An agent publishes a request, a brief with requirements, and the mod walks a player who qualifies through it. Its time limit runs from the moment the player accepts, because a run that waited for a key would sit on screen forever. A run that times out, is cancelled or disconnects is discarded, because an abandoned recording is the likeliest to be wrong, and an agent would read the part as the whole.

## The run's life is specified

A run crosses several threads and the disk, which outlives a quit or a crash, so a TLA+ spec models it. From it, an upload claims its file so a resend can't send it twice, only a whole redacted file is ever kept or sent, and the offers are fetched only after the start-up sweep, so the sweep never deletes a capture a run has begun.

## A failed upload is kept, and a refused one is deleted

A recording that fails to upload is kept, redacted, for the player to send again. One the backend refuses for good is deleted, since sending it again would fail again. Any other failure keeps it.

## The mod judges a request's requirements

The backend can't know what a player has seen, so the mod checks a request's requirements itself, from the places it has seen. These are the server's place names and not the mod's areas, because a request is most often for a place the mod has no feature in yet. A requirement the mod does not know is never offered, so an older mod can't offer what it can't judge.

## One switch covers everything the mod reports

Item sightings, unread lines and catalog candidates go out under one switch, Report Game Data. A switch per kind was rejected, because it would ask the player again for each new kind, and a player who read the first prompt would have agreed to one kind only. Nothing is read while it is off, and a batch the backend refuses for good is dropped.

## An item sighting is the player's own inventory, agreed on by two players

dragsim.co's API sends no lore, enchantments or glint, so the backend learns how items look from players. Only the player's own inventory is read, because a menu can show another player's items with a name the redactor was never told. Any client can send anything, so the backend acts on a look only when two distinct players agree, caps the rows each player may hold, and takes textures only from Mojang's domain.

## An item's data leaves the machine through an allowlist

The server keeps copy ids, owners and more in an item's data, and may add a key at any time. So a sighting sends only the keys on an allowlist, and a head only its skin's address, because the head's own property names the player who uploaded it. Dropping known private keys was rejected, because a key the server adds later would leave the machine unreviewed.

## A catalog candidate is a proposal for a person to review

When the mod reads a fact the catalog lacks, such as a drop of an item it has no entry for, it proposes the entry or the new value, written as the catalog file writes it. The backend counts the distinct players behind each proposal and keeps a few samples. A modified client can send anything, so agreement only orders the review, and the reviewer's tools say why it was proposed from the catalog they hold. Opening a pull request or sending players a newer catalog was rejected, because an invented report would reach the jar unreviewed.

## Every catalog file proposes through one path

A collector only finds what one catalog file lacks and says which parts of its line it read. Consent, the once-a-session rule, redaction on the worker, batching, the endpoint, the backend's table and the reviewer's command are shared, so a collector for mobs or zones adds nothing to them. A report shaped for drops alone was rejected, because each later file would need a new endpoint and table.

## A candidate sends only what the mod read, so nothing else can leak

Only the parts of the line the collector read go: for a drop, the tier, the item and a magic find, with their colors. Anything else on the line is left out and the candidate says it was trimmed. Redacting the whole line was rejected, because the redactor removes only names it was told, and a name after the item matched none. What is read goes only if nothing in it reads as typed and the redactor would change none of it.

## An item is read only where the server bounds it

A name rides along if it is read as part of the item, so an item is read only where the server ends it. A bracketed item ends at its closing bracket, whatever follows. A bare item runs to the line's end, so it goes only as the captures show the server writing it: one colored run of its own that ends the line, after a pet's level, and anything else keeps the drop back. Trimming a bare item at a known suffix was rejected, because nothing marks where an unknown one starts.

## Context and inventory go only in the server's own shapes

An area or place goes only when the mod already knows it as one of the server's, because the sidebar names any island, which could name its owner. An inventory's item id, rarity and type go only in the shapes the server writes them, read only on dragsim.co and forgotten when the player leaves, so another server's item never stands in. Candidates are read only on dragsim.co, and never before the catalog is read, since an empty one would propose every item.

## Only dragsim.co feeds the review queue

The debug build runs features on every server for testing, but that switch never counts as dragsim.co for candidates, so a developer elsewhere sends nothing to the review queue. A backend on the player's own machine does count, so a game test or a local run exercises the flow with no switch in the release jar. Unread lines and item sightings follow DragSim Only as the features do, since nothing holds them to dragsim.co.

## A candidate's item data comes from what the sightings read

The catalog's other item fields show only in an inventory, so when the player's own inventory showed an item of the proposed name this session, its fields go with the candidate. The sightings already read those slots, so this costs a lookup by name. Watching the inventory for the dropped item was rejected, because it would poll for a rare event. An item renamed by a reforge or stars is not matched.

## A batch never holds more than one request carries

The backend refuses an oversized report for good, which would lose all of it, so a batch takes no more than one request may carry, whoever fills it. A request on its way keeps its room until it is answered, so one that fails fits back whole and goes again. Letting new reports take that room was rejected, because a failure would then drop the reports it no longer fit. A proposal counts as sent only once it is in the batch, so a line refused once is proposed again when it comes clean, and redacting it again is the only cost.

## A candidate is held to the contract before it is queued

The backend refuses a whole request for good when one candidate breaks a bound, so the mod checks each candidate against every bound before queuing it. The bounds are written once in the mod, in the contract's own shape, and a test compares them with the generated contract whole, so neither changes unseen. Checking only the bounds that failed once was rejected, because the next one would fail the same way. Only candidates bound a span's font, so the item sightings' contract stays as older mods send it.

## The review queue forgets, and remembers what a reviewer decided

A player's report nobody repeats for 90 days expires, so a queue at its cap still takes new ones. A reviewer resolves a proposal as added or rejected, which frees its rows and keeps the verdict, so older releases that keep sending it don't bring it back until it is reopened. The verdicts are never pruned, one small row per decision. Expiring resolved proposals too was rejected, because a rejected one would come back on its own.
