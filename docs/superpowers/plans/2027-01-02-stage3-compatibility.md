# Stage 3 Compatibility Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add `compatcheck --target <version>`, stale server jar detection and opt-in per-plugin version shims to SPaper, as three numbered feature patches, on `stage3/compat` (1.21.11) then `stage3/compat-26.2`.

**Architecture:** All logic in the existing package `com.swag617.spaper.compat` (paper-server tree), depending only on the Bukkit/Paper API, ASM, Log4j and the JDK. One new host class outside it, `com.swag617.spaper.SPaperCompat`, reads `SPaperConfig`, supplies the plugin-class resolver and build facts, and exposes static entry points called from `CraftServer`, `ServerBuildInfoImpl`, `MinecraftServer` and `SPaperCommand`.

**Tech Stack:** Java 21 (1.21.11) / Java 25 (26.2), ASM 9, Bukkit/Paper API, JUnit 5 via `SPaperTestSuite`, paperweight-patcher.

**Spec:** `docs/superpowers/specs/2027-01-02-stage3-compatibility-design.md`

## Global Constraints

- Nothing in `com.swag617.spaper.compat` imports `net.minecraft.*`, `org.bukkit.craftbukkit.*`, `com.swag617.spaper.SPaperConfig` or other `com.swag617.spaper.*` packages. `io.papermc.paper.plugin.provider.classloader.*` is used only by the host.
- `--target` is offline: no network calls of any kind.
- Known issues (identical on both branches): `itemsadder-fastnbt-version-sniff` (ItemsAdder, all versions), `itemsadder-fastnbt-26-2` (ItemsAdder, 26.2+, brokenUpTo 4.0.16, no shim), `advancedchests-xseries-version-regex` (AdvancedChests, 26.1+, brokenUpTo 45.2), `inventoryrollbackplus-mcversion-table` (InventoryRollbackPlus, 26.2+, brokenUpTo 1.8.3). Shim hints only after Task 5 verifies them.
- Shim rewrites for shim `V`, real `M`: minecraft version and `ServerBuildInfo.minecraftVersionId()/minecraftVersionName()` = `V`; bukkit version = `V-R0.1-SNAPSHOT`; full version = real with `(MC: M)` -> `(MC: V)` and leading `M-` -> `V-`.
- Config: `compatibility.stale-jar-check: true`, `compatibility.version-shims: {}`.
- With no shims configured the getters add one volatile read; no per-tick work anywhere in Stage 3.
- Nothing is merged to `main`/`26.2-rebase`, released, pushed or put on the site (user decision).
- One feature per numbered patch; each compiles, passes `SPaperTestSuite` and boots alone.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. No em dashes in user-facing copy.

## Review Focus

- `--target` with a snapshot, empty or garbage version must print usage and examples, not scan or throw (Task 1: `McVersionTest.rejectsNonRelease`, `SPaperCommand` path covered in Task 4 live check).
- A corrupt jar or a class ASM can't read must not abort the scan; the plugin shows "couldn't read" and others continue (Task 1: `TargetScannerTest.corruptClassIsSkipped`).
- An unquoted YAML shim like `Foo: 1.20` arrives as the double 1.2; it must be accepted with a "quote the version" warning, and blank or non-scalar values dropped with a warning (Task 3: `VersionShimsTest.parseWarnsOnNumbersAndDropsBlanks`).
- The stale check in a dev run (server classes from a directory), with no `sun.java.command`, or launched via `-cp` with a main class must report nothing and throw nothing (Task 2: `StaleJarCheckTest.devRunAndNoLaunchJarAreSilent`).
- A version getter called by server code, or reached through a plugin calling `dispatchCommand("version")`, must return real values; only the immediate caller decides (Task 3: `VersionShimsTest.onlyImmediateCallerDecides`).

---

## File Structure

paper-server tree (`paper-server/src/main/java/com/swag617/spaper/`):
- Task 1: create `compat/McVersion.java`, `compat/McVersionRange.java`, `compat/PluginVersions.java`, `compat/TargetScanner.java`, `compat/TargetFinding.java`, `compat/TargetReport.java`; modify `compat/CompatKnownIssue.java`, `compat/CompatKnownIssues.java`, `command/SPaperCommand.java`, `SPaperDiagnostics.java` (known issue filtered by running version).
- Task 2: create `compat/StaleJarCheck.java`, `SPaperCompat.java`; modify `command/SPaperCommand.java`.
- Task 3: create `compat/VersionShims.java`; modify `SPaperCompat.java`, `command/SPaperCommand.java`, `org/bukkit/craftbukkit/CraftServer.java` (three getters, install line after `SPaperData.install()`), `io/papermc/paper/ServerBuildInfoImpl.java` (explicit accessors).

minecraft tree (`spaper-server/src/minecraft/java/`):
- Task 2: `com/swag617/spaper/SPaperConfig.java` (`compatStaleJarCheck`), `net/minecraft/server/MinecraftServer.java` (`SPaperCompat.onStartupComplete()` after the `SPaperData` line).
- Task 3: `com/swag617/spaper/SPaperConfig.java` (`compatVersionShims`, a `Map<String, Object>` read from the section).

tests (`paper-server/src/test/java/com/swag617/spaper/compat/`): one `*Test.java` per class named in the tasks; `SPaperTestSuite` already selects the package.

Commands (JAVA_HOME = Corretto 25): tests `./gradlew :spaper-server:test --tests com.swag617.spaper.SPaperTestSuite`; jar `./gradlew createMojmapPaperclipJar` (1.21.11) / `createPaperclipJar` (26.2); patches `./gradlew rebuildPaperServerFeaturePatches` and `./gradlew rebuildMinecraftFeaturePatches -x rebuildMinecraftSourcePatches -x rebuildMinecraftResourcePatches`.

Patch step for each task: one paper-server commit titled as the task's paper patch, one minecraft-tree commit (Tasks 2 and 3) titled as its config patch, rebuild both patch sets, commit the regenerated patch files in the root repo with the same title. Ruling vs spec: Task 1 needs no config, so the minecraft patches are 0030 (Task 2) and 0031 (Task 3).

---

### Task 1: Version-aware known issues and `compatcheck --target` (paper patch 0013 "Compatibility: version-aware known issues and compatcheck --target")

**Interfaces:**
- Produces: `record McVersion(List<Integer> parts) implements Comparable<McVersion>` with `static Optional<McVersion> parse(String)`, `int major()`, `String toString()` (joined by dots); `record McVersionRange(@Nullable McVersion from, @Nullable McVersion until)` with `static McVersionRange all()`, `static McVersionRange from(String)`, `boolean contains(McVersion)`, `String describe()` ("all versions", "26.2 and newer"); `final class PluginVersions { static int compare(String a, String b) }`; `CompatKnownIssue(String id, String pluginNameContains, String summary, String detail, String fix, McVersionRange affects, @Nullable String brokenUpTo, @Nullable String shim)` with `boolean matches(String pluginName)`, `boolean appliesTo(McVersion)`, `boolean newerThanBroken(String installedVersion)`; `CompatKnownIssues.matching(String pluginName, McVersion version) -> List<CompatKnownIssue>`; `record TargetFinding(Kind kind, @Nullable String className, String message)` with `enum Kind { API_VERSION, VERSION_LIST, ONE_X_PATTERN }`; `record TargetScan(@Nullable McVersion apiVersion, boolean readsServerVersion, List<VersionList> versionLists, List<String> oneXPatternClasses, @Nullable String error)` nested `record VersionList(String className, McVersion newest, int size)`; `TargetScanner.scanJar(File) -> TargetScan`, `TargetScanner.evaluate(TargetScan, McVersion running, McVersion target) -> List<TargetFinding>`; `record PluginTarget(String name, String version, List<CompatKnownIssue> issues, List<TargetFinding> findings, @Nullable String error)`; `TargetReport.render(McVersion target, McVersion running, List<PluginTarget>, Map<String, String> activeShims, @Nullable String serverJarLine) -> List<String>`.

- [ ] **Step 1: Write failing tests** `McVersionTest` (`parsesAndCompares`: 1.21.11 > 1.21.4, 26.2 > 1.21.11, 26.1.2 < 26.2, 1.21 equals 1.21.0 by compareTo; `rejectsNonRelease`: "26.3-snapshot-1", "abc", "", "1." all empty), `McVersionRangeTest` (`from("26.2")` contains 26.2 and 26.3, not 26.1.2; `all()` contains 1.8), `PluginVersionsTest` (45.2 < 46.0; 4.0.16 < 4.0.17; "v1.8.3" == "1.8.3"; "4.0.16-beta" == "4.0.16"; "1.10" > "1.9"), `CompatKnownIssuesTest` (IRP applies to 26.2 not 26.1.2 or 1.21.11; AdvancedChests applies to 26.1.2 and 26.2 not 1.21.11; version-sniff applies to 1.21.11; matching is case-insensitive; `newerThanBroken("46.0")` true for AdvancedChests), `TargetScannerTest` using ASM `ClassWriter` to build jars in a temp dir: `enumTableEndingBeforeTargetIsFlagged` (enum constants `V1_21_4`, `V1_21_11`, `V26_1_2` plus a call to `getBukkitVersion` elsewhere in the jar, running 1.21.11, target 26.2 -> one VERSION_LIST naming 26.1.2), `literalTableIsFlagged` (ldc "1.21.9", "1.21.10", "1.21.11" -> flagged for 26.2), `tableContainingTargetIsQuiet` (target 26.1.2 -> none), `tableOlderThanRunningIsSkipped` (ends 1.21.4, running 1.21.11 -> none), `twoVersionsIsNotATable`, `noVersionReadIsQuiet`, `oneXRegexFlaggedForMajor26` (ldc `"MC: \\d\\.(\\d+)"` -> ONE_X_PATTERN for 26.2, none for target 1.21.11), `apiVersionNewerThanTarget` (plugin.yml `api-version: '1.21'`, target 1.20.6 -> API_VERSION; target 26.2 -> none), `corruptClassIsSkipped` (a garbage `.class` entry plus a valid flagged class -> the valid finding still appears, no exception); `TargetReportTest` (`groupsLikelyAndWorthALook` counts and section headers; `knownIssueNewerThanBrokenWording` contains "confirmed broken up to 45.2; you have 46.0"; `shimHintLinePrinted` when `shim` non-null; `nothingFoundCount` line "N plugins: nothing found for 26.2."; `activeShimsListed`).
- [ ] **Step 2: Run tests, verify they fail** (compile errors for missing classes).
- [ ] **Step 3: Implement** the Produces list. Version-name extraction: literals matching `^(1\.\d{1,2}(\.\d{1,2})?|2\d\.\d{1,2}(\.\d{1,2})?)$` or `^v?(1|2\d)_\d{1,2}(_\d{1,2})?$`, enum field names (ACC_ENUM) matching `^[Vv]?(1|2\d)_\d{1,2}(_\d{1,2})?$`; `_R\d` forms ignored. Version readers: method names `getBukkitVersion`, `getMinecraftVersion`, `minecraftVersionId`, and `getVersion` when owner is `org/bukkit/Bukkit` or `org/bukkit/Server`. One-x pattern: literal containing `MC: \d\.` or `MC: 1\.` (regex text), or starting with `1\.` and containing `\d`. `CompatKnownIssues` holds the four entries from Global Constraints, with the existing detail text (26.2 entries copied from the 26.2 branch) and a one-line `fix` each. `SPaperCommand`: `compatcheck [--target <version>]`; invalid version prints "Usage: /spaper compatcheck [--target <version>], e.g. --target 26.2 (release versions only)"; target mode scans on the existing background thread and renders `TargetReport`; plain mode passes the running version to `CompatKnownIssues.matching`. Tab completion: `--target`, then `1.21.11`, `26.1.2`, `26.2`. `SPaperDiagnostics.knownIssue` uses the running version.
- [ ] **Step 4: Run tests, verify pass.** Expected: suite green.
- [ ] **Step 5: Patch and commit** (paper patch 0013; root commit same title).

### Task 2: Stale server jar detection (paper patch 0014 "Compatibility: stale server jar detection"; minecraft patch 0030 "Compatibility: stale jar check config and startup hook")

**Interfaces:**
- Consumes: nothing from Task 1 besides the command.
- Produces: `record StaleJarFacts(@Nullable Path launchJar, @Nullable Path runningJar, OptionalInt runningBuild, @Nullable String runningCommit, String mcVersion, Path serverDir)`; `record StaleJarResult(boolean checked, boolean ok, String statusLine, List<String> warnings)`; `StaleJarCheck.check(StaleJarFacts) -> StaleJarResult`; helpers `static @Nullable String listedServerHash(Path jar, String mc)` (reads `META-INF/versions.list`, tab-separated `hash  id  path`), `static String sha256(Path)`, `static OptionalInt buildFromName(String fileName, String mc)` (regex `^spaper-(?:paperclip|bundler)-` + quoted mc + `\.build\.(\d+)\b`), `static @Nullable Path launchJarFrom(@Nullable String sunJavaCommand, Path workDir)`; host `SPaperCompat.onStartupComplete()` and `static @Nullable String serverJarLine()`.

- [ ] **Step 1: Write failing tests** `StaleJarCheckTest` with temp dirs and zip-built fake jars: `cleanLaunchIsOk` (launch Paperclip listing the running jar's hash -> ok, status "build 2 (abc1234) is running, the jar you launched"); `hashMismatchWarns` (rule 1 text names both builds/paths and "delete versions/<mc>/ and restart"); `nameBuildMismatchWarns` (launch `spaper-paperclip-1.21.11.build.3-stable-mojmap.jar`, running build 2); `cachedJarLaunchedDirectly` (launch == running, under `versions/` -> rule 2); `newerBuildInFolderWarns` (rule 3 names the file); `localBuildSkipsBuildNumberRules` (empty `runningBuild`); `devRunAndNoLaunchJarAreSilent` (running path is a directory, or launch null -> `checked=false`, no warnings); `launchJarFromParsesCommand` ("spaper.jar nogui" -> workDir/spaper.jar; "org.Main --x" -> null).
- [ ] **Step 2: Run, verify fail.**
- [ ] **Step 3: Implement** `StaleJarCheck` and `SPaperCompat` (facts from `System.getProperty("sun.java.command")`, `CraftServer.class.getProtectionDomain().getCodeSource()`, `ServerBuildInfo.buildInfo().buildNumber()` / `gitCommit()`, `Bukkit.getMinecraftVersion()`, `Path.of("")`), running the check on a daemon thread named "SPaper Compat", logging warnings as one WARN block prefixed `[SPaper] Server jar:`. Config `compatibility.stale-jar-check` (default true) in `SPaperConfig`; hook in `MinecraftServer` after `SPaperData.onStartupComplete()`. Both compatcheck modes print `serverJarLine()` first (or "Server jar: check still running" / "not checked").
- [ ] **Step 4: Run tests, verify pass.**
- [ ] **Step 5: Patch and commit** (paper 0014, minecraft 0030).

### Task 3: Opt-in version shims (paper patch 0015 "Compatibility: opt-in per-plugin version shims"; minecraft patch 0031 "Compatibility: version shim config")

**Interfaces:**
- Produces: `final class VersionShims` with constructor `(Map<String, String> shimsByPlugin, Function<Class<?>, @Nullable String> pluginOfClass)`; `static void install(@Nullable VersionShims)`; `static @Nullable VersionShims active()`; `static Map<String, String> parse(Map<String, ?> raw, Consumer<String> warn)`; hot-path statics `static String minecraftVersion(String real)`, `static String bukkitVersion(String real)`, `static String fullVersion(String real, String realMc)`; pure rewrites `static String shimmedBukkitVersion(String shim)`, `static String shimmedFullVersion(String real, String realMc, String shim)`; `@Nullable String shimForCaller()`; `Map<String, String> display()`; `List<String> startupWarnings(String realMc)` and `List<String> unknownPluginWarnings(Collection<String> installed)`. Host `SPaperCompat.install()`; `static Map<String, String> activeShims()` for the command.

- [ ] **Step 1: Write failing tests** `VersionShimsTest`: `rewritesStrings` (`shimmedBukkitVersion("1.21.11")` = "1.21.11-R0.1-SNAPSHOT"; `shimmedFullVersion("26.2-2-26.2-rebase@057900f (MC: 26.2)", "26.2", "1.21.11")` = "1.21.11-2-26.2-rebase@057900f (MC: 1.21.11)"); `parseWarnsOnNumbersAndDropsBlanks` (Double 1.2 kept as "1.2" with a warning containing "quote"; "" and a nested map dropped with warnings; keys matched case-insensitively); `shimmedCallerGetsShim` (resolver maps this test class to "ProbePlugin", shim `probeplugin: 1.21.11`, `VersionShims.minecraftVersion("26.2")` from the test = "1.21.11"); `unshimmedCallerGetsReal` (resolver returns null); `noInstalledShimsIsPassThrough` (`install(null)` -> real); `onlyImmediateCallerDecides` (the call made from a helper class the resolver does not map, itself called from the mapped test class -> real); `warningsText` (startup line "Version shim: ProbePlugin is told Minecraft 1.21.11 (really 26.2). This can hide real incompatibilities; remove it once the plugin updates. Changes need a restart."; unknown plugin line "Version shim for 'Nope' has no matching plugin installed.").
- [ ] **Step 2: Run, verify fail.**
- [ ] **Step 3: Implement.** Caller rule: `StackWalker` with `RETAIN_CLASS_REFERENCE`, skip frames whose class is `VersionShims`, `org.bukkit.Bukkit`, `org.bukkit.craftbukkit.CraftServer` or `io.papermc.paper.ServerBuildInfoImpl`, take the first remaining frame only (limit 16), resolve its class through a `ClassValue` cache of the resolver. Host resolver: `cls.getClassLoader() instanceof ConfiguredPluginClassLoader l ? l.getConfiguration().getName() : null`. `CraftServer.getVersion/getBukkitVersion/getMinecraftVersion` return through the statics; `ServerBuildInfoImpl` gains explicit `minecraftVersionId()` / `minecraftVersionName()` accessors through `minecraftVersion`. Install in `CraftServer.loadPlugins()` after `SPaperData.install()`; unknown-plugin warnings from `SPaperCompat.onStartupComplete()`. Config `compatibility.version-shims` as a section, created empty if missing, with a header comment "Plugin name: Minecraft version it should be told, quoted. At your own risk; restart to apply." Compatcheck lists active shims in both modes.
- [ ] **Step 4: Run tests, verify pass.**
- [ ] **Step 5: Patch and commit** (paper 0015, minecraft 0031).

### Task 4: 1.21.11 verification (no new patch)

- [ ] Build `createMojmapPaperclipJar`; clean standalone boot in a fresh scratch folder on Java 21: no errors, `compatcheck`, `compatcheck --target 26.2`, `--target nonsense` usage line, `--target 1.20.6`.
- [ ] Production copy `C:\spt8` (81 plugins): boot, zero new SPaper exceptions; `compatcheck --target 26.2` lists AdvancedChests, InventoryRollbackPlus and ItemsAdder under "Likely to break"; record the "Worth a look" count. Then a throwaway build with the known-issue list emptied (not committed): record which of the three the heuristics alone catch.
- [ ] Stale scenarios in a scratch folder: clean launch (no warning), build.1 Paperclip launched with build.2 next to it (rule 3), cached `versions/1.21.11/spaper-1.21.11.jar` launched directly (rule 2).
- [ ] Shim probe: scratch plugin `ShimProbe` logs all five version values at enable and times one million `getBukkitVersion()` calls; boot with no shims, with a shim for another plugin, and with a shim for `ShimProbe`; confirm `/version` unchanged; record ns per call.
- Expected: all checks as stated; any failure goes back to the owning task.

### Task 5: 26.2 port and verification

- [ ] Swap in the 26.2 generated build files, `git switch -c stage3/compat-26.2 26.2-rebase`, `applyAllPatches`, re-apply the three features (resolving the known-issues file to the Task 1 list), rebuild patches, commit.
- [ ] Tests green; `createPaperclipJar`; clean standalone boot on Java 25.
- [ ] Emberfall copy `C:\sptE`: boot, zero new SPaper exceptions; `compatcheck` shows the three 26.x known issues; shim AdvancedChests to "1.21.11" and InventoryRollbackPlus to "26.1.2", boot, record whether each enables and any errors. For each that enables, set its `shim` hint in `CompatKnownIssues` on both branches (amend patch 0013 on each), rerun tests.

### Task 6: README and wrap-up

- [ ] README "Compatibility (Stage 3)" section on both branches (commands, config, shim caution, offline note, measured shim cost).
- [ ] Final whole-branch review per executing-plans; write the stage summary for the user. No merge, release, push or site change.
