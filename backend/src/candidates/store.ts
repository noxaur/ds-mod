import type { Effect } from "effect";
import { Context } from "effect";

import type { CandidateReport, CandidateSample } from "./model.ts";

/** @keep A proposal is its catalog file, its key and its fields as canonical JSON, so two players who saw the same thing
 * count toward one row. */
export interface Proposal {
  readonly catalog: string;
  readonly key: string;
  readonly proposed: string;
  readonly sample: CandidateSample;
}

export interface CandidateLimits {
  readonly maxRows: number;
  readonly maxPlayerRows: number;
  readonly maxSamples: number;
}

export class CandidateStore extends Context.Service<
  CandidateStore,
  {
    readonly record: (
      userId: string,
      modVersion: string,
      proposals: readonly Proposal[],
      limits: CandidateLimits,
    ) => Effect.Effect<void>;
    readonly list: (limit: number) => Effect.Effect<readonly CandidateReport[]>;
  }
>()("dragen/candidates/CandidateStore") {}
