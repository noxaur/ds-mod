# Catalog

How a reviewer turns what players proposed into catalog entries. Why the catalog is shaped as it is, and why a candidate is only a proposal, is in [internals/catalog.md](../internals/catalog.md).

## Read the candidates

Players with Report Game Data on send a catalog candidate when the mod reads something the catalog lacks, such as a drop of an item `catalog/items.json` has no entry for, or a drop tier an entry lacks. `dsctl` lists the proposals nobody resolved, with the admin token set as in [captures](captures.md#ask-players-for-a-capture). It checks each against the catalog in this checkout, so pull `main` first:

```sh
cd backend
pnpm -s dsctl candidates
pnpm -s dsctl candidates --json --limit 20
```

Each line is one proposal, most players first:

```
3f9a1c0b7d2e4f61  2 players  catalog/items.json  "Zealot Hat"  add {"drops":["RARE"]}  catalog/items.json has no entry for it.  drop line "RARE DROP! (Zealot Hat) (✯ 90%)"  in The End  inventory showed {"id":"zealot_hat","rarity":"LEGENDARY","type":"HELMET"}  mod 1.0.0, 2026-11-30T12:00:02.000Z to 2026-11-30T12:00:03.000Z
```

- The first word is the proposal's id, which `resolve` takes.
- The players are distinct accounts that sent it in the last 90 days. One account counts once however often it sends a proposal. A modified client can send anything, so a count is a reason to look first, not proof.
- `add` is the fields as the catalog file writes them. A list holds values to add, so `{"drops":["RARE"]}` on an existing entry adds `RARE` to its `drops`.
- The sentence after it is `dsctl`'s, from the catalog in this checkout, never the player's. `NOT MERGEABLE` and the catalog check's reason follow when merging would give a field another type than the file has.
- The line holds only what the mod read: the tier, the item and a magic find. `(trimmed)` after it means the server's line had more, which the mod left out. A drop whose item has no brackets is sent only when the server colored the item alone at the end of the line, so such a line is never trimmed. In `--json`, each sample's `evidence.line.spans` keeps the colors, and the item's color hints at its rarity.
- The area and place appear only when the mod already knew them as the server's own, so a drop in a new place has none.
- `inventory showed` is from the reporting player's own inventory. Only five samples are kept per proposal, so no `inventory` does not mean nobody held one. It is also missing when the item was renamed by a reforge or stars.
- Anything a player could have sent that would move the cursor or recolor the terminal is printed as an escape, such as `\u001b`. A character past U+FFFF is printed as its two halves, such as `\udb40\udc01`, so `--json` still parses to the exact key to merge.

## Add an entry

1. Check the proposal against its samples in `pnpm -s dsctl candidates --json`. A mergeable proposal has `entry`, and one that is not has `problems`.
2. Merge the `entry` object into `catalog/<catalog>.json`, adding a list's values to the existing list. Add `id`, `rarity` and `type` only from `inventory` or a capture, and leave out what no evidence shows.
3. Commit the catalog change. The commit runs `check:catalog`, and `CatalogTest` holds the catalog to the fixtures.
4. Resolve the proposal, so it leaves the queue:

```sh
pnpm -s dsctl resolve <proposal id> added
```

A proposal that is wrong is resolved as `rejected`. Either way its reports are deleted, and reports of it stop counting, including from players on releases older than the entry. `pnpm -s dsctl resolved` lists every verdict, and `pnpm -s dsctl reopen <proposal id>` lets its reports count again.

A player's report that nobody repeats for 90 days expires on its own, so a proposal nobody resolved leaves the list once every player behind it has gone quiet that long.
