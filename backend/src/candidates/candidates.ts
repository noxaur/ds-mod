import { Effect } from "effect";

import { nowIso } from "../ids.ts";
import type { CatalogCandidate, Proposed } from "./model.ts";
import { CandidateStore } from "./store.ts";

/** @keep Any signed-in client can invent candidates, and a catalog holds a few thousand entries. */
export const MAX_CANDIDATE_ROWS = 20_000;

export const MAX_PLAYER_CANDIDATE_ROWS = 500;

export const MAX_CANDIDATE_SAMPLES = 5;

export const MAX_CANDIDATES_PAGE = 500;

// @keep The fields in name order, so the same proposal sent in another order counts as one.
export const canonical = (proposed: Proposed) =>
  JSON.stringify(Object.fromEntries(Object.entries(proposed).toSorted(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))));

export const report = Effect.fn(function* (
  userId: string,
  modVersion: string,
  candidates: readonly CatalogCandidate[],
) {
  const seen = yield* nowIso;
  const proposals = candidates.map(({ catalog, key, proposed, reason, evidence, context }) => ({
    catalog,
    key,
    proposed: canonical(proposed),
    sample: { reason, evidence, context, modVersion, seen },
  }));
  yield* (yield* CandidateStore).record(userId, modVersion, proposals, {
    maxRows: MAX_CANDIDATE_ROWS,
    maxPlayerRows: MAX_PLAYER_CANDIDATE_ROWS,
    maxSamples: MAX_CANDIDATE_SAMPLES,
  });
});

export const list = (limit: number) => Effect.flatMap(CandidateStore, (store) => store.list(limit));
