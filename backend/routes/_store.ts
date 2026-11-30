import { Effect, Option, Schema } from "effect";
import { and, asc, db, eq, gt, inArray, lt, sql } from "void/db";
import { kv } from "void/kv";
import { storage } from "void/storage";
import { requireRuntimeBinding } from "void/_env";

import {
  candidateResolutions,
  candidateSamples,
  candidates,
  itemSamples,
  itemSeen,
  itemTextures,
  requests,
  skips,
  submissions,
  unknowns,
} from "../db/schema.ts";
import { CandidateSample, Proposed, Verdict } from "../src/candidates/model.ts";
import type { CandidateStore } from "../src/candidates/store.ts";
import { RecordingRequest, RequestSpec } from "../src/contrib/model.ts";
import type { Store } from "../src/contrib/store.ts";
import { ItemSighting } from "../src/items/model.ts";
import {
  appearancesFrom,
  type EntryTally,
  fold,
  hintsFrom,
  type ItemStore,
  pageOf,
  type TextureTally,
} from "../src/items/store.ts";
import type { Limiter, Rate } from "../src/limiter.ts";
import { type ProfileStore, WriteRefused } from "../src/profiles/store.ts";
import { type Upstream, UpstreamDown } from "../src/profiles/upstream.ts";

const decodeSpec = Schema.decodeUnknownSync(RequestSpec);
// @keep A sample kept before a bound was tightened no longer decodes, and is left out rather than failing its entry.
const decodeSighting = Schema.decodeUnknownOption(ItemSighting);
const decodeStatus = Schema.decodeUnknownSync(RecordingRequest.fields.status);
const run = <A>(query: () => PromiseLike<A>) => Effect.orDie(Effect.tryPromise(query));

const toRequest = (row: typeof requests.$inferSelect) => ({
  ...decodeSpec(row.spec),
  id: row.id,
  status: decodeStatus(row.status),
  createdAt: row.createdAt,
});

export const contribStore: Store["Service"] = {
  insertRequest: ({ id, status, createdAt, ...spec }) =>
    run(() => db.insert(requests).values({ id, status, createdAt, spec })).pipe(Effect.asVoid),
  requests: run(() => db.select().from(requests).orderBy(asc(requests.createdAt))).pipe(
    Effect.map((rows) => rows.map(toRequest)),
  ),
  request: (id) =>
    run(() => db.select().from(requests).where(eq(requests.id, id))).pipe(
      Effect.map((rows) => (rows[0] === undefined ? null : toRequest(rows[0]))),
    ),
  fill: (id) =>
    run(() =>
      db
        .update(requests)
        .set({ status: "filled" })
        .where(and(eq(requests.id, id), eq(requests.status, "open"))),
    ).pipe(Effect.asVoid),
  close: (id) =>
    run(() => db.update(requests).set({ status: "closed" }).where(eq(requests.id, id))).pipe(Effect.asVoid),
  insertSkip: (requestId, userId) =>
    run(() => db.insert(skips).values({ requestId, userId }).onConflictDoNothing()).pipe(Effect.asVoid),
  skips: run(() => db.select().from(skips)),
  doneBy: (userId) =>
    run(async () => [
      ...(await db.select({ id: skips.requestId }).from(skips).where(eq(skips.userId, userId))),
      ...(await db.select({ id: submissions.requestId }).from(submissions).where(eq(submissions.userId, userId))),
    ]).pipe(Effect.map((rows) => rows.map((row) => row.id))),
  insertSubmission: (row, capture, maxRuns) =>
    run(async () => {
      await storage.put(`captures/${row.id}`, capture);
      // @keep One statement, so a second upload or a close cannot slip in between the check and the insert.
      const kept = await db.all<{ id: string }>(sql`
        INSERT INTO ${submissions} (id, request_id, user_id, mod_version, bytes, created_at)
        SELECT ${row.id}, ${row.requestId}, ${row.userId}, ${row.modVersion}, ${row.bytes}, ${row.createdAt}
        WHERE (SELECT count(*) FROM ${submissions} WHERE request_id = ${row.requestId}) < ${maxRuns}
          AND NOT EXISTS (SELECT 1 FROM ${requests} WHERE id = ${row.requestId} AND status = 'closed')
        ON CONFLICT DO NOTHING
        RETURNING id
      `);
      if (kept.length === 0) {
        await storage.delete(`captures/${row.id}`);
      }
      return kept.length > 0;
    }),
  submissions: run(() => db.select().from(submissions).orderBy(asc(submissions.createdAt), asc(submissions.id))),
  submissionsOf: (requestId) =>
    run(() =>
      db
        .select()
        .from(submissions)
        .where(eq(submissions.requestId, requestId))
        .orderBy(asc(submissions.createdAt), asc(submissions.id)),
    ),
  capture: (id) =>
    run(async () => {
      const object = await storage.get(`captures/${id}`);
      return object === null ? null : new Uint8Array(await object.arrayBuffer());
    }),
  countUnknown: (unknown, maxRows) =>
    run(() =>
      // @keep One statement, so two new signatures at once cannot both pass the cap.
      db.run(sql`
        INSERT INTO ${unknowns} (kind, signature, sample, count, mod_version, first_seen)
        SELECT ${unknown.kind}, ${unknown.signature}, ${unknown.sample}, 1, ${unknown.modVersion}, ${unknown.firstSeen}
        WHERE EXISTS (
          SELECT 1 FROM ${unknowns} WHERE kind = ${unknown.kind} AND signature = ${unknown.signature}
        ) OR (SELECT count(*) FROM ${unknowns}) < ${maxRows}
        ON CONFLICT(kind, signature) DO UPDATE SET count = count + 1
      `),
    ),
  unknowns: run(() => db.select().from(unknowns)),
};

export const profileStore: ProfileStore["Service"] = {
  get: (key) => run(() => kv.get(key)),
  put: (key, value, ttlSeconds) =>
    Effect.tryPromise({ try: () => kv.put(key, value, { ttl: ttlSeconds }), catch: () => new WriteRefused() }),
};

export const upstream: Upstream["Service"] = {
  get: (path) =>
    Effect.tryPromise({
      try: async () => {
        const response = await fetch(`https://dragsim.co${path}`, { signal: AbortSignal.timeout(10_000) });
        return { status: response.status, body: await response.json() };
      },
      catch: () => new UpstreamDown(),
    }),
};

const tallies = (entries?: readonly string[]) =>
  db
    .select({
      entry: itemSeen.entry,
      players: sql<number>`count(*)`,
      glintPlayers: sql<number>`sum(${itemSeen.glint})`,
      alwaysGlintPlayers: sql<number>`sum(${itemSeen.glint} * (1 - ${itemSeen.plain}))`,
    })
    .from(itemSeen)
    .where(entries === undefined ? undefined : inArray(itemSeen.entry, [...entries]))
    .groupBy(itemSeen.entry);

const textureTallies = (entries?: readonly string[]) =>
  db
    .select({
      entry: itemTextures.entry,
      skinId: itemTextures.skinId,
      texture: itemTextures.texture,
      players: sql<number>`count(*)`,
    })
    .from(itemTextures)
    .where(entries === undefined ? undefined : inArray(itemTextures.entry, [...entries]))
    .groupBy(itemTextures.entry, itemTextures.skinId, itemTextures.texture);

// @keep D1 takes at most 100 bound values in a statement.
const CHUNK = 90;

const talliesOf = async (entries: readonly string[]) => {
  const found: EntryTally[] = [];
  const textures: TextureTally[] = [];
  for (let from = 0; from < entries.length; from += CHUNK) {
    const chunk = entries.slice(from, from + CHUNK);
    found.push(...(await tallies(chunk)));
    textures.push(...(await textureTallies(chunk)));
  }
  return { found, textures };
};

type Statements = Parameters<typeof db.batch>[0];

const batch = async (statements: Statements[number][]) => {
  const [first, ...rest] = statements;
  if (first !== undefined) {
    await db.batch([first, ...rest]);
  }
};

/** @keep The caps are counted inside the insert, so two reports cannot both pass them. */
const seenWrite = (userId: string, modVersion: string, limits: { maxRows: number; maxPlayerRows: number }) => {
  return (entry: string, glint: boolean, plain: boolean) =>
    db
      .insert(itemSeen)
      .select(
        db
          .select({
            entry: sql`${entry}`.as("entry"),
            userId: sql`${userId}`.as("user_id"),
            glint: sql`${glint ? 1 : 0}`.as("glint"),
            plain: sql`${plain ? 1 : 0}`.as("plain"),
            modVersion: sql`${modVersion}`.as("mod_version"),
          })
          .from(sql`(select 1) as one`).where(sql`
            EXISTS (SELECT 1 FROM ${itemSeen} WHERE entry = ${entry} AND user_id = ${userId})
            OR (
              (SELECT count(*) FROM ${itemSeen} WHERE user_id = ${userId}) < ${limits.maxPlayerRows}
              AND (SELECT count(*) FROM ${itemSeen}) < ${limits.maxRows}
            )
          `),
      )
      .onConflictDoUpdate({
        target: [itemSeen.entry, itemSeen.userId],
        set: {
          glint: sql`max(${itemSeen.glint}, excluded.glint)`,
          plain: sql`max(${itemSeen.plain}, excluded.plain)`,
          modVersion: sql`excluded.mod_version`,
        },
      });
};

const textureWrite = (userId: string, limits: { maxRows: number; maxPlayerRows: number }) => {
  return (entry: string, skinId: string, texture: string) =>
    db
      .insert(itemTextures)
      .select(
        db
          .select({
            entry: sql`${entry}`.as("entry"),
            userId: sql`${userId}`.as("user_id"),
            skinId: sql`${skinId}`.as("skin_id"),
            texture: sql`${texture}`.as("texture"),
          })
          .from(sql`(select 1) as one`).where(sql`
            EXISTS (SELECT 1 FROM ${itemSeen} WHERE entry = ${entry} AND user_id = ${userId})
            AND (
              EXISTS (
                SELECT 1 FROM ${itemTextures}
                WHERE entry = ${entry} AND user_id = ${userId} AND skin_id = ${skinId}
              )
              OR (
                (SELECT count(*) FROM ${itemTextures} WHERE user_id = ${userId}) < ${limits.maxPlayerRows}
                AND (SELECT count(*) FROM ${itemTextures}) < ${limits.maxRows}
              )
            )
          `),
      )
      .onConflictDoUpdate({
        target: [itemTextures.entry, itemTextures.userId, itemTextures.skinId],
        set: { texture: sql`excluded.texture` },
      });
};

const sampleWrite = (userId: string, maxSamples: number) => (entry: string, sample: ItemSighting) =>
  db
    .insert(itemSamples)
    .select(
      db
        .select({
          entry: sql`${entry}`.as("entry"),
          userId: sql`${userId}`.as("user_id"),
          sample: sql`${JSON.stringify(sample)}`.as("sample"),
        })
        .from(sql`(select 1) as one`).where(sql`
          EXISTS (SELECT 1 FROM ${itemSeen} WHERE entry = ${entry} AND user_id = ${userId})
          AND (SELECT count(*) FROM ${itemSamples} WHERE entry = ${entry}) < ${maxSamples}
        `),
    )
    .onConflictDoNothing();

export const itemStore: ItemStore["Service"] = {
  record: (userId, modVersion, observations, limits) =>
    run(async () => {
      const folded = fold(observations);
      if (folded.length === 0) {
        return;
      }
      const seen = seenWrite(userId, modVersion, limits);
      const texture = textureWrite(userId, limits);
      const sample = sampleWrite(userId, limits.maxSamples);
      await batch([
        ...folded.map(({ entry, glint, plain }) => seen(entry, glint, plain)),
        ...folded.flatMap(({ entry, textures }) =>
          [...textures].map(([skinId, value]) => texture(entry, skinId, value)),
        ),
        ...folded.flatMap(({ entry, sample: kept }) => (kept === null ? [] : [sample(entry, kept)])),
      ]);
    }),
  appearances: ({ entry, after, limit }) =>
    run(async () => {
      if (entry !== undefined) {
        const rows = await db
          .select({ sample: itemSamples.sample })
          .from(itemSamples)
          .where(eq(itemSamples.entry, entry));
        const { found, textures } = await talliesOf([entry]);
        const samples = new Map([[entry, rows.flatMap(({ sample }) => Option.toArray(decodeSighting(sample)))]]);
        return { items: appearancesFrom(found, textures, samples), next: null };
      }
      const names = await db
        .select({ entry: itemSeen.entry })
        .from(itemSeen)
        .where(after === undefined ? undefined : gt(itemSeen.entry, after))
        .groupBy(itemSeen.entry)
        .orderBy(asc(itemSeen.entry))
        .limit(limit + 1);
      const { entries, next } = pageOf(
        names.map(({ entry: name }) => name),
        limit,
      );
      const { found, textures } = await talliesOf(entries);
      return { items: appearancesFrom(found, textures, new Map()), next };
    }),
  hints: (entries) =>
    run(async () => {
      const { found, textures } = await talliesOf(entries);
      return hintsFrom(entries, found, textures);
    }),
};

const decodeSamples = Schema.decodeUnknownSync(Schema.Array(Schema.Unknown));
const decodeSample = Schema.decodeUnknownOption(CandidateSample);
const decodeProposed = Schema.decodeUnknownSync(Proposed);
const decodeVersions = Schema.decodeUnknownSync(Schema.Array(Schema.String));
const decodeVerdict = Schema.decodeUnknownSync(Verdict);

interface ListedRow {
  readonly id: string;
  readonly catalog: string;
  readonly key: string;
  readonly proposed: string;
  readonly players: number;
  readonly firstSeen: string;
  readonly lastSeen: string;
  readonly modVersions: string;
  readonly samples: string;
}

export const candidateStore: CandidateStore["Service"] = {
  record: (userId, modVersion, proposals, limits) =>
    run(async () => {
      // @keep Expired rows go first, in the same batch, so the caps below count only live ones.
      const expire = [
        db.delete(candidateSamples).where(sql`(proposal_id, user_id) IN (
          SELECT proposal_id, user_id FROM ${candidates} WHERE last_seen < ${limits.expiredBefore}
        )`),
        db.delete(candidates).where(lt(candidates.lastSeen, limits.expiredBefore)),
      ];
      /** @keep The caps are counted inside each insert, so two reports cannot both pass them, and a resolved proposal
       * takes no new report. */
      const row = ({ id, catalog, key, proposed, sample }: (typeof proposals)[number]) =>
        db
          .insert(candidates)
          .select(
            db
              .select({
                proposalId: sql`${id}`.as("proposal_id"),
                userId: sql`${userId}`.as("user_id"),
                catalog: sql`${catalog}`.as("catalog"),
                key: sql`${key}`.as("key"),
                proposed: sql`${proposed}`.as("proposed"),
                modVersion: sql`${modVersion}`.as("mod_version"),
                firstSeen: sql`${sample.seen}`.as("first_seen"),
                lastSeen: sql`${sample.seen}`.as("last_seen"),
              })
              .from(sql`(select 1) as one`).where(sql`
                NOT EXISTS (SELECT 1 FROM ${candidateResolutions} WHERE proposal_id = ${id})
                AND (
                  EXISTS (SELECT 1 FROM ${candidates} WHERE proposal_id = ${id} AND user_id = ${userId})
                  OR (
                    (SELECT count(*) FROM ${candidates} WHERE user_id = ${userId}) < ${limits.maxPlayerRows}
                    AND (SELECT count(*) FROM ${candidates}) < ${limits.maxRows}
                  )
                )
              `),
          )
          .onConflictDoUpdate({
            target: [candidates.proposalId, candidates.userId],
            set: { modVersion: sql`excluded.mod_version`, lastSeen: sql`excluded.last_seen` },
          });
      const kept = ({ id, sample }: (typeof proposals)[number]) =>
        db
          .insert(candidateSamples)
          .select(
            db
              .select({
                proposalId: sql`${id}`.as("proposal_id"),
                userId: sql`${userId}`.as("user_id"),
                sample: sql`${JSON.stringify(sample)}`.as("sample"),
              })
              .from(sql`(select 1) as one`).where(sql`
                EXISTS (SELECT 1 FROM ${candidates} WHERE proposal_id = ${id} AND user_id = ${userId})
                AND (SELECT count(*) FROM ${candidateSamples} WHERE proposal_id = ${id}) < ${limits.maxSamples}
              `),
          )
          .onConflictDoNothing();
      await batch([...expire, ...proposals.flatMap((proposal) => [row(proposal), kept(proposal)])]);
    }),
  /** @keep One statement, so a proposal always comes with the samples of the same moment. It groups every live row, so
   * its cost grows with the rows, at most the table's cap, and reads samples only for the proposals it returns. */
  list: (limit, expiredBefore) =>
    run(async () => {
      const rows = await db.all<ListedRow>(sql`
        SELECT top.*, (
          SELECT json_group_array(json(s.sample)) FROM ${candidateSamples} s
          JOIN ${candidates} c ON c.proposal_id = s.proposal_id AND c.user_id = s.user_id AND c.last_seen >= ${expiredBefore}
          WHERE s.proposal_id = top.id
        ) AS samples
        FROM (
          SELECT proposal_id AS id, min(catalog) AS catalog, min(key) AS key, min(proposed) AS proposed,
            count(*) AS players, min(first_seen) AS firstSeen, max(last_seen) AS lastSeen,
            json_group_array(DISTINCT mod_version) AS modVersions
          FROM ${candidates} WHERE last_seen >= ${expiredBefore}
          GROUP BY proposal_id ORDER BY players DESC, lastSeen DESC, id LIMIT ${limit}
        ) AS top
        ORDER BY top.players DESC, top.lastSeen DESC, top.id
      `);
      return rows.map((row) => ({
        id: row.id,
        catalog: row.catalog,
        key: row.key,
        proposed: decodeProposed(JSON.parse(row.proposed)),
        players: row.players,
        firstSeen: row.firstSeen,
        lastSeen: row.lastSeen,
        modVersions: decodeVersions(JSON.parse(row.modVersions)).toSorted(),
        samples: decodeSamples(JSON.parse(row.samples))
          .flatMap((sample) => Option.toArray(decodeSample(sample)))
          .toSorted((a, b) => (a.seen < b.seen ? -1 : a.seen > b.seen ? 1 : 0)),
      }));
    }),
  resolve: (id, verdict, at) =>
    run(async () => {
      // @keep One batch: the verdict is kept and the proposal's rows and samples go, freeing their places.
      await db.batch([
        db
          .insert(candidateResolutions)
          .select(
            db
              .select({
                proposalId: candidates.proposalId,
                catalog: candidates.catalog,
                key: candidates.key,
                proposed: candidates.proposed,
                verdict: sql`${verdict}`.as("verdict"),
                resolvedAt: sql`${at}`.as("resolved_at"),
              })
              .from(candidates)
              .where(eq(candidates.proposalId, id))
              .limit(1),
          )
          .onConflictDoNothing(),
        db.update(candidateResolutions).set({ verdict, resolvedAt: at }).where(eq(candidateResolutions.proposalId, id)),
        db.delete(candidateSamples).where(eq(candidateSamples.proposalId, id)),
        db.delete(candidates).where(eq(candidates.proposalId, id)),
      ]);
      const found = await db
        .select({ id: candidateResolutions.proposalId })
        .from(candidateResolutions)
        .where(eq(candidateResolutions.proposalId, id));
      return found.length > 0;
    }),
  reopen: (id) =>
    run(async () => {
      const gone = await db
        .delete(candidateResolutions)
        .where(eq(candidateResolutions.proposalId, id))
        .returning({ id: candidateResolutions.proposalId });
      return gone.length > 0;
    }),
  resolved: run(() =>
    db
      .select()
      .from(candidateResolutions)
      .orderBy(asc(candidateResolutions.resolvedAt), asc(candidateResolutions.proposalId)),
  ).pipe(
    Effect.map((rows) =>
      rows.map((row) => ({
        id: row.proposalId,
        catalog: row.catalog,
        key: row.key,
        proposed: decodeProposed(JSON.parse(row.proposed)),
        verdict: decodeVerdict(row.verdict),
        resolvedAt: row.resolvedAt,
      })),
    ),
  ),
};

const RATE_BINDINGS: Record<Rate, string> = {
  player: "RATE_PLAYER",
  profile: "RATE_PROFILE",
  items: "RATE_ITEMS",
  candidates: "RATE_CANDIDATES",
};

/** @keep Cloudflare counts each rate in each of its locations apart and catches up in the background, so a player who
 * moves between locations gets a little more. */
export const limiter: Limiter = {
  allow: (rate, userId) =>
    run(() => requireRuntimeBinding<RateLimit>(RATE_BINDINGS[rate]).limit({ key: userId })).pipe(
      Effect.map(({ success }) => success),
    ),
};
