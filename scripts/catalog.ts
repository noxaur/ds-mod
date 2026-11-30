import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
import { join } from "node:path";

export type Allowed = { break: string; game: string };

export type Types = Record<string, Record<string, string>>;

type Fields = Record<string, unknown>;

const kind = (value: unknown) => (value === null ? "null" : Array.isArray(value) ? "array" : typeof value);

const a = (value: unknown) => (["array", "object"].includes(kind(value)) ? `an ${kind(value)}` : `a ${kind(value)}`);

function walk(value: unknown, at: string, visit: (at: string, value: unknown) => void) {
  visit(at, value);
  if (Array.isArray(value)) for (const element of value) walk(element, `${at}[]`, visit);
  else if (kind(value) === "object") for (const [field, inner] of Object.entries(value as Fields)) walk(inner, `${at}.${field}`, visit);
}

const paths = (entry: unknown) => {
  const found = new Set<string>();
  walk(entry, "", (at) => found.add(at));
  return found;
};

function entries(file: string, text: string, found: string[]): Fields | undefined {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch (error) {
    found.push(`${file}: not JSON, ${(error as Error).message}`);
    return undefined;
  }
  if (kind(parsed) !== "object") {
    found.push(`${file}: ${a(parsed)}, where a catalog file is an object of entries`);
    return undefined;
  }
  const all = parsed as Fields;
  for (const [name, entry] of Object.entries(all)) {
    if (kind(entry) !== "object") found.push(`${file}: ${JSON.stringify(name)}: ${a(entry)}, where an entry is an object of fields`);
  }
  return Object.fromEntries(Object.entries(all).filter(([, entry]) => kind(entry) === "object"));
}

export function invalid(head: Record<string, string>): string[] {
  const found: string[] = [];
  for (const [file, text] of Object.entries(head)) {
    for (const [name, entry] of Object.entries(entries(file, text, found) ?? {})) {
      walk(entry, "", (at, value) => {
        if (value === null) found.push(`${file}: ${JSON.stringify(name)}${at}: null, where a field the evidence does not show is left out`);
      });
    }
  }
  return found;
}

const typesOf = (all: Fields, into = new Map<string, string>()) => {
  for (const entry of Object.values(all)) walk(entry, "", (at, value) => value === null || into.has(at) || into.set(at, kind(value)));
  return into;
};

const known = (file: string, base: Record<string, string>, recorded: Types) =>
  typesOf(Object.hasOwn(base, file) ? (entries(file, base[file], []) ?? {}) : {}, new Map(Object.entries(recorded[file] ?? {})));

export function types(base: Record<string, string>, head: Record<string, string>, recorded: Types): Types {
  const files = [...new Set([...Object.keys(recorded), ...Object.keys(base), ...Object.keys(head)])].sort();
  return Object.fromEntries(
    files.map((file) => {
      const now = Object.hasOwn(head, file) ? typesOf(entries(file, head[file], []) ?? {}) : new Map<string, string>();
      const all = new Map([...known(file, base, recorded), ...now]);
      return [file, Object.fromEntries([...all].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)))];
    }),
  );
}

export function breaks(base: Record<string, string>, head: Record<string, string>, recorded: Types = {}): string[] {
  const found: string[] = [];
  for (const file of Object.keys(base)) if (!Object.hasOwn(head, file)) found.push(`${file}: removed`);
  for (const [file, text] of Object.entries(head)) {
    const now = entries(file, text, []);
    if (now === undefined) continue;
    const was = Object.hasOwn(base, file) ? (entries(file, base[file], []) ?? {}) : {};
    const types = known(file, base, recorded);
    for (const [name, entry] of Object.entries(now)) {
      walk(entry, "", (at, value) => {
        const where = `${file}: ${JSON.stringify(name)}${at}`;
        if (value === null) return;
        if (!types.has(at)) types.set(at, kind(value));
        else if (types.get(at) !== kind(value)) found.push(`${where}: ${kind(value)}, where the catalog has ${types.get(at)}`);
      });
    }
    for (const [name, entry] of Object.entries(was)) {
      if (!Object.hasOwn(now, name)) continue;
      const kept = paths(now[name]);
      for (const at of paths(entry)) {
        const parent = at.slice(0, at.lastIndexOf("."));
        if (!kept.has(at) && !at.endsWith("[]") && kept.has(parent)) found.push(`${file}: ${JSON.stringify(name)}${at}: removed`);
      }
    }
  }
  return [...new Set(found)];
}

export function unallowed(found: string[], before: Allowed[], after: Allowed[]): string[] {
  const old = new Set(before.map((allowed) => allowed.break));
  const given = new Set(after.filter((allowed) => allowed.game.trim() !== "" && !old.has(allowed.break)).map((allowed) => allowed.break));
  return found.filter((at) => !given.has(at));
}

function main() {
  const root = join(import.meta.dirname, "..");
  const git = (...args: string[]) => execFileSync("git", args, { cwd: root, encoding: "utf8", maxBuffer: 1 << 28 });
  let base = process.env.BASE ?? "";
  try {
    base = base === "" ? git("merge-base", "HEAD", "origin/main").trim() : git("rev-parse", "--verify", `${base}^{commit}`).trim();
  } catch {
    console.log(`catalog/: could not find the base ${base || "where this branch left origin/main"}, so the catalog cannot be checked. Run \`git fetch origin main\`, or in CI check out the whole history.`);
    process.exit(1);
  }
  const catalog = (listing: string, read: (path: string) => string) =>
    Object.fromEntries(
      listing
        .split("\n")
        .filter((path) => /^catalog\/[^/]+\.json$/.test(path))
        .map((path) => [path.slice("catalog/".length), read(path)]),
    );
  const breaksFile = "scripts/catalog-breaks.json";
  const typesFile = "scripts/catalog-types.json";
  const allowances = (text: string) => JSON.parse(text) as Allowed[];
  const onBase = (path: string) => (git("ls-tree", "--name-only", base, path).trim() === "" ? undefined : git("show", `${base}:${path}`));
  const staged = (path: string) => (git("ls-files", "--", path).trim() === "" ? undefined : git("show", `:${path}`));
  const before = catalog(git("ls-tree", "-r", "--name-only", base, "catalog/"), (path) => git("show", `${base}:${path}`));
  const after = catalog(git("ls-files", "--", "catalog/"), (path) => git("show", `:${path}`));
  const allowedBefore = allowances(onBase(breaksFile) ?? "[]");
  const recorded = JSON.parse(onBase(typesFile) ?? "{}") as Types;
  const malformed = invalid(after);
  for (const at of malformed) {
    console.log(`catalog/${at}: a Dragen release could not read this. Each catalog file is a JSON object whose keys are the entries and whose values are objects of fields, and a value the evidence does not show is left out rather than null.`);
  }
  const failures = unallowed(breaks(before, after, recorded), allowedBefore, allowances(git("show", `:${breaksFile}`)));
  for (const at of failures) {
    console.log(
      `catalog/${at}: every Dragen release reads every later catalog, so a file or field that ever existed is never removed, renamed or given another JSON type, and every entry keeps the types the catalog has had, which ${typesFile} records. Keep the old field and add the new one beside it. If the game itself changed so that old releases already misread it, add {"break": ${JSON.stringify(at)}, "game": "<what the game changed, and when>"} to ${breaksFile} in this same change, and a person reviews it.`,
    );
  }
  const record = `${JSON.stringify(types(before, after, recorded), null, 2)}\n`;
  const stale = staged(typesFile) !== record;
  if (stale) {
    writeFileSync(join(root, typesFile), record);
    console.log(`${typesFile}: it must hold the type of every field the catalog has ever had, so a field keeps its type after its last entry goes. This check has written it. Stage it with the change.`);
  }
  process.exit(malformed.length + failures.length > 0 || stale ? 1 : 0);
}

if (import.meta.main) main();
