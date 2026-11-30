import { Schema } from "effect";

import { FONT, MAX_LINE_SPANS, MAX_SPAN_TEXT, Span } from "../items/model.ts";

/** @keep A catalog file's name and a source's name are short lower-case words, as `items` or `drop`. */
const Word = Schema.String.check(Schema.isPattern(/^[a-z][a-z0-9-]{0,31}$/u));
const FieldName = Schema.String.check(Schema.isPattern(/^[A-Za-z][A-Za-z0-9_]{0,31}$/u));
const Short = Schema.String.check(Schema.isMaxLength(128));
const Scalar = Schema.Union([Short, Schema.Finite, Schema.Boolean]);
// @keep The server's ids and its upper-case words, the only shapes the mod sends from an inventory.
const ServerId = Schema.String.check(Schema.isPattern(/^[a-z0-9_]{1,64}$/u));
const ServerWord = Schema.String.check(Schema.isPattern(/^[A-Z][A-Z_]{0,31}$/u));

export const MAX_FIELDS = 16;

/** @keep A sighting's line as the backend already took it, with a font bounded too. Only candidates bound it, so the
 * sightings' contract stays as older mods send it. */
const CandidateLine = Schema.Array(
  Span.mapFields((fields) => ({
    ...fields,
    text: fields.text.check(Schema.isMaxLength(MAX_SPAN_TEXT)),
    font: Schema.optionalKey(Schema.String.check(Schema.isMaxLength(128), Schema.isPattern(FONT))),
  })),
).check(Schema.isMaxLength(MAX_LINE_SPANS));

/** @keep The fields as the catalog file writes them, and a list holds the values to add. The backend knows no catalog, so
 * it bounds only the shape: one level of fields, each a short word, a number, a flag or a short list of them. Whether
 * a field fits its file is checked against that file when a reviewer reads it. */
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
    // @keep Set when the mod left out part of the line that it did not read, so a reviewer knows the line was longer.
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

/** @keep Any signed-in client can send anything, so this is a proposal for a person to review and never an entry. Fields
 * are only ever added, because the payload is read strictly and an older backend never runs against a newer mod. */
export const CatalogCandidate = Schema.Struct({
  catalog: Word,
  key: Short.check(Schema.isPattern(/^\S(?:.*\S)?$/u)),
  proposed: Proposed,
  evidence: Evidence,
  context: Where,
});
export type CatalogCandidate = typeof CatalogCandidate.Type;

/** @keep What one player sent, without who: the reviewer reads the line and what the mod read off it. */
export const CandidateSample = Schema.Struct({
  evidence: Evidence,
  context: Where,
  modVersion: Schema.String,
  seen: Schema.String,
});
export type CandidateSample = typeof CandidateSample.Type;

/** @keep Players counts distinct players, each once however often they report it, and agreement is a reason to look, not
 * proof, since a modified client can send anything. Only a few samples are kept, so evidence missing from them may still
 * have been seen. */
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

/** @keep A resolved proposal is remembered, so the reports older releases keep sending don't bring it back. */
export const Resolution = Schema.Struct({
  id: Schema.String,
  catalog: Schema.String,
  key: Schema.String,
  proposed: Proposed,
  verdict: Verdict,
  resolvedAt: Schema.String,
});
export type Resolution = typeof Resolution.Type;
