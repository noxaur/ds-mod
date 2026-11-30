import type { Effect } from "effect";
import { Context } from "effect";

import type { CandidateReport, CandidateSample, Resolution, Verdict } from "./model.ts";

export interface Proposal {
  readonly id: string;
  readonly catalog: string;
  readonly key: string;
  readonly proposed: string;
  readonly sample: CandidateSample;
}

export interface CandidateLimits {
  readonly maxRows: number;
  readonly maxPlayerRows: number;
  readonly maxSamples: number;
  readonly expiredBefore: string;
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
    readonly list: (limit: number, expiredBefore: string) => Effect.Effect<readonly CandidateReport[]>;
    readonly resolve: (id: string, verdict: Verdict, at: string) => Effect.Effect<boolean>;
    readonly reopen: (id: string) => Effect.Effect<boolean>;
    readonly resolved: Effect.Effect<readonly Resolution[]>;
  }
>()("dragen/candidates/CandidateStore") {}
