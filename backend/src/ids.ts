import { Clock, Duration, Effect } from "effect";

export const newId = Effect.sync(() => crypto.randomUUID());

export const nowIso = Effect.map(Clock.currentTimeMillis, (millis) => new Date(millis).toISOString());

export const isoAgo = (duration: Duration.Duration) =>
  Effect.map(Clock.currentTimeMillis, (millis) => new Date(millis - Duration.toMillis(duration)).toISOString());
