# Catalog

What the mod knows about the game as data, how it ships and loads, and why a catalog never breaks an older release. The words used here are defined in the [glossary](glossary.md).

## The catalog is data in its own root, one file per kind of thing

The catalog holds what is known about the game, such as items with their names, ids and tiers, in a folder of its own beside the mod, the backend and the API, one JSON file per kind of thing. It is only data. Patterns, grammars, traits and the API's constants stay in released code, because a rule shipped as data would let a later file change what an old release does. A table inside the mod's resources was rejected, because the backend and the website may read the catalog too.

## An item is keyed by its name

An item's entry is keyed by its name as a drop line writes it, because that is the one identifier every entry has and the one a drop is looked up by. The server's item id is the more stable name, but the captures show it only for items held in an inventory, so it is a field, filled where the evidence shows it and never guessed. A pet is keyed without its level, and reading the level off a drop line stays with the code that reads the line, so the catalog only answers for a name.

## Two items with one name share an entry

Because entries are keyed by name, two server items that show the same name share one entry, and its id is then the id the evidence showed under that name, not every id the name can stand for. No two items in the evidence share a name today. A list of variants was rejected until a fixture shows such a pair, because a field added now would be a guess at its shape.

## Every entry comes from Dragen's own evidence

An entry comes from Dragen's own evidence: committed fixtures and player reports a person reviewed. A test holds the catalog to the fixtures: it must hold every item their drop lines name, and agree with the id, rarity, type and tiers they show. Requiring a fixture for every entry was rejected, because the catalog grows from reports no fixture will show. Copying a table from DragSim Utils was rejected, because it is not Dragen's to copy.

## Any release reads any later catalog

The catalog has no version number, so every release must read every catalog after it. A new entry, field or file is always allowed, and a reader skips what it does not know. A field or file is never renamed, removed or given another JSON type, and a field never takes a new meaning, which only review can see. A check enforces the rest against the branch's base. A version number was rejected, because a release that met a newer one could only refuse it.

## A field has one type, and what is not known is left out

A field has the same JSON type in every entry, so a new entry can't hand an old release a shape it refuses. A value the evidence does not show is left out, never null, since null would be a second type for the field.

## A field keeps its type after its last entry goes

A release that read a field as a number misreads it as a string, even after every entry with the field was removed in between. So the check keeps a record of each file's field types beside it, writes it when the catalog gains a type, and keeps a type whose entries are gone. Taking the types from the entries alone was rejected, because removing the last one forgot the type, and reading them from the repository's past because a shallow clone would forget it too. The record stays out of the catalog, so the jar doesn't carry it.

## Removing an entry is not a break

A reader treats a missing entry as not known, so a catalog without an entry misleads no release, and a wrong entry must be removable. Renaming an entry counts as removing one and adding another for the same reason. A field inside an entry that stays is held to the rule, since a reader that read it would then find it gone.

## A deliberate break names the game change behind it

A shape may change only when the game itself changed in a way that already broke old releases. Such a break is allowed by its exact line from the check and the game change that caused it, added to a list a person reviews in the same change as the break. An allowance already on the base allows nothing, so a later break of the same field fails again. A marker in the catalog was rejected, because the jar would carry it, and a flag on the commit because review would not see it.

## The check reads the base CI names and the staged catalog

The check compares the catalog a commit would hold, read from what is staged, with the base. CI names the base: a pull request's base commit, or for a push the commit before it, since a pushed branch is its own merge base. Reading the working copy was rejected, because an unstaged edit could hide a staged break.

## The jar carries the catalog, built from the one copy

The build copies the catalog into the jar, so the mod knows it offline and with no setup. A second copy in the mod's resources was rejected, because two copies drift.

## The catalog loads off the client thread, and a bad one is empty

The game reads the catalog on its background worker and takes the result on the next tick, so loading and checking never cost a frame. Until then, or when a file can't be read, the catalog is empty. An entry the reader can't read is skipped alone and reads as not known, and each failure is recorded with the mod's other failures. Dropping the whole catalog for one bad entry was rejected, because one mistake would hide every item, and crashing because it would stop the game.

## The catalog grows from candidates a person reviews

Players with Report Game Data on propose what the catalog lacks, and a person adds the entry after reading the evidence, as from any reviewed report, then marks the proposal resolved. Agreement between players orders the review and proves nothing. A catalog fetched from the backend was rejected, because the jar's copy is what every release must read, and an automatic change from reports was rejected, because any client can invent one. Who finds the fact and who sends it are kept apart, so when drops move into the game API, the API finds the drop and the mod only proposes it.

## The catalog stays out of the game API for now

The catalog lives in the mod's pure logic rather than in the game API, because a public name is a promise the API must keep. The API asks the mod for the one fact it reads, the boss of a slayer quest's mob kind, so the catalog's shape stays private. When drops move into the API, the catalog moves behind them.
