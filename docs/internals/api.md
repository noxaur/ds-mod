# Game API

How the mod exposes the game to features, starting with the dragon. The words used here are defined in the [glossary](glossary.md).

## Features read the game through one API

A feature reads what the game shows through the API, which folds each source once into typed state and events. Before it, three dragon features each parsed chat with their own patterns and their own idea of the current dragon, and a new one meant writing another parser. The API is built to be complete enough that a feature rarely needs it extended, and it replaces the raw events one area at a time.

## A feature reaches the game from one root

A feature reaches every part of the API from one root with four areas, each under the name a reader would guess: the clock, the dragon, the world and the diagnostics. The server's rate is under the clock. A bosses area holding the dragon was rejected, because the dragon was its only boss and every read paid one more name for it. A second boss gets its own name at the root. Each fact has one path, so two paths can't drift apart.

## The game has one feed, and each area reads from it

The world's edge hands the API what the game shows through one feed, and the feed watches what any area wants, hands each area only the entities and blocks it asked for, and counts an area that fails without stopping the others. A feed per area was rejected, because chat and the tab list are seen once for the whole game, and with a second area each line would be handed, recorded and redacted twice under two names. The clock keeps its own feed.

## The API is its own source set in explicit API mode

The API compiles on its own, with nothing from Minecraft or the rest of the mod in reach, and Kotlin's explicit API mode makes every public name a deliberate choice. A package inside the pure logic was rejected, because the mode applies to a whole compilation and only a test could keep Minecraft out. Its parts that extend it stay internal, so only the API's developers can add to it.

## The API grows from the features that read it

The API offers what its features read, named for what it is rather than for a guessed use: where a dragon died is that place, not a loot spot. Exposing every fact the game shows before a feature read it was rejected, because no feature tried that surface, and a gap in it, eyes read as an egg still rebuilding, showed only once one did. A fact goes in with the feature that needs it, and the facts already read stay.

## A fact is shaped so it is hard to misuse

Before a field is added, the question is whether it makes the API easier or harder to misuse. One that could disagree with another field, such as a current dragon beside the phase that holds it, is left out. One that saves features work and stays hard to misuse goes in. A live dragon is reached only through the phase that holds it, or by its identity, which says when it is gone, so nothing reads a dragon after it left.

## What the API could not see is said, never left empty

A value the API may not know can be missing, and the language makes a feature handle a missing value before it can reach it. An empty value was rejected, because it hides a detection that failed as if nothing were there. A value that is always known when its event is sent, such as where a dragon died on the tick it died, is plain. A value the API can never know is left out rather than always missing: a strike has a landing tick, and a projectile, whose landing the client can't forecast, has none.

## The world first, then the server's tables, then chat

Each fact is read from the world when the world shows it, checked against the tab list and the boss bar, and named and timed by chat. Chat says nothing when an eye is taken back, while the altar's frames show every eye placed or taken, and the egg's tower drains and rebuilds block by block. Chat alone was rejected for that reason. Sources that disagree are counted, so a server change shows up rather than being settled quietly.

## An eye's placer comes from the chat line on its tick

The frames show that an eye was placed, and the chat line on the same tick names the player and the eye, writing "You" for the player, whose own name the API puts back. Each of 238 placements in the captures had its line on that tick. Two eyes on one tick, 9 of 229 in the captures, get no placer, since which frame is whose can't be told. Guessing by order was rejected, because a wrong placer reads as a fact.

## State says what is, and events say what just happened

A feature reads the phase and each dragon as state whenever it rebuilds, so one turned on mid-fight shows the fight at once, since events are never replayed. Events are kept for moments that leave nothing in the state, such as a callout or a strike. An event carries the facts of its moment and the dragon's identity, not a live dragon that outlives it or a frozen copy that shows old health. All state settles before a tick's events are sent.

## Reading the dragon is what keeps the API scanning

The API scans the world for the dragon only while something reads it or listens, and stops two ticks after the last read, since a reader rebuilds every tick. A handle a reader opened and closed was rejected: it was a second way in beside reading, and the state read without it was empty. A feature declaring what it reads was rejected, because a forgotten declaration would read only chat and the tab list, and nothing would fail. A tool that needs the scan without reading, such as a wide capture, holds it.

## Time is the world's game time, counted in ticks

The server times its attacks in ticks, so the API's clock is the client world's game time, which follows the server when it slows. Real time comes from the rate the server actually runs at, measured from its time packets. The rate the client is told was rejected, because dragsim.co can lag without telling it, and a countdown in real seconds would then run fast. Milliseconds were rejected for the API's times, because they drift from the server's ticks. The game has one clock, and only the code that built it can move it, so no reader can.

## A reader sees one rate, in ticks per second

The clock publishes the server's measured ticks per second and keeps the tick rate it comes from to itself. Two names for one rate was rejected, because a reader could not tell which to trust, and a rate counted in fractions of a tick is easy to invert. A length in real time is asked of the clock for a span of ticks and answered at the measured rate. The rate is unknown until the clock has seen enough time packets to measure it.

## The clock reads the wall time itself

The clock gives the tick now and the server's ticks per second, and reads the wall time on its own. A rate asked for at a time the reader passed was rejected, because that time could disagree with the one the clock was fed, so a test hands the clock its own time source instead. Converting to milliseconds stays with the cooldowns that read their lengths in real time, so the API keeps to ticks.

## A dragon's behaviour is composed from traits

What a kind of dragon does is a list of traits, each reading what the API saw and adding attacks, steps, projectiles or debuffs. The Golden Dragon is the common traits plus its own, so adding it changes no feature. Rules that matched only chat lines were rejected, because a debuff may show only in the world or the action bar. An attack the API has no trait for still arrives, named by its callout, when the dragon stops to cast it.

## An attack is a plan of steps, and what flies is a projectile

An attack carries its steps, the ticks at which something is due, and its projectiles, the things in the world. A bolt that hits is a strike, linked to the step it was due at when the API finds one. Hazards, a second object predicted and then landed, were rejected, because a prediction with fields it could not know copied the step and left a feature choosing which to believe. A projectile has an id of the API's own, because the game reuses an entity's id, and its ending is an event. A chat math question is no type: it shows as an attack, its steps and its debuff.

## A feature listens only while it runs

A listener keeps the API scanning, so the mod opens a feature's listeners while it is on and in its area and closes them when it stops. A listener added once for the session was rejected, because it would keep the scan on outside the End. A listener names the kind of event it hears by its type, and naming the family hears them all. A method per kind was rejected, because each new event took a method, a channel and a list entry, and the debug overlay needed seventeen listeners.

## The debug overlay reads on the tick

The debug build shows the API's state as text and marks, rebuilt once per tick by the same readout path as a feature, not in the frame. It reads and listens only while on, so being off costs one check a tick.

## The overlay's confidence is measured, not guessed

The debug overlay shows where an arrow meets the dragon with a confidence read from what its own forecast got wrong in the fixture, by movement and ticks ahead. A guess per movement was rejected, because one flight time is exact in a hover and a coin flip in a turn. The forecast stays out of the API, because it was no better than the API's while the dragon flies, and one capture is too little to change what features rely on.

## A dragon's health is its freshest reading

The sidebar, the name tag, the boss bar and the tab list each show the dragon's health, at different rates and precisions: across 28 fights the sidebar's exact value changed every 10 ticks, the name tag's rounded one every 6, the boss bar every 20 and the tab list every 40. So the health is whichever changed last, an exact one first on a tie. Trusting the tab list first was rejected, because it lags the sidebar by up to two seconds. The boss bar is read only once it names the new dragon, since it keeps the previous one's name for up to 21 ticks.

## A dive is told by the dragon's fall, and named by where it lands

The server warns of no dive, so the API calls one when the dragon falls at least 0.8 blocks a tick for three ticks, which no turn does. A dive that lands in or beside a purge's zone is that purge. The gate purge lands on the den's spawn but is named for the gate, since a spawn purge reads as a dive at where the dragon spawned. A distance from the altar's frames was rejected, because it missed dives on the altar's edge.

## Places the server does not name are picked by hand

The tab list and sidebar name an area but not the places inside it, such as the Dragon Altar, so those places are boxes picked in the game with the debug build's Zone Picker and kept as constants in the API. A place found from the world, like the altar's frames, was rejected for these, because most of them have no block the API could find.

## The API is plain Kotlin while the mod is its only reader

The API uses the language's own shapes: a phase is a sealed family of data classes, and a value the API does not know is missing rather than wrapped. Shapes that grow without breaking a caller, and a dump of the surface the build checks, were rejected while no other mod reads the API, because every feature paid for them. A kind the server names, such as an attack or a type of dragon, stays a value over its name, because the server adds kinds without notice. A second mod gets a stable layer when it comes.

## A guess needs an opt-in

What the API guesses rather than reads, a dragon's movement today, needs an opt-in, so a feature that relies on it says so and each one can be found. Marking nothing was rejected, because a guess would read like a fact.

## A feature takes from the API only what it knows better

Boss Beacon and Boss Tracer mark the dragon through the API, which names its type where the entity's name holds only its level and health, and mark the Protector and slayer bosses from entities, since the API has no area for them. Boss Fight Tracker stays on chat: the DOWN summary names every boss with the player's damage, and the loot header names no dragon, so moving the dragon alone would leave two paths and no new fact.
