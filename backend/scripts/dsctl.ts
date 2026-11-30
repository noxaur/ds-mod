import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { gunzipSync } from "node:zlib";

import { Data, Effect, Schema } from "effect";
import { FetchHttpClient, HttpClient, HttpClientRequest } from "effect/http";
import { HttpApiClient } from "effect/http-api";

import { Api } from "../src/api.ts";
import type { CandidateReport } from "../src/candidates/model.ts";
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
      What players proposed for the catalog, most players first: the catalog file, the key and the fields to add, why,
      and the latest line it was read from. With --json, each also has "entry", the key and its fields as the catalog
      file writes them, to paste or merge into catalog/<catalog>.json.

DRAGEN_BACKEND is the backend's address (http://127.0.0.1:16385 by default) and DRAGEN_ADMIN_TOKEN its admin token.
Without --json, each line is one item. A failure goes to stderr with exit code 1.`;

// @keep A capture is a few hundred megabytes at most once unpacked.
const MAX_CAPTURE = 1024 * 1024 * 1024;

class Failed extends Data.TaggedError("Failed")<{ readonly message: string }> {}
class Unreadable extends Data.TaggedError("Unreadable") {}

export interface Target {
  readonly backend: string;
  readonly token: string;
  readonly fetch: typeof globalThis.fetch;
}

export interface Printed {
  readonly out: readonly string[];
  readonly problems: readonly string[];
}

const printed = (out: readonly string[], problems: readonly string[] = []): Printed => ({ out, problems });

const slug = (name: string) =>
  name
    .toLowerCase()
    .replaceAll(/[^a-z0-9]+/g, "-")
    .replaceAll(/^-|-$/g, "") || "brief";

const plural = (count: number, word: string) => `${String(count)} ${word}${count === 1 ? "" : "s"}`;

// @keep One line a reviewer reads without the code: who agreed, what to add where, why, and what it was read from.
const describe = (candidate: CandidateReport) => {
  const latest = candidate.samples.at(-1);
  const inventory = candidate.samples.findLast((sample) => sample.evidence.inventory !== undefined)?.evidence.inventory;
  const where = [latest?.context.area, latest?.context.place].filter((part) => part !== undefined).join(", ");
  return [
    `${plural(candidate.players, "player")}  catalog/${candidate.catalog}.json  ${JSON.stringify(candidate.key)}  add ${JSON.stringify(candidate.proposed)}`,
    latest?.reason,
    latest === undefined ? undefined : `${latest.evidence.source} line ${JSON.stringify(latest.evidence.line.text)}`,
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
      return printed(
        values.json
          ? [
              JSON.stringify(
                candidates.map((candidate) => ({ ...candidate, entry: { [candidate.key]: candidate.proposed } })),
              ),
            ]
          : candidates.map(describe),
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
