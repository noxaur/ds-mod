import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { gunzipSync } from "node:zlib";

import { Data, Effect, Schema } from "effect";
import { FetchHttpClient, HttpClient, HttpClientRequest } from "effect/http";
import { HttpApiClient } from "effect/http-api";

import { Api } from "../src/api.ts";
import { breaks, invalid } from "../../scripts/catalog.ts";
import type { CandidateReport, Proposed } from "../src/candidates/model.ts";
import { RequestSpec } from "../src/contrib/model.ts";

const USAGE = `dsctl asks players for captures and reads them back.

  dsctl create <brief.json> [--area <name>]... [--wanted 3] [--timeout 600]
      Publishes a brief, the same file runClient -Pbrief takes, and prints the request's id. Players in each --area
      are asked, until --wanted of them recorded it. A run longer than --timeout seconds is thrown away.
  dsctl list [--json]        Every request with its runs and how many players skipped it.
  dsctl close <request id>   Stops offering a request, and prints its id.
  dsctl pull <request id> <directory>
      Writes each run as <directory>/<brief name>-<request id>-<letter>.jsonl, ready for cutFixture, and prints each
      path. A run that cannot be read is named on stderr, and dsctl exits 1 after writing the others.
  dsctl unknowns [--json]    What the mod saw and had no handling for, most seen first.
  dsctl candidates [--json] [--limit 500]
      What players proposed for the catalog and nobody resolved, most players first: the proposal's id, the catalog
      file, the key and the fields to add, why, checked against the catalog in this checkout, and the latest line it was
      read from. A proposal that would break its file says so and is not mergeable. With --json, a mergeable one also
      has "entry", the key and its fields to merge into catalog/<catalog>.json, and one that is not has "problems".
  dsctl resolve <proposal id> added|rejected
      Takes a proposal out of the queue, and prints its id. Reports of it stop counting until it is reopened.
  dsctl reopen <proposal id>   Lets a resolved proposal's reports count again, and prints its id.
  dsctl resolved [--json]      Every resolved proposal with its verdict.

DRAGEN_BACKEND is the backend's address (http://127.0.0.1:16385 by default) and DRAGEN_ADMIN_TOKEN its admin token.
Without --json, each line is one item. A control character a player could have sent is printed as an escape, as \\u001b.
A failure goes to stderr with exit code 1.`;

const CATALOG = join(import.meta.dirname, "../../catalog");

// @keep A capture is a few hundred megabytes at most once unpacked.
const MAX_CAPTURE = 1024 * 1024 * 1024;

class Failed extends Data.TaggedError("Failed")<{ readonly message: string }> {}
class Unreadable extends Data.TaggedError("Unreadable") {}

export interface Target {
  readonly backend: string;
  readonly token: string;
  readonly fetch: typeof globalThis.fetch;
  // @keep The catalog proposals are checked against, this checkout's by default.
  readonly catalog?: string;
}

export interface Printed {
  readonly out: readonly string[];
  readonly problems: readonly string[];
}

/** @keep What a player sent reaches the reviewer's terminal, so nothing it holds can move the cursor, recolor or reorder
 * text. A character past U+FFFF is written as its surrogate pair, the only form a JSON escape takes, so `--json` still
 * reads back as what the player sent. */
const visible = (line: string) =>
  line.replaceAll(/[\p{Cc}\p{Cf}\u2028\u2029]/gu, (char) =>
    Array.from({ length: char.length }, (_, unit) => `\\u${char.charCodeAt(unit).toString(16).padStart(4, "0")}`).join(
      "",
    ),
  );

const printed = (out: readonly string[], problems: readonly string[] = []): Printed => ({
  out: out.map(visible),
  problems,
});

const slug = (name: string) =>
  name
    .toLowerCase()
    .replaceAll(/[^a-z0-9]+/g, "-")
    .replaceAll(/^-|-$/g, "") || "brief";

type Entry = Record<string, unknown>;

const isEntry = (value: unknown): value is Entry =>
  typeof value === "object" && value !== null && !Array.isArray(value);

const merged = (entry: Entry, proposed: Proposed): Entry => ({
  ...entry,
  ...Object.fromEntries(
    Object.entries(proposed).map(([field, value]) => {
      const had = entry[field];
      return [field, Array.isArray(value) && Array.isArray(had) ? [...new Set([...had, ...value])] : value];
    }),
  ),
});

/** @keep Why is said from the catalog the reviewer holds, never from the client, and whether the proposal can be merged
 * is the catalog check's own rule: a field keeps the type it has in the file. */
const review = (candidate: CandidateReport, directory: string) => {
  const file = `${candidate.catalog}.json`;
  const path = join(directory, file);
  const text = existsSync(path) ? readFileSync(path, "utf8") : "{}";
  const parsed: unknown = JSON.parse(text);
  const current = isEntry(parsed) ? parsed : {};
  const had = current[candidate.key];
  const entry = isEntry(had) ? had : undefined;
  const lacking = Object.entries(candidate.proposed).flatMap(([field, value]) => {
    const has = entry?.[field];
    if (Array.isArray(value)) {
      const missing = value.filter((one) => !(Array.isArray(has) && has.includes(one)));
      return missing.length === 0 ? [] : [`its ${field} lacks ${missing.map((one) => JSON.stringify(one)).join(", ")}`];
    }
    return has === value ? [] : [has === undefined ? `it has no ${field}` : `its ${field} is ${JSON.stringify(has)}`];
  });
  const reason =
    entry === undefined
      ? `catalog/${file} has no entry for it.`
      : lacking.length === 0
        ? `catalog/${file} already has this.`
        : `catalog/${file} has it, but ${lacking.join("; ")}.`;
  const after = JSON.stringify({ ...current, [candidate.key]: merged(entry ?? {}, candidate.proposed) });
  const problems = [...invalid({ [file]: after }), ...breaks({ [file]: text }, { [file]: after })];
  return { reason, problems };
};

const plural = (count: number, word: string) => `${String(count)} ${word}${count === 1 ? "" : "s"}`;

// @keep One line a reviewer reads without the code: who agreed, what to add where, why, and what it was read from.
const describe = (candidate: CandidateReport, directory: string) => {
  const { reason, problems } = review(candidate, directory);
  const latest = candidate.samples.at(-1);
  const inventory = candidate.samples.findLast((sample) => sample.evidence.inventory !== undefined)?.evidence.inventory;
  const where = [latest?.context.area, latest?.context.place].filter((part) => part !== undefined).join(", ");
  return [
    `${candidate.id}  ${plural(candidate.players, "player")}  catalog/${candidate.catalog}.json  ${JSON.stringify(candidate.key)}  add ${JSON.stringify(candidate.proposed)}`,
    reason,
    problems.length === 0 ? undefined : `NOT MERGEABLE: ${problems.join("; ")}`,
    latest === undefined
      ? undefined
      : `${latest.evidence.source} line ${JSON.stringify(latest.evidence.line.text)}${latest.evidence.line.trimmed === true ? " (trimmed)" : ""}`,
    where === "" ? undefined : `in ${where}`,
    inventory === undefined ? undefined : `inventory showed ${JSON.stringify(inventory)}`,
    `mod ${candidate.modVersions.join(", ")}, ${candidate.firstSeen} to ${candidate.lastSeen}`,
  ]
    .filter((part) => part !== undefined)
    .join("  ");
};

export const dsctl = (args: readonly string[], target: Target) =>
  Effect.gen(function* () {
    const { positionals, values } = yield* Effect.try({
      try: () =>
        parseArgs({
          args: [...args],
          allowPositionals: true,
          options: {
            area: { type: "string", multiple: true, default: [] },
            wanted: { type: "string", default: "3" },
            timeout: { type: "string", default: "600" },
            json: { type: "boolean", default: false },
            limit: { type: "string" },
          },
        }),
      catch: (cause) => new Failed({ message: `${String(cause)}\n\n${USAGE}` }),
    });
    const [command, first, second] = positionals;
    const client = yield* HttpApiClient.make(Api, {
      baseUrl: target.backend,
      transformClient: HttpClient.mapRequest(HttpClientRequest.bearerToken(target.token)),
    });

    if (command === "create" && first !== undefined) {
      const brief = yield* Effect.try({
        try: () => JSON.parse(readFileSync(first, "utf8")) as unknown,
        catch: (cause) => new Failed({ message: `Could not read ${first}: ${String(cause)}` }),
      });
      const spec = yield* Schema.decodeUnknownEffect(RequestSpec)(
        {
          brief,
          requirements: values.area.map((value) => ({ kind: "area", value })),
          timeoutSeconds: Number(values.timeout),
          wanted: Number(values.wanted),
        },
        { onExcessProperty: "error" },
      ).pipe(Effect.mapError((error) => new Failed({ message: `${first} cannot be published: ${error.message}` })));
      return printed([(yield* client.admin.create({ payload: spec })).id]);
    }
    if (command === "list" && first === undefined) {
      const requests = yield* client.admin.requests();
      return printed(
        values.json
          ? [JSON.stringify(requests)]
          : requests.map(
              (request) =>
                `${request.id}  ${request.status}  ${String(request.submissions.length)}/${String(request.wanted)} runs, ${String(request.skips)} skipped  ${request.brief.name}`,
            ),
      );
    }
    if (command === "close" && first !== undefined) {
      yield* client.admin
        .close({ params: { id: first } })
        .pipe(
          Effect.catchTag("NotFound", () => Effect.fail(new Failed({ message: `No request has the id ${first}.` }))),
        );
      return printed([first]);
    }
    if (command === "pull" && first !== undefined && second !== undefined) {
      const request = (yield* client.admin.requests()).find((candidate) => candidate.id === first);
      if (request === undefined) {
        return yield* new Failed({ message: `No request has the id ${first}.` });
      }
      yield* Effect.try({
        try: () => mkdirSync(second, { recursive: true }),
        catch: (cause) => new Failed({ message: `Could not make ${second}: ${String(cause)}` }),
      });
      const stem = `${slug(request.brief.name)}-${request.id}`;
      const runs = yield* Effect.forEach(request.submissions, (submission) => {
        const file = join(second, `${stem}-${submission.contributor.toLowerCase()}.jsonl`);
        return client.admin.capture({ params: { id: submission.id } }).pipe(
          Effect.flatMap((gzipped) =>
            Effect.try({
              try: () => gunzipSync(gzipped, { maxOutputLength: MAX_CAPTURE }),
              catch: () => new Unreadable(),
            }),
          ),
          Effect.flatMap((capture) =>
            Effect.try({
              try: () => writeFileSync(file, capture),
              catch: (cause) => new Failed({ message: `Could not write ${file}: ${String(cause)}` }),
            }),
          ),
          Effect.as({ file }),
          Effect.catchTags({
            NotFound: () =>
              Effect.succeed({ problem: `Run ${submission.contributor} (${submission.id}) has no file.` }),
            Unreadable: () =>
              Effect.succeed({ problem: `Run ${submission.contributor} (${submission.id}) is not a gzipped capture.` }),
          }),
        );
      });
      return printed(
        runs.flatMap((run) => ("file" in run ? [run.file] : [])),
        runs.flatMap((run) => ("problem" in run ? [run.problem] : [])),
      );
    }
    if (command === "unknowns" && first === undefined) {
      const unknowns = (yield* client.admin.unknowns()).toSorted((a, b) => b.count - a.count);
      return printed(
        values.json
          ? [JSON.stringify(unknowns)]
          : unknowns.map(
              (unknown) =>
                `${String(unknown.count)}x  ${unknown.kind}  ${JSON.stringify(unknown.signature)}  ${JSON.stringify(unknown.sample)}`,
            ),
      );
    }
    if (command === "candidates" && first === undefined) {
      const limit = values.limit === undefined ? {} : { limit: Number(values.limit) };
      const candidates = yield* client.admin.candidates({ query: limit });
      const directory = target.catalog ?? CATALOG;
      const reviewed = yield* Effect.try({
        try: () => candidates.map((candidate) => ({ candidate, ...review(candidate, directory) })),
        catch: (cause) => new Failed({ message: `Could not read the catalog in ${directory}: ${String(cause)}` }),
      });
      return printed(
        values.json
          ? [
              JSON.stringify(
                reviewed.map(({ candidate, reason, problems }) => ({
                  ...candidate,
                  reason,
                  ...(problems.length === 0 ? { entry: { [candidate.key]: candidate.proposed } } : { problems }),
                })),
              ),
            ]
          : candidates.map((candidate) => describe(candidate, directory)),
      );
    }
    if (command === "resolve" && first !== undefined && (second === "added" || second === "rejected")) {
      yield* client.admin
        .resolve({ params: { id: first }, payload: { verdict: second } })
        .pipe(
          Effect.catchTag("NotFound", () => Effect.fail(new Failed({ message: `No proposal has the id ${first}.` }))),
        );
      return printed([first]);
    }
    if (command === "reopen" && first !== undefined) {
      yield* client.admin
        .reopen({ params: { id: first } })
        .pipe(
          Effect.catchTag("NotFound", () =>
            Effect.fail(new Failed({ message: `No resolved proposal has the id ${first}.` })),
          ),
        );
      return printed([first]);
    }
    if (command === "resolved" && first === undefined) {
      const resolved = yield* client.admin.resolved();
      return printed(
        values.json
          ? [JSON.stringify(resolved)]
          : resolved.map(
              (one) =>
                `${one.id}  ${one.verdict}  ${one.resolvedAt}  catalog/${one.catalog}.json  ${JSON.stringify(one.key)}  ${JSON.stringify(one.proposed)}`,
            ),
      );
    }
    return yield* new Failed({ message: USAGE });
  }).pipe(
    Effect.catchTags({
      Unauthorized: () =>
        Effect.fail(new Failed({ message: "The backend refused the admin token. Set DRAGEN_ADMIN_TOKEN." })),
      BadRequestProblem: (problem) =>
        Effect.fail(
          new Failed({
            message: [
              "The backend refused what dsctl sent:",
              ...(problem.errors ?? []).map((issue) => `  ${issue.path.join(".")}: ${issue.message}`),
            ].join("\n"),
          }),
        ),
      HttpClientError: (error) =>
        Effect.fail(new Failed({ message: `Could not reach ${target.backend}: ${error.message}` })),
      SchemaError: (error) =>
        Effect.fail(new Failed({ message: `The backend answered something dsctl cannot read: ${error.message}` })),
    }),
    Effect.provide(FetchHttpClient.layer),
    Effect.provideService(FetchHttpClient.Fetch, target.fetch),
  );

if (import.meta.main) {
  const target = {
    backend: process.env["DRAGEN_BACKEND"] ?? "http://127.0.0.1:16385",
    token: process.env["DRAGEN_ADMIN_TOKEN"] ?? "",
    fetch: globalThis.fetch,
  };
  const { out, problems } = await Effect.runPromise(
    dsctl(process.argv.slice(2), target).pipe(Effect.catch((failed) => Effect.succeed(printed([], [failed.message])))),
  );
  out.forEach((line) => process.stdout.write(`${line}\n`));
  problems.forEach((line) => process.stderr.write(`${line}\n`));
  process.exitCode = problems.length > 0 ? 1 : 0;
}
