import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

export type Allowed = { break: string; game: string };

type Fields = Record<string, unknown>;

const kind = (value: unknown) => (value === null ? "null" : Array.isArray(value) ? "array" : typeof value);

function compare(base: unknown, head: unknown, at: string, found: string[]) {
  if (kind(base) !== kind(head)) {
    found.push(`${at}: ${kind(base)} became ${kind(head)}`);
    return;
  }
  if (Array.isArray(base) && Array.isArray(head)) {
    const kinds = new Set(base.map(kind));
    for (const element of head) {
      if (kinds.size > 0 && !kinds.has(kind(element))) found.push(`${at}[]: ${[...kinds].join(" or ")} became ${kind(element)}`);
      else if (kind(element) === "object") {
        for (const each of base.filter((b) => kind(b) === "object")) compareFields(each as Fields, element as Fields, `${at}[]`, found, false);
      }
    }
    return;
  }
  if (kind(base) === "object") compareFields(base as Fields, head as Fields, at, found, true);
}

function compareFields(base: Fields, head: Fields, at: string, found: string[], whole: boolean) {
  for (const [field, value] of Object.entries(base)) {
    if (Object.hasOwn(head, field)) compare(value, head[field], `${at}.${field}`, found);
    else if (whole) found.push(`${at}.${field}: removed`);
  }
}

export function breaks(base: Record<string, string>, head: Record<string, string>): string[] {
  const found: string[] = [];
  for (const [file, text] of Object.entries(base)) {
    if (!Object.hasOwn(head, file)) {
      found.push(`${file}: removed`);
      continue;
    }
    let was: unknown;
    let now: unknown;
    try {
      was = JSON.parse(text);
      now = JSON.parse(head[file]);
    } catch (error) {
      found.push(`${file}: not JSON, ${(error as Error).message}`);
      continue;
    }
    if (kind(was) !== "object" || kind(now) !== "object") {
      compare(was, now, file, found);
      continue;
    }
    const entries = now as Fields;
    for (const [name, entry] of Object.entries(was as Fields)) {
      if (Object.hasOwn(entries, name)) compare(entry, entries[name], `${file}: ${JSON.stringify(name)}`, found);
    }
  }
  return [...new Set(found)];
}

export function unallowed(found: string[], allowed: Allowed[]): string[] {
  const given = new Set(allowed.filter((a) => a.game.trim() !== "").map((a) => a.break));
  return found.filter((at) => !given.has(at));
}

function files(read: (file: string) => string, names: string[]): Record<string, string> {
  return Object.fromEntries(names.filter((name) => name.endsWith(".json")).map((name) => [name, read(name)]));
}

function main() {
  const root = join(import.meta.dirname, "..");
  const git = (...args: string[]) => execFileSync("git", args, { cwd: root, encoding: "utf8", maxBuffer: 1 << 28 });
  let base: string;
  try {
    base = git("merge-base", "HEAD", "origin/main").trim();
  } catch {
    console.log("catalog/: could not find where this branch left origin/main, so the catalog cannot be checked. Run `git fetch origin main`, or in CI check out the whole history.");
    process.exit(1);
  }
  const listed = git("ls-tree", "--name-only", base, "catalog/").split("\n").filter(Boolean).map((path) => path.slice("catalog/".length));
  const before = files((name) => git("show", `${base}:catalog/${name}`), listed);
  const after = files((name) => readFileSync(join(root, "catalog", name), "utf8"), readdirSync(join(root, "catalog")));
  const allowed = JSON.parse(readFileSync(join(root, "scripts", "catalog-breaks.json"), "utf8")) as Allowed[];
  const failures = unallowed(breaks(before, after), allowed);
  for (const at of failures) {
    console.log(
      `catalog/${at}: every Dragen release reads every later catalog, so a file or field that exists is never removed, renamed or given another JSON type. Keep the old one and add the new one beside it. If the game itself changed so that old releases already misread it, add {"break": ${JSON.stringify(at)}, "game": "<what the game changed, and when>"} to scripts/catalog-breaks.json, and a person reviews it.`,
    );
  }
  process.exit(failures.length > 0 ? 1 : 0);
}

if (import.meta.main) main();
