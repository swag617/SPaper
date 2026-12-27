# Stage 1 Diagnostics Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add exception grouping (live console only), plain-English plugin blame, and a boot report card to SPaper, as three numbered feature patches, on `main` (1.21.11) then `26.2-rebase`.

**Architecture:** A self-contained package `com.swag617.spaper.diagnostics` (paper-server tree) that depends only on the Bukkit/Paper API and Log4j 2. A Log4j `AbstractFilter` is attached at runtime to the `TerminalConsole` and `ServerGuiConsole` appenders (never `File`), so repeats vanish from the console while `latest.log` keeps everything. SPaper-specific wiring (config, known issues, plugin list, startup hooks) lives in one host class outside the package, `com.swag617.spaper.SPaperDiagnostics`.

**Tech Stack:** Java 21 (1.21.11) / Java 25 (26.2), Log4j 2 core, Bukkit/Paper API, JUnit 5 via Paper's suite setup, paperweight-patcher.

**Spec:** `docs/superpowers/specs/2026-12-27-stage1-diagnostics-design.md`

## Global Constraints

- Nothing inside `com.swag617.spaper.diagnostics` imports `net.minecraft.*`, `com.swag617.spaper.SPaperConfig`, `com.swag617.spaper.compat.*` or `org.bukkit.craftbukkit.*`.
- `logs/latest.log` keeps every raw line: the filter is attached to `TerminalConsole` and `ServerGuiConsole` only.
- Fingerprint = exception class + top 5 frames (class, method, line) of the root-most cause + blamed plugin.
- Summary interval default 5 minutes; groups with no new repeats print nothing.
- Config keys exactly: `diagnostics.exception-grouping.enabled` (true), `diagnostics.exception-grouping.summary-interval-minutes` (5), `diagnostics.plugin-blame.enabled` (true), `diagnostics.boot-report.enabled` (true).
- Commands `/spaper errors` (`bukkit.command.spaper.errors`) and `/spaper report` (`bukkit.command.spaper.report`), default op.
- Never name a plugin from weak evidence: unknown means "server".
- One feature per numbered patch, in order grouping, blame, boot report; each patch compiles and boots alone. A feature's `spaper.yml` keys and server hook lines go in a matching small minecraft-tree patch (same pattern as the existing health feature).
- No em dashes in any site copy.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

- Both console appenders receive the same `LogEvent`: the second filter call must return the first call's decision, not count it as a repeat (pinned in Task 2).
- An exception with a cause chain (e.g. `ExceptionInInitializerError` wrapping `IllegalArgumentException`) must fingerprint on the root-most cause (pinned in Task 1).
- Logging from inside the filter runs on Log4j's async thread and can deadlock a full queue: decoration and summary lines must be emitted from the package's own executor, never synchronously from `filter()` (pinned in Task 2).
- Two plugins in one trace (a library plugin called by another): blame the top-most plugin frame, "possibly" when the message names a different plugin (pinned in Task 3).
- A plugin that is disabled after startup because its own `onEnable` called `setEnabled(false)` without throwing still shows as FAILED, with reason "disabled itself during startup" (pinned in Task 4).

---

## File Structure

paper-server tree (`paper-server/src/main/java/com/swag617/spaper/`):
- `diagnostics/PluginRef.java`: immutable view of one installed plugin.
- `diagnostics/DiagnosticsHost.java`: everything SPaper-specific the package needs.
- `diagnostics/ErrorFingerprint.java`: pure fingerprinting.
- `diagnostics/ErrorGroup.java`, `diagnostics/ErrorGroups.java`: thread-safe group registry.
- `diagnostics/DiagnosticsOutput.java`: single daemon executor that emits lines and runs the summary timer.
- `diagnostics/ConsoleGroupingFilter.java`: the Log4j filter.
- `diagnostics/Diagnostics.java`: entry point; installs the filter on the two appenders; owns the parts.
- `diagnostics/PluginBlame.java`, `diagnostics/Blame.java`: pure blame.
- `diagnostics/StartupErrors.java`, `diagnostics/DependencyGuess.java`, `diagnostics/BootReport.java`: boot card.
- `SPaperDiagnostics.java`: the SPaper host (outside the package).
- Modify `command/SPaperCommand.java`: `errors` and `report` subcommands.
- Modify `org/bukkit/craftbukkit/CraftServer.java`: one install line at the top of `loadPlugins()`.

minecraft tree (`spaper-server/src/minecraft/java/`):
- Modify `com/swag617/spaper/SPaperConfig.java`: one private static config method per feature.
- Modify `net/minecraft/server/MinecraftServer.java`: one line after the `Done (...)` log (boot report only).

tests (`paper-server/src/test/java/com/swag617/spaper/`):
- `SPaperTestSuite.java`: `@Suite @SelectPackages("com.swag617.spaper")`, matches the `**/**TestSuite.class` include.
- `diagnostics/*Test.java`.

Run tests with: `./gradlew :spaper-server:test --tests com.swag617.spaper.SPaperTestSuite` (JAVA_HOME = Corretto 25).

---

### Task 1: Core types and fingerprinting

**Files:**
- Create: `diagnostics/PluginRef.java`, `diagnostics/ErrorFingerprint.java`, test `SPaperTestSuite.java`, test `diagnostics/ErrorFingerprintTest.java`

**Interfaces:**
- Produces: `record PluginRef(String name, String version, @Nullable String classLoaderName, @Nullable String mainPackage, boolean enabled)`
- Produces: `ErrorFingerprint.rootCause(Throwable) -> Throwable`; `ErrorFingerprint.of(Throwable t, String plugin, int frames) -> String`; constant `ErrorFingerprint.DEFAULT_FRAMES = 5`

- [ ] **Step 1: Failing tests** in `ErrorFingerprintTest`:
  - `sameThrowSiteSameFingerprint`: two exceptions created by the same helper method, same plugin, give equal `of(...)`.
  - `differentPluginDifferentFingerprint`: same throwable, plugins `"A"` vs `"B"`, not equal.
  - `rootCauseIsUsed`: `new RuntimeException("w", new IllegalStateException("x"))` fingerprint starts with `java.lang.IllegalStateException`, and `rootCause` returns the inner one; a self-referencing cause chain terminates.
  - `onlyTopFramesCount`: two throwables whose top 5 frames match but 6th differs give equal fingerprints (build with `setStackTrace`).
- [ ] **Step 2:** Run the suite; expect compilation failure (classes missing).
- [ ] **Step 3:** Implement. `of` joins `rootCause(t).getClass().getName()`, each of the first `frames` elements as `class#method:line`, and `plugin`, separated by `|`. `rootCause` follows `getCause()` with a seen-set guard.
- [ ] **Step 4:** Run the suite; expect PASS.
- [ ] **Step 5:** Commit inside `paper-server` (work-in-progress commit, squashed into the feature commit in Task 2).

### Task 2: Grouping, filter, host wiring, `/spaper errors` (feature patch 1)

**Files:**
- Create: `diagnostics/ErrorGroup.java`, `ErrorGroups.java`, `DiagnosticsOutput.java`, `ConsoleGroupingFilter.java`, `Diagnostics.java`, `DiagnosticsHost.java`, `SPaperDiagnostics.java`; tests `ErrorGroupsTest.java`, `ConsoleGroupingFilterTest.java`
- Modify: `CraftServer.java` (`loadPlugins()` first line), `SPaperCommand.java`, minecraft-tree `SPaperConfig.java`

**Interfaces:**
- Consumes: `PluginRef`, `ErrorFingerprint`
- Produces:
  - `interface DiagnosticsHost { List<PluginRef> plugins(); Optional<String> knownIssue(String pluginName); boolean groupingEnabled(); int summaryIntervalMinutes(); boolean blameEnabled(); boolean bootReportEnabled(); }`
  - `final class ErrorGroup { int id(); String label(); /* "#E" + id */ String plugin(); String exceptionType(); long firstSeenMillis(); long total(); long takeSinceSummary(); }`
  - `final class ErrorGroups { ErrorGroups(int cap); Occurrence record(String fingerprint, String plugin, String exceptionType, long nowMillis); List<ErrorGroup> all(); record Occurrence(@Nullable ErrorGroup group, boolean first) {} }` with `cap = 500`; past the cap `record` returns `Occurrence(null, true)` (prints in full, untracked).
  - `final class DiagnosticsOutput { DiagnosticsOutput(Consumer<String> sink); void emit(String line); void startSummaries(int minutes, Supplier<List<String>> lines); void shutdown(); }` single daemon thread named `SPaper Diagnostics`.
  - `final class ConsoleGroupingFilter extends AbstractFilter { ConsoleGroupingFilter(DiagnosticsHost host, ErrorGroups groups, DiagnosticsOutput out); Result filter(LogEvent e); List<String> summaryLines(); }`
  - `final class Diagnostics { static Diagnostics install(DiagnosticsHost host); ErrorGroups groups(); @Nullable static Diagnostics current(); }`
  - `final class SPaperDiagnostics implements DiagnosticsHost { static void install(); }` (reads `SPaperConfig`, `CompatKnownIssues`, `Bukkit.getPluginManager()`)

- [ ] **Step 1: Failing tests.**
  - `ErrorGroupsTest.firstThenRepeat`: first `record` of a fingerprint is `first=true`, id 1, label `#E1`; second is `first=false`, same group, `total()==2`, `takeSinceSummary()==1` then `0`.
  - `ErrorGroupsTest.capLeavesNewErrorsUngrouped`: with cap 2, a third distinct fingerprint gives `Occurrence(null, true)`.
  - `ErrorGroupsTest.concurrentRecordsCountExactly`: 8 threads x 10,000 records of one fingerprint, `total()==80000`.
  - `ConsoleGroupingFilterTest` (fake host, `DiagnosticsOutput` with a `List<String>` sink, events built via `Log4jLogEvent.newBuilder()`):
    - `noThrowableIsNeutral`
    - `firstOccurrenceIsNeutralAndTagged`: result `NEUTRAL`; after flushing output, a line contains `#E1` and `first occurrence`.
    - `repeatIsDenied`: a second, distinct event with an equal throwable returns `DENY`.
    - `sameEventSecondAppenderSameDecision`: calling `filter(e)` twice with the identical event instance returns the same result and the group total stays 1.
    - `groupingDisabledIsNeutral`: host `groupingEnabled()==false`, repeats return `NEUTRAL`.
    - `summaryLines`: after 1 first + 3 repeats, `summaryLines()` is one line containing `#E1 repeated 3 times`; calling again gives an empty list.
    - `filterNeverLogsSynchronously`: the sink stays empty until the output executor is flushed.
- [ ] **Step 2:** Run; expect compile failure.
- [ ] **Step 3: Implement.**
  - Filter: `NEUTRAL` when `e.getThrown()==null` or grouping disabled. Otherwise plugin is `e.getLoggerName()` when it equals an installed plugin's name, else `"server"` (Task 3 replaces this with `PluginBlame`). Cache the last event (identity) and its result under a lock so the second appender gets the same answer. On first occurrence emit via `out.emit`: `[SPaper] Error <label> (<plugin>): first occurrence, repeats will be summarized every <n>m. Full traces always go to logs/latest.log.`
  - Summary line format: `[SPaper] <label> repeated <n> times in the last <m>m (<plugin>, <exceptionType simple name>)`, numbers with grouping separators.
  - `Diagnostics.install`: get `(LoggerContext) LogManager.getContext(false)`, look up appenders `TerminalConsole` and `ServerGuiConsole`; for each that is an `AbstractFilterable`, `addFilter(filter)`; never touch `File`. Output sink logs at WARN through `LogManager.getLogger("SPaper")`. Start summaries with the host interval.
  - `SPaperConfig`: new method `diagnosticsExceptionGrouping()` reading only the two `diagnostics.exception-grouping.*` keys into `public static boolean diagnosticsGroupingEnabled` and `public static int diagnosticsSummaryIntervalMinutes` (min 1). Tasks 3 and 4 each add their own method for their own key.
  - `CraftServer.loadPlugins()`: first line `com.swag617.spaper.SPaperDiagnostics.install(); // SPaper - diagnostics`.
  - `SPaperCommand`: `errors` subcommand lists `Diagnostics.current().groups().all()` as `<label> <plugin> <exception simple name> first seen <HH:mm:ss> total <n>`, or "No errors recorded since startup."; add to usage, permissions and tab completion.
- [ ] **Step 4:** Run the suite; expect PASS. Then `./gradlew applyAllPatches` is NOT re-run; build with `./gradlew createMojmapPaperclipJar` and expect BUILD SUCCESSFUL.
- [ ] **Step 5: Throwaway check plugin.** In the scratchpad, compile a tiny plugin (`spaper-diag-probe`) against `spaper-api` that on enable schedules a repeating sync task throwing `IllegalStateException("probe")` every tick. Boot the jar standalone with it; expect: one full trace + one `#E1` tag line on the console, ~6,000 traces for the same error in `latest.log` after 5 minutes, and a summary line `#E1 repeated` at the 5 minute mark; `/spaper errors` (console) lists `#E1`.
- [ ] **Step 6: Make the patch.** Squash Task 1 + 2 work into one paper-server commit `Diagnostics: group repeated exceptions on the live console (/spaper errors)` and one minecraft commit `Diagnostics: exception-grouping config`; run `./gradlew rebuildPaperServerFeaturePatches` and the minecraft feature rebuild task; commit the regenerated patch files in the root repo.

### Task 3: Plain-English plugin blame (feature patch 2)

**Files:**
- Create: `diagnostics/Blame.java`, `diagnostics/PluginBlame.java`, test `PluginBlameTest.java`
- Modify: `ConsoleGroupingFilter.java`, `SPaperConfig.java` (`plugin-blame.enabled`)

**Interfaces:**
- Consumes: `PluginRef`, `DiagnosticsHost.knownIssue`, `DiagnosticsHost.blameEnabled`
- Produces: `record Blame(String plugin, Confidence confidence, @Nullable String context) { enum Confidence { CERTAIN, LIKELY, POSSIBLE, NONE } }` where `plugin` is `"server"` when `NONE`; `PluginBlame.blame(String loggerName, String message, @Nullable Throwable t, List<PluginRef> plugins) -> Blame`; `PluginBlame.describe(Blame b, Optional<String> knownIssue) -> String`

- [ ] **Step 1: Failing tests** in `PluginBlameTest` (plugins list includes `SwagCore 1.0.47` loader `SwagCore-1.0.47.jar`, `ItemsAdder 4.0.16` loader `ItemsAdder_4.0.16.jar`, `SMCConverter`):
  - `loggerNameIsCertain`: logger `"SwagCore"` gives `SwagCore`, `CERTAIN`.
  - `paperMessagesAreCertain`: each of `Could not pass event PlayerJoinEvent to SwagCore v1.0.47`, `Error occurred while enabling ItemsAdder v4.0.16 (Is it up to date?)`, `Task #144 for SMCConverter v0.1.8-dev-03 generated an exception` names that plugin, `CERTAIN`.
  - `jarFrameIsLikely`: server logger, generic message, trace whose top frames are `java.*` then a frame with class loader name `ItemsAdder_4.0.16.jar` gives `ItemsAdder`, `LIKELY`.
  - `topMostPluginFrameWins`: frames SwagCore above ItemsAdder gives `SwagCore`.
  - `disagreementIsPossible`: message names `SMCConverter`, top plugin frame is `ItemsAdder`: gives `SMCConverter` (the message wins), `POSSIBLE`, and a context string containing `ItemsAdder`.
  - `unknownIsServer`: no plugin anywhere gives `server`, `NONE`.
  - `describeWithKnownIssue`: output equals `[SPaper] Looks like ItemsAdder caused this. Known issue: <summary> (run /spaper compatcheck for details)`; `NONE` describes as `[SPaper] No plugin found in this trace; likely a server or vanilla error.`; `POSSIBLE` starts `[SPaper] Possibly caused by`.
- [ ] **Step 2:** Run; expect failure.
- [ ] **Step 3: Implement.** Message regexes: `Could not pass event \S+ to (\S+) v`, `while (?:enabling|disabling) (\S+) v`, `Task #\d+ for (\S+) v`, `Plugin (\S+) v\S+ generated an exception`; accept a captured name only if it matches an installed plugin (case-sensitive name). Frames: first `StackTraceElement` (root-most cause, then outer throwable) whose `getClassLoaderName()` equals a plugin's `classLoaderName`. Context: the method of that frame (`in <SimpleClass>.<method>`). Filter now uses `blame.plugin()` in the fingerprint and emits `describe(...)` after the tag line when `blameEnabled()`.
- [ ] **Step 4:** Run; expect PASS. Build jar; rerun the probe from Task 2: the tag line names `spaper-diag-probe` and a blame line reads `Looks like spaper-diag-probe caused this`.
- [ ] **Step 5:** Commit + rebuild patches as in Task 2 Step 6 (`Diagnostics: plain-English plugin blame for grouped errors`).

### Task 4: Boot report card (feature patch 3)

**Files:**
- Create: `diagnostics/StartupErrors.java`, `DependencyGuess.java`, `BootReport.java`; tests `DependencyGuessTest.java`, `BootReportTest.java`
- Modify: `ConsoleGroupingFilter.java` (feed `StartupErrors` before startup completes), `Diagnostics.java` (`onStartupComplete()`), `SPaperCommand.java` (`report`), `SPaperConfig.java` (`boot-report.enabled`), minecraft-tree `MinecraftServer.java` (one line after the `Done (...)` log: `com.swag617.spaper.SPaperDiagnostics.onStartupComplete(); // SPaper - boot report`)

**Interfaces:**
- Consumes: `Blame`, `PluginBlame`, `PluginRef`, `DiagnosticsHost`
- Produces:
  - `final class StartupErrors { void record(String plugin, String message, @Nullable Throwable t, boolean enableFailure); List<Entry> forPlugin(String plugin); record Entry(String message, @Nullable String throwableSummary, boolean enableFailure) {} }` (thread-safe; ignores `"server"`)
  - `DependencyGuess.failedDependency(String text, List<PluginRef> failed) -> Optional<String>`: converts `/` to `.`, matches a failed plugin whose `mainPackage` shares at least its first 2 package segments with a dotted class name in the text, longest match wins.
  - `record BootReport(List<PluginRef> ok, List<Line> failed, List<Line> degraded) { record Line(PluginRef plugin, String reason) {} static BootReport build(List<PluginRef> plugins, StartupErrors errors, Function<String, Optional<String>> knownIssue); List<String> render(); }`
  - `Diagnostics.onStartupComplete()`, `Diagnostics.lastReport() -> @Nullable BootReport`

- [ ] **Step 1: Failing tests.**
  - `DependencyGuessTest`: `"... because dev/lone/itemsadder/api/Events/FurnitureBreakEvent does not exist."` with failed ItemsAdder (`mainPackage dev.lone.itemsadder`) gives `ItemsAdder`; text naming `com.other.Foo` gives empty; a failed plugin with single-segment package `itemsadder` never matches.
  - `BootReportTest.buildsCard`: plugins SwagCore (enabled, no errors), ItemsAdder (disabled, enable failure NPE), SwagClaims (enabled, error "Failed to register events ... because dev/lone/itemsadder/... does not exist"), Quiet (disabled, no errors) give 1 OK, 2 failed (ItemsAdder reason `NullPointerException during enable. Known issue: <summary>`; Quiet reason `disabled itself during startup`), 1 degraded (SwagClaims reason `depends on ItemsAdder, which failed`).
  - `BootReportTest.render`: first line `[SPaper] Boot report: 1 OK, 2 failed, 1 degraded`; failed lines start `[SPaper]   FAILED   ItemsAdder 4.0.16: `; degraded `[SPaper]   DEGRADED SwagClaims 1.0.0: `; last line `[SPaper] Full traces are in logs/latest.log. /spaper errors lists grouped errors.`; a clean report renders `[SPaper] Boot report: all <n> plugins OK`.
- [ ] **Step 2:** Run; expect failure.
- [ ] **Step 3: Implement.** Until `onStartupComplete()`, the filter records every ERROR-level event (with or without throwable) attributed by `PluginBlame` to a plugin; `enableFailure` when the message matches `Error occurred while enabling`. Degraded reason: `depends on X, which failed` when `DependencyGuess` finds one in any entry's message or throwable summary, else `<n> error(s) during startup, first: <message, truncated to 100 chars>`. `onStartupComplete` builds the report from `host.plugins()` and emits `render()` lines via `DiagnosticsOutput` when `bootReportEnabled()`; it stops startup recording. `/spaper report` prints `lastReport().render()` or "Boot report not available yet."
- [ ] **Step 4:** Run; expect PASS. Build jar; boot standalone with the probe plugin changed to throw in `onEnable`: the card shows `1 failed` naming it and its reason.
- [ ] **Step 5:** Commit + rebuild patches (`Diagnostics: boot report card after startup (/spaper report)`).

### Task 5: Production verification on 1.21.11, then merge

- [ ] **Step 1:** `BUILD_NUMBER` unset; `./gradlew createMojmapPaperclipJar`. Copy `Desktop/Paper Test Server` to a scratch folder (never modify the original), drop in the new jar, clear `versions/`, boot with Java 21+, run `spaper errors`, `spaper report`, `spaper health`, `stop`.
- [ ] **Step 2:** Expected: `Done`, a boot card whose FAILED/DEGRADED entries match the `Error occurred while enabling` / `Failed to register events` lines in that boot's `latest.log` exactly; no exception in the log whose trace contains `com.swag617.spaper.diagnostics`; `latest.log` line count not lower than a baseline boot of `v1.21.11-build.1` on the same copy.
- [ ] **Step 3:** Push the feature branch, fast-forward `main`.

### Task 6: Port to 26.2 and verify on Emberfall

- [ ] **Step 1:** On `26.2-rebase`, re-apply patches; cherry-pick the three paper-tree feature commits and three minecraft-tree commits in order onto the 26.2 nested repos, resolving `CraftServer.loadPlugins()` / `MinecraftServer` `Done` line context if moved; rebuild patches; build `createPaperclipJar`; run the test suite.
- [ ] **Step 2:** Back up Emberfall's jar and `versions/`, deploy, boot with Java 25 through the same scripted console commands. Expected card: 3 FAILED (ItemsAdder, AdvancedChests, InventoryRollbackPlus, each with its known issue), DEGRADED SwagClaims and FleaCraft as `depends on ItemsAdder, which failed`; restore the backed-up jar afterwards if anything regresses.
- [ ] **Step 3:** Push `26.2-rebase`.

### Task 7: Docs and site

- [ ] **Step 1:** README: add a short "Diagnostics" section (what the console shows, the two commands, the four config keys, raw logs stay in `latest.log`).
- [ ] **Step 2:** `spaper.html`: mark Stage 1 done in the roadmap (checkmark, past tense, no em dashes), add a changelog entry "Unreleased (in source)" listing the three features. Push the site.
- [ ] **Step 3:** Report to the user and stop; do not start Stage 2. Offer to cut `build.2` releases.
