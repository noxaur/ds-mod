import assert from "node:assert/strict";
import { test } from "node:test";
import { breaks, invalid, types, unallowed } from "./catalog.ts";

const items = (value: unknown) => ({ "items.json": JSON.stringify(value) });
const base = items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"] }, "Golden Eye": { drops: ["EPIC"] } });

test("an added entry, field, file or tier passes", () => {
  const head = {
    ...items({
      "Summoning Eye": { id: "summoning_eye", drops: ["RARE", "EPIC"], rarity: "EPIC" },
      "Golden Eye": { drops: ["EPIC"], sources: [{ mob: "Zealot" }] },
      "Zombie Talisman": {},
    }),
    "mobs.json": JSON.stringify({ Zealot: { health: 2000 } }),
  };
  assert.deepEqual(breaks(base, head), []);
});

test("a removed entry passes, since a missing entry already reads as not known", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"] } })), []);
});

test("a field keeps its type after its last entry goes, through the record of types the check keeps", () => {
  const first = items({ "Summoning Eye": { id: "summoning_eye", value: 5 }, "Golden Eye": { id: "golden_eye" } });
  const second = items({ "Golden Eye": { id: "golden_eye" } });
  const third = items({ "Golden Eye": { id: "golden_eye", value: "5" } });
  const kept = types(first, second, types({}, first, {}));
  assert.deepEqual(breaks(first, second, types({}, first, {})), []);
  assert.deepEqual(kept, { "items.json": { "": "object", ".id": "string", ".value": "number" } });
  assert.deepEqual(breaks(second, third, kept), ['items.json: "Golden Eye".value: string, where the catalog has number']);
});

test("the record of types only grows, takes a file's first types from its entries, and follows an allowed change", () => {
  assert.deepEqual(types(base, base, {}), { "items.json": { "": "object", ".drops": "array", ".drops[]": "string", ".id": "string" } });
  assert.deepEqual(types(base, {}, types(base, base, {})), types(base, base, {}));
  assert.deepEqual(types(base, items({ "Golden Eye": { drops: "EPIC" } }), types(base, base, {}))["items.json"][".drops"], "string");
});

test("a removed field fails", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { drops: ["RARE"] }, "Golden Eye": { drops: ["EPIC"] } })), ['items.json: "Summoning Eye".id: removed']);
});

test("a renamed field fails as the old name removed", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { itemId: "summoning_eye", drops: ["RARE"] }, "Golden Eye": { drops: ["EPIC"] } })), [
    'items.json: "Summoning Eye".id: removed',
  ]);
});

test("a changed JSON type fails, of a field, of an array's elements and of a file", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: 7, drops: "RARE" }, "Golden Eye": { drops: [{ tier: "EPIC" }] } })), [
    'items.json: "Summoning Eye".id: number, where the catalog has string',
    'items.json: "Summoning Eye".drops: string, where the catalog has array',
    'items.json: "Golden Eye".drops[]: object, where the catalog has string',
  ]);
});

test("a new entry is held to the types the catalog already has", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"] }, "Golden Eye": { drops: ["EPIC"] }, "Zombie Talisman": { drops: 1 } })), [
    'items.json: "Zombie Talisman".drops: number, where the catalog has array',
  ]);
});

test("a new field keeps one type across the entries that have it", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"], value: 5 }, "Golden Eye": { drops: ["EPIC"], value: "5" } })), [
    'items.json: "Golden Eye".value: string, where the catalog has number',
  ]);
});

test("a file that is not an object of entries is invalid, and no allowance applies to it", () => {
  assert.match(invalid({ ...base, "mobs.json": "{" })[0], /^mobs\.json: not JSON, /);
  assert.deepEqual(invalid(items(["Summoning Eye"])), ["items.json: an array, where a catalog file is an object of entries"]);
  assert.deepEqual(invalid({ ...base, "mobs.json": JSON.stringify({ Zealot: 2000 }) }), ['mobs.json: "Zealot": a number, where an entry is an object of fields']);
  assert.deepEqual(invalid(base), []);
  assert.deepEqual(breaks(base, { ...base, "mobs.json": "{" }), []);
});

test("a field inside an array's objects or arrays keeps its type and stays", () => {
  const was = items({ "Golden Eye": { sources: [{ mob: "Zealot", chance: 0.01 }], spots: [[1, 2]] } });
  assert.deepEqual(breaks(was, items({ "Golden Eye": { sources: [{ mob: "Zealot", chance: "1%" }, { mob: "Bruiser" }], spots: [["1"]] } })), [
    'items.json: "Golden Eye".sources[].chance: string, where the catalog has number',
    'items.json: "Golden Eye".spots[][]: string, where the catalog has number',
  ]);
  assert.deepEqual(breaks(was, items({ "Golden Eye": { sources: [{}], spots: [[1]] } })), ['items.json: "Golden Eye".sources[].mob: removed', 'items.json: "Golden Eye".sources[].chance: removed']);
  assert.deepEqual(breaks(was, items({ "Golden Eye": { sources: [], spots: [] } })), []);
});

test("null is invalid, since a field the evidence does not show is left out", () => {
  assert.deepEqual(invalid(items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"], rarity: null }, "Golden Eye": { drops: ["EPIC"] } })), [
    'items.json: "Summoning Eye".rarity: null, where a field the evidence does not show is left out',
  ]);
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"], rarity: null }, "Golden Eye": { drops: ["EPIC"] } })), []);
});

test("a removed file fails", () => {
  assert.deepEqual(breaks(base, {}), ["items.json: removed"]);
});

test("a break is allowed only by an allowance this change adds, with the game change that caused it", () => {
  const found = ['items.json: "Summoning Eye".id: removed', 'items.json: "Golden Eye".drops: string, where the catalog has array', 'items.json: "Golden Eye".id: removed'];
  const earlier = { break: 'items.json: "Golden Eye".id: removed', game: "An older change, already merged." };
  assert.deepEqual(
    unallowed(
      found,
      [earlier],
      [
        earlier,
        { break: 'items.json: "Summoning Eye".id: removed', game: "The server dropped item ids from its item data on Dec 1, 2026." },
        { break: 'items.json: "Golden Eye".drops: string, where the catalog has array', game: " " },
      ],
    ),
    ['items.json: "Golden Eye".drops: string, where the catalog has array', 'items.json: "Golden Eye".id: removed'],
  );
});
