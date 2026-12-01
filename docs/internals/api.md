# Game API

How features read the game through one API. How it reads the dragon is in [the dragon](dragon.md), and the words used here are defined in the [glossary](glossary.md).

## Features read the game from one root

A feature reads the game through one API with four areas, each under the name a reader would guess: the clock, the dragon, the world and the diagnostics. Before it, three dragon features each parsed chat with their own patterns and their own idea of the current dragon. A bosses area holding the dragon was rejected, because the dragon was its only boss and every read paid one more name for it. Each fact has one path, so two paths can't drift apart.

## The game has one feed, and each area reads from it

The world's edge hands the API what the game shows through one feed, which hands each area only the entities and blocks it asked for and counts an area that fails without stopping the others. A feed per area was rejected, because chat and the tab list are seen once for the whole game, and with a second area each line would be handed, recorded and redacted twice. The clock keeps its own feed.

## The API compiles alone, in plain Kotlin

The API is its own compilation, with nothing from Minecraft or the rest of the mod in reach, and every public name is a deliberate choice. It uses the language's own shapes, and a value it does not know is missing. Library shapes that grow without breaking a caller were rejected while the mod is its only reader, because every feature paid for them. A kind the server names stays a value over its name, since the server adds kinds without notice, and a guess, such as a dragon's movement, needs an opt-in.

## The API grows from the features that read it

A fact goes in with the feature that needs it, named for what it is rather than for a guessed use, and a feature takes from the API only what the API knows better than its own reading. Exposing every fact before a feature read it was rejected, because no feature tried that surface, and a gap in it showed only once one did. A field that could disagree with another, such as a current dragon beside the phase that holds it, is left out.

## A missing value is said, never left empty

A value the API may not know can be missing, and a feature must handle that before it reaches the value. An empty value was rejected, because it hides a detection that failed as if nothing were there. A value always known when its event is sent, such as where a dragon died, is plain. A value the API can never know is left out rather than always missing: a projectile, whose landing the client can't forecast, has no landing tick.

## State says what is, and events say what just happened

A feature reads the phase and each dragon as state whenever it rebuilds, so one turned on mid-fight shows the fight at once, since events are never replayed. Events are kept for moments that leave nothing in the state, such as a callout or a strike, and carry the dragon's identity, not a live dragon that outlives it or a frozen copy that shows old health. All state settles before a tick's events are sent.

## Reading or listening keeps the API scanning

The API scans the world only while something reads it or listens, and stops two ticks after the last read. The mod opens a feature's listeners only while it is on and in its area, and a listener names its event by type. A handle to open and close was rejected, because it was a second way in, and a declared read was rejected, because a forgotten one would fail silently. A method per event was rejected, because each new one took three edits.

## Time is the world's game time, counted in ticks

The server times its attacks in ticks, so the clock is the client world's game time, and real time comes from the ticks per second the server actually runs at, measured from its time packets. The rate the client is told was rejected, because dragsim.co lags without telling it. A dragon's time alive is the one span kept on the wall clock, from when the API first saw it, because minutes of ticks turned into time at the current rate drifted by minutes during lag. The clock reads the wall time itself, and only the code that built it can move it.

## The debug overlay is a reader like any feature

The debug build shows the API's state as text and marks, rebuilt once per tick by a feature's readout path, and reads and listens only while on. Its arrow forecast shows a confidence measured from what it got wrong in the fixture, by movement and ticks ahead, since a guess per movement is exact in a hover and a coin flip in a turn. The forecast stays out of the API, because it was no better than the API's while the dragon flies.
