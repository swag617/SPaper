# Stage 4 Operations Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a safe SPaper self-update (check, download, verify, known-issues gate, stage for the next restart, after-restart rollback) and per-task cost listing with reversible pause/resume, as five numbered feature patches, on `stage4/ops` (1.21.11) then `stage4/ops-26.2`.

**Architecture:** All logic in a new package `com.swag617.spaper.ops` (paper-server tree), depending only on the JDK, Bukkit/Paper API, Gson, Log4j and `com.swag617.spaper.compat`. One new host class, `com.swag617.spaper.SPaperOps`, reads `SPaperConfig`, owns the "SPaper Update" thread and the task tracker, and exposes static entry points called from `MinecraftServer`, `PaperVersionFetcher`, `CraftScheduler`, `CraftAsyncScheduler`, `ServerSchedulerReportingWrapper`, `SPaperData` and `SPaperCommand`.

**Tech Stack:** Java 21 (1.21.11) / Java 25 (26.2), `java.net.http.HttpClient`, Gson, JUnit 5 via `SPaperTestSuite`, `com.sun.net.httpserver` in tests, paperweight-patcher.

**Spec:** `docs/superpowers/specs/2027-01-02-stage4-operations-design.md`

## Global Constraints

- Nothing in `com.swag617.spaper.ops` imports `net.minecraft.*`, `org.bukkit.craftbukkit.*`, `io.papermc.paper.configuration.*`, `com.swag617.spaper.SPaperConfig` or other `com.swag617.spaper.*` packages except `compat`.
- Release list URL: `https://api.github.com/repos/swag617/SPaper/releases?per_page=30`, headers `Accept: application/vnd.github+json`, `User-Agent: SPaper/<mc>-<build>`. Test-only override: system property `spaper.update.releases-url`.
- Tag `^v(\d+(?:\.\d+){1,2})-build\.(\d+)$`; asset `spaper-paperclip-<mc>.build.<N>-<anything>.jar` with a `sha256:` digest; drafts and prereleases ignored.
- First check 60 s after startup completes, then every 6 h, daemon thread "SPaper Update"; HTTP timeouts 10 s connect, 30 s request.
- Off when: mode `off`, no build number, paper-global `update-checker.enabled: false`, or `-Dpaper.disableStartupVersionCheck`.
- Files: `spaper-data/updates/download/`, `work/`, `previous/`, `state.properties`, `apply-result.txt`. Keep only the newest download and one previous jar; delete `work/` after every run.
- Trial patch: `<this JVM's java> -Xmx512m -Dpaperclip.patchonly=true -jar <asset>` in `work/`, server's `cache/mojang_<mc>.jar` copied in first, exit 0 within 3 minutes, produced jar's manifest `Build-Number` must equal the release build.
- Windows apply: hidden PowerShell started by a shutdown hook, waits up to 10 minutes for this pid, retries the move 20 times over 10 s, writes `ok` or the error to `apply-result.txt`. Linux/macOS: temp `.<name>.spaper-new` in the launch folder, then `ATOMIC_MOVE`.
- Config: `operations.auto-update.mode: notify` (`off`/`notify`/`download`), `operations.auto-update.roll-back-on-new-failures: true`.
- Permissions: `bukkit.command.spaper.update`, `bukkit.command.spaper.tasks` (default OP).
- Task timing follows `data.plugin-cost.enabled`; target under 1 µs per task run.
- Only BukkitScheduler tasks are timed or pausable. Pauses are in memory and end at restart; only repeating tasks can be paused.
- No test publishes a GitHub release; end-to-end tests use a local stand-in. Nothing is merged, released, pushed or put on the site until the user says go.
- One feature per numbered patch; each compiles, passes `SPaperTestSuite` and boots alone.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. No em dashes in user-facing copy.

## Review Focus

- GitHub unreachable, rate-limited (HTTP 403) or returning malformed JSON: one WARN per boot, no exception escapes, retry at the next interval, `/spaper update` shows the error (Task 1: `ReleaseClientTest.non200IsAnError`, `ReleaseListTest.malformedJsonIsAnError`).
- A `.part` file left by a kill or a full disk must never be staged; the next run starts over (Task 2: `DownloaderTest.leftoverPartIsIgnored`).
- Launch jar unknown (dev run, `-cp` launch, wrapper): nothing is moved, the log names the file to copy by hand (Task 2: `JarInstallTest.unknownLaunchJarIsManual`).
- Server folder paths with spaces and apostrophes (`C:\Minecraft Servers\O'Brien`) must survive the Windows helper command (Task 2: `JarInstallTest.windowsHelperCommandQuotesPaths`).
- A paused task that the plugin later cancels must drop out of the paused list, and resuming it must not throw (Task 5: `TaskPausesTest.cancelledTaskDropsFromList`).

---

## File Structure

paper-server tree (`paper-server/src/main/java/`):
- Task 1: create `com/swag617/spaper/ops/{SPaperRelease,ReleaseList,ReleaseClient,UpdateChoice,UpdateMode,UpdatePolicy,UpdateMessages,UpdateStatus}.java`, `com/swag617/spaper/SPaperOps.java`; modify `com/destroystokyo/paper/PaperVersionFetcher.java`, `com/swag617/spaper/command/SPaperCommand.java`.
- Task 2: create `ops/{Sha256,Downloader,TrialPatch,KnownIssuesGate,JarInstall,UpdateState}.java`, `compat/KnownIssuesExport.java`; modify `SPaperOps.java`, `SPaperCommand.java`.
- Task 3: create `ops/AfterRestart.java`; modify `ops/UpdateMessages.java`, `SPaperOps.java`, `SPaperCommand.java`.
- Task 4: create `ops/{TaskKey,TaskWindow,TaskNames,TaskCostTracker,TasksView}.java`; modify `org/bukkit/craftbukkit/scheduler/{CraftTask,CraftScheduler}.java`, `com/destroystokyo/paper/ServerSchedulerReportingWrapper.java`, `SPaperOps.java`, `SPaperCommand.java`.
- Task 5: create `ops/TaskPauses.java`; modify `CraftTask.java`, `CraftScheduler.java`, `CraftAsyncScheduler.java`, `ops/TasksView.java`, `data/DataHost.java`, `data/Data.java`, `SPaperData.java`, `SPaperOps.java`, `SPaperCommand.java`.

minecraft tree (`spaper-server/src/minecraft/java/`):
- Task 1: `com/swag617/spaper/SPaperConfig.java` (`operationsAutoUpdateMode`, plus a `getString(key, default)` helper), `net/minecraft/server/MinecraftServer.java` (`SPaperOps.onStartupComplete()` after the `SPaperCompat` line).
- Task 3: `SPaperConfig.java` (`operationsRollBackOnNewFailures`).

tests (`paper-server/src/test/java/com/swag617/spaper/ops/` and `.../compat/`): one `*Test.java` per class named in the tasks; `SPaperTestSuite` already selects `com.swag617.spaper`.

Commands (JAVA_HOME = Corretto 25): tests `./gradlew :spaper-server:test --tests com.swag617.spaper.SPaperTestSuite`; jar `BUILD_NUMBER=N ./gradlew createMojmapPaperclipJar` (1.21.11) / `createPaperclipJar` (26.2); patches `./gradlew rebuildPaperServerFeaturePatches` and `./gradlew rebuildMinecraftFeaturePatches -x rebuildMinecraftSourcePatches -x rebuildMinecraftResourcePatches`.

Patch step for each task: one paper-server commit titled as the task's paper patch, one minecraft-tree commit (Tasks 1 and 3) titled as its config patch, rebuild both patch sets, commit the regenerated patch files in the root repo with the same title.

---

### Task 1: Update check (paper patch 0016 "Operations: SPaper update check"; minecraft patch 0032 "Operations: auto-update config and startup hook")

**Interfaces:**
- Consumes: `McVersion` (Stage 3), `TargetScanner`, `PluginTarget`, `CompatKnownIssues.matchingTarget`, `CompatScanner.resolveJarFile`.
- Produces: `record SPaperRelease(String tag, McVersion minecraft, int build, String assetName, String assetUrl, long size, String sha256)`; `ReleaseList.parse(String json) -> List<SPaperRelease>` (throws `IOException` on malformed JSON); `ReleaseClient(URI url, HttpClient client, String userAgent)` with `List<SPaperRelease> fetch() throws IOException`; `record UpdateChoice(@Nullable SPaperRelease update, @Nullable SPaperRelease newerLine)` with `static UpdateChoice pick(List<SPaperRelease>, McVersion running, int runningBuild)`; `enum UpdateMode { OFF, NOTIFY, DOWNLOAD }` with `static Optional<UpdateMode> parse(String)`; `UpdatePolicy.offReason(UpdateMode mode, OptionalInt build, boolean paperCheckerEnabled, boolean paperPropertySet) -> Optional<String>`; `UpdateMessages.firstCheck(UpdateChoice, McVersion running, int build, UpdateMode) -> List<String>`, `UpdateMessages.newerLine(SPaperRelease) -> List<String>`, `UpdateMessages.targetSummary(McVersion target, List<PluginTarget>) -> String`, `UpdateMessages.checkFailed(String reason) -> String`; `UpdateStatus` (record of the last check) with `List<String> render()` and `String versionLine()`; host `SPaperOps.onStartupComplete()`, `SPaperOps.statusLines()`, `SPaperOps.checkNow(Consumer<String> reply)`, `SPaperOps.versionLine()`.

- [ ] **Step 1: Write failing tests.** `ReleaseListTest`: `keepsOnlyValidReleases` (fixture JSON shaped like GitHub's with: valid `v1.21.11-build.3` + asset + `sha256:0ed1...`; a draft; a prerelease; tag `nightly`; a release whose asset has no digest; a release whose only asset is `notes.txt` -> exactly one release, build 3, minecraft 1.21.11, sha256 without the `sha256:` prefix); `malformedJsonIsAnError` (`"{oops"` -> `IOException`). `UpdateChoiceTest`: `newestSameLineBuild` (running 1.21.11 build 3; releases 1.21.11 b2, b4, b5, 26.2 b3 -> update b5, newerLine 26.2 b3); `noUpdateWhenNewest` (running b5 -> update null); `olderMinecraftIgnored` (running 26.2, release 1.21.11 b9 -> both null). `ReleaseClientTest` (local `HttpServer`): `fetchesAndSendsUserAgent` (200 with fixture -> parsed, server saw `User-Agent: SPaper/1.21.11-3`); `non200IsAnError` (403 -> `IOException` whose message contains "403"). `UpdatePolicyTest`: off mode -> "operations.auto-update.mode is off"; empty build -> "development run"; Paper checker disabled -> mentions "update-checker.enabled"; property set -> mentions "paper.disableStartupVersionCheck"; notify with build 3 -> empty. `UpdateMessagesTest`: `newest` -> `SPaper build 3 is the newest for Minecraft 1.21.11.`; `updateNotify` -> first line `SPaper build 4 is out for Minecraft 1.21.11 (this server runs build 3). <url>` and second `Run /spaper update download to get it ready for the next restart.`; `newerLine` -> `SPaper for Minecraft 26.2 is also out (v26.2-build.3). Moving to a new Minecraft version changes your worlds for good, so SPaper never does it for you.`; `targetSummary` -> `compatcheck --target 26.2: 3 likely to break, 6 worth a look. Details: /spaper compatcheck --target 26.2`; `checkFailed` -> `Couldn't check for SPaper updates: timed out. Trying again in 6 hours.`
- [ ] **Step 2: Run tests, verify they fail** (missing classes).
- [ ] **Step 3: Implement the core classes** with the signatures above. `pick`: same `McVersion` and build > running, newest build wins; newer line = newest release with `minecraft` greater than running (ties broken by build).
- [ ] **Step 4: Implement the host and wiring.** `SPaperOps.onStartupComplete()` schedules the first check at 60 s and every 6 h on a single daemon thread; first check of the boot logs `UpdateMessages.firstCheck` lines (INFO), and the newer-line lines once per boot followed by a background target scan of all plugins and the `targetSummary` line; failures log `checkFailed` at WARN once per boot. `PaperVersionFetcher.getUpdateStatusStartupMessage()` returns immediately (SPaper prints its own); `getUpdateStatusMessage()` returns `text(SPaperOps.versionLine())`. `/spaper update` prints `statusLines()`, `/spaper update check` runs `checkNow` off the main thread and replies via `server.execute`. Add `update` to usage, permission list and tab completion (`check`; later tasks add `download`, `cancel`, `rollback`). `mode: download` behaves as notify until Task 2. minecraft tree: `operationsAutoUpdateMode = getString("operations.auto-update.mode", "notify")` with the config comment from the spec, unknown value -> warn and notify; hook line after the `SPaperCompat` line.
- [ ] **Step 5: Run the suite.** Expected: all green.
- [ ] **Step 6: Commit and rebuild patches** per the patch step.

### Task 2: Download mode (paper patch 0017 "Operations: download, verify and stage updates")

**Interfaces:**
- Consumes: Task 1's `SPaperRelease`, `UpdateChoice`, `UpdateMode`, `SPaperOps` check loop; Stage 3 `StaleJarCheck.launchJarFrom`.
- Produces: `Sha256.of(Path) -> String` (lowercase hex); `Downloader.download(HttpClient, SPaperRelease, Path dir) -> Path` (throws `IOException`); `TrialPatch.command(Path java, Path jar) -> List<String>`, `TrialPatch.readBuildNumber(Path serverJar) -> OptionalInt`, `TrialPatch.run(Path java, Path jar, Path workDir, Path mojangCache, String mc, Duration timeout) -> TrialPatch.Result` with `record Result(boolean ok, @Nullable Path serverJar, OptionalInt buildNumber, String detail)`; `KnownIssuesExport.check(Map<String,String> plugins, String minecraftVersion) -> List<String>` (lines `id\tplugin\tsummary`); `KnownIssuesGate.evaluate(Path newServerJar, Map<String,String> plugins, String mc, List<String> currentLines) -> KnownIssuesGate.Result` with `record Result(boolean hold, List<String> newIssues, List<String> existingIssues, String detail)`; `JarInstall.Method { NOW, AT_SHUTDOWN, MANUAL }`, `JarInstall.plan(Optional<Path> launchJar, boolean windows) -> Method`, `JarInstall.installNow(Path source, Path launchJar) throws IOException`, `JarInstall.windowsHelperCommand(long pid, Path source, Path launchJar, Path resultFile) -> List<String>`; `UpdateState` with fields `stagedBuild` (0 = none), `stagedFile`, `fromBuild`, `launchJar`, `previousFile`, `method`, `okPlugins` (name -> version), `held` (build -> reason), `rollbackTo` (0 = none), `static UpdateState load(Path)`, `void save(Path)`; host `SPaperOps.download(boolean explicit, Consumer<String> reply)`, `SPaperOps.cancel(Consumer<String> reply)`.

- [ ] **Step 1: Write failing tests.** `DownloaderTest` (local `HttpServer` serving fixed bytes): `rightDigestIsSaved` (file `<asset>` exists, no `.part`); `wrongDigestIsRejected` (`IOException` containing "checksum", no `<asset>`, no `.part`); `sizeMismatchIsRejected`; `existingFileIsReused` (second call makes zero requests); `leftoverPartIsIgnored` (pre-existing `<asset>.part` with garbage -> replaced, final digest correct). `TrialPatchTest`: `commandLine` equals `[java, "-Xmx512m", "-Dpaperclip.patchonly=true", "-jar", jar]`; `readsBuildNumber` (jar with manifest `Build-Number: 901` -> 901; no attribute -> empty). `KnownIssuesExportTest`: ItemsAdder 4.0.16 on 26.2 -> contains a line starting `itemsadder-fastnbt-26-2\tItemsAdder\t`; on 1.21.11 -> only `itemsadder-fastnbt-version-sniff`; version `"nonsense"` -> empty. `KnownIssuesGateTest` (jar built from the test classpath's compiled `com/swag617/spaper/compat/*.class`): `sameListDoesNotHold`; `newIssueHolds` (currentLines missing one id -> hold, newIssues names it); `existingIssueDoesNotHold`; `jarWithoutExportHolds` (empty jar -> hold, detail contains "can't read its known-issues list"). `JarInstallTest`: `installNowReplaces` (launch "old", source "new" -> launch reads "new", no `.spaper-new` left, source untouched); `unknownLaunchJarIsManual` (`plan(Optional.empty(), false)` -> MANUAL; `plan(jar, true)` -> AT_SHUTDOWN; `plan(jar, false)` -> NOW); `windowsHelperCommandQuotesPaths` (paths `C:\Minecraft Servers\O'Brien\spaper.jar` appear with `'` doubled inside single quotes; command starts `powershell`, contains `-WindowStyle Hidden` and the pid). `UpdateStateTest`: `roundTrip` of every field; `missingFileIsEmpty`; `corruptFileIsEmpty`.
- [ ] **Step 2: Run tests, verify they fail.**
- [ ] **Step 3: Implement the core classes.** `KnownIssuesGate` loads the jar with `new URLClassLoader(new URL[]{jarUrl}, ClassLoader.getPlatformClassLoader())`, calls `check` reflectively, compares by id (first tab field), closes the loader.
- [ ] **Step 4: Implement the pipeline in the host** (on the update thread): skip when mode is not download and not explicit, when the chosen build is already staged, or when it is held and not explicit; `Downloader` -> `TrialPatch.run` (java from `ProcessHandle.current().info().command()`) -> `KnownIssuesGate` against the running build's own `KnownIssuesExport.check` -> copy the launched jar to `previous/` -> install per `JarInstall.plan` (AT_SHUTDOWN registers one shutdown hook that starts the helper) -> save state with this boot's OK plugins from `Diagnostics.current().lastReport()` -> log the spec's "downloaded, checked, and ready" line (MANUAL: "copy X over Y"). Holds log the reason and the plugins involved. Old downloads and `work/` cleaned. `/spaper update download` runs it explicitly; `/spaper update cancel` installs the running build's jar (the `previous/` copy when the staged build is not running, the download when it is) per `JarInstall.plan` and clears `stagedBuild`/`rollbackTo`.
- [ ] **Step 5: Run the suite.** Expected: all green.
- [ ] **Step 6: Commit and rebuild patches.**

### Task 3: After-restart check and rollback (paper patch 0018 "Operations: after-restart check and rollback"; minecraft patch 0033 "Operations: roll back on new failures config")

**Interfaces:**
- Consumes: Task 2's `UpdateState`, `JarInstall`, host pipeline; `BootReport` (`ok()`, `failed()` with `Line(PluginRef plugin, String reason)`).
- Produces: `AfterRestart.evaluate(UpdateState, int runningBuild, @Nullable Map<String,String> okNow, @Nullable Map<String,String> failedNow, Map<String,String> versionsNow) -> AfterRestart.Outcome` with `record Outcome(Kind kind, List<String> newFailures, String detail)` and `enum Kind { NOTHING_STAGED, APPLIED_OK, APPLIED_NEW_FAILURES, NOT_COMPARED, NOT_APPLIED }` (`okNow`/`failedNow` null = no boot report; `failedNow` maps name -> boot-report reason; `newFailures` entries `"Name: reason"`); `UpdateMessages.afterRestart(Outcome, int from, int to, boolean rolledBack) -> List<String>`; host `SPaperOps.rollback(Consumer<String> reply)`.

- [ ] **Step 1: Write failing tests.** `AfterRestartTest`: `appliedOk`; `newFailureCounted` (ok before `Foo 1.0`, failed now `Foo 1.0` -> APPLIED_NEW_FAILURES, `["Foo: NullPointerException during enable"]`); `versionChangedNotCounted` (`Foo 1.0` -> `1.1` failed -> APPLIED_OK); `degradedNotCounted`; `notApplied` (running 3, staged 4 -> NOT_APPLIED); `noBootReportNotCompared`; `nothingStaged`. `UpdateMessagesTest.afterRestartLines`: APPLIED_OK -> `SPaper build 4 is running. Every plugin that came up before came up again.`; new failures with rollback -> a block naming each plugin, containing `Build 3 returns at the next restart` and `/spaper update cancel`.
- [ ] **Step 2: Run tests, verify they fail.**
- [ ] **Step 3: Implement** `AfterRestart` and the messages.
- [ ] **Step 4: Wire the host.** In `onStartupComplete` (before scheduling checks): load state, read `apply-result.txt` if present, evaluate, log; APPLIED_NEW_FAILURES with `operationsRollBackOnNewFailures` installs `previousFile` per `JarInstall.plan`, marks the build held with the first failure as reason, sets `rollbackTo`; APPLIED_OK / NOT_COMPARED clear `stagedBuild`. `/spaper update rollback` installs `previousFile` and holds the running build ("rolled back by hand"); refuses when no previous jar or it is the running build. minecraft tree: `operationsRollBackOnNewFailures = getBoolean("operations.auto-update.roll-back-on-new-failures", true)` with the spec comment.
- [ ] **Step 5: Run the suite.** Expected: all green.
- [ ] **Step 6: Commit and rebuild patches.**

### Task 4: Task costs (paper patch 0019 "Operations: per-task cost and /spaper tasks")

**Interfaces:**
- Produces: `record TaskKey(String plugin, String taskClass)`; `enum TaskWindow { ONE_MINUTE, FIFTEEN_MINUTES }` with `label()`, `minutes()`, `static Optional<TaskWindow> parse(String)`; `TaskNames.display(String className) -> String`; `TaskCostTracker` with `sync(TaskKey, int id, long period, long nanos, boolean failed)` (main thread only), `async(TaskKey, int id, long period, long nanos, boolean failed)` and `asyncStart(int id, TaskKey, long nowNanos)` / `asyncEnd(int id)` (any thread), `onTick()` (main thread; rolls a minute slice every 1200 ticks), `topSync(TaskWindow, int n) -> List<SyncLine>` (main thread), `topAsync(TaskWindow, int n, long nowNanos) -> List<AsyncLine>`, `lastMinuteTop(int n) -> List<SyncLine>` (any thread, snapshot published at each roll); `record SyncLine(TaskKey key, List<Integer> repeatingIds, long period, double msPerTick, long runs, long errors)`; `record AsyncLine(TaskKey key, List<Integer> repeatingIds, long period, double msPerRun, long runs, long errors, long runningForNanos)`; `TasksView.render(TaskWindow, List<SyncLine>, List<AsyncLine>, List<String> pausedLines, boolean costsOn) -> List<String>`; `CraftTask.spaperTaskClass()`, `CraftTask.spaperPeriod()`.

- [ ] **Step 1: Write failing tests.** `TaskNamesTest`: `a.b.Foo$$Lambda/0x000001f2a` -> `lambda in Foo`; `a.b.Foo$$Lambda$12/0x1` -> `lambda in Foo`; `a.b.Foo$1` -> `Foo$1`; `a.b.Foo` -> `Foo`. `TaskCostTrackerTest`: `msPerTickOverWindow` (20 ticks, 10 runs of 2 ms -> 1.0); `groupsByPluginAndClass` (ids 5 and 6, same key, period 20 -> one line, ids [5, 6]); `oneShotHasNoIds`; `errorsCounted`; `fifteenMinuteWindowDropsOldSlices` (16 rolled minutes, the first minute's cost gone); `asyncRunningFor` (start at 0, now 2 h -> runningForNanos 2 h; after `asyncEnd` -> 0); `topSortedByCost`; `lastMinuteTopPublishedOnRoll`. `TasksViewTest`: period 1 -> `every tick`, period 20 -> `every 20 ticks`, one-shot -> `N runs` and `can't be paused`; costs off -> `Task timing is off (data.plugin-cost.enabled in spaper.yml).`; header `Scheduled tasks, last 15 minutes. Main thread (these cost tick time):`; last line `To pause one: /spaper tasks pause <id>`; async line contains `running now for 2h 3m`.
- [ ] **Step 2: Run tests, verify they fail.**
- [ ] **Step 3: Implement the core classes.** Per-key accumulators with minute slices (ring of 15 plus the current), async side guarded by its own lock.
- [ ] **Step 4: Wire hooks.** `CraftTask`: public accessors for task class and period. `CraftScheduler.mainThreadHeartbeat` (sync scheduler only): `SPaperOps.onSchedulerTick()` at the start; around the existing sync `task.run()`, time it and call `SPaperOps.taskRan(task, nanos, threw)` when `SPaperConfig.dataPluginCostEnabled`. `ServerSchedulerReportingWrapper.run`: `SPaperOps.asyncStarted(task)` / `SPaperOps.asyncEnded(task, nanos, threw)` in a `finally`. `/spaper tasks [1m|15m]` (default 15m), top 10 sync and top 5 async, permission and tab completion.
- [ ] **Step 5: Run the suite.** Expected: all green.
- [ ] **Step 6: Commit and rebuild patches.**

### Task 5: Pause and resume (paper patch 0020 "Operations: pause and resume scheduled tasks")

**Interfaces:**
- Consumes: Task 4's tracker, `TaskKey`, `TasksView`, `CraftTask` accessors.
- Produces: `TaskPauses` with `static Optional<String> refusal(int id, boolean found, long period, boolean alreadyPaused)`, `void pause(int id, TaskKey key, String by, long nowMillis)`, `Optional<Paused> resume(int id)`, `List<Paused> list()`, `void retainOnly(Set<Integer> liveIds)`, `record Paused(int id, TaskKey key, String by, long sinceMillis)`; `TaskPauses.pausedMessage(Paused) -> String`; `TasksView.incidentLines(List<SyncLine>) -> List<String>`; `CraftTask.spaperPaused` (volatile boolean); `DataHost.incidentTaskLines()` default `List.of()`.

- [ ] **Step 1: Write failing tests.** `TaskPausesTest`: `pauseThenResume`; refusals: not found -> `No scheduled task #42.`, period 0 or -1 -> `Task #42 runs only once; pausing it would cancel it, so it can't be paused.`, already -> `Task #42 is already paused.`; `pausedMessageText` -> `Task #812 (ExamplePlugin, ExampleTask) paused by luke. It stays scheduled; its runs are skipped until /spaper tasks resume 812 or a restart.`; `cancelledTaskDropsFromList` (`retainOnly(Set.of())` empties the list, `resume` then returns empty without throwing). `TasksViewTest.incidentLinesIncludePauseCommand` (repeating line ends with `/spaper tasks pause 812`; one-shot line has no pause command; at most 3 lines).
- [ ] **Step 2: Run tests, verify they fail.**
- [ ] **Step 3: Implement** `TaskPauses` and `incidentLines`.
- [ ] **Step 4: Wire hooks.** `CraftScheduler.mainThreadHeartbeat`: a paused sync task skips `run()` but is rescheduled as normal. `CraftAsyncScheduler.executeTask`: a paused task returns `true` without executing (keeps its schedule). `/spaper tasks pause <id>` / `resume <id>`: find the `CraftTask` in `Bukkit.getScheduler().getPendingTasks()`, apply `refusal`, set `spaperPaused`, log `pausedMessage` at INFO, say so when the task is currently running (`Bukkit.getScheduler().isCurrentlyRunning(id)`). `/spaper tasks` prunes with `retainOnly(live ids)` and lists paused tasks. `DataHost.incidentTaskLines()` implemented by `SPaperData` via `SPaperOps`; `Data` adds the section `Scheduled tasks (costliest in the last minute)` to lag, freeze and crash reports when non-empty.
- [ ] **Step 5: Run the suite.** Expected: all green.
- [ ] **Step 6: Commit and rebuild patches.**

### Task 6: 1.21.11 verification (no new patch)

- [ ] Build jars 901 (plain), 902 (with an uncommitted extra known issue for plugin `UpdateProbe` on all versions, reverted after the build) and 903 (plain). Scratch probe plugins: `UpdateProbe` (throws in `onEnable` when `Bukkit.getServer().getVersion()` contains `-903-`), `TaskProbe` (repeating sync task every tick burning about 1 ms, repeating async task every 20 ticks, a one-shot each tick, 200 trivial repeating tasks behind a flag, run counters via `/taskprobe`). Local release stand-in: a Python `http.server` serving a releases JSON (real sha256 digests, URLs to 127.0.0.1) and the jars, selected per scenario.
- [ ] Scenarios on scratch servers launched with `-Dspaper.update.releases-url`, each with its log excerpt in the ledger: notify (startup line, `/version`, `/spaper update`); stand-in down (one WARN); wrong digest (nothing staged); download of 901 -> 902 held by the gate with UpdateProbe named; 901 -> 903 staged, stop, helper applies on Windows, restart runs 903, UpdateProbe fails, automatic rollback staged, restart runs 901; `/spaper update cancel` and `/spaper update rollback`; a newer-line release (26.2) with the target summary. Record the trial patch's time and peak memory; adjust the 512 MB / 3 minute limits with a ruling if needed.
- [ ] Tasks on a copy-of-the-copy of C:\spt8 with build 901: `/spaper tasks`, pause/resume TaskProbe's sync and async tasks (counters stop and restart), a one-shot refusal, an incident report with the task section. Overhead: 200 trivial repeating tasks, task timing on/off in 20 s blocks for 12 rounds (Stage 2 method); target under 1 µs per run.
- [ ] Full suite green; ledger results.

### Task 7: 26.2 port and verification

- [ ] `stage4/ops-26.2` from `26.2-rebase`; cherry-pick the patch commits, resolve, apply, suite green, build 26.2 jars, clean Java 25 boot.
- [ ] Emberfall copy (C:\sptE) with the 26.2 jar: boot report unchanged from build 3 (78 OK / 3 failed), `/spaper update` against the stand-in, `/spaper tasks`, no SPaper exceptions.

### Task 8: README and wrap-up

- [ ] README (both branches): "## Operations" section (modes, what is sent, where files go, rollback, tasks and pause, measured costs, the Linux path being unit-tested only) and a Status line for Stage 4; no em dashes.
- [ ] Final review, rulings and deferred minors collected for the summary; stop for the user's go-ahead.
