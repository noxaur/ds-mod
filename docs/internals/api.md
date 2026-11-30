# Game API

How the mod exposes the game to features, starting with the dragon. The words used here are defined in the [glossary](glossary.md).

## Features read the game through one API

A feature reads what the game shows through the API, which folds each source once into typed state and events. Before it, three dragon features each parsed chat with their own patterns and their own idea of the current dragon, and a new one meant writing another parser. The API is built to be complete enough that a feature rarely needs it extended, and it replaces the raw events one area at a time.

## A feature reaches the game from one root

A feature reaches every part of the API from one root with four areas, each under the name a reader would guess: the clock, the bosses, the world and the diagnostics. The dragon is under the bosses, and the server's rate is under the clock. A dragon API that also carried the clock was rejected, because a reader looking for the server's rate would have to know which area held it. Each fact has one path, so two paths can't drift apart.

## The game has one feed, and each area reads from it

The world's edge hands the API what the game shows through one feed, and the feed watches what any area wants, hands each area only the entities and blocks it asked for, and counts an area that fails without stopping the others. A feed per area was rejected, because chat and the tab list are seen once for the whole game, and with a second area each line would be handed, recorded and redacted twice under two names. The clock keeps its own feed.

## The API is its own source set in explicit API mode

The API compiles on its own, with nothing from Minecraft or the rest of the mod in reach, and Kotlin's explicit API mode makes every public name a deliberate choice. A package inside the pure logic was rejected, because the mode applies to a whole compilation and only a test could keep Minecraft out. Its parts that extend it stay internal, so only the API's developers can add to it.

## The API exposes every fact the game reliably shows

The features built on the API decide what they need, so the API exposes every fact the game reliably shows, named for what it is rather than for a guessed use. Where a dragon died is that place, not a loot spot. Exposing only what today's features read was rejected, because each new feature would then wait on a change to the API. Not needing it yet applies to the API's own machinery, never to the facts it offers.

## A fact is shaped so it is hard to misuse

Before a field is added, the question is whether it makes the API easier or harder to misuse. One that could disagree with another field, such as a current dragon beside the phase that holds it, is left out. One that saves features work and stays hard to misuse goes in. Watching returns the fight, and the phase, the dragons and the debuffs are read only from it, so reading them without watching does not compile, and a closed fight reads as unknown and empty. A live dragon is reached only through that fight, so nothing can read a dragon after it is gone.

## What the API could not see is said, never left empty

A value the API may not know is either known or unknown, and a feature must handle unknown before it can reach the value. An empty value was rejected, because it hides a detection that failed as if nothing were there. A value that is always known when its event is sent, such as where a dragon died on the tick it died, is plain. A value the API can never know is left out rather than always unknown: a strike has a landing tick, and a projectile, whose landing the client can't forecast, has none.

## The world first, then the server's tables, then chat

Each fact is read from the world when the world shows it, checked against the tab list and the boss bar, and named and timed by chat. Chat says nothing when an eye is taken back, while the altar's frames show every eye placed or taken, and the egg's tower drains and rebuilds block by block. Chat alone was rejected for that reason. Sources that disagree are counted, so a server change shows up rather than being settled quietly.

## An eye's placer comes from the chat line on its tick

The frames show that an eye was placed, and the chat line on the same tick names the player and the eye, writing "You" for the player, whose own name the API puts back. Each of 238 placements in the captures had its line on that tick. Two eyes on one tick, 9 of 229 in the captures, get no placer, since which frame is whose can't be told. Guessing by order was rejected, because a wrong placer reads as a fact.

## State says what is, and events say what just happened

The phase and each dragon are state, and a feature turned on mid-fight reads them, because events are never replayed. An event carries the facts of its moment and the dragon's identity, and the dragon as it is now is asked for by that identity, which can say it is gone. A live dragon in each event was rejected because it outlives its dragon, and a frozen copy because a feature that kept one would show old health. All state settles before a tick's events are sent.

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

## A listener can be taken back

Each kind of event has its own listener method, and a listener keeps the API watching the world, so it returns a subscription that removes it. A listener that could not be removed was rejected, because the debug overlay, which listens only while it is on, would leave the API scanning for the rest of the session. One generic listener over event types was rejected, because it needs inline functions and class literals that cannot grow.

## The debug overlay reads on the tick

The debug build shows the API's state as text and marks, rebuilt once per tick by the same readout path as a feature, not in the frame. It watches and listens only while on, so being off costs one check a tick.

## The overlay's confidence is measured, not guessed

The debug overlay shows where an arrow meets the dragon with a confidence read from what its own forecast got wrong in the fixture, by movement and ticks ahead. A guess per movement was rejected, because one flight time is exact in a hover and a coin flip in a turn. The forecast stays out of the API, because it was no better than the API's while the dragon flies, and one capture is too little to change what features rely on.

## A dragon's health is its freshest reading

The sidebar, the name tag, the boss bar and the tab list each show the dragon's health, at different rates and precisions: across 28 fights the sidebar's exact value changed every 10 ticks, the name tag's rounded one every 6, the boss bar every 20 and the tab list every 40. So the health is whichever changed last, an exact one first on a tie. Trusting the tab list first was rejected, because it lags the sidebar by up to two seconds. The boss bar is read only once it names the new dragon, since it keeps the previous one's name for up to 21 ticks.

## A dive is told by the dragon's fall, and named by where it lands

The server warns of no dive, so the API calls one when the dragon falls at least 0.8 blocks a tick for three ticks, which no turn does. A dive that lands in or beside a purge's zone is that purge. The gate purge lands on the den's spawn but is named for the gate, since a spawn purge reads as a dive at where the dragon spawned. A distance from the altar's frames was rejected, because it missed dives on the altar's edge.

## Places the server does not name are picked by hand

The tab list and sidebar name an area but not the places inside it, such as the Dragon Altar, so those places are boxes picked in the game with the debug build's Zone Picker and kept as constants in the API. A place found from the world, like the altar's frames, was rejected for these, because most of them have no block the API could find.

## The surface uses shapes that can grow, so nothing is an enum, a data class or a sealed family

A kind is a value over its name with the known ones as constants, so a kind the API does not know yet still arrives and breaks no feature. An enum was rejected, because a new entry breaks every exhaustive branch, and a data class, because its copy and component functions fix its fields in order. Sealed families and interfaces a feature could implement were rejected like an enum, so only known-or-unknown is sealed. Default arguments, inline and top-level functions bake today's body into callers. A test fails on each and names the shape to use.

## The surface is a promise, and it says what may change

The checked-in dump is the contract, and a minor release may only add to it: a member, kind, phase, movement, event, overload or area. Removing, renaming or moving anything, changing a kind's name, making a plain value optional, adding a parameter or a third known-or-unknown case waits for a major release, after a warning for one minor and an error for the next. What is marked experimental, a dragon's movement today, may change in a minor.

## The public surface is written down in a dump

The API's public surface is checked in as a dump, and the build fails when the code differs from it, so a change to the surface shows in review. The API may move to its own repo for other mods, so its surface is tracked like a library's. Whoever changes it on purpose rewrites the dump, which the build's failure message says how to do, and commits it with the change.
