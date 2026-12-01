# Dragen docs

## Using Dragen

- [Install Dragen](user/install.md): getting the mod running.
- [Features](user/features.md): what each feature shows.

## Working on Dragen

Start with the [contribution guide](../CONTRIBUTING.md) and the [development runbook](operations/development.md). Internal docs record the decisions the code alone can't explain, one page per area.

- [Architecture overview](internals/overview.md): the three parts and the jars.
- [Glossary](internals/glossary.md): each word with one meaning.
- [Features](internals/features.md): how a feature runs.
- [Game API](internals/api.md): how features read the game.
- [The dragon](internals/dragon.md): how the API reads the dragon fight.
- [Captures](internals/captures.md): recording and redacting what the mod saw.
- [Packet archive](internals/archive.md): the debug build's packet log.
- [Contributions](internals/contributions.md): what players send the developers.
- [Catalog](internals/catalog.md): what the mod knows about the game as data.
- [Player data](internals/player-data.md): the player's own data, per profile.
- [Profiles](internals/profiles.md): the profile viewer and its backend.
- [Settings](internals/settings.md): features' settings and the config file.
- [UI](internals/ui.md): text roles, the kit, the HUD and world marks.
- [Menus](internals/menus.md): redrawing the server's menus.
- [Input and the camera](internals/input.md): where the mod meets Minecraft's input.
- [Backend and website](internals/backend.md): the REST service and the site.
- [Sign-in](internals/sign-in.md): how players sign in.
- [Testing and CI](internals/testing.md): replay tests, perf caps and game tests.

### Runbooks

- [Development](operations/development.md): set up, run and check each part.
- [Captures](operations/captures.md): record a capture and cut a fixture.
- [Catalog](operations/catalog.md): turn players' candidates into entries.
- [CI and releases](operations/release.md): what CI runs and how a beta ships.
- [Deployment](operations/deployment.md): where the backend and site run.
