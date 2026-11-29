# Catalog

What the mod knows about the game as data, how it ships and loads, and why a catalog never breaks an older release. The words used here are defined in the [glossary](glossary.md).

## The catalog is data in its own root, one file per kind of thing

The catalog holds what is known about the game, such as items with their names, ids and tiers, in a folder of its own beside the mod, the backend and the API, one JSON file per kind of thing. It is only data. Patterns, grammars, traits and the API's constants stay in released code, because a rule shipped as data would let a later file change what an old release does. A table inside the mod's resources was rejected, because the backend and the website may read the catalog too.

## An item is keyed by its name

An item's entry is keyed by its name as a drop line writes it, because that is the one identifier every entry has and the one a drop is looked up by. The server's item id is the more stable name, but the captures show it only for items held in an inventory, so it is a field, filled where a capture showed it and never guessed. A pet is keyed without its level, since a drop names the pet at the level it dropped at.

## Every entry comes from Dragen's own evidence

Each entry is backed by a committed fixture, and a test fails on an entry that no drop line in the fixtures names. Copying a table from another mod was rejected, because those tables are not Dragen's to copy, and a guessed entry would read as a fact.

## Any release reads any later catalog

The catalog has no version number, so every release must read every catalog after it. A new entry, field or file is always allowed, and a reader skips what it does not know. A field or file is never renamed, removed or given another JSON type, which a check enforces against the branch's base. A version number was rejected, because a release that met a newer one could only refuse it.

## Removing an entry is not a break

A reader treats a missing entry as not known, so a catalog without an entry misleads no release, and a wrong entry must be removable. Renaming an entry counts as removing one and adding another for the same reason. A field inside an entry that stays is held to the rule, since a reader that read it would then find it gone.

## A deliberate break names the game change behind it

A shape may change only when the game itself changed in a way that already broke old releases. Such a break is allowed by its exact line from the check, written beside the game change that caused it in a list a person reviews. A marker in the catalog itself was rejected, because the jar would carry it. A skip flag on the commit was rejected, because review would not see it.

## The jar carries the catalog, built from the one copy

The build copies the catalog into the jar, so the mod knows it offline and with no setup. A second copy in the mod's resources was rejected, because two copies drift.

## The catalog loads off the client thread, and a bad one is empty

The game reads the catalog on its background worker and takes the result on the next tick, so loading and checking never cost a frame. Until then, and when the catalog fails to read or to check, the catalog is empty, so every item reads as not known, and the failure is recorded with the mod's other failures. Crashing on a bad catalog was rejected, because a data mistake would stop the game.

## The catalog stays out of the game API for now

The catalog lives in the mod's pure logic rather than in the game API, because nothing the API exposes reads it yet, and a public name is a promise the API must keep. When drops move into the API, the catalog moves behind them.
