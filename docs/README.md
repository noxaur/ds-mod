# Dragen docs

## Using Dragen

- [Install Dragen](user/install.md): what the mod needs, where the jar goes, and how to open settings.
- [Features](user/features.md): what each feature shows, and how to move a readout.

## Working on Dragen

Start with the [contribution guide](../CONTRIBUTING.md) and the [development runbook](operations/development.md).

Internal docs record the decisions, the constraints and the traps that the code alone can't explain, one page per area. Most code changes need none.

- [Architecture overview](internals/overview.md): the three parts, why `core` is pure, why the mod runs only on dragsim.co, and how the jars are built.
- [Glossary](internals/glossary.md): the words the code and the docs use, each with one meaning.
- [Features](internals/features.md): how a feature gets events and shared state, and why it never runs in a frame.
- [Captures](internals/captures.md): what the recorder writes, why it ships in the release jar, and how a capture is redacted.
- [Packet archive](internals/archive.md): what the debug build keeps of every packet in the developer's sessions, and how it is searched.
- [Contributions](internals/contributions.md): requests, uploads, item sightings, and the one switch for everything the mod reports.
- [Backend and website](internals/backend.md): the Effect API inside Void, the one file that touches the database, and the website on Vercel.
- [Sign-in](internals/sign-in.md): why a player is their Minecraft account, and how the mod and the website sign in.
- [Game API](internals/api.md): why features read the game through one API, and how it is shaped, fed and kept scanning.
- [The dragon](internals/dragon.md): how the API reads the dragon fight from the world, the server's tables and chat.
- [Catalog](internals/catalog.md): what the mod knows about the game as data, how it ships and loads, and why a catalog never breaks an older release.
- [Player data](internals/player-data.md): the one layer every feature reads the player's own data from, kept for each profile.
- [Profiles](internals/profiles.md): how the backend looks players up and rebuilds item tooltips, and how the viewer draws them.
- [UI](internals/ui.md): text roles, the layers, the kit and its themes, the HUD and world marks.
- [Settings](internals/settings.md): why a feature declares its own settings and the tree only places it, why MoulConfig went, the config file and its keys, and favorites in the screen.
- [Menus](internals/menus.md): how the server's menus are redrawn, and the controls Better UI adds to them.
- [Input and the camera](internals/input.md): Free Look, Animations, Player Model, Command Binds and Slot Lock, where each meets Minecraft's input, and how each place the mod acts for the player gets approved.
- [Testing and CI](internals/testing.md): replay tests, the perf caps, game tests behind the developer, and CI's time limit.

### Runbooks

- [Development](operations/development.md): set up a checkout, run each part, change the backend's tables and run the checks.
- [Captures](operations/captures.md): record a capture, from a brief or from players, and cut a fixture from it.
- [Catalog](operations/catalog.md): read the catalog candidates players sent, and add an entry from them.
- [CI and releases](operations/release.md): what CI runs, and how and when a beta ships.
- [Deployment](operations/deployment.md): where the backend and the website run, how to deploy them, and where their secrets live.
