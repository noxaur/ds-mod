# Testing and CI

Why the checks are shaped the way they are. Running them is in [operations/development.md](../operations/development.md#checks), and CI and releases in [operations/release.md](../operations/release.md).

## A feature is tested by replaying a real capture

Every feature has a fixture cut from a capture, replayed through the same game logic the player runs into a transcript. A test that built its own events was rejected, because it would test the author's idea of a closed server that changes without notice. The run that writes a transcript fails once, so that someone reads it before keeping it. A feature that reads nothing from the server has a game test instead.

## A feature that reads the game's API replays what the API read

A fixture for a feature that reads the game's API carries the API's journal beside its events, and the replay hands both over in the order the capture holds them, so the feature reads what the world showed when it heard each event. Chat alone was rejected, because the API would never see the dragon or the altar and its phase would be wrong. Sharing the API's own fixtures was rejected, because a feature's window and the lines it shows are its own.

## A session that several features read is one fixture

A capture in which several features take turns, such as the player's activities handing over to each other, is cut once into a shared folder, and each feature that replays it keeps its own transcript of it in its own folder. A copy per feature was rejected, because the same evidence would weigh on the repository once for every feature and could drift apart. A transcript says when a feature gated on the player's activity turns on and off, because such a feature may show nothing while it runs.

## The mod's lint rules run on its parsed code

Each rule the mod enforces in its source is a detekt rule, and each rule about what the compiled classes may call is an ArchUnit rule. Both read the code as the compiler does, so a line break, a full name or a method reference cannot slip past them, and each rule's examples prove it still fires. Regular expressions over the source were rejected, because they matched text and missed every spelling they did not foresee. A linter of our own was rejected too, because following each Kotlin release is lasting work.

## The release jar carries no test hook

A release member needs a caller in the release or debug code, and a game test's call does not count, because the jar would carry the hook for every player. So a game test writes its own reads of a screen and reaches the state the screen keeps from other modules. Hooks in the release code were rejected, because nothing told them apart from code that had lost its last caller.

## The beta measures the mod in a real game

Fast and smooth is checked, not promised. A perf test boots the jars a player installs and times the mod each tick, each frame and each burst of packets, scaled to a reference device, and each cap gates the median of twelve windows. A timer per part was rejected, because every refactor edited the test, and a unit benchmark because it misses the draw cost. It runs before each beta and not on each pull request, because a shared runner's noise failed pull requests that changed nothing.

## A pull request runs every game test its change reaches

The game takes long to boot, so a pull request runs only the tests its change reaches, found from the classes the compiled code names, split into jobs that run side by side, each small enough for CI's time limit. Matching words in the source was rejected, because pruning comments turned tests off, an agent naming the tests because it was skipped or answered wrong, and recording what each test runs because the central classes run in every test. One smoke test past a job's worth was rejected, because agents then ran the whole suite on the user's machine.

## A game test runs behind the developer

A developer runs the game tests beside their own game. So the test game opens without the keyboard, under a window class of its own, and writes its sound to a file. Setup in the developer's own config was rejected, because the core works with no setup.

## Each game test starts the mod afresh

Every test in a run shares one game, because a boot per test would multiply the run's time. So before each test the mod starts again as a launch with no saved files would. A test that cleans up after itself was rejected, because the next leak would be found the same way: a test that passed in the full order failing in a picked one.

## CI's time limit warns, and a timeout stops only a hang

A job's time on a shared runner moves by a minute with no change in the code. So the last step of every job reads when the job started and warns with the time and what to do, unless the cache was cold. A limit that failed the job was rejected, because it failed runs that changed nothing. Each job's timeout, and the mod's unit test timeout, stop only a run that hangs. A build cache for compiled classes was rejected, because most changes edit what every compile reads.

## A warm job runs offline

A job with a warm cache runs Gradle offline. Online, the build fetches Minecraft's version files again whenever Mojang changed them, which slowed every run until the next version bump. Offline, a cache that lacks a file fails the build instead of quietly downloading it.
