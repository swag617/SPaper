# Stage 3: Compatibility (design)

Date: 2027-01-02. Status: scope and the three open decisions answered by the user in conversation
(go on Stage 3, then stop; `--target` offline only; shims are admin-set strings; leave the work on
branches). The user is away while this is built, so this doc records those answers plus the calls
made to fill the rest; they review it with the finished branches.

## Intent

Upgrading Minecraft is where SPaper servers get hurt, and every failure found so far was a plugin
reading the server version and not recognizing it (ItemsAdder's FastNbt, AdvancedChests' XSeries,
InventoryRollbackPlus). Stage 3 makes those failures visible before the upgrade, makes sure the
build an admin deployed is the build actually running, and gives a reversible, opt-in escape
hatch for a plugin that only needs to be told an older version number.

## Goals (one numbered patch each, in this order)

1. **`/spaper compatcheck --target <version>`.** Check the installed plugins against a Minecraft
   version before upgrading. Offline: the built-in known-issues list (now tagged with the
   Minecraft versions each issue affects) plus a jar scan for the patterns that broke plugins
   before. Plain `compatcheck` keeps working and now only shows known issues that affect the
   version this server runs.
2. **Stale server jar detection.** At every boot, check that the server code running is the build
   the launched jar contains, and warn loudly when it is not, with the reason and the fix.
3. **Opt-in per-plugin version shims.** `spaper.yml` maps a plugin name to the Minecraft version
   that plugin should be told. Only that plugin sees it. Off (empty) by default.

## Non-goals

- Going online. `--target` never contacts Modrinth, Hangar, SpigotMC or anything else (user
  decision). The output says it cannot prove a plugin works.
- Fixing plugins, rewriting their bytecode, or disabling them.
- Shimming anything other than the version strings below (no fake CraftBukkit package names, no
  NMS revision tricks, no brand changes beyond what SPaper already reports).
- Auto-update and canary boots (Stage 4), config doctor (research idea J, not in the approved
  Stage 3 list; noted for later).

## Anti-goals

- **A noisy `--target` report.** If most plugins get a warning, nobody reads it. Target mode only
  shows findings that are about the target version; the general version-sniffing scan stays in
  plain `compatcheck`.
- **A shim that leaks.** A shim must never change what the server itself, or any other plugin,
  sees.
- **A shim that hides itself.** Every boot prints each active shim, and `compatcheck` lists them.
- **Cost when unused.** With no shims configured, the version methods do one volatile read more
  than today. The stale check runs once, off the main thread.
- **Coupling to SPaper internals** in the core (same rule as Stages 1 and 2).

## Constraints

- **Decoupled core.** All logic lives in `com.swag617.spaper.compat` (already exists). It may use
  the Bukkit/Paper API, ASM (already a dependency), Log4j and the JDK. No `net.minecraft.*`, no
  `SPaperConfig`, no other SPaper classes. SPaper-specific wiring lives in a new host class
  `com.swag617.spaper.SPaperCompat`, as `SPaperDiagnostics` and `SPaperData` do.
- **One feature per numbered patch**: paper-tree patches 0013 to 0015 (core, command, CraftServer
  and ServerBuildInfo hooks), minecraft-tree patches 0030 to 0032 (config and the startup hook).
  Each compiles, passes tests and boots on its own.
- **Branches:** build and verify on `stage3/compat` (from `main`, 1.21.11), then port to
  `stage3/compat-26.2` (from `26.2-rebase`). Nothing is merged, released or published.
- **One known-issues list for both branches.** The 26.2 branch already carries three more
  entries than main; Stage 3 makes the list identical on both, with version tags.

## Approaches considered

For `--target`:
1. **Known issues with version ranges plus targeted jar heuristics (chosen).** Offline, cheap,
   and the heuristics are the exact shapes of the three real failures, so they generalize to
   plugins nobody has reported yet.
2. **Ask plugin sites for declared support.** Rejected by the user: sends plugin names out, and
   "supports 26.2" on a listing is often stale anyway.
3. **Boot the target version in a sandbox.** Needs the target server build and the worlds; that
   is Stage 4's canary boot.

For shims:
1. **Intercept the version getters, resolve the calling plugin by stack walk (chosen).** No
   bytecode changes to plugins; zero effect when no shim is configured.
2. **Rewrite plugin bytecode at load (Paper's plugin remapper style).** Rejected: invasive, breaks
   signed or obfuscated jars, and much harder to reverse.

For stale jars: compare facts the JVM already has (launched jar, running jar, build numbers,
Paperclip's `META-INF/versions.list` hash). No state files needed.

## The design as decided

### 1. `compatcheck --target`

**Version model.** `McVersion` parses release versions (`1.21.11`, `1.21`, `26.2`, `26.1.2`) and
compares numerically part by part. Anything else (snapshots, garbage) is rejected with a usage
message listing examples.

**Known issues** gain three fields: `affects` (a version range: from, inclusive, and optional
until, exclusive), `brokenUpTo` (last plugin version confirmed broken, nullable) and `shim`
(a suggested shim version, nullable, only set when the shim was verified to make the plugin
enable). The list becomes:

| id | plugin | affects | brokenUpTo | shim |
|---|---|---|---|---|
| itemsadder-fastnbt-version-sniff | ItemsAdder | all (mitigated by SPaper) | | |
| itemsadder-fastnbt-26-2 | ItemsAdder | 26.2+ | 4.0.16 | never (item NBT risk) |
| advancedchests-xseries-version-regex | AdvancedChests | 26.1+ | 45.2 | set if verified |
| inventoryrollbackplus-mcversion-table | InventoryRollbackPlus | 26.2+ | 1.8.3 | set if verified |

A known issue applies when the version checked is in `affects`. If the installed plugin version
is newer than `brokenUpTo`, it is still shown, worded "confirmed broken up to X; you have Y,
which may include a fix". Stage 1's plugin blame only mentions known issues that apply to the
running version.

**Jar heuristics for a target `T`** (per plugin; one finding per kind, with the class named):

- **Version list ends before T.** A class holding at least three distinct Minecraft versions, as
  string literals (`1.21.4`, `26.1.2`, `1_21_4`, `v1_21_R3` is ignored because R-revisions don't
  map to versions) or enum constant names (`V1_21_11`, `v26_1_2`). If the plugin anywhere calls
  a server-version getter (`getBukkitVersion`, `getVersion` on `Server`/`Bukkit`,
  `getMinecraftVersion`, `minecraftVersionId`) and the list's newest version is at least the
  running version but older than T: "its version list ends at 26.1.2, so it may not recognize
  26.2". Lists that are already older than the running version are skipped (the plugin evidently
  copes).
- **1.x-only version pattern.** A string literal that is a regex reading the `MC:` part of the
  version with a single-digit major (`MC: \d\.`, `MC: 1\.`), or a literal starting `1\.` with a
  regex digit class, when T's major is not 1: "parses the server version with a pattern that
  only matches 1.x".
- **api-version newer than T.** `plugin.yml` / `paper-plugin.yml` `api-version` greater than T:
  "will not load on T: it requires at least X". (Only matters when checking a downgrade.)

**Output** (async scan, as today):

```
Checking 81 plugins against Minecraft 26.2 (this server runs 1.21.11). Offline check: known issues
and jar patterns only; it can't prove a plugin works.
 Likely to break (3):
  InventoryRollbackPlus 1.8.3: [KNOWN ISSUE] Hardcoded version table doesn't include 26.2
    Fix: update to a release that adds 26.2. Or, at your own risk, add to spaper.yml:
      compatibility.version-shims: { InventoryRollbackPlus: "26.1.2" }
  ...
 Worth a look (2):
  SomePlugin 2.3: its version list ends at 1.21.11 (com.x.VersionTable), so it may not recognize 26.2
 Active version shims: none
 78 plugins: nothing found for 26.2.
```

Known issues and api-version findings go under "Likely to break"; heuristics under "Worth a
look". Tab completion offers `--target` and the versions SPaper has lines for
(`1.21.11`, `26.1.2`, `26.2`).

### 2. Stale server jar detection

Facts gathered at boot (host side): the launch jar (first token of `sun.java.command`, resolved
against the working directory), the running server jar (code source of the server classes),
the running build number and commit (from SPaper's version string; none for local builds), the
running Minecraft version, and the `.jar` files in the server folder.

Rules, strongest first; each finding says what runs, what was probably intended, and the fix:

1. **Build mismatch.** The launch jar is a Paperclip or bundler jar (has `META-INF/versions.list`)
   and the SHA-256 it lists for this Minecraft version differs from the running jar's SHA-256, or
   its file name carries a build number different from the running build.
2. **Cached jar launched directly.** The launch jar is the running jar and sits under
   `versions/`: updating the Paperclip jar will never change what runs.
3. **Newer build present but not running.** A jar in the server folder named like
   `spaper-paperclip-<mc>.build.<N>...` or `spaper-bundler-...` with the same Minecraft version
   and a higher build number than the running one.

Output: one WARN block in the console after the boot report card (nothing when all is well), and a
"Server jar" line at the top of every `compatcheck` ("OK: build 2 (9d468e5) is running, the jar
you launched" or the finding). Hashing runs on a daemon thread. Dev runs (classes directory, no
jar) skip the check silently. `compatibility.stale-jar-check: true` in `spaper.yml`.

### 3. Version shims

```yaml
compatibility:
  stale-jar-check: true
  version-shims: {}          # e.g. { AdvancedChests: "1.21.11" }; at your own risk
```

For a shimmed plugin with shim value `V` (any non-empty string; a warning if it doesn't parse as
a version), on a server whose real Minecraft version is `M`:

- `Bukkit.getMinecraftVersion()` and `ServerBuildInfo.minecraftVersionId()` and
  `minecraftVersionName()` return `V`;
- `Bukkit.getBukkitVersion()` returns `V-R0.1-SNAPSHOT`;
- `Bukkit.getVersion()` returns the real string with `(MC: M)` replaced by `(MC: V)`, and a leading
  `M-` replaced by `V-`.

**Who is the caller.** A stack walk (at most 16 frames, skipping SPaper and CraftBukkit frames)
finds the first class loaded by a plugin class loader, resolved to a plugin name through
`JavaPlugin.getProvidingPlugin`, cached per class with `ClassValue`. Shaded libraries inside a
plugin jar count as that plugin. Plugin names match case-insensitively. Anything else (server
code, threads with no plugin frame) gets the real values.

**Cost.** With `version-shims` empty, the getters check one volatile field and return as before.
With shims configured, a getter call from any plugin costs one short stack walk; this is measured
and reported.

**Visibility.** At startup (when plugins load), one WARN line per shim: "Version shim:
AdvancedChests is told Minecraft 1.21.11 (really 26.2). This can hide real incompatibilities;
remove it once the plugin updates." A shim naming a plugin that isn't installed gets its own
warning. `compatcheck` lists active shims. Shims load when plugins load, so changes need a
restart (stated in the config comment and the warning).

## Verification

Same bar as the performance patches, for every patch: clean compile, `SPaperTestSuite`, clean
standalone boot, then the production copies with zero new exceptions attributable to SPaper
(1.21.11: copy of the 81-plugin Paper Test Server; 26.2: copy of the 84-plugin Emberfall set).
Always on copies, never the originals.

Stage-specific checks:

- **Prediction test.** On the 1.21.11 copy, `compatcheck --target 26.2` must list AdvancedChests,
  InventoryRollbackPlus and ItemsAdder, the three plugins that actually failed on 26.2. Also run
  it with the known-issues list emptied (test build only) to see how many of the three the jar
  heuristics alone catch, and count "Worth a look" findings across the 81 plugins; report both.
- **Stale jar scenarios** on a scratch folder: launch an older build's Paperclip jar with a newer
  one next to it (rule 3), launch the cached `versions/` jar directly (rule 2), and a clean launch
  (no warning). Rule 1 is covered by unit tests with synthetic jars (Paperclip re-patches on its
  own, so it is hard to reach live).
- **Shims** on the 26.2 Emberfall copy: shim AdvancedChests to 1.21.11 and InventoryRollbackPlus
  to 26.1.2 and record whether each enables; a probe plugin confirms only the named plugin sees
  the shim and that `/version` and other plugins see the real version. Only shims that make the
  plugin enable become `shim` hints in the known-issues list. ItemsAdder gets no hint either way
  (item data format risk).
- **Cost.** Probe calls `getBukkitVersion()` a million times with and without a shim configured;
  report ns per call for none, configured-but-not-this-plugin, and this-plugin.

## Left to the builder

- Class layout inside `com.swag617.spaper.compat` and the `SPaperCompat` host shape.
- Exact console and command wording, within the examples above.
- Unit tests for the pure parts: version parsing and ranges, known-issue applicability, each
  heuristic against ASM-generated classes, api-version checks, report grouping and rendering,
  stale-jar rules with temporary jars, shim string rewriting, shim config parsing and caller
  resolution with a fake resolver.
- 26.2 port details (the known-issues file differs on that branch; CraftServer and
  ServerBuildInfoImpl hook sites are expected to match).
- README section for Stage 3. The site is not updated (the user asked to leave the work on
  branches for review).
