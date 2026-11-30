import { Schema } from "effect";

import { SightedLine } from "../items/model.ts";

/** @keep A catalog file's name and a source's name are short lower-case words, as `items` or `drop`. */
const Word = Schema.String.check(Schema.isPattern(/^[a-z][a-z0-9-]{0,31}$/u));
const FieldName = Schema.String.check(Schema.isPattern(/^[A-Za-z][A-Za-z0-9_]{0,31}$/u));
const Short = Schema.String.check(Schema.isMaxLength(128));
const Scalar = Schema.Union([Short, Schema.Finite, Schema.Boolean]);

export const MAX_FIELDS = 16;

/** @keep The fields as the catalog file writes them, and a list holds the values to add, so a reviewer can merge them as
 * they are. */
export const Proposed = Schema.Record(
  FieldName,
  Schema.Union([Scalar, Schema.Array(Scalar).check(Schema.isMaxLength(MAX_FIELDS))]),
).check(Schema.isMinProperties(1), Schema.isMaxProperties(MAX_FIELDS));
export type Proposed = typeof Proposed.Type;

/** @keep Any signed-in client can send anything, so this is a proposal for a person to review and never an entry. Fields
 * are only ever added, because the payload is read strictly and an older backend never runs against a newer mod. */
export const CatalogCandidate = Schema.Struct({
  catalog: Word,
  key: Short.check(Schema.isPattern(/^\S(?:.*\S)?$/u)),
  proposed: Proposed,
  reason: Schema.String.check(Schema.isMaxLength(256)),
  evidence: Schema.Struct({
    source: Word,
    line: Schema.Struct({ text: Schema.String.check(Schema.isMaxLength(4096)), spans: SightedLine }),
    read: Schema.Record(FieldName, Schema.String.check(Schema.isMaxLength(256))).check(
      Schema.isMaxProperties(MAX_FIELDS),
    ),
    inventory: Schema.optionalKey(
      Schema.Struct({
        id: Schema.optionalKey(Short),
        rarity: Schema.optionalKey(Short),
        type: Schema.optionalKey(Short),
      }),
    ),
  }),
  context: Schema.Struct({ area: Schema.optionalKey(Short), place: Schema.optionalKey(Short) }),
});
export type CatalogCandidate = typeof CatalogCandidate.Type;

/** @keep What one player sent, without who: the reviewer reads the line and what the mod read off it. */
export const CandidateSample = Schema.Struct({
  reason: CatalogCandidate.fields.reason,
  evidence: CatalogCandidate.fields.evidence,
  context: CatalogCandidate.fields.context,
  modVersion: Schema.String,
  seen: Schema.String,
});
export type CandidateSample = typeof CandidateSample.Type;

/** @keep Players counts distinct players, each once however often they report it, and agreement is a reason to look, not
 * proof, since a modified client can send anything. */
export const CandidateReport = Schema.Struct({
  catalog: Schema.String,
  key: Schema.String,
  proposed: Proposed,
  players: Schema.Int,
  firstSeen: Schema.String,
  lastSeen: Schema.String,
  modVersions: Schema.Array(Schema.String),
  samples: Schema.Array(CandidateSample),
});
export type CandidateReport = typeof CandidateReport.Type;
