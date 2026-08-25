# SPaper

SPaper is a private fork of [Paper](https://github.com/PaperMC/Paper), scaffolded from
[PurpurMC/Purpur](https://github.com/PurpurMC/Purpur)'s build tooling and stripped back to a
blank slate. As of this milestone it introduces **no gameplay or behavior changes of its own** —
it is byte-for-byte-equivalent to vanilla Paper, rebranded, and confirmed to build successfully.
It exists purely as a foundation for hand-porting specific performance patches (from projects
such as Gale and Pufferfish) in later milestones.

## Status

- [x] Milestone 1: Empty, buildable fork (this repo, as it stands)
- [ ] Milestone 2+: Port selected Gale/Pufferfish performance patches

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

## Running

```console
./gradlew runServer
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

## License

MIT — see [LICENSE](LICENSE). This project derives from PurpurMC/Purpur and PaperMC/Paper,
both MIT-licensed; their original copyright is preserved. See
[PaperMC/Paper](https://github.com/PaperMC/Paper) and
[PaperMC/paperweight](https://github.com/PaperMC/paperweight) for the license of upstream
material used by this project.
