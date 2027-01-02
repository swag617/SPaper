# SPaper

SPaper is a private fork of [Paper](https://github.com/PaperMC/Paper), scaffolded from
[PurpurMC/Purpur](https://github.com/PurpurMC/Purpur)'s build tooling and stripped back to a
blank slate. Rather than merging an existing performance fork (Purpur, Pufferfish, Airplane, ...)
wholesale — which means inheriting every one of that fork's bundled behavior changes at once,
audited or not — SPaper hand-ports individual performance patches from projects like Gale and
Pufferfish one at a time. Each one is read against its real current diff, judged on whether it's
a genuine performance win versus a real gameplay-behavior change, and verified against a real
multi-plugin production server before it lands. The result is a small, deliberate patch stack:
easier to audit, easier to reason about, and far cheaper to rebase onto a new Minecraft version
than a fork with hundreds of patches.

## Status

- [x] Milestone 1: Empty, buildable fork
- [x] Milestone 2: 1.21.11 frozen as a stable baseline, 20 numbered feature patches landed
      across all three patch trees (performance patches from Gale/Pufferfish, a
      `/spaper health` web dashboard, and a `/spaper compatcheck` pre-flight plugin
      compatibility checker)
- [x] Milestone 3: A second live version branch, Minecraft 26.1.2 (`26.1-rebase`)
- [x] Milestone 4: Minecraft 26.2 branch (`26.2-rebase`)
- [ ] Milestone 5: Minecraft 26.3 branch
- [x] Stage 1: Diagnostics (exception grouping, plain-English plugin blame, boot report card;
      see [Diagnostics](#diagnostics))
- [x] Stage 2: Data (health history, per-plugin tick cost, incident reports with a flight
      recording, main-thread I/O detection, a "what changed?" timeline, lag hotspots;
      see [Data](#data))
- [x] Stage 3: Compatibility (`compatcheck --target`, stale jar check, opt-in version shims;
      see [Compatibility](#compatibility))

SPaper is maintained as parallel version branches rather than one moving line: `main` is the
frozen 1.21.11 baseline, and each newer Minecraft version gets its own `<version>-rebase` branch
carrying the same patch stack, reconciled and verified separately.

## Releases

Ready-to-run server jars are published on the
[GitHub Releases page](https://github.com/swag617/SPaper/releases), one tag per version branch
and build (e.g. `v1.21.11-build.1`, `v26.2-build.1`). Each release lists its changelog and any
known plugin-compatibility issues found during its production plugin test. Minecraft 26.1 and
newer require Java 25 to run; 1.21.11 runs on Java 21+.

See [`spaper.html`](https://swag617.github.io/spaper.html) for the full roadmap and real
benchmark data (vanilla Paper comparison, methodology included), or browse the numbered patches
directly under `spaper-server/minecraft-patches/features/`, `spaper-server/paper-patches/features/`,
and `paper-server/`'s own patch directory to see exactly what's changed and why (every patch's
commit message explains its reasoning).

## Requirements

- `git` (this must be a real clone; a downloaded zip will not build — see `settings.gradle.kts`)
- A Java 21+ JDK. Gradle will auto-provision JDK 25 via toolchains if it isn't already installed.

## Building

```console
./gradlew applyAllPatches
./gradlew build
```

On Windows, drop the leading `./` from `gradlew` commands. The first `applyAllPatches` run
decompiles and remaps Minecraft, which takes a while — this is normal.

Compiled JARs are placed under `spaper-api/build/libs` and `spaper-server/build/libs`.
**These are not directly runnable server jars.** To produce a server-ready jar, run:

```console
./gradlew createMojmapBundlerJar
```

The output filename embeds the build's version string (e.g.
`spaper-paperclip-1.21.11.build.1-stable-mojmap.jar`, or `...local-SNAPSHOT-mojmap.jar` if the
`BUILD_NUMBER` environment variable isn't set) — check the actual filename under
`spaper-server/build/libs` rather than assuming a fixed name, since stale jars from earlier
builds can linger there.

## Running

```console
./gradlew runServer
```

### What to expect on first boot

- The very first `applyAllPatches` run decompiles and remaps the entire Minecraft server —
  expect this to take several minutes even on a fast machine, and longer on Windows without WSL2
  (see [CONTRIBUTING.md's WSL section](CONTRIBUTING.md#patching-and-building-is-really-slow-what-can-i-do)).
- A normal first server boot against an empty world takes roughly 70-120 seconds depending on
  hardware and how many plugins are installed; this is dominated by world generation and plugin
  `onEnable`, not anything SPaper-specific.
- Once running, `/spaper health` reports live TPS/MSPT/memory/entity counts in chat, and if
  [SwagAPI](https://github.com/swag617/SwagAPI) is installed, a live web dashboard is available
  at `/swagapi/spaperdashboard/` on whatever host/port SwagAPI's web service is configured for.

## Diagnostics

SPaper reads its own console so you don't have to scroll through walls of stack traces.

- **Repeated errors are grouped on the live console.** The first time a distinct error happens
  you get the full stack trace plus a tag like `[SPaper] Error #E3 (SomePlugin): first
  occurrence`. Repeats are hidden from the console and summarized every few minutes
  (`[SPaper] #E3 repeated 1,204 times in the last 5m`). `logs/latest.log` always keeps every
  raw line, untouched.
- **Plain-English blame.** Each new error gets a line like `[SPaper] Looks like SomePlugin
  caused this (in Board.update).`, worked out from Paper's own messages and the plugin jars in
  the stack trace. If it can't tell, it says so instead of guessing, and if the plugin matches
  a `/spaper compatcheck` known issue, that's mentioned too.
- **Boot report card.** Right after `Done`, a short summary of which plugins came up OK, which
  failed to enable (and why), and which enabled but logged errors while starting.

Commands (op by default): `/spaper errors` lists every distinct error since startup with its
count, and `/spaper report` reprints the boot report.

Each part can be switched off in `spaper.yml`:

```yaml
diagnostics:
  exception-grouping:
    enabled: true
    summary-interval-minutes: 5
  plugin-blame:
    enabled: true
  boot-report:
    enabled: true
```

## Data

SPaper keeps a record of how the server has been running, so "it was laggy last night" has an
answer. Everything stays in `spaper-data/` next to the server jar, as plain text apart from the
flight recordings; nothing is sent anywhere and no web page is opened.

- **Health history.** One line per minute (MSPT average, p95 and worst tick, TPS, players,
  memory, GC, chunks, entities, new error types) in `spaper-data/history/`, kept for 14 days by
  default. `/spaper history [1h|24h|7d|30d]` draws it as small charts.
- **What each plugin costs.** Main-thread time spent in each plugin's event handlers, scheduled
  tasks and commands, as ms per tick. `/spaper plugins [1m|15m|1h]`.
- **Incident reports.** When the server lags (sustained high MSPT, a single long tick, a
  freeze, or a crash) SPaper writes `spaper-data/incidents/<time>/report.txt` with a summary, a
  likely cause in plain English, which plugins got more expensive, the health minutes around
  it, errors that happened during it, and a follow-up 15 minutes later. `/spaper incidents`
  lists them.
- **Flight recorder.** A low-overhead Java Flight Recorder session keeps the last few minutes
  in memory. When an incident happens, that window is saved as `recording.jfr` next to the
  report, and the report gets a short profile summary (which plugins and methods the main
  thread was busy in). Open the file in JDK Mission Control or IntelliJ IDEA for the full
  picture.
- **Main-thread I/O.** A plugin that makes a network call or reads a file on the main thread
  freezes the server while it waits. SPaper reports it the first time it happens (which plugin,
  how long, what it was talking to, where in its code) and summarizes repeats. `/spaper io`.
  Databases used through native code, such as SQLite, are not detected.
- **What changed.** At every boot SPaper fingerprints the server version, Java version, plugin
  jars and config files (fingerprints only, never contents). When MSPT gets clearly worse after
  a change (25% and at least 3 ms, judged over a day with players online), the console says
  which change it was. `/spaper changes`.
- **Lag hotspots.** Once a second, entity and block entity ticks are timed and charged to their
  chunk. `/spaper hotspots` lists the most expensive chunks of the last 5 minutes, what is in
  them (for example `410 villager`), and the nearest player.

Commands (op by default): `/spaper history [1h|24h|7d|30d]`, `/spaper plugins [1m|15m|1h]`,
`/spaper incidents [id]`, `/spaper io`, `/spaper changes`, `/spaper hotspots`.

Files:

```
spaper-data/
  history/2026-12-31.jsonl           today's minutes (older days are gzipped)
  incidents/2026-12-31_14-02-07/
    report.txt                       summary, likely cause, plugins, health, errors, afterwards
    recording.jfr                    flight recording of the minutes around it
  boots.jsonl                        one fingerprint record per boot
```

Known limits:

- Plugin cost counts main-thread work only (event handlers, scheduled tasks, commands). Work a
  plugin does on its own threads is not included.
- Main-thread I/O detection relies on Java Flight Recorder events, so databases used through
  native code (for example SQLite) are not seen.
- The regression check waits for at least 24 hours and 60 minutes with players online on each
  side of a change before it says anything.
- Hotspots cover entity and block entity ticks; chunk loading, redstone and plugin work are not
  charged to chunks.

Measured cost (switched on and off in 20-second blocks inside one boot, 12 rounds each):

- History, plugin cost, change tracking and hotspots together: about 3 microseconds per tick on
  an 81-plugin test copy with no players (about 40 ns per plugin handler call). That is under
  0.01% of the 50 ms tick budget.
- Flight recorder: about +1% average MSPT, on both the 81-plugin copy and a copy with 1,000
  villagers in one chunk (inside measurement error; the 95% range tops out under 4%).
- Hotspots: no measurable change with 1,000 villagers in one chunk.

Every part can be switched off in `spaper.yml`:

```yaml
data:
  history:
    enabled: true
    retention-days: 14
  plugin-cost:
    enabled: true
  incidents:
    enabled: true
    sustained-mspt: 50
    sustained-seconds: 10
    spike-ms: 1000
    freeze-seconds: 10
    max-per-day: 20
  flight-recorder:
    enabled: true
    window-minutes: 5
    max-disk-mb: 500
  main-thread-io:
    enabled: true
    threshold-ms: 20
  change-tracking:
    enabled: true
  hotspots:
    enabled: true
    sample-every-ticks: 20
```

## Compatibility

SPaper checks for the upgrade and deploy problems that break a server without an obvious error.
Everything runs on the server; nothing is sent anywhere.

- **Check your plugins against another version before upgrading.** `/spaper compatcheck
  --target 26.2` checks every installed plugin against a Minecraft version you are not running
  yet. *Likely to break* lists confirmed known issues for that version and plugins whose
  `api-version` is newer than it. *Worth a look* comes from a scan of each plugin jar for the two
  patterns that broke real plugins on 26.x: a hardcoded list of Minecraft versions that ends
  before the target (in a plugin that reads the server version), and a version pattern that only
  matches 1.x versions. It can't prove a plugin works, only point at likely trouble.
- **Known issues follow the version.** Plain `/spaper compatcheck` and the boot report only
  mention known issues for the Minecraft version the server runs, and the boot report names the
  cause specific to that version when there is one. The list is the same on every SPaper line.
- **Stale jar check.** After startup, SPaper checks that the code running is the build you
  launched. It warns when the launched jar contains a different build than the one running,
  when the server was started from its cached copy under `versions/` (replacing the SPaper jar
  then changes nothing), or when a newer SPaper jar for the same Minecraft version sits unused in
  the server folder. `/spaper compatcheck` shows the result on one line.
- **Version shims (opt-in, at your own risk).** Some plugins refuse to start on a version they
  don't recognize even though they would work. In `spaper.yml` you can tell one named plugin a
  different Minecraft version. `getMinecraftVersion()`, `getBukkitVersion()`, `getVersion()` and
  `ServerBuildInfo`'s version id and name return it only when that plugin's own code asks; the
  server and every other plugin see the real version. Each shim is logged as a warning at every
  startup, a shim that names no installed plugin is reported, and compatcheck lists the active
  ones. For known issues where a shim was verified to get the plugin running, compatcheck prints
  the exact line to add. A shim can hide real incompatibilities: remove it once the plugin
  updates.

Commands (op by default): `/spaper compatcheck`, `/spaper compatcheck --target <version>`
(release versions only, for example `26.2` or `1.21.11`).

What it found on real servers (copies):

- On an 82-plugin 1.21.11 server, `--target 26.2` listed the three plugins that later failed on
  26.2 (ItemsAdder, AdvancedChests, InventoryRollbackPlus) under *Likely to break*. The jar scan
  alone, without the known-issues list, pointed at the exact cause in two of them. *Worth a look*
  had 6 more entries; one (NBTAPI) really does warn on 26.2, the others start normally.
- On 26.2, AdvancedChests 45.2 told `"1.21.11"` and InventoryRollbackPlus 1.8.3 told `"26.1.2"`
  both enable. No shim is suggested for ItemsAdder 4.0.16: its bundled FastNbt would then read
  and write item data in an older format.

Known limits:

- The jar scan reads what a plugin's classes contain, not what they do, so *Worth a look*
  entries are often harmless.
- Libraries a plugin downloads at runtime (for example ItemsAdder's FastNbt) are not in its jar
  and are not scanned.
- A shim applies to the plugin's own classes. Libraries it loads through `libraries:` in
  plugin.yml see the real version.
- Shims are read at startup; changes need a restart.

Measured cost:

- `compatcheck --target` and the stale jar check run off the main thread (about 5 seconds for 82
  plugins right after startup; the jar check runs once after startup).
- Version shims cost nothing while none is set (a version read takes about 10 ns, as before).
  While at least one shim is set, every version read costs about 1 microsecond, because the
  server has to see who is asking. Plugins normally read the version once, at startup.

In `spaper.yml`:

```yaml
compatibility:
  stale-jar-check: true
  # Plugin name: Minecraft version it should be told, quoted. At your own risk; restart to apply.
  version-shims:
    AdvancedChests: "1.21.11"
```

## Publishing locally (for use in external plugin projects)

```console
./gradlew publishToMavenLocal
```

This installs the `spaper-api` and `spaper-server` artifacts (group `com.swag617.spaper`) to
your local Maven repository.

## Contributing / patch workflow

This repository uses the same paperweight-patcher patch-stack workflow as Paper/Purpur. See
[CONTRIBUTING.md](CONTRIBUTING.md) for details on applying, modifying, and rebuilding patches.

Note that this patch-stack pattern actually spans **two separate kinds of nested git repositories**,
not one: `spaper-server/src/minecraft/java` (the decompiled Minecraft source) is one, and
`paper-server/` (Paper's own server source, tracked separately) is another — each has its own
patch directory and its own `rebuild*FeaturePatches` task. If you're adding a new file with no
upstream equivalent (a new SPaper-only class), check which of the two trees it belongs in before
committing inside it.

## Troubleshooting

- **`./gradlew createReobfPaperclipJar` fails** with "Reobfuscated server jars are no longer
  supported" — use `createMojmapPaperclipJar` or `createMojmapBundlerJar` instead (see
  [Running](#running) above).
- **A jar built earlier keeps silently running instead of your new build** — Paperclip caches its
  self-extracted, patched server jar per Minecraft version under the run directory's
  `versions/<mcVersion>/` folder. Delete that cached copy when redeploying a same-named jar with
  new content. SPaper warns at startup when this happens (see [Compatibility](#compatibility)).
- **A plugin worked on vanilla Paper but throws a `NullPointerException` (often nowhere near
  startup) on SPaper** — this usually means the plugin does its own version-sniffing (checking
  `Bukkit.getBukkitVersion()`'s string shape, or comparing `Bukkit.getName()` against a literal
  `"Paper"`) and silently got `null` back from an unexpected version string. Run `/spaper
  compatcheck` after installing your plugin set — it flags known cases (bundled with a small,
  hand-curated list of confirmed issues) and heuristically flags others that do a similar
  version-string-splitting pattern, though the heuristic scan can both miss real issues
  (reflection, string concatenation, or a runtime-downloaded dependency won't be caught) and flag
  plugins that use the same pattern safely for unrelated reasons — treat a heuristic hit as "worth
  a second look," not a confirmed bug, and a `[KNOWN ISSUE]` result as the one tier you should
  actually act on immediately.

## License

MIT — see [LICENSE](LICENSE). This project derives from PurpurMC/Purpur and PaperMC/Paper,
both MIT-licensed; their original copyright is preserved. See
[PaperMC/Paper](https://github.com/PaperMC/Paper) and
[PaperMC/paperweight](https://github.com/PaperMC/paperweight) for the license of upstream
material used by this project.
