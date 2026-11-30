import { Schema } from "effect";

import { FONT, MAX_LINE_SPANS, MAX_SPAN_TEXT, Span } from "../items/model.ts";

const Word = Schema.String.check(Schema.isPattern(/^[a-z][a-z0-9-]{0,31}$/u));
const FieldName = Schema.String.check(Schema.isPattern(/^[A-Za-z][A-Za-z0-9_]{0,31}$/u));
const Short = Schema.String.check(Schema.isMaxLength(128));
const Scalar = Schema.Union([Short, Schema.Finite, Schema.Boolean]);
const ServerId = Schema.String.check(Schema.isPattern(/^[a-z0-9_]{1,64}$/u));
const ServerWord = Schema.String.check(Schema.isPattern(/^[A-Z][A-Z_]{0,31}$/u));

export const MAX_FIELDS = 16;

const CandidateLine = Schema.Array(
  Span.mapFields((fields) => ({
    ...fields,
    text: fields.text.check(Schema.isMaxLength(MAX_SPAN_TEXT)),
    font: Schema.optionalKey(Schema.String.check(Schema.isMaxLength(128), Schema.isPattern(FONT))),
  })),
).check(Schema.isMaxLength(MAX_LINE_SPANS));

// @keep The backend knows no catalog, so it bounds only the shape, and the reviewer's tools check a field against its file.
export const Proposed = Schema.Record(
  FieldName,
  Schema.Union([Scalar, Schema.Array(Scalar).check(Schema.isMaxLength(MAX_FIELDS))]),
).check(Schema.isMinProperties(1), Schema.isMaxProperties(MAX_FIELDS));
export type Proposed = typeof Proposed.Type;

const Evidence = Schema.Struct({
  source: Word,
  line: Schema.Struct({
    text: Schema.String.check(Schema.isMaxLength(4096)),
    spans: CandidateLine,
    trimmed: Schema.optionalKey(Schema.Literal(true)),
  }),
  read: Schema.Record(FieldName, Schema.String.check(Schema.isMaxLength(256))).check(
    Schema.isMaxProperties(MAX_FIELDS),
  ),
  inventory: Schema.optionalKey(
    Schema.Struct({ id: ServerId, rarity: Schema.optionalKey(ServerWord), type: Schema.optionalKey(ServerWord) }),
  ),
});

const Where = Schema.Struct({ area: Schema.optionalKey(Short), place: Schema.optionalKey(Short) });

// @keep Fields are only ever added, because the payload is read strictly and an older backend never runs against a newer mod.
export const CatalogCandidate = Schema.Struct({
  catalog: Word,
  key: Short.check(Schema.isPattern(/^\S(?:.*\S)?$/u)),
  proposed: Proposed,
  evidence: Evidence,
  context: Where,
});
export type CatalogCandidate = typeof CatalogCandidate.Type;

export const CandidateSample = Schema.Struct({
  evidence: Evidence,
  context: Where,
  modVersion: Schema.String,
  seen: Schema.String,
});
export type CandidateSample = typeof CandidateSample.Type;

export const CandidateReport = Schema.Struct({
  id: Schema.String,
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

export const Verdict = Schema.Literals(["added", "rejected"]);
export type Verdict = typeof Verdict.Type;

export const Resolution = Schema.Struct({
  id: Schema.String,
  catalog: Schema.String,
  key: Schema.String,
  proposed: Proposed,
  verdict: Verdict,
  resolvedAt: Schema.String,
});
export type Resolution = typeof Resolution.Type;
