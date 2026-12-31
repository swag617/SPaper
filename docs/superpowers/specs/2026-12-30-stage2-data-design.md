# Stage 2: Data (design)

Date: 2026-12-30. Status: scope approved in conversation ("yes lock it in"), pending doc review.
Background research: `docs/research/2026-12-29-fork-landscape-and-feature-ideas.md`.

## Intent

When someone says "the server lagged last night", the owner should be able to look back and see
what happened and which plugin (or place, or change) was responsible, even though nobody was
watching at the time. Today every tool in the ecosystem only records once someone starts it:
spark profiles on demand, and Paper's watchdog only dumps threads after a multi-second freeze.
SPaper should record all the time, cheaply, and explain in plain English, the same way Stage 1
explains errors. Positioning: "the Paper fork that tells you what's wrong."

## Goals (one numbered patch each, in this order)

1. **Health history.** One sample per minute, kept 14 days by default (adjustable 7 to 30).
   `/spaper history <1h|24h|7d|30d>` shows text charts and the worst moments.
2. **Per-plugin tick cost.** Time every event handler, scheduled task and command a plugin runs on
   the main thread. `/spaper plugins [1m|15m|1h]` lists the most expensive plugins. Costs are also
   saved into history.
3. **Incident reports.** Detect lag automatically and write one readable report per incident, with
   a one-line console notice and `/spaper incidents`.
4. **Flight recorder.** A continuous JDK Flight Recorder (JFR) recording. Every incident gets the
   last few minutes of profile saved next to its report, plus a plain-English summary of it.
5. **Main-thread I/O detector.** Name plugins that do database, network or file calls on the main
   thread, with how long the server was blocked. `/spaper io`.
6. **"What changed?" timeline.** Record the server build, plugin versions and config fingerprints at
   every boot. When performance or error rates get worse after a change, point at the change.
   `/spaper changes`.
7. **Lag hotspots.** Attribute entity and block entity tick time to chunks and name the place.
   `/spaper hotspots`. Ships only if it measures as cheap (see Verification); otherwise it ships
   switched off by default, or is dropped, and that decision is reported.

## Non-goals

- A web page, graphs as images, or any network listener. (User decision: commands and plain text
  files, nothing opened to the network.)
- Uploading anything anywhere. All data stays on the machine.
- Counting work plugins do on their own threads, async events, or async scheduler tasks. Output
  says this plainly where plugin costs are shown.
- Automatic action against plugins (slowing, disabling, restarting). That is Stage 4.
- External databases, Prometheus/Grafana exporters, Discord alerts.
- Replacing spark. Spark stays bundled; SPaper's data is the always-on part spark does not have.

## Anti-goals (failure even if it "works")

- **Measurable main-thread cost.** This is the whole stage's credibility. See Verification.
- **Blaming confidently from weak evidence.** Incident causes and "what changed" use "likely",
  "possibly" or "no single cause stood out", by the rules below. "What changed" reports
  correlation ("since then"), never "caused".
- **Filling the disk.** Every store has a retention limit and a size cap.
- **Incident spam.** Overlapping triggers merge; there is a daily cap.
- **Losing what matters on a crash or freeze.** A freeze incident is written to disk the moment it
  is detected, before the server can die.
- **Coupling to SPaper internals** in the core code (same rule as Stage 1).

## Constraints (same as Stage 1)

- **Decoupled core.** All Stage 2 logic lives in a new package `com.swag617.spaper.data` in the
  `paper-server` tree. It may depend on the Bukkit/Paper API, Log4j, Gson (already part of the
  Bukkit API's dependencies), the JDK including `jdk.jfr` and `java.lang.management`, and the
  Stage 1 package `com.swag617.spaper.diagnostics` (for plugin blame and error groups). No
  `net.minecraft.*`, no `SPaperConfig`, no other SPaper classes. Everything SPaper-specific comes
  in through one host interface (`DataHost`), implemented outside the package (as
  `SPaperDiagnostics` does for Stage 1).
- **Measurement hooks are host-side.** The few lines that call into the core from Paper or
  Minecraft code (tick end, event dispatch, scheduler, commands, entity ticking) are SPaper patches.
  The core only exposes plain methods such as `onTickEnd(long nanos)` and
  `recordPluginTime(String plugin, long nanos)`. A future standalone plugin feeds the same methods
  from public API (`ServerTickEndEvent`, wrapped listeners) and simply reports "not available" for
  features that need internal hooks (hotspots).
- **One feature per numbered patch**, in the order of Goals, in `spaper-server/paper-patches/features/`
  (core, commands, Paper-tree hooks) plus `spaper-server/minecraft-patches/features/` (config and
  Minecraft-tree hooks), exactly like Stage 1's pairs. Each patch compiles, passes tests and boots
  on its own.
- **Branch order:** land and verify all of it on `main` (1.21.11), then port to `26.2-rebase`.
- **Every feature can be switched off** in `spaper.yml`. Defaults are on, except as Verification
  decides for hotspots.
- **Java:** 1.21.11 runs on Java 21+, 26.2 on Java 25. JFR streaming (`RecordingStream`) and
  `dump()` exist in both. If JFR is unavailable (non-HotSpot JVM, or `FlightRecorder.isAvailable()`
  is false), features 4 and 5 log one line saying so and switch themselves off; nothing else is
  affected.

## Approaches considered

1. **Direct timing hooks plus JFR (chosen).** Exact per-plugin times from `System.nanoTime()` around
   handler, task and command calls (cheap, exact milliseconds, attributable); JFR for the
   "what was the server doing" profile and for I/O events, because the JDK already records
   socket and file reads with stack traces at about 1% overhead. Trade-off: the hooks touch three
   Paper files (rebase cost), and only main-thread work is counted.
2. **A continuous sampling profiler for everything** (spark-style, async-profiler). Rejected:
   needs a native library per platform, sampling gives percentages rather than milliseconds, and
   per-plugin attribution at low sample rates is noisy. JFR's own execution sampler covers the
   incident-profile need without a native library.
3. **Drive the bundled spark.** Rejected: spark's API does not expose per-plugin cost; starting a
   spark profile when an incident begins misses the cause; and it couples SPaper to a component
   admins can disable.

Storage: **JSON Lines** (one JSON object per line) was chosen over SQLite or a binary format: no new
dependency, readable by people and scripts, append-only, tiny at one line a minute.

## Where data lives

Everything goes under `<server root>/spaper-data/` (the host supplies the folder; a standalone
plugin would use its data folder):

```
spaper-data/
  history/2026-12-30.jsonl          today, appended once a minute
  history/2026-12-29.jsonl.gz       earlier days, compressed at day rollover or startup
  incidents/2026-12-30_03-14-07/report.txt
  incidents/2026-12-30_03-14-07/recording.jfr
  boots.jsonl                       one line per boot (feature 6)
  jfr/                              JFR's own working repository (feature 4)
```

Retention runs at startup and once a day: history files older than `retention-days` are deleted;
incident folders older than `retention-days` are deleted; `.jfr` dumps are additionally capped at
`flight-recorder.max-disk-mb` in total, deleting the oldest `.jfr` first (the `report.txt` stays).
File names use server local time.

## The design as decided

### 1. Health history

- **Per tick (main thread, O(1)):** the host calls `onTickEnd(tickNanos)`; the core keeps the
  current minute's tick count, sum and worst tick in primitive fields.
- **Per minute:** one record:
  `t` (epoch seconds), `tps`, `msptAvg`, `msptP95`, `worstTickMs`, `memUsedMb`, `memMaxMb`,
  `gcMs` (total GC pause time this minute, from `GarbageCollectorMXBean`), `players`, `chunks`,
  `entities`, `paused` (true if the server was paused or frozen this minute), and from feature 2
  `plugins` (top 10 by ms/tick: `{"name": ms}`). Counts that need the main thread (chunks,
  entities) come from the host's existing cached health snapshot, not gathered again.
- **Writing:** handed to a single daemon thread ("SPaper Data") that appends to today's file, so no
  file I/O on the main thread. At most one minute of data is lost on a hard crash.
- **`/spaper history [1h|24h|7d|30d]`** (default 24h): rows of block-character sparklines
  (`▁▂▃▄▅▆▇█`) for MSPT, TPS, players and memory, each with its average and worst point and when it
  happened, plus the incident count for the range with a pointer to `/spaper incidents`.
  Illustrative:

  ```
  Health, last 24h (one bar = 1h)
   MSPT     ▁▁▁▂▁▁▁▁▃▇█▃▁▁▁▁▁▂▂▂▃▃▂▁  avg 18.2, worst minute 96.4 at 03:14
   TPS      ████████▇▅▄▇████████████  low 11.8 at 03:14
   Players  ▁▁▁▁▁▁▁▁▁▂▃▅▆▇█▇▆▅▄▃▂▂▁▁  peak 23 at 20:10
   Memory   ▄▄▅▅▅▆▆▇▄▄▅▅▅▆▆▇▄▄▅▅▅▆▆▇  peak 7.1 / 8.0 GB
   2 incidents in this range: /spaper incidents
  ```

### 2. Per-plugin tick cost

- **What is timed (main thread only):**
  - each `RegisteredListener.callEvent` in `PaperEventManager.callEvent`, only for synchronous
    events;
  - each sync task run in `CraftScheduler.mainThreadHeartbeat`, attributed to `task.getOwner()`;
  - each plugin command execution (`PluginCommand`), attributed to its owning plugin.
- **Self time, not total time.** A handler that fires another event (or runs a command) must not be
  charged for the other plugin's handlers. The core keeps a small main-thread stack: when a nested
  measurement starts, its time is subtracted from the parent's. Without this, the plugin that
  triggers an event would be blamed for everyone who listens to it.
- **Accumulation:** per plugin, nanoseconds and call counts in plain arrays touched only on the main
  thread; rolled up per minute into the history record and into rolling 1m/15m/1h windows.
- **`/spaper plugins [1m|15m|1h]`** (default 15m): top 15 plugins by ms/tick, with their share of the
  average tick and the busiest kind (events, tasks or commands). Footer, always shown:
  "Counts main-thread events, tasks and commands. Work plugins do on their own threads is not
  included."
- Known limits (documented, not fixed): plugin code running inside vanilla ticking (Paper's mob
  Goal API, custom world generators) is not attributed to the plugin. Brigadier commands registered
  through Paper's command API are timed only if the builder finds an equally small hook for them.

### 3. Incident reports

- **Triggers** (all adjustable):
  - **sustained:** average MSPT over the last 10 s above 50;
  - **spike:** a single tick over 1000 ms;
  - **freeze:** no tick has finished for 10 s, detected by the core's own watchdog daemon thread.
- **When not to detect:** during the first 60 s after startup completes (world loading); and while
  the host reports ticking is not normal (paused because the server is empty, `/tick freeze`,
  `/tick sprint`, or a `/tick rate` other than 20). The host exposes this as one boolean.
- **Merging:** an incident closes when the 10 s average stays below 45 for 30 s. A trigger within
  2 minutes of a close reopens the same incident. At most 20 new incidents per day (adjustable);
  past that, a single console line says detection is paused until midnight.
- **Report** (`incidents/<timestamp>/report.txt`), written when the incident closes. For a freeze,
  a preliminary report is written immediately when detected, then rewritten on recovery.
  Sections:
  1. **Summary:** type, start, duration, worst tick, average MSPT, lowest TPS, and the **likely
     cause** line (rules below).
  2. **Plugins:** each plugin's ms/tick during the incident against its normal (the hour before the
     incident, excluding other incidents), sorted by increase.
  3. **Health:** the per-minute history rows for the 15 minutes before and during the incident.
     An **Afterwards** section with the 15 minutes after is appended when that time has passed
     (or at shutdown, with what exists).
  4. **Errors:** Stage 1 error groups that occurred during the incident (difference of each group's
     total between open and close), with their `#E` ids.
  5. Sections added by later features: flight recorder summary (4), main-thread I/O (5), recent
     changes (6), hotspots (7).
- **Normal and extra:** "normal MSPT" is the average over the hour before the incident, excluding
  minutes inside other incidents. "Extra tick time" is incident MSPT minus normal MSPT.
- **Likely-cause rules**, checked in order, first match wins:
  1. A plugin's main-thread I/O blocked the server for at least half of the incident's extra tick
     time: "Likely cause: <plugin> waiting on <database/network/file> on the main thread."
  2. GC pauses were at least 30% of the incident's wall time: "Likely cause: Java garbage
     collection (memory pressure)."
  3. One plugin's increase over its normal accounts for at least half of the extra tick time
     (extra = incident MSPT minus normal MSPT) and at least 5 ms/tick: "Likely cause: <plugin>".
     Between 25% and 50%: "Possibly <plugin>".
  4. One hotspot accounts for at least half of the extra tick time: "Likely cause: <place>".
  5. Otherwise: "No single cause stood out. See the profile summary below."
- **Console:** one line on open and one on close, e.g.
  `[SPaper] Lag incident: MSPT averaged 84 for 2m 10s. Likely cause: ItemsAdder (12.4 ms/tick, usually 1.1). Report: spaper-data/incidents/2026-12-30_03-14-07/report.txt`
- **`/spaper incidents`** lists the most recent 10 (id, time, duration, type, likely cause).
  **`/spaper incidents <id>`** prints the report's summary and plugin sections.
- **Crash:** if the host can call `onServerCrash(Throwable)` from the server's crash path with a
  small hook, a "crash" incident is written the same way. If that hook is not simple, crashes are
  left out and a freeze before a watchdog kill is still captured.

### 4. Flight recorder

- One continuous JFR recording started at install time, kept to disk in `spaper-data/jfr/`,
  holding the last `window-minutes` (default 5) and capped in size by JFR itself.
- **Events:** execution samples (for the profile), GC pauses, the four I/O events used by feature 5,
  and thread park/monitor waits on the main thread. The builder picks the exact settings, starting
  from the JDK's `default` configuration, to stay inside the overhead budget (Verification).
- **On incident close** (and immediately for a freeze), `dump()` the recording into the incident
  folder as `recording.jfr`, then parse it with `jdk.jfr.consumer.RecordingFile` on the data thread
  to add a **Profile summary** section: the share of main-thread samples per plugin (frames mapped
  to plugins by class loader name, using Stage 1's blame code) and the top 10 hottest methods,
  with a line explaining that the `.jfr` file opens in JDK Mission Control or IntelliJ IDEA.
- `/spaper incidents` marks incidents that have a recording.

### 5. Main-thread I/O detector

- Subscribes (via the same recording, or a `RecordingStream`) to `jdk.SocketRead`,
  `jdk.SocketWrite`, `jdk.FileRead` and `jdk.FileWrite` with a threshold (default 20 ms), keeping
  only events on the server's main thread (the host supplies the main thread).
- Blames the plugin with the same rules as Stage 1 frame blame (first plugin frame from the top of
  the event's stack; "server" if none).
- Groups like Stage 1 errors: key = plugin + I/O kind + top plugin frame. First occurrence prints
  one console line, e.g.
  `[SPaper] EconomyPlus waited 180 ms on a network call (db.local:3306) on the main thread, in Economy.getBalance. The server freezes while it waits. Repeats will be summarized.`
  Repeats are summarized every 5 minutes (count, total and worst blocked time).
- **`/spaper io`** lists groups: plugin, kind, target (host:port or file name), count, total and worst
  time, where.
- Known limit, stated in `/spaper io`'s footer: databases accessed through native code (for
  example SQLite's JDBC driver) do not produce these events and are not detected.

### 6. "What changed?" timeline

- **At every boot** (when startup completes), on the data thread, append to `boots.jsonl`: time,
  server version string, Java version, each plugin's name, version and a SHA-256 of its jar (so
  same-version rebuilds count as changes), and SHA-256 fingerprints of `server.properties`,
  `bukkit.yml`, `spigot.yml`, `config/paper-global.yml`, `config/paper-world-defaults.yml`,
  `spaper.yml` and every `plugins/<name>/config.yml`. Only fingerprints are stored, never file
  contents.
- **Changes** = difference from the previous boot: server updated, Java changed, plugin added,
  removed, updated (version a to b) or rebuilt (same version, new jar), config edited (which file).
- **Regression check** (daily and at boot): for each boot with changes and at least 24 h of data
  since it (with at least 60 minutes with players online), compare median MSPT over minutes with
  players online after the change (from that boot until the next boot with changes, or now)
  against the 7 days before it. Flag when worse by at least 25%
  and at least 3 ms. Also compare each changed plugin's own ms/tick before and after, and count
  error groups first seen after the change.
- **Output:** `/spaper changes` lists the last 10 boots that had changes, each with its change list
  and before/after medians, flagged rows first. A flagged regression prints one console line per
  day until a newer boot supersedes it, e.g.
  `[SPaper] MSPT has averaged 31 since Tue 14:02 (18 before). That boot updated MythicMobs 5.6 to 5.7, whose own cost went 0.8 to 4.1 ms/tick. See /spaper changes.`
  Incident reports list changes from the last 7 days.

### 7. Lag hotspots

- **Sampled, not continuous:** on one tick in every `sample-every-ticks` (default 20), time each
  entity tick and block entity tick and charge it to its chunk (world, chunk x, chunk z), with
  counts by entity type. Other ticks pay nothing.
- Rolled up per minute into the top 10 chunks by estimated ms/tick (sampled cost scaled up by the
  sample rate).
- **`/spaper hotspots`**: top 10 places over the last 5 minutes: world, block coordinates of the
  chunk centre, estimated ms/tick, top entity or block entity types with counts (e.g. "410
  villager"), and the nearest online player within 128 blocks when there is one. Incident reports
  include the top 5 during the incident.
- The timing hooks are in Minecraft-tree code; the core only receives
  `(world, chunkX, chunkZ, kind, typeKey, nanos)`.

### Config (`spaper.yml`)

```yaml
data:
  history:
    enabled: true
    retention-days: 14        # clamped to 7..30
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
    enabled: true             # may ship false, see Verification
    sample-every-ticks: 20
```

Features that depend on another disabled feature degrade gracefully: incidents without plugin cost
omit the plugin section; without the flight recorder they have no profile; without history the
health section says history is off.

### Commands and permissions

All default op, added to `SPaperCommand` with tab completion, permission
`bukkit.command.spaper.<subcommand>`:
`history`, `plugins`, `incidents`, `io`, `changes`, `hotspots`.

## Verification (same bar as the performance patches, plus overhead)

For every patch: clean compile, unit tests (`SPaperTestSuite`), clean standalone boot, then the full
production copies (1.21.11: copy of `Desktop/Paper Test Server`, 81 plugins; 26.2: copy of
`Desktop/Emberfall Test Server`, 84 plugins) with zero new exceptions attributable to SPaper.
Always on copies, never the originals.

**Overhead budget, measured A/B on the same copy, same duration, previous SPaper jar vs new:**

- Health history, plugin cost, incidents, I/O detector, change tracking: **no measurable change**
  in average MSPT over a 10-minute steady run (difference within run-to-run noise, measured by
  running the baseline twice). Per-handler timing cost is also measured directly with a probe
  plugin that fires a cheap event many times per tick; target under 100 ns per handler call.
- Flight recorder: **under 2%** average MSPT increase. If it can't meet that, lower its sampling
  until it does; if it still can't, ship it default off and say so.
- Hotspots: **no measurable change** at the default sample rate. If it can't meet that, ship it
  default off with the measured cost documented, or drop it, and report which.

**Behavior checks with probe plugins (scratch, not shipped):**

- a plugin that busy-loops 300 ms every 30 s and another that spikes for 2 s once: incidents open
  and close, merge correctly, and the likely cause names the right plugin;
- a plugin that makes a socket call on the main thread to a local server that answers after
  100 ms: the I/O detector names it with the right time and location;
- a plugin whose listener fires a second event handled by another plugin: self time charges each
  plugin correctly;
- 500 villagers in one chunk: hotspots names that place;
- two boots with a plugin's version bumped and an artificial cost added in the second: the
  change timeline flags it (with a test hook to shorten the 24 h wait, used only in tests);
- `/tick freeze` and an empty-server pause produce no incidents.

## Left to the builder

- Class layout inside `com.swag617.spaper.data` and the exact `DataHost` shape.
- JFR event settings within the budget; whether features 4 and 5 share one recording.
- Exact wording of console lines and command output, within the examples' spirit.
- Unit tests for the pure parts: minute rollups and percentiles, self-time stack, incident state
  machine and merging, likely-cause rules, history parsing and retention, boot diffing and the
  regression rule, sparkline rendering, JFR summary from a recorded fixture.
- Whether 26.2 needs adjustments (hook sites are expected to match; check `CraftScheduler` and
  `PaperEventManager` on that branch).
- README section and site roadmap/changelog updates as each feature ships (site: no em dashes).
