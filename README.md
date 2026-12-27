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
  new content.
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
