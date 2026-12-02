# Glossary

The words below mean one thing each, in code, docs and conversation. Use them as defined.

- **Server**: dragsim.co, the Minecraft server Dragen is for. It is someone else's.
- **Backend**: our own REST service in `backend/`. Never "the server".
- **Area**: a place on the server that a feature can be locked to, told by the sidebar's `⏣` place, or by the tab list's `Area` row while the sidebar names none. `Area` in `core/game`.
- **Activity**: what the player is doing right now, one at a time: AFK, Dragon, Zealots, Slayer or Mining. It is told by what the player does, not where they stand. Its **details** say which one, such as which slayer or which dragon. Never "mode" or "misc info".
- **Feature**: one class in its own folder of `core/feature/<section>/`, under its group's folder when it has one, that holds a `Feature` part, declares its own settings on it, and is placed once by the group or section file above it, with one switch in the settings. It reads events and returns readouts.
- **Event**: a `GameEvent` the edge posts to `Game`, such as a chat line, a tab list or a slot. Features see events and nothing else from the server.
- **Raw record**: a type of data the recorder writes that no feature sees yet. A feature that needs it promotes it to an event.
- **Readout**: what a feature shows: its HUD block, its slot marks, its world marks, and the notices and alerts it says once.
- **Gate**: a class in `edge/input`, the one layer that sends input for the player or refuses their own, or a mixin that can change Minecraft's code. Its `@InputApproved` holds a hash of its code. A **caller** is a method elsewhere that reaches a gate in `edge/input`, and its `@InputApproved` names the methods it reaches. `InputSitesTest` checks both in the compiled classes.
- **Surface**: a place the mod can put information, such as chat, the HUD or a container overlay. Each has one layer in `edge` that draws it.
- **Role**: what a piece of the mod's text means, such as body, value or muted. The text layer maps a role to a color.
- **Kit**: `Kit` in `edge/ui`, which draws every shape the mod shows, in the player's theme.
- **Theme**: one list of colors the kit draws in.
- **Capture**: a JSONL recording of what the server showed the client, one event or raw record per line.
- **Packet archive**: every frame the server sent on one connection, kept by the debug build on the developer's machine and decoded by `readArchive`. It never leaves the machine and is never a fixture.
- **Fixture**: an excerpt of a capture, cut and redacted by `cutFixture`, that a feature's replay test reads. Only fixtures go in git.
- **Transcript**: the expected result beside a fixture, written as a player would describe what the feature did.
- **Brief**: the ordered steps the user or a player plays while a capture records, with a name for the window.
- **Request**: a brief plus requirements, published to the backend by an agent, for players to record.
- **Contribution**: one player's run of a request, redacted and uploaded.
- **Sighting**: how an item looked in a player's own inventory, sent under Report Game Data so the backend can draw items the server's API describes badly.
- **Profile**: one of a player's dragsim.co profiles, each with its own inventory, storage, coins and pets. The mod knows it by the name dragsim.co gives it.
- **Player data**: what the mod keeps of the player's own profiles, in one layer that every feature reads. See [player data](player-data.md).
- **Candidate**: a catalog entry, or a new value for one of an entry's fields, that the mod proposes when it reads a fact the catalog lacks, sent under Report Game Data for a person to review. `Candidates` in `core/contribute`. See [contributions](contributions.md).
- **Catalog**: the JSON files in `catalog/` that record what is known about the game, such as items, as data only. A name it lacks is not known. See [catalog](catalog.md).
- **Snapshot**: the containers of one profile lookup, kept by the backend for ten minutes so a tab opened later matches the overview.
