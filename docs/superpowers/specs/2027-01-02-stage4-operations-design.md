# Stage 4: Operations (design)

Date: 2027-01-02. Status: approach and design approved by the user in conversation ("yes sounds
right, run with it") after a proposal covering the update modes, the known-issues gate, staging
under the launched filename, the after-restart check with rollback, `/spaper tasks` and
pause/resume. Everything below marked **(my call)** was filled in while writing this doc; the
user reviews those with the finished branches.

## Intent

Two operational chores hurt today. Every SPaper build has to be copied onto every server by hand,
and nothing stops a build that breaks a plugin from going live unnoticed. And when one plugin's
scheduled task goes bad (slow every tick, or failing every run), the only fix is a restart that
kicks every player. Stage 4 makes updating routine and safe, and gives admins a reversible way to
stop one task without a restart.

## Findings that shape it

- SPaper's startup currently runs Paper's update checker, which asks PaperMC's site about
  SPaper's build number and prints "outdated, N builds behind, update at papermc.io". That is
  wrong for SPaper and points admins at vanilla Paper (`PaperVersionFetcher`).
- On Windows a running server's jar cannot be replaced or renamed (tested on a scratch copy of
  build 3: "Device or resource busy" for the launched jar and the cached `versions/` jar). On
  Linux a file can be atomically replaced while the JVM keeps running on the old one.
- Start scripts and hosting panels launch a fixed filename; release filenames carry the build
  number. An update has to land under the name the server was launched with.
- A Paperclip jar does not contain the server: it holds a binary patch against Mojang's server
  jar plus the bundled libraries. The new build's code (and its known-issues list) only exists
  after Paperclip has patched it. `-Dpaperclip.patchonly=true` patches and exits.
- GitHub's release API publishes a `sha256:` digest for every release asset.
- A repeating Bukkit task can be stopped cleanly between runs. A run already in progress cannot
  be killed (Java 21+ removed `Thread.stop`); a stuck main-thread run is a freeze, which Stage 2's
  freeze watchdog already reports.
- Stage 2 times sync tasks per plugin (the `CraftScheduler.mainThreadHeartbeat` hook), not per
  task.

## Goals (one numbered patch each, in this order)

1. **Update check.** SPaper checks its own GitHub releases and tells the admin when a newer build
   for the same Minecraft version is out. It replaces Paper's papermc.io messages at startup and
   in `/version`. Newer Minecraft versions are reported, never installed.
2. **Download mode.** With `mode: download`, a newer build is downloaded, verified, gated on the
   known-issues check, and put in place for the next restart under the launched filename. The
   running build is kept for rollback.
3. **After-restart check and rollback.** After the restart onto a new build, the boot report is
   compared with the previous build's. A plugin that was OK and now fails puts the previous build
   back for the following restart. `/spaper update rollback` does the same by hand.
4. **Task costs.** `/spaper tasks` lists the costliest scheduled plugin tasks.
5. **Pause and resume.** `/spaper tasks pause <id>` / `resume <id>`; incident reports name the
   costliest task with the pause command.

## Non-goals

- Restarting the server. SPaper never decides when players get kicked (option B was declined).
- Switching Minecraft versions. World upgrades are one-way; SPaper only reports a newer
  Minecraft line and summarizes `compatcheck --target` for it.
- Updating plugins.
- Killing a task mid-run, or stopping tasks automatically.
- Paper's region/entity/async schedulers (`Bukkit.getGlobalRegionScheduler()` and friends).
  Only `BukkitScheduler` tasks are timed and pausable. **(my call: nearly every plugin on the two
  test servers uses BukkitScheduler; the Paper schedulers can follow if a real plugin needs it)**

## Anti-goals

- **A build that breaks a plugin going live silently.** Every failure path logs what happened
  and what the admin can do.
- **An update that can't be undone.** The previous build's jar is kept until the next update
  settles.
- **Surprise network use or downloads.** The default is `notify`. `off` makes no network calls.
  Nothing about plugins is ever sent; the only request is GitHub's public release list and the
  chosen jar.
- **Trusting what was downloaded.** A jar is never staged unless its size and SHA-256 match
  GitHub's published digest and it patches into a server whose build number matches the release.
- **Pausing being permanent by accident.** Pause is reversible and never survives a restart.
- **Cost on the tick.** Per-task timing rides the existing Stage 2 hook; target under 1 µs per
  task run, measured with the Stage 2 on/off block method.
- **Coupling to SPaper internals** in the core (same rule as Stages 1 to 3).

## Constraints

- **Decoupled core** in a new package `com.swag617.spaper.ops`: JDK, Bukkit/Paper API, Gson
  (ships with the Bukkit API), Log4j, and the `com.swag617.spaper.compat` core. No
  `net.minecraft.*`, no `SPaperConfig`, no other SPaper classes. SPaper wiring lives in a new host
  class `com.swag617.spaper.SPaperOps`.
- **One feature per numbered patch**: paper-tree patches 0016 to 0020, minecraft-tree patches
  0032 (auto-update config and the startup hook) and 0033 (rollback setting). Each compiles,
  passes tests and boots on its own.
- **Branches:** build and verify on `stage4/ops` (from `main`, 1.21.11), then port to
  `stage4/ops-26.2` (from `26.2-rebase`). Nothing is merged, released or published until the
  user says go.
- **Verification only on copies** of the test servers (C:\spt8, C:\sptE) and on scratch folders.
  No test may publish a GitHub release; end-to-end update tests use a local stand-in for the
  release API.

## Approaches considered

How much happens automatically (asked, user picked A):
- **A. Ready for the next restart (chosen).** Download, check, stage; the admin's restart applies
  it.
- B. Also restart by itself at a quiet time. Declined: SPaper would decide when players are
  kicked, and something must bring the server back.
- C. Notify only. Kept as the default mode, with `/spaper update download` to act on it.

How to gate on the new build's known issues:
- **Patch-only run of the new jar, then read its list (chosen).** The new jar patches itself in
  a scratch folder (seeded with the server's cached Mojang jar, so nothing extra is downloaded),
  which also proves it produces a valid server for this Minecraft version on this machine. The
  list is read from the produced server jar through a stable entry point in an isolated class
  loader. **(my call)**
- Publish the list as a separate release asset. Rejected: a second artifact that can drift from
  the jar it describes, and one more thing to forget at release time.
- Trial-boot the new build with the server's plugins before staging. Rejected for now: a second
  full JVM with 80+ plugins can need several GB, which on a memory-capped host can get the live
  server killed. The after-restart check covers the same failures with no extra memory.

How to apply an update:
- **Linux and macOS: atomic replace at staging time (chosen).** Copy to a temp file in the same
  folder, then an atomic move onto the launched jar. The running JVM keeps the old file open.
- **Windows: a hidden helper started at shutdown (chosen).** It waits for the server process to
  exit, then moves the staged jar onto the launched name and writes the result for the next boot.
  Windows has no other way (the jar is locked while the server runs).
- Ask the admin to edit the start script. Rejected as the main path; kept as the fallback message
  when the launched jar can't be determined.

## The design as decided

### 1. Update check (`mode: notify`, the default)

**Release source.** `GET https://api.github.com/repos/swag617/SPaper/releases?per_page=30` with
`Accept: application/vnd.github+json` and `User-Agent: SPaper/<mc>-<build>`. A release counts
when it is not a draft or prerelease, its tag matches `v<mc>-build.<N>`, and it has an asset
named `spaper-paperclip-<mc>.build.<N>-<anything>.jar` with a `sha256:` digest. **(my call: the
first matching asset is used; every release so far has exactly one)** The system property
`-Dspaper.update.releases-url=<url>` replaces the URL for testing only; it is not in spaper.yml
or the README. **(my call)**

**Choice.** Same Minecraft version as the running server and build number greater than the
running one: the newest such build is "the update". A release with a newer Minecraft version
(numeric compare with `McVersion`) is "a newer Minecraft line"; the newest one is reported.

**Schedule.** First check 60 seconds after startup completes (so the Stage 3 stale jar check has
finished and startup isn't slowed), then every 6 hours, on a daemon thread "SPaper Update".
`/spaper update check` runs one now. HTTP timeouts: 10 s connect, 30 s request. **(my call)**

**Off switches.** `operations.auto-update.mode: off` in spaper.yml, a development run (no build
number), Paper's `update-checker.enabled: false` in paper-global.yml, or
`-Dpaper.disableStartupVersionCheck` all mean no network calls. `/spaper update` says which
one turned it off. **(my call: an admin who turned Paper's checker off expects no update
calls; SPaper's checker replaces Paper's)**

**Messages.** Paper's startup update message is replaced by SPaper's (it no longer contacts
papermc.io). First check of each boot logs one of:
- `SPaper build 3 is the newest for Minecraft 1.21.11.`
- `SPaper build 4 is out for Minecraft 1.21.11 (this server runs build 3). <url>` plus, in notify
  mode, `Run /spaper update download to get it ready for the next restart.`
- For a newer Minecraft line, once per boot: `SPaper for Minecraft 26.2 is also out
  (v26.2-build.3). Moving to a new Minecraft version changes your worlds for good, so SPaper
  never does it for you.` then, after a background `compatcheck --target 26.2` of the installed
  plugins: `compatcheck --target 26.2: 3 likely to break, 6 worth a look. Details: /spaper
  compatcheck --target 26.2`.
- A failed check logs one WARN per boot (`Couldn't check for SPaper updates: <reason>. Trying
  again in 6 hours.`); later failures only show in `/spaper update`.

`/version` shows the same status from the last check instead of Paper's "N versions behind".

**`/spaper update`** prints: running build, mode, last check time and result, the update found
(if any), its state (available / downloaded / held with reason / staged for next restart), the
newer Minecraft line if any, and the commands that apply.

### 2. Download mode (`mode: download`, or `/spaper update download` in any mode but off)

For the update found (skipping builds marked held by a rollback, unless the admin ran
`/spaper update download` explicitly):

1. **Download** to `spaper-data/updates/download/<asset>.part`, then check size and SHA-256
   against the release's digest and rename to `<asset>`. A file already there with the right
   digest is reused, so a held build isn't downloaded again every 6 hours.
2. **Trial patch.** Run `<this JVM's java> -Xmx512m -Dpaperclip.patchonly=true -jar <asset>` in
   `spaper-data/updates/work/`, with the server's `cache/mojang_<mc>.jar` copied in first.
   Must exit 0 within 3 minutes and leave `versions/<mc>/*.jar` whose manifest `Build-Number`
   equals the release's build number. **(my call: 512 MB and 3 minutes, to be confirmed by
   measurement during verification)**
3. **Known-issues gate.** Load `com.swag617.spaper.compat.KnownIssuesExport` from the produced
   server jar in a class loader whose parent is the platform class loader (the compat classes
   use only the JDK), and call `check(Map<String,String> pluginNameToVersion, String mc)`. It
   returns one line per known issue (`id`, plugin, summary). Compare with the running build's own
   answer: an issue id the new build reports that the running build doesn't is a reason to hold.
   Issues both builds report are mentioned but don't hold the update (they are not the update's
   fault). A new build without `KnownIssuesExport` is held ("can't read its known-issues list").
   **(my call on "new issues only")**
4. **Stage** under the launched jar (from `sun.java.command`, as Stage 3 does):
   - Copy the launched jar (the running build) to `spaper-data/updates/previous/<name>` first.
   - Linux/macOS: copy the new jar to `<launch dir>/.<name>.spaper-new`, then
     `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` onto the launched jar.
   - Windows: register a shutdown hook. When the server stops it starts a hidden PowerShell
     (`Start-Process -WindowStyle Hidden`) that waits for this process id to exit (up to 10
     minutes), retries the move 20 times over 10 seconds, and writes
     `spaper-data/updates/apply-result.txt` (`ok` or the error).
   - Launched jar unknown (a `-cp` launch or a wrapper): nothing is moved; the log says exactly
     which file to copy over which.
   - Log: `SPaper build 4 is downloaded, checked, and ready. It starts at the next restart; build
     3 is kept in spaper-data/updates/previous for rollback.`
5. **State** in `spaper-data/updates/state.properties`: staged build and file, the build it
   replaces, launch jar path, the plugins that were OK in this boot's boot report with their
   versions, the apply method, and held builds with reasons.

`work/` is deleted after every run. Only the newest download and one previous jar are kept.

**`/spaper update cancel`** undoes whatever is pending for the next restart: a staged install
(the running build goes back under the launched name) or a pending rollback (the running new
build stays). **(my call: one command covers both, so an admin can always keep what's running)**

### 3. After-restart check and rollback

At startup complete, after the boot report, if a build was staged:
- **Running the staged build:** plugins that were OK before with the same version and now
  FAILED (did not enable) are "new failures". Degraded plugins are reported, not acted on.
  A plugin whose version changed since staging is not counted (not the build's fault).
  **(my call)**
  - None: `SPaper build 4 is running. Every plugin that came up before came up again.`
  - Some, with `operations.auto-update.roll-back-on-new-failures: true` (default): the previous
    jar is staged back the same way, build 4 is marked held with the reason, and one WARN block
    names each plugin and its boot-report reason, says build 3 returns at the next restart, and
    points at `/spaper update cancel` to keep build 4.
  - Some, with the setting false: the same WARN block without the rollback.
- **No boot report to compare** (`diagnostics.boot-report.enabled: false` in either boot): say the
  build is running and that nothing was compared; never roll back. **(my call)**
- **Still running the old build:** say why (Windows `apply-result.txt`, or "the launched jar was
  replaced but the server started from another file"), and keep it staged.

**`/spaper update rollback`** stages the previous jar for the next restart and marks the running
build held ("rolled back by hand").

Held builds are skipped by the automatic pipeline; a newer build is considered normally.

### 4. Task costs

Per-task timing in the same place Stage 2 times sync tasks (`CraftScheduler.mainThreadHeartbeat`)
and in the async wrapper (`ServerSchedulerReportingWrapper`). Grouped by (plugin, task class),
since plugins that schedule a new one-shot task every tick would otherwise create thousands of
entries; each group remembers the ids of its repeating tasks. Per group: time, runs, errors, in
one-minute slices for 15 minutes. Async runs also record the start of a run still in progress.
Class names are shown without the hidden-class suffix (`Foo$$Lambda/0x...` becomes
`lambda in Foo`). **(my call)**

`/spaper tasks [1m|15m]` (default 15m):
```
Scheduled tasks, last 15 minutes. Main thread (these cost tick time):
 #812  ExamplePlugin  ExampleTask         3.21 ms/tick  every tick      0 errors
 #77   OtherPlugin    lambda in Other     0.40 ms/tick  every 20 ticks  120 errors
       ThirdPlugin    one-shot (Refresh)  0.10 ms/tick  1,204 runs      can't be paused
Async (don't cost tick time):
 #90   DbPlugin       SaveTask            12 ms/run     every 6000 ticks  running now for 2h 3m
Paused: #812 ExamplePlugin ExampleTask, since 12:01 by luke
To pause one: /spaper tasks pause <id>
```
Top 10 main-thread groups by ms per tick, top 5 async groups by total time. Timing follows
`data.plugin-cost.enabled` (Stage 2); with it off the list says so. **(my call)**

### 5. Pause and resume

- `/spaper tasks pause <id>`: only repeating tasks (period > 0) that are still scheduled. The
  task stays scheduled and keeps its id, but each run is skipped (sync and async). Plugins that
  check `isCancelled()` see no change. Logged: `Task #812 (ExamplePlugin, ExampleTask) paused by
  luke. It stays scheduled; its runs are skipped until /spaper tasks resume 812 or a restart.`
- One-shot tasks can't be paused (skipping their only run would cancel them); the command says
  so. A run already in progress finishes; the command says so when one is running.
- `/spaper tasks resume <id>` undoes it. Pauses are in memory only and end at restart.
- **Incident reports** get a section "Scheduled tasks (costliest in the last minute)" with up to
  three lines and `/spaper tasks pause <id>` for repeating ones.

### Config (spaper.yml, added on first boot, existing values kept)

```yaml
operations:
  auto-update:
    # off: no update checks. notify: check GitHub and tell you. download: also download,
    # check and stage new builds for the next restart (SPaper never restarts the server).
    mode: notify
    # After a restart onto a new build, put the previous build back if a plugin that worked
    # before fails to enable.
    roll-back-on-new-failures: true
```

## Verification (same bar as earlier stages)

- Unit tests for every core class, including a local HTTP server standing in for GitHub.
- 1.21.11 on scratch servers with a local release stand-in serving real locally built jars
  (builds 901 to 903): notify, download, digest mismatch, gate hold (a build with an extra known
  issue for a probe plugin), Windows apply at shutdown, after-restart OK, automatic rollback (a
  probe plugin that fails to enable on one build number), cancel, rollback by hand.
- Tasks on the 82-plugin copy: `/spaper tasks` output, pausing and resuming a probe plugin's
  repeating sync and async tasks (run counters), per-task overhead by the on/off block method.
- Port to 26.2; Emberfall copy: clean boot, `/spaper update` against the stand-in, `/spaper
  tasks`, no SPaper errors.
- The Linux atomic path is unit-tested only (no Linux machine here); say so in the summary.

## Left to the builder

Class names inside `com.swag617.spaper.ops`, exact log wording beyond the lines above, test
layout, and how the host reads the boot report and plugin list (through the existing
`SPaperDiagnostics` and Bukkit API).
