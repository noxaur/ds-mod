# Catalog

How a reviewer turns what players proposed into catalog entries. Why the catalog is shaped as it is, and why a candidate is only a proposal, is in [internals/catalog.md](../internals/catalog.md).

## Read the candidates

Players with Report Game Data on send a catalog candidate when the mod reads something the catalog lacks, such as a drop of an item `catalog/items.json` has no entry for, or a drop tier an entry lacks. `dsctl` lists them, with the admin token set as in [captures](captures.md#ask-players-for-a-capture):

```sh
cd backend
pnpm -s dsctl candidates
pnpm -s dsctl candidates --json --limit 20
```

Each line is one proposal, most players first:

```
2 players  catalog/items.json  "Zealot Hat"  add {"drops":["RARE"]}  This item is not in catalog/items.json.  drop line "RARE DROP! (Zealot Hat) (✯ 90%)"  in The End, Dragon's Nest  inventory showed {"id":"zealot_hat","rarity":"LEGENDARY","type":"HELMET"}  mod 1.0.0, 2026-11-30T12:00:02.000Z to 2026-11-30T12:00:03.000Z
```

- The players are distinct accounts. One account counts once however often it sends a proposal. A modified client can send anything, so a count is a reason to look first, not proof.
- `add` is the fields as the catalog file writes them. A list holds values to add to the entry's list, so `{"drops":["RARE"]}` on an existing entry adds `RARE` to its `drops`.
- The line is the server's own, with player names as `Player1` and so on. In `--json`, each sample's `evidence.line.spans` keeps its colors, and an item's color hints at its rarity.
- `inventory showed` is the id, rarity and type of an item of that name in the reporting player's own inventory. It is missing when no player held one, or held it renamed by a reforge or stars.

## Add an entry

1. Check the proposal against the samples in `pnpm -s dsctl candidates --json`: the line should read as the server's, and the key should be the item's name without a pet's level.
2. Merge the `entry` object of the `--json` output into `catalog/<catalog>.json`, adding a list's values to the existing list. Add `id`, `rarity` and `type` only from `inventory` or a capture, and leave out what no evidence shows.
3. Commit the catalog change. The commit runs `check:catalog`, and `CatalogTest` holds the catalog to the fixtures.

A candidate stays listed after its entry ships, until players on the new release stop sending it.
