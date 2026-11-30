import { Duration, Effect } from "effect";
import { HttpApiError } from "effect/http-api";

import { isoAgo, nowIso } from "../ids.ts";
import type { CatalogCandidate, Proposed, Verdict } from "./model.ts";
import { CandidateStore } from "./store.ts";

/** @keep Any signed-in client can invent candidates, and a catalog holds a few thousand entries. */
export const MAX_CANDIDATE_ROWS = 20_000;

export const MAX_PLAYER_CANDIDATE_ROWS = 500;

export const MAX_CANDIDATE_SAMPLES = 5;

export const MAX_CANDIDATES_PAGE = 500;

/** @keep A player's report that nobody repeats for this long expires, so a queue at its cap still takes new ones. */
export const CANDIDATE_LIFETIME = Duration.days(90);

// @keep The fields in name order, so the same proposal sent in another order counts as one.
export const canonical = (proposed: Proposed) =>
  JSON.stringify(Object.fromEntries(Object.entries(proposed).toSorted(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))));

export const proposalId = (catalog: string, key: string, proposed: string) =>
  Effect.promise(async () => {
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(JSON.stringify([catalog, key, proposed])),
    );
    return [...new Uint8Array(digest).slice(0, 8)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
  });

const expiredBefore = isoAgo(CANDIDATE_LIFETIME);

export const report = Effect.fn(function* (
  userId: string,
  modVersion: string,
  candidates: readonly CatalogCandidate[],
) {
  const seen = yield* nowIso;
  const proposals = yield* Effect.forEach(candidates, ({ catalog, key, proposed, evidence, context }) =>
    Effect.map(proposalId(catalog, key, canonical(proposed)), (id) => ({
      id,
      catalog,
      key,
      proposed: canonical(proposed),
      sample: { evidence, context, modVersion, seen },
    })),
  );
  yield* (yield* CandidateStore).record(userId, modVersion, proposals, {
    maxRows: MAX_CANDIDATE_ROWS,
    maxPlayerRows: MAX_PLAYER_CANDIDATE_ROWS,
    maxSamples: MAX_CANDIDATE_SAMPLES,
    expiredBefore: yield* expiredBefore,
  });
});

export const list = Effect.fn(function* (limit: number) {
  return yield* (yield* CandidateStore).list(limit, yield* expiredBefore);
});

export const resolve = Effect.fn(function* (id: string, verdict: Verdict) {
  if (!(yield* (yield* CandidateStore).resolve(id, verdict, yield* nowIso))) {
    return yield* new HttpApiError.NotFound();
  }
});

export const reopen = Effect.fn(function* (id: string) {
  if (!(yield* (yield* CandidateStore).reopen(id))) {
    return yield* new HttpApiError.NotFound();
  }
});

export const resolved = Effect.flatMap(CandidateStore, (store) => store.resolved);
