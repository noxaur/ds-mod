import assert from "node:assert/strict";
import { test } from "node:test";
import { breaks, unallowed } from "./catalog.ts";

const items = (value: unknown) => ({ "items.json": JSON.stringify(value) });
const base = items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"] }, "Golden Eye": { drops: ["EPIC"] } });

test("an added entry, field, file or tier passes", () => {
  const head = {
    ...items({
      "Summoning Eye": { id: "summoning_eye", drops: ["RARE", "EPIC"], rarity: "EPIC" },
      "Golden Eye": { drops: ["EPIC"], sources: [{ mob: "Zealot" }] },
      "Zombie Talisman": {},
    }),
    "mobs.json": "{}",
  };
  assert.deepEqual(breaks(base, head), []);
});

test("a removed entry passes, since a missing entry already reads as not known", () => {
  assert.deepEqual(breaks(base, items({ "Summoning Eye": { id: "summoning_eye", drops: ["RARE"] } })), []);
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
    'items.json: "Summoning Eye".id: string became number',
    'items.json: "Summoning Eye".drops: array became string',
    'items.json: "Golden Eye".drops[]: string became object',
  ]);
  assert.deepEqual(breaks(base, items(["Summoning Eye"])), ["items.json: object became array"]);
});

test("a field inside an array's objects keeps its type", () => {
  const was = items({ "Golden Eye": { sources: [{ mob: "Zealot", chance: 0.01 }] } });
  assert.deepEqual(breaks(was, items({ "Golden Eye": { sources: [{ mob: "Zealot", chance: "1%" }, { mob: "Bruiser" }] } })), [
    'items.json: "Golden Eye".sources[].chance: number became string',
  ]);
});

test("a removed file or one that is no longer JSON fails", () => {
  assert.deepEqual(breaks(base, {}), ["items.json: removed"]);
  assert.match(breaks(base, { "items.json": "{" })[0], /^items\.json: not JSON, /);
});

test("a break is allowed only by its exact line with the game change that caused it", () => {
  const found = ['items.json: "Summoning Eye".id: removed', 'items.json: "Golden Eye".drops: array became string'];
  assert.deepEqual(
    unallowed(found, [
      { break: 'items.json: "Summoning Eye".id: removed', game: "The server dropped item ids from its item data on Dec 1, 2026." },
      { break: 'items.json: "Golden Eye".drops: array became string', game: " " },
      { break: 'items.json: "Golden Eye".drops: removed', game: "Another break." },
    ]),
    ['items.json: "Golden Eye".drops: array became string'],
  );
});
