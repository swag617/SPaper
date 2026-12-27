# Stage 1: Diagnostics (design)

Date: 2026-12-27. Status: approved in conversation, pending doc review.

## Intent

When a plugin breaks, a server owner should be able to tell from the live console, in plain English,
which plugin broke and whether anything else broke because of it, without scrolling through thousands
of identical stack traces. The 26.2 production test is the motivating case: SwagCore's old FastBoard
printed one `IllegalAccessException` trace roughly 24,000 times in a single session, and ItemsAdder
failing to enable silently took SwagClaims' and FleaCraft's ItemsAdder listeners down with it.

## Goals

1. **Exception grouping (live console only).** The first time a distinct error appears, its full
   trace prints to the console once, tagged with a short id and the blamed plugin. Repeats are held
   back from the console and summarized periodically as one count line per group. `/spaper errors`
   lists the groups.
2. **Plain-English plugin blame.** Each first trace gets one line naming the plugin that most likely
   caused it and, when a `compatcheck` known issue matches that plugin, a pointer to it.
3. **Boot report card.** Right after startup completes, one short block: how many plugins came up
   OK, which failed to enable (with a one-line reason), and which came up degraded (enabled but
   logged errors during startup, with the plugin they depend on when that can be told).
   `/spaper report` shows it again.

## Non-goals

- Changing what reaches `logs/latest.log`. **The log file keeps every raw line, every repeat,
  unfiltered.** (User decision: "we should still have somewhere where the raw logs go.") Count
  lines are additionally written there, which is harmless.
- Grouping stack traces a plugin prints line-by-line with `printStackTrace()` (they arrive as
  separate `[STDERR]` log events with no attached throwable). Out of scope for Phase 1.
- Fixing or auto-disabling broken plugins. Diagnostics only report.
- Historical storage, dashboards, per-plugin tick cost (Stage 2).

## Anti-goals (failure even if it "works")

- Hiding the first occurrence of any distinct error from the console.
- Losing anything from `latest.log`.
- Blaming the wrong plugin confidently. When blame is uncertain, say so ("possibly") or say
  "server/unknown"; never guess a plugin name from weak evidence.
- Measurable main-thread cost. The filter runs on the Log4j async thread; grouping state must be
  thread-safe and cheap.
- Coupling to `net.minecraft` or SPaper internals, which would block shipping this as a plugin.

## Constraints

- **Decoupled from SPaper internals.** All diagnostics code lives in its own package,
  `com.swag617.spaper.diagnostics`, in the `paper-server` tree, and may depend only on the
  Bukkit/Paper API (`org.bukkit`, `io.papermc.paper` API types, Adventure) and Log4j 2
  (`org.apache.logging.log4j`, already on the server classpath and reachable from plugins). No
  `net.minecraft.*`, no `SPaperConfig`, no `CompatKnownIssues` imports inside the package. Anything
  SPaper-specific (config values, known-issue lookup, how listeners get registered, how the
  scheduled summary runs) comes in through one small host interface, with an SPaper implementation
  outside the package. A future standalone plugin supplies its own host implementation.
- **One feature per numbered patch**, in `spaper-server/paper-patches/features/`, in this order:
  grouping, then blame, then boot report card. Each patch compiles and boots on its own.
- **Branch order:** land and verify all three on `main` (1.21.11), then port to `26.2-rebase`.
- **Same verification bar as the performance patches:** clean compile, clean standalone boot, and
  a full production plugin test (1.21.11: `Desktop/Paper Test Server`, 81 plugin jars; 26.2:
  `Desktop/Emberfall Test Server`, 84 plugin jars), with zero new exceptions attributable to
  SPaper. Each patch's commit message explains its reasoning, like the existing ones.
- Each feature can be switched off in `spaper.yml`, default on.

## Approaches considered

1. **Log4j filters on the console appenders + a startup hook (chosen).** Attach a filter at
   runtime to the `TerminalConsole` and `ServerGuiConsole` appenders only (both are filterable
   Log4j appenders; `File` is left untouched). The filter sees every log event with its attached
   throwable, fingerprints it, lets the first occurrence through (decorated) and denies repeats.
   Blame is computed from the same event. The boot card runs when startup completes. Trade-offs:
   one code path catches everything, including errors plugins log themselves; works identically
   from a plugin; the cost is that decoration has to be emitted as extra log lines rather than
   rewriting the original event.
2. **Patch Paper's individual logging call sites** (event dispatch, scheduler, enable/disable,
   commands) to group and blame there. Rejected: misses errors plugins log themselves, touches
   many internal files (more rebase cost), and cannot be lifted into a plugin.
3. **Listen to Paper's `ServerExceptionEvent` only.** It carries the plugin for Paper-routed
   errors, but cannot suppress the log output, so it cannot do grouping. Rejected as the main
   mechanism; the builder may use it as an extra blame hint if useful.

## The design as decided

### Exception grouping

- **Fingerprint:** exception class name + the top 5 stack frames (declaring class, method, line)
  of the root-most cause + the blamed plugin name. Line numbers are included; they are stable
  within one server build.
- **First occurrence:** passes through to the console unchanged, preceded or followed by a tag line
  such as `[SPaper] Error #E3 (SwagCore): first occurrence, repeats will be summarized`.
- **Repeats:** denied on the console appenders only. Counted.
- **Summary line:** every `summary-interval-minutes` (default 5), one line per group that repeated
  since the last summary, e.g. `[SPaper] #E3 repeated 1,204 times in the last 5m (SwagCore)`.
  Groups with no new repeats print nothing.
- **`/spaper errors`:** lists groups: id, plugin, exception type, first seen, total count.
- Ids are short and sequential per server run (`#E1`, `#E2`, ...). State is in-memory only.
- Bound memory: cap the number of tracked groups (builder's call on the number); beyond it, new
  distinct errors still print in full and are simply not grouped.

### Plain-English plugin blame

- **Sources, in order of confidence:**
  1. Paper's own message names the plugin (e.g. "Could not pass event X to SwagCore v1.0.47",
     "Error occurred while enabling ItemsAdder v4.0.16", "Task #144 for SMCConverter ... generated
     an exception", or the event came from a plugin's own logger).
  2. The first stack frame whose class loader name is a plugin jar (traces already show
     `ItemsAdder_4.0.16.jar//...`), mapped to the plugin that jar belongs to.
  3. Otherwise "server" (no plugin in the trace).
- **Output:** one line with the first trace, e.g.
  `[SPaper] Looks like SwagCore caused this (in a scoreboard update task).`
  When source 2 finds a plugin frame below a different plugin's frame, prefer the top-most plugin
  frame, and say "possibly" if the message and frames disagree.
- **Known issues:** if `compatcheck`'s known-issue list matches the blamed plugin, append
  `Known issue: <summary> (run /spaper compatcheck for details)`. The lookup comes through the host
  interface.

### Boot report card

- Runs once, when the server finishes starting (Bukkit's `ServerLoadEvent` with type `STARTUP`, or
  an equivalent host callback).
- **OK:** enabled, no errors attributed to it during startup.
- **Failed:** installed but not enabled after startup. Reason: the exception type and short message
  from its enable error, plus the known-issue summary if one matches.
- **Degraded:** enabled, but logged errors during startup. If an error names a class from another
  plugin that failed (e.g. "Failed to register events ... because dev/lone/itemsadder/... does not
  exist"), say "depends on ItemsAdder, which failed".
- **Console format** (illustrative):

  ```
  [SPaper] Boot report: 79 OK, 3 failed, 2 degraded
  [SPaper]   FAILED   ItemsAdder 4.0.16: NullPointerException during enable. Known issue: bundled FastNbt can't detect this version
  [SPaper]   FAILED   AdvancedChests 45.2: ExceptionInInitializerError during enable. Known issue: ...
  [SPaper]   FAILED   InventoryRollbackPlus 1.8.3: NullPointerException during enable. Known issue: ...
  [SPaper]   DEGRADED SwagClaims 1.0.0: depends on ItemsAdder, which failed
  [SPaper]   DEGRADED FleaCraft 1.0.0: depends on ItemsAdder, which failed
  [SPaper] Full traces are in logs/latest.log. /spaper errors lists grouped errors.
  ```
- **`/spaper report`:** shows the same card again.

### Config (`spaper.yml`)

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

### Commands and permissions

- `/spaper errors` (`bukkit.command.spaper.errors`) and `/spaper report`
  (`bukkit.command.spaper.report`), both default op, added to the existing `SPaperCommand` and its
  tab completion.

## Left to the builder

- Class layout inside `com.swag617.spaper.diagnostics` and the exact host interface shape.
- How the SPaper host registers the startup hook and schedules the summary (internal plugin,
  scheduler, or a plain daemon timer), as long as it stays outside the package.
- Exact wording of tag/summary lines, within the examples' spirit.
- The group cap and whether to also use `ServerExceptionEvent` as a blame hint.
- Unit tests for the pure parts (fingerprinting, blame parsing, degraded-dependency detection),
  using Paper's existing `paper-server/src/test` setup.
- Whether 26.2 needs any adjustment (log4j2.xml and logging call sites are expected to match).
