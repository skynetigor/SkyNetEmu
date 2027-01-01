# Vendored Maven artifacts

A small in-repo Maven repository for third-party artifacts the build must not fetch from a snapshot server.
`settings.gradle` serves only the group `io.github.joshuatam` from here; every transitive dependency still comes from Maven Central.

## `io.github.joshuatam:javasteam` `1.8.0.1-26-20260801.180149-1`

GameNative's fork of [JavaSteam](https://github.com/Longi94/JavaSteam) (`joshuatam/JavaSteam`, branch `gamenative-latest`), **MIT licensed**
(Long Tran, joshuatam and contributors). It is the Steam connection-manager client: sign-in, the account's library, and (in the
`javasteam-depotdownloader` artifact, added when downloads arrive) a depot downloader that spools chunks to disk instead of memory,
which the original `in.dragonbra:javasteam:1.8.0` does not (it ran out of memory on an 87 GB game).

- Pinned to one timestamped snapshot, so a republished `-SNAPSHOT` cannot change what we ship.
- The jars and metadata were copied unchanged from the Bannerlator project's `vendor/maven` (same pinned snapshot); the `.sha256` files next to each jar
  are the check. Verify with `shasum -a 256 -c` against the `.sha256` file before updating.
- Update: mirror a new snapshot directory here and bump the version in `app/build.gradle`.

## `io.github.joshuatam:javasteam-depotdownloader` `1.8.0.1-26-skynet1`

The same fork's depot downloader (what the library screen installs games with), **changed by SkyNetEmu** and built from commit `433f2ad` of `joshuatam/JavaSteam` (the source of the
snapshot above). MIT licensed like the original. The change is `skynetemu.patch` next to the jar:

- a new file is made by the worker that writes its first chunk, not one after the other before the download (many small files);
- a chunk that cannot be written or is damaged ends the download with its reason; before, the download never ended;
- at most the 8 nearest servers are asked.

Build it again: check out the commit, `git apply skynetemu.patch`, `./gradlew :javasteam-depotdownloader:jar` with JDK 17, copy the jar here and renew its `.sha256`.
