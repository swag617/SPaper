# Paper fork landscape and SPaper feature ideas (2026-12-29)

Research for Stage 2 onward. Sources are each project's README or docs as of today. Speed claims in READMEs are self-reported and were not measured.

## 1. The forks

| Fork | Base | Focus | Standout features | Status |
|---|---|---|---|---|
| **Purpur** | Paper | Gameplay configurability | Hundreds of `purpur.yml` toggles (all off by default), rideable/controllable mobs, built-in AFK system, `/tpsbar`, `/rambar`, `/compass`, `/ping`, `/uptime`, startup console commands, public download API | Active, 26.4.1 |
| **Pufferfish** | Paper | Large-server performance | DAB (distance-based entity AI throttling), faster hoppers and map rendering, built-in zero-overhead profiler (flare, from Airplane), Sentry error reporting. Paid Pufferfish+ adds more (page not reachable) | Branch shown is 1.21 |
| **Leaf** | Paper (patches from Gale, Purpur, Pufferfish, Leaves and about 15 others) | Aggressive performance | Async pathfinding, async mob spawning, async entity tracker, Linear region format, mod protocol support, Sentry, any-character usernames | Active, 26.3, Java 25 |
| **Gale** | Paper | Safe performance, zero behavior change | SIMD, virtual threads, caching; points users to Leaf for behavior-changing optimizations | Active, 26.2 |
| **DivineMC** | Purpur | Performance plus flexibility | Regionized chunk ticking, parallel world ticking, parallel mob sensors, async pathfinding/tracker/spawning/joining/chunk sending, raytrace entity culling (also blinds ESP cheats), 1024-bit "secure seed", Linear format, mod protocols (Syncmatica, AppleSkin, Jade, Xaero's Map), Sentry | Active, 26.3 |
| **SparklyPaper** | Paper | One server's own needs | Parallel world ticking, many micro-optimizations, `/mspt` per world, new events (`PlayerPreMoveEvent`, `CraftItemRecipeEvent`), hopper throttling when target is full, item downgrade loading. "No support" | Active, 26.4 |
| **Leaves** | Paper | Restoring broken vanilla behavior | Fixes to vanilla mechanics; technical-player friendly | Active, 1.21.x |
| **Sakura** | Paper | Factions and cannoning | Cannon-oriented physics and optimizations, `/tnttoggle`, `/sandtoggle`, `/fps` | Active, 26.4 |
| **PlazmaBukkit** | Purpur | Performance plus privacy | All Pufferfish patches, bundled FreedomChat (no chat reporting), telemetry collectors removed, tuned default configs | Active, 26.3, "test before production" |
| **Folia** | Paper | Region threading | Splits worlds into regions that tick in parallel; plugins must opt in | Active (PaperMC) |
| **Canvas** | Folia | Stable region threading | Over 80 region-threading fixes, own scheduler, Canvas API; not a drop-in for Paper | Active, Java 25 |
| **ShreddedPaper** | Purpur | Multithreaded single world | Locks a radius of chunks per thread, Folia-style plugin rules | Public beta, 26.3 |
| **MultiPaper** | Purpur | One world across many servers | Master server assigns chunk ownership, built-in load-balancing proxy | Public beta, 1.20.1 |
| **Kaiiju** | Folia | Anarchy/vanilla | Linear format, per-world "technical Minecraft" exploits, network options | Archived Feb 2026 |

## 2. Where they compete

| Category | Who does it |
|---|---|
| Raw tick performance (single thread) | Everyone. Pufferfish, Gale, Leaf, DivineMC, SparklyPaper, Plazma, SPaper (DAB and Gale ports) |
| Async / parallel ticking | Leaf, DivineMC (async subsystems); SparklyPaper, DivineMC (parallel worlds); Folia, Canvas, ShreddedPaper (regions); MultiPaper (multi-server) |
| Gameplay toggles | Purpur (by far), DivineMC/Plazma (inherit Purpur), Kaiiju, Sakura |
| Vanilla fidelity | Leaves, Gale (no behavior change) |
| Storage format | Leaf, DivineMC, Kaiiju (Linear: about half the disk, but a flush window that can lose recent chunks on a crash) |
| Mod protocols on a plugin server | Leaves, Leaf, DivineMC |
| Privacy / anti-cheat side effects | Plazma (FreedomChat, no telemetry), DivineMC (secure seed, entity culling) |
| Error reporting | Pufferfish, Leaf, DivineMC: Sentry, which sends errors to a third-party service you must set up |
| Profiling | Paper bundles spark (on demand). Pufferfish ships flare. Timings is deprecated and off by default |
| Admin commands | Purpur (`/tpsbar`, `/rambar`, `/ping`, `/uptime`), SparklyPaper (`/mspt`), Sakura (cannon toggles), SPaper (`/spaper health`, `compatcheck`, `errors`, `report`) |

## 3. The gap

Every fork competes on two axes: **speed** and **gameplay knobs**. Almost none helps the person running the server understand what went wrong, or avoid breaking things. The entire "operations" story across the ecosystem is:

- **spark**: excellent, but only records while someone has started it.
- **Watchdog thread dumps**: only after the server has frozen for many seconds.
- **Sentry**: only for people who set up an external service, and it ships their data off-box.

SPaper already owns this lane with `compatcheck` and Stage 1 diagnostics. It should lean in, and **not** chase async or parallel ticking: those are where plugin breakage comes from, and Leaf, DivineMC and Folia already fight over them. Positioning line: **"The Paper fork that tells you what's wrong."**

## 4. Ideas no fork has shipped

Novelty was checked against the forks above plus a search for standalone tools. "Not found" means nothing turned up, not proof that nothing exists.

### A. Always-on flight recorder with incident reports
Health history every minute plus a rolling high-detail buffer. When an incident happens (sustained MSPT above 50, a tick over 1s, a watchdog warning, or a crash) it writes one file with: what happened, health before and after, which plugins cost more than usual, the Stage 1 errors that fired, and a **JDK Flight Recorder** dump of the last few minutes. JFR is built into Java 25 and runs continuously at about 1% overhead, so the profile exists *before* anyone knew they needed it.
Novelty: spark records only on demand; watchdog only on a hard freeze. No fork found with automatic incident capture.

### B. Main-thread I/O detector
JFR already records socket and file reads/writes with stack traces. Filter to the server thread, blame the plugin with Stage 1's blame code, and say: "EconomyPlus ran a 180 ms database query on the main thread (in `Economy.getBalance`)". Blocking database and HTTP calls on the main thread are one of the most common plugin lag causes.
Novelty: not found anywhere. Today the only route is reading a spark profile by hand.

### C. Always-on per-plugin tick cost, kept in history
Time every event handler and scheduled task per plugin. `/spaper plugins` shows ms/tick for 1m, 15m and 1h, and the numbers are saved into history.
Honest note: old Timings did per-plugin cost (now deprecated) and spark can break a profile down by plugin while it runs. The new part is always-on plus history plus feeding incidents.

### D. "What changed?" timeline
Each boot records the server build, plugin names and versions, and config file hashes. When the normal MSPT or error rate gets worse, point at what changed: "MSPT has averaged 31 ms since Tuesday; before that it was 18 ms. On Tuesday, MythicMobs was updated 5.6 to 5.7."
Novelty: not found.

### E. Lag hotspots with locations
Attribute entity, block entity and redstone tick time to chunks, then name the place: "62% of entity tick time is at world (-1200, 64, 340), 410 villagers, nearest player Steve". Paper can count entities per chunk but not their tick *time*.
Novelty: not found as a built-in.

### F. Guided plugin bisect
`/spaper bisect start` disables half the plugins (respecting `depend` so libraries stay with their dependents), restarts, asks "still broken?", and repeats until it finds the culprit, then restores everything. Today every guide tells admins to do this by hand, moving jars between folders.
Novelty: only exists for client mods (Quilt Bisect). Not found for server plugins.

### G. Canary boot before updates
Before swapping in a new SPaper build or plugin update, boot it headless against a copy of the plugins and configs (throwaway world), compare its boot report card to the current one, and refuse the swap if anything new failed. Builds on Stage 4's auto-update gated on compatcheck.
Novelty: not found.

### H. Per-plugin lag budgets
A plugin that exceeds a configurable ms/tick budget gets a warning, then (opt-in) its repeating tasks are slowed down instead of the whole server lagging. Fits Stage 4's "stop misbehaving tasks".
Novelty: not found.

### I. Local support bundle
`/spaper bundle` writes one zip: versions, plugin list, boot report, grouped errors, recent incidents, and configs with tokens and passwords scrubbed. It stays on disk; nothing is uploaded (spark and mclo.gs both upload).
Novelty: not found as a built-in.

### J. Config doctor
`/spaper doctor` checks bukkit, spigot, paper and spaper configs against known bad values and the common optimization guides, and explains each finding in plain English.
Novelty: guides exist as web pages; not found built into a server.

### K. Player "/lag" explainer
Tells a player whether lag is their connection (ping), the server (MSPT), or their client, in one sentence. Purpur shows the numbers (`/ping`, `/tpsbar`); nobody explains them.

### Already planned and still novel among forks
- `compatcheck --target <version>` (Stage 3): scan plugins against the next version before upgrading.
- Mod and plugin diagnostics for hybrids (Stage 5).

## 5. Deliberately not copying

- **Async / parallel / region ticking**: high plugin breakage risk, crowded field, conflicts with a stability brand.
- **Sentry**: ships server data to a third party; SPaper's local incident files cover the same need.
- **Linear region format**: saves disk but can lose recent chunks on a crash.
- **Purpur-style gameplay toggles**: Purpur already does this well, and plugins can do most of it.

## 6. Suggested mapping to stages

| Stage | Contents |
|---|---|
| 2 Data | History, per-plugin tick cost (C), incident reports with flight recorder (A), main-thread I/O detector (B), "what changed?" (D). Hotspots (E) if it measures cheaply |
| 3 Compatibility | `compatcheck --target`, stale Paperclip detection, version shims, config doctor (J) |
| 4 Operations | Auto-update gated on compatcheck plus canary boot (G), lag budgets (H), guided bisect (F), support bundle (I), `/lag` (K) |
| 5 Mods | Hybrid diagnostics companion |

## Sources

- https://github.com/PurpurMC/Purpur, https://purpurmc.org/docs/purpur/commands/
- https://github.com/pufferfish-gg/Pufferfish
- https://github.com/Winds-Studio/Leaf
- https://github.com/GaleMC/Gale
- https://github.com/BX-Team/DivineMC
- https://github.com/SparklyPower/SparklyPaper
- https://github.com/LeavesMC/Leaves
- https://github.com/Samsuik/Sakura
- https://github.com/PlazmaMC/PlazmaBukkit
- https://github.com/PaperMC/Folia
- https://github.com/CraftCanvasMC/Canvas
- https://github.com/MultiPaper/ShreddedPaper
- https://github.com/MultiPaper/MultiPaper
- https://github.com/KaiijuMC/Kaiiju
- https://docs.papermc.io/paper/profiling/
- https://spark.lucko.me/docs/Command-Usage
- https://madelinemiller.dev/blog/debug-minecraft-server-issues/ (manual plugin bisecting)
- https://modrinth.com/mod/quilt-bisect
- https://mineguard.pro/en/blog/minecraft-server-cores-comparison-2026
