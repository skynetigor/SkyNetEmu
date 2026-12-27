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

## `io.github.joshuatam:javasteam-depotdownloader` `1.8.0.1-26-20260801.180149-1`

The same fork's depot downloader (what the library screen installs games with): from the same pinned snapshot, copied unchanged (jar sha256
`9113fc20420db4734badcbf9b5bc1d1125c014c161a83ab855d918b1aa22f69a`, checked against the `.sha256` next to it).
