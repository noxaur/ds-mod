# Captures

Recording what the server shows, asking players to record it, and cutting a fixture from a recording. Why the recorder and the redactor work as they do is in [internals/captures.md](../internals/captures.md).

The live server has real players on it, so the user does all the playing there. An agent starts the client and the user joins.

## Record a capture

With the debug build, type `/dscapture` in game to start a capture, and type it again to save it. `/dscapture wide` starts one that watches the dragon itself, so the API's feed journal in it holds the blocks, entities and boss bars the API reads even when no feature is on. Record a wide capture for a dragon API fixture. The file lands in `dragen/captures/` in the game folder, which is `mod/run/` for `runClient`. `mod/run/` is ignored by git.

## Read a packet archive

The debug build keeps every packet the server sends while the user plays, so data no capture watched for is still there. Joining a server starts a new archive in `dragen/archives/` in the game folder, named for the time it started, one session per connection. `/dsarchive` prints the open file, its size and any problem, `/dsarchive off` closes it and records nothing more until the game restarts, and `/dsarchive on` records again from the next join. An archive never leaves the machine: commit, upload or cut no fixture from it.

What is kept:

- A session is cut into parts of 256 MiB of records, `<time>.packets.gz`, then `<time>_p0002.packets.gz` and so on, each starting with the configuration frames it needs, so each part reads alone. A part's first `carried` frames repeat the configuration from the part before.
- When a part opens, archives are deleted, oldest first, until they and the new part at its full 256 MiB fit in 2 GiB. The game says so in chat when that deletes a part of the session in play.
- When writing fails, as when the disk is full, the game says so in chat at once. The file keeps what came before, and nothing more is recorded until the next join. `/dsarchive` shows the problem after the disconnect too.
- When the queue to the disk is full, play packets are dropped and a gap record counts them. Configuration packets are always kept.

`readArchive` decodes an archive into one JSON line per packet:

```sh
cd mod
./gradlew -q readArchive --args="run/dragen/archives/<archive>.packets.gz --type set_entity_data --entity zombie --ticks 1200-1400"
./gradlew -q readArchive --args="run/dragen/archives/<archive>.packets.gz --grep 'Summoning Eye'"
```

```json
{"seq":4180,"ms":61834,"phase":"play","type":"minecraft:set_entity_data","entity":"minecraft:zombie","packet":{"id":2311,"packedItems":[{"index":2,"value":"Eye Keeper"}]},"tick":1212,"ordinal":3}
```

- `seq` is the frame's place in the connection and `ms` its arrival in milliseconds after the session opened.
- `tick` is the client tick that handled the packet, counted from the first packet handled, and `ordinal` its place among that tick's packets. A packet the game handled on the network thread has neither.
- `entity` is the type of the entity the packet is about, from the packet that added it. With `--entity`, a part after the first also reads the session's earlier parts beside it, for the entities alive when the part opened.
- `--type` takes packet types with or without `minecraft:`, comma separated. `--ticks` and `--seconds` take a range, `--entity` an entity type, and `--grep` text that the packet must hold, in any case. `--bytes` prints byte arrays as hex, which otherwise show only their length.
- A line cuts a list past 2,000 items and a value nested past 12 levels, and says so where it cuts. `--grep` searches the whole packet, past those cuts, but not inside byte arrays unless `--bytes` is given.

What a search covers: it exits 0 only when nothing in its range could be missing. When a gap, a frame that did not decode, or a damaged or cut-short end falls in the range, it names each on stderr and exits 3, so an empty answer with exit 0 means the packet is not in the archive. `--partial` accepts such a range and exits 0. Frames after a configuration with a gap in it, or without its end, print as `undecoded` with the reason, never decoded with older registries. It also exits 3 when:

- `--ticks` reaches the end of a part that rolled before the client handled its last frames, or ticks whose packets arrived in the part before. Search the neighbouring part for those.
- `--entity` meets a packet in its range about an entity whose spawn a gap, an undecodable frame or a deleted earlier part hid.

The reader reads a part twice side by side, so its memory does not grow with the part's size.

### After a Minecraft version bump

The reader runs the game's codecs, so it reads only archives that the same Minecraft version recorded, and refuses any other, naming both versions, with exit 2. To read an older archive, check out a commit whose `mod/gradle.properties` has the archive's `minecraft_version` in a separate worktree, for example from `git log -S'minecraft_version=26.2' -- mod/gradle.properties`, and run `readArchive` there.

## Record from a brief

A brief tells the user what to play, in order, and names the window, so that the user can tell one agent's client from another's. Write it as JSON outside the worktree:

```json
{
  "name": "Golem tiers",
  "steps": [
    { "do": "Warp to the End" },
    { "do": "Stand still next to the Protector until it spawns", "note": "Do not hit it.", "seconds": 90 },
    { "do": "Kill it" }
  ]
}
```

`note` is shown under the step while it is the current one. A step with `seconds` counts down and moves on by itself, and any other step waits for the user. A key the brief does not know fails the launch.

Once the user has agreed, start the client with the absolute path of the brief:

```sh
cd mod && ./gradlew runClient -Pbrief=/tmp/golem-tiers.json
```

The window's title starts with the brief's name, and the steps sit in the top right corner of the screen. The user presses the key the HUD names to start, which starts the capture, and again after each step. It is `]` on a US layout, and Next Recording Step in the game's controls. A brief launched this way has no time limit, and its capture stays in the game folder.

After the last step the capture is saved and the HUD names its file, so the user closes the game and the command returns. The capture is the newest file in `mod/run/dragen/captures/`, and a `step` line marks where each step began. To abandon a run, the user types `/dragen cancel`, which deletes the capture the brief started.

## Ask players for a capture

When the user's account cannot reach what a brief needs, publish the brief, and players who can reach it record it from the mod's Contribute button. One player's run proves little, so a request collects runs from several players.

`dsctl` is how an agent does it. Locally its admin token is `ADMIN_TOKEN` in `backend/.env`, which git ignores, and `dsctl` reads it from `DRAGEN_ADMIN_TOKEN`. For the deployed backend, see [deployment](deployment.md#secrets).

```sh
cd backend
export DRAGEN_ADMIN_TOKEN=$(sed -n 's/^ADMIN_TOKEN=//p' .env)
pnpm -s dsctl create /tmp/golem-tiers.json --area "The End" --wanted 3 --timeout 600
pnpm -s dsctl list
pnpm -s dsctl pull <request id> ../mod/run/dragen/captures
```

`pull` writes one `.jsonl` per run, and `cutFixture` takes them like any capture. `pnpm -s dsctl` with no command lists every command and option.

The mod offers a request in its Contribute screen, and redacts, gzips and uploads the player's run. A run that outlasts the request's `--timeout` is discarded. To try the flow against a local backend, run `pnpm dev` and `dsctl create`, then `runClient`: signing in needs the user's own Minecraft account.

## Cut a fixture

Cut a fixture with `cutFixture`, never by hand. The window is in seconds from the capture's first line:

```sh
cd mod
./gradlew cutFixture --args="run/dragen/captures/<capture>.jsonl protector-status live-cycle 140-200 --info Protector"
```

`--journal` keeps the API's feed journal beside the events, for a feature that reads the game's API, such as the dragon timer, and needs a wide capture. `--feeds` keeps only the journal's feeds it names, such as `chat,container,kill,hit,slayerboss` for a feature that reads only the player's activity, and a journal cut also keeps the slayer bosses the API reads from entities. `--types` picks the events to keep (`system,tablist` by default, and `container` brings its slots unless `-slot` is named too).

Name several features, separated by commas, to cut one fixture they all replay: it lands in `features/shared/`, and each feature's folder gets an empty transcript of the same name, which the next replay writes. For a feature locked to an area, it always keeps each change of world and the tab list rows and the sidebar place that tell the area, at the window's start and at each change. `--info` names the other tab list info rows the feature reads, so that only a change to one keeps a tab list. `--system` keeps only the system lines that match a regex. The command redacts player names, typed chat and skins.

A cut for `api/dragon` writes only the feed journal, from the last change of world before the window (or the capture's start) through the last whole tick inside it, so start the window soon after the warp to the End to keep the fixture small. A run of quiet ticks is written as one `feed.repeat` line. A journal line of a kind the redactor has no rule for, or with a field its kind does not have, stops the cut. A capture started mid-session says its journal is incomplete until the next change of world, so start `/dscapture` before warping for a dragon fixture.

Read the fixture: a name the server writes in a line no rule knows is not redacted, and no check sees that or typed text.
