# Catalog

What Dragen knows about the game, as data. The mod's jar carries a copy, built from these files, so it works offline with no setup. Why it is shaped this way is in [docs/internals/catalog.md](../docs/internals/catalog.md).

## Files

One JSON file per kind of thing. Each file is an object whose keys are the entries and whose values are the entries' fields.

- `items.json`: items, keyed by the name a drop line writes, such as `Summoning Eye` in `RARE DROP! (Summoning Eye) (✯ 90%)`. A pet is keyed without its level, `Enderman` for `[Lvl 1] Enderman`; the code that reads the drop line drops the level. Fields, each present only when the evidence shows it:
  - `id`: the server's item id, from the item's data in a capture or a reviewed report.
  - `rarity`: the item's rarity, from the same data.
  - `type`: the server's item type, from the same data.
  - `drops`: the drop tiers a drop line announced the item with, such as `RARE`.
- `slayers.json`: slayer quests, keyed by the mob kind a quest line writes, such as `Zombies` in `» Slay 250 Combat XP worth of Zombies.`. Fields:
  - `boss`: the slayer boss the quest spawns, without its tier, such as `Revenant Horror` for `☠ Revenant Horror IV`. `CatalogTest` fails unless a fixture shows a quest for the mob kind and then a boss with this name.

## Rules

- Only data: names, ids, tiers, numbers, positions. No patterns, formulas or anything that tells the mod what to do.
- Every entry comes from Dragen's own evidence: the committed fixtures under `mod/src/test/resources/`, and player reports a person reviewed. Copy nothing from DragSim Utils or any other mod.
- No entry may contradict a fixture. `CatalogTest` fails when the catalog lacks an item a fixture's drop line names, or when an entry's id, rarity, type or drop tiers disagree with what the fixtures show. An entry or field the fixtures say nothing about passes.
- A value the evidence does not show is left out. Never write `null`.
- Two items that show the same name share one entry, and its `id` is the id the evidence showed under that name.
- Every Dragen release must read every later catalog, so there is no version number:
  - Adding an entry, a field or a file is always allowed.
  - A field has the same JSON type in every entry, including new ones, and keeps it after its last entry is removed. `scripts/catalog-types.json` records each field's type, and the check writes it, so stage it with the change.
  - A field or file is never renamed, removed or given another JSON type. Add the new one beside it.
  - A field never takes a new meaning, even with the same type. The check can't see this, so the reviewer must.
  - Removing an entry is allowed, since a missing entry reads as not known.
  - A reader ignores fields and files it does not know, and skips an entry it can't read.
- `node scripts/catalog.ts` checks the staged catalog against the base: where the branch left `origin/main`, or the commit in `BASE`, which CI sets. It runs on every commit that touches this folder and in CI. When the game itself changed so that old releases already misread a field, add the check's line and the game change to `scripts/catalog-breaks.json` in the same change, where a person reviews it. An allowance already on the base allows nothing.
