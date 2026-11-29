# Catalog

What Dragen knows about the game, as data. The mod's jar carries a copy, built from these files, so it works offline with no setup. Why it is shaped this way is in [docs/internals/catalog.md](../docs/internals/catalog.md).

## Files

One JSON file per kind of thing. Each file is an object whose keys are the entries and whose values are the entries' fields.

- `items.json`: items, keyed by the name a drop line writes, such as `Summoning Eye` in `RARE DROP! (Summoning Eye) (✯ 90%)`. A pet is keyed without its level. Fields, each present only when a capture showed it:
  - `id`: the server's item id, from the item's data in a capture.
  - `rarity`: the item's rarity, from the same data.
  - `type`: the server's item type, from the same data.
  - `drops`: the drop tiers a drop line announced the item with, such as `RARE`.

## Rules

- Only data: names, ids, tiers, numbers, positions. No patterns, formulas or anything that tells the mod what to do.
- Every entry comes from Dragen's own evidence, a fixture under `mod/src/test/resources/`. Copy nothing from DragSim Utils or any other mod.
- Every Dragen release must read every later catalog, so there is no version number:
  - Adding an entry, a field or a file is always allowed.
  - A field or file is never renamed, removed or given another JSON type. Add the new one beside it.
  - Removing an entry is allowed, since a missing entry reads as not known.
  - A reader ignores fields and files it does not know.
- `node scripts/catalog.ts` checks the rules against where the branch left `origin/main`, on every commit that touches this folder and in CI. When the game itself changed so that old releases already misread a field, add the check's line and the game change to `scripts/catalog-breaks.json`, where a person reviews it.
