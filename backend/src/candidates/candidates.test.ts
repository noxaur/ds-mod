import { Schema } from "effect";
import { expect, test } from "vite-plus/test";

import { advance, candidate, testApp, testClock, unlimited } from "../../test/harness.ts";
import config from "../../void.config.ts";
import { MAX_CANDIDATE_SAMPLES } from "./candidates.ts";
import { CandidateReport } from "./model.ts";

const clock = await testClock("2026-11-30T12:00:00Z");

// @keep The players' pace is the real limiter's only where a test counts it, so the others can send freely.
const backend = (paced = false) => {
  const { call } = testApp(paced ? { clock } : { clock, limiter: unlimited });
  const send = async (who: string, candidates: unknown[], modVersion = "1.0.0") => {
    await advance(clock, 1000);
    return (await call(who, "POST", "/v1/contrib/candidates", { modVersion, candidates })).status;
  };
  const list = async (query = "") =>
    Schema.decodeUnknownSync(Schema.Array(CandidateReport))(
      (await call("agent", "GET", `/v1/admin/candidates${query}`)).value,
    );
  return { call, send, list };
};

test("two players who saw the same drop are one proposal with two players, and samples name neither", async () => {
  const { send, list } = backend();
  expect(await send("ann", [candidate("Zealot Hat")])).toBe(204);
  expect(await send("bob", [candidate("Zealot Hat"), candidate("Ender Stone")], "1.1.0")).toBe(204);
  const found = await list();
  expect(found).toMatchObject([
    {
      catalog: "items",
      key: "Zealot Hat",
      proposed: { drops: ["RARE"] },
      players: 2,
      firstSeen: "2026-11-30T12:00:01.000Z",
      lastSeen: "2026-11-30T12:00:02.000Z",
      modVersions: ["1.0.0", "1.1.0"],
    },
    { key: "Ender Stone", players: 1 },
  ]);
  expect(found[0]?.samples).toHaveLength(2);
  expect(found[0]?.samples[0]).toEqual({
    evidence: candidate("Zealot Hat").evidence,
    context: { area: "The End", place: "Dragon's Nest" },
    modVersion: "1.0.0",
    seen: "2026-11-30T12:00:01.000Z",
  });
  expect(JSON.stringify(found)).not.toMatch(/ann|bob/);
});

test("one player sending a proposal a hundred times counts once and keeps one sample", async () => {
  const { send, list } = backend();
  for (let again = 0; again < 100; again++) {
    await send("ann", [candidate("Zealot Hat")]);
  }
  expect(await list()).toMatchObject([{ players: 1, samples: [{}] }]);
  expect(MAX_CANDIDATE_SAMPLES).toBe(5);
});

test("the same fields sent in another order are one proposal", async () => {
  const { send, list } = backend();
  await send("ann", [candidate("Zealot Hat", { proposed: { drops: ["RARE"], id: "zealot_hat" } })]);
  await send("bob", [candidate("Zealot Hat", { proposed: { id: "zealot_hat", drops: ["RARE"] } })]);
  expect(await list()).toMatchObject([{ players: 2 }]);
});

test("a candidate past any bound, or with a field nobody named, is refused", async () => {
  const { send, list } = backend();
  let player = 0;
  const status = (extra: object) => send(`p${String(player++)}`, [{ ...candidate("Zealot Hat"), ...extra }]);
  const evidence = candidate("Zealot Hat").evidence;
  expect(await status({})).toBe(204);
  expect(await status({ catalog: "Items" }), "a catalog file is a lower-case word").toBe(400);
  expect(await status({ catalog: "../items" })).toBe(400);
  expect(await status({ key: "" })).toBe(400);
  expect(await status({ key: " Zealot Hat" }), "a padded key").toBe(400);
  expect(await status({ key: "x".repeat(128) })).toBe(204);
  expect(await status({ key: "x".repeat(129) })).toBe(400);
  expect(await status({ proposed: {} }), "a proposal proposes something").toBe(400);
  expect(
    await status({ proposed: { drops: [{ tier: "RARE" }] } }),
    "a value is a word, a number or a list of them",
  ).toBe(400);
  expect(await status({ proposed: { drops: Array.from({ length: 17 }, () => "RARE") } })).toBe(400);
  expect(await status({ proposed: { "drops!": ["RARE"] } })).toBe(400);
  expect(await status({ reason: "This item is not in catalog/items.json." }), "the reviewer's tools say why").toBe(400);
  const line = (extra: object) => status({ evidence: { ...evidence, line: { ...evidence.line, ...extra } } });
  expect(await line({ trimmed: true })).toBe(204);
  expect(await line({ trimmed: false }), "trimmed is only ever said when it is so").toBe(400);
  expect(await line({ spans: [{ text: "x", font: `minecraft:${"a".repeat(118)}` }] })).toBe(204);
  expect(await line({ spans: [{ text: "x", font: `minecraft:${"a".repeat(119)}` }] }), "a font is bounded").toBe(400);
  const held = (inventory: object) => status({ evidence: { ...evidence, inventory } });
  expect(await held({ id: "zealot_hat", rarity: "LEGENDARY", type: "HELMET" })).toBe(204);
  expect(await held({ id: "Steve's hat" }), "an id has the server's shape").toBe(400);
  expect(await held({ id: "zealot_hat", rarity: "legendary" }), "a rarity is the server's upper-case word").toBe(400);
  expect(await held({ rarity: "LEGENDARY" }), "inventory facts come with the item's id").toBe(400);
  expect(await status({ evidence: { ...evidence, line: { ...evidence.line, text: "x".repeat(4097) } } })).toBe(400);
  expect(
    await status({ evidence: { ...evidence, line: { ...evidence.line, spans: [{ text: "x".repeat(1025) }] } } }),
  ).toBe(400);
  expect(await status({ evidence: { ...evidence, read: { tier: "x".repeat(257) } } })).toBe(400);
  expect(await status({ evidence: { ...evidence, inventory: { id: "zealot_hat", owner: "Ann" } } })).toBe(400);
  expect(await status({ context: { area: "The End", uuid: "x" } })).toBe(400);
  expect(await status({ userId: "someone" }), "no account id rides inside a candidate").toBe(400);
  expect(
    await send(
      "q",
      Array.from({ length: 51 }, (_, index) => candidate(`item${String(index)}`)),
    ),
  ).toBe(400);
  expect((await list()).map(({ key }) => key)).toEqual(["Zealot Hat", "x".repeat(128)]);
});

const largest = (index: number) => {
  const full = candidate(`item${String(index)}`);
  return {
    ...full,
    evidence: {
      ...full.evidence,
      line: { text: "x".repeat(4096), spans: [{ text: "x".repeat(1024) }, { text: "x".repeat(1024) }] },
    },
  };
};

test("the mod's largest batch fits, and a body over 1 MiB does not", async () => {
  const { send } = backend();
  expect(
    await send(
      "ann",
      Array.from({ length: 50 }, (_, index) => largest(index)),
    ),
  ).toBe(204);
  const over = Array.from({ length: 50 }, (_, index) => ({
    ...largest(index),
    evidence: {
      ...largest(index).evidence,
      line: { text: "x", spans: Array.from({ length: 64 }, () => ({ text: "x".repeat(400) })) },
    },
  }));
  expect(await send("bob", over)).toBe(413);
});

test("a player who sends candidates too often is answered 429 until the next minute", async () => {
  const { send } = backend(true);
  const limit = config.cloudflare?.ratelimits?.find((rate) => rate.name === "RATE_CANDIDATES")?.simple.limit ?? 0;
  expect(limit).toBe(5);
  await advance(clock, 60_000);
  for (let index = 0; index < limit; index++) {
    expect(await send("dan", [candidate("Zealot Hat")])).toBe(204);
  }
  expect(await send("dan", [candidate("Zealot Hat")])).toBe(429);
  expect(await send("eve", [candidate("Zealot Hat")])).toBe(204);
});

test("the admin listing is only for the agent, and takes a limit", async () => {
  const { call, send, list } = backend();
  await send("ann", [candidate("a"), candidate("b")]);
  await send("bob", [candidate("b")]);
  expect((await list("?limit=1")).map(({ key }) => key)).toEqual(["b"]);
  expect((await call("ann", "GET", "/v1/admin/candidates")).status).toBe(401);
  expect((await call("agent", "GET", "/v1/admin/candidates?limit=501")).status).toBe(400);
});

test("a resolved proposal leaves the listing, stays out while players still send it, and comes back when reopened", async () => {
  const { call, send, list } = backend();
  await send("ann", [candidate("Zealot Hat"), candidate("Ender Stone")]);
  const [zealot] = await list("?limit=1");
  const id = zealot?.id ?? "";
  expect(id).toMatch(/^[0-9a-f]{16}$/u);
  expect((await call("agent", "POST", `/v1/admin/candidates/${id}/resolve`, { verdict: "rejected" })).status).toBe(204);
  expect((await call("agent", "POST", "/v1/admin/candidates/nothing/resolve", { verdict: "added" })).status).toBe(404);
  expect((await call("agent", "POST", `/v1/admin/candidates/${id}/resolve`, { verdict: "maybe" })).status).toBe(400);
  await send("bob", [candidate("Zealot Hat")]);
  expect((await list()).map(({ key }) => key)).toEqual(["Ender Stone"]);
  expect((await call("agent", "GET", "/v1/admin/candidates/resolved")).value).toMatchObject([
    { id, key: "Zealot Hat", proposed: { drops: ["RARE"] }, verdict: "rejected" },
  ]);
  expect((await call("ann", "POST", `/v1/admin/candidates/${id}/reopen`)).status).toBe(401);
  expect((await call("agent", "POST", `/v1/admin/candidates/${id}/reopen`)).status).toBe(204);
  expect((await call("agent", "POST", `/v1/admin/candidates/${id}/reopen`)).status).toBe(404);
  await send("bob", [candidate("Zealot Hat")]);
  expect((await list()).map(({ key }) => key).toSorted()).toEqual(["Ender Stone", "Zealot Hat"]);
});

test("a report nobody repeats for 90 days leaves the listing", async () => {
  const { send, list } = backend();
  await send("ann", [candidate("Zealot Hat")]);
  await advance(clock, 89 * 24 * 60 * 60 * 1000);
  expect(await list()).toHaveLength(1);
  await advance(clock, 2 * 24 * 60 * 60 * 1000);
  expect(await list()).toEqual([]);
});
