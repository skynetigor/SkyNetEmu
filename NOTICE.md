# Notices

SkyNetEmu is licensed under the **GNU General Public License v3.0 only** (see [LICENSE](LICENSE)).

## Upstream attribution

SkyNetEmu descends from Winlator and its forks (Winlator Bionic, Winlator Ludashi). Winlator is distributed under the MIT license, which requires this notice to stay with the derived code:

> Copyright (c) 2023 BrunoSX
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

The combined work is distributed under GPL-3.0-only; MIT is GPL-compatible.

## Bundled third-party components

These keep their own licenses, which are all compatible with GPL-3.0. Their license texts are in the source tree next to them.

| Component | Location | License |
| --- | --- | --- |
| virglrenderer | `app/src/main/cpp/virglrenderer` | MIT |
| libadrenotools | `app/src/main/cpp/adrenotools` | BSD-style, see the submodule |
| GPU load from the Adreno driver's timestamps (DroidDeck, taken over from Winlator Ludashi; the thread's end is changed) | `app/src/main/cpp/gpuusage` | GPL-3.0-only |
| lsfg-vk and Android port, pe-parse, toml11, volk, dxbc | `app/src/main/assets/lsfg_vk` | MIT / zlib, see `THIRD_PARTY_NOTICES.md` |
| ZeroFG v1.2.2 (frame generation engine, unmodified) | `app/src/main/cpp/zerofg` | Apache-2.0 OR GPL-2.0-or-later (SkyNetEmu uses it under Apache-2.0; `LICENSE` and `LICENSE-GPL-2.0` are kept; see `SKYNET-VENDORED.md`). The three BSD-3-Clause Xenia files of the upstream repository live in its `host/` directory, which is not vendored. |
| BeamMP launcher 2.8.1 (AArch64 Android build of the upstream sources at commit 92f41b6, with one patch by SkyNetEmu; started beside BeamNG.drive when a shortcut's "Multiplayer (BeamMP)" switch is on; a separate program, not linked into the app) | `app/src/main/assets/linux/beammp` | AGPL-3.0-or-later (BeamMP Ltd., BeamMP team and contributors). The patch and the source offer are in that folder (`0001-skynetemu-env.patch`, `NOTICE.txt`, `LICENSE-AGPL-3.0.txt`). It contains OpenSSL (Apache-2.0), curl, zlib, cpp-httplib (MIT), nlohmann/json (MIT) and LLVM libc++, linked statically. SkyNetEmu is not affiliated with BeamMP. |
| Vulkan wrapper (Mesa; Pipetto-crypto/mesa `wrapper-25` at `774f252`, with changes to the BC texture conversion by SkyNetEmu) and Arm ASTC Encoder 5.7.0 (unmodified; linked into the wrapper, with a front end from GameNative/mesa) | `app/src/main/assets/graphics_driver/wrapper.tzst` | MIT (Mesa); Apache-2.0, Copyright 2020-2026 Arm Limited (astcenc) |
| FEX Vulkan compat | `app/src/main/assets/linux` | MIT |
| HarfBuzz 2.7.4, FriBidi 1.0.8, libthai 0.1.28, libdatrie 0.2.13, Graphite2 1.3.14, Pixman 0.40.0 (unmodified Debian 11 x86-64 builds, loaded by Counter-Strike 2 under FEX; sources: the Debian 11 source packages) | `app/src/main/assets/linux/sniper-fontlibs` | MIT (HarfBuzz, Pixman), LGPL-2.1-or-later (FriBidi, libthai, libdatrie), LGPL-2.1+ / MPL-1.1+ / GPL-2+ (Graphite2) |
| MidiSynth | `app/libs/MidiSynth` | Apache-2.0 |
| Soundfont `wt_210k_G` | `app/src/main/assets/soundfonts` | CC BY 3.0 (data file, not code) |

Lossless Scaling's `Lossless.dll` is not included; users supply their own copy.

## BeamNG.Earth (a downloaded component)

BeamNG.Earth is a streamed, 1:1 real-world map for BeamNG.drive by TecnaGamer and contributors: <https://github.com/TecnaGamer/BeamNG.Earth>, released under the **MIT License** (Copyright (c) 2026 TecnaGamer). It is **not part of the APK**. A shortcut's "BeamNG.Earth" switch (Game settings) offers to download it from the component registry (`companions` in `linux.json`, one package per release) into the app's private storage; the package is the unchanged x86-64 Linux build of an upstream release (a PyInstaller folder with its own Python 3.12 and libraries, each under its own licence, listed in the package's `CREDITS.md`, with the project's `LICENSE`), repacked by SkyNetEmu's packaging tool, and its SHA-256 is checked before it is unpacked. It runs beside the game under FEX as a separate program; nothing of it is linked into the app. SkyNetEmu adds only a small LD_PRELOAD library for the guest (`libskysem_x64.so`, MIT, written for this project: named semaphores kept in files, inert unless asked), a resolver file for the guest, and the launch options below.

What it does on the device, so nothing is a surprise: the world server downloads open map data while you drive (elevation, aerial and satellite imagery, buildings, roads, land cover and weather: Mapterhorn and AWS Terrain Tiles, USGS and national orthophoto services, ESA Sentinel-2 and the EOX cloudless mosaic (CC BY 4.0), Overture Maps and OpenStreetMap contributors (ODbL), Open-Meteo (CC BY 4.0), among others; the full list with each source's terms is BeamNG.Earth's own README and `CREDITS.md`), including from hosts of the BeamNG.Earth project itself. The in-game attribution line that BeamNG.Earth shows for these sources must stay visible. It keeps a map cache on the device (the size chosen in the shortcut's Game settings; 5 GB by default) in the app's private storage, and installs its level as a mod into the game's user folder the first time. SkyNetEmu always starts it with `BNE_TELEMETRY=off` and without update checks, so it sends no usage statistics; updates arrive through the component registry. BeamNG.drive is a trademark of BeamNG GmbH; BeamNG.Earth and SkyNetEmu are unofficial and not affiliated with BeamNG GmbH or the BeamNG.Earth project.

## BeamMP source offer

The BeamMP launcher in the app is licensed under the GNU Affero General Public License, version 3 or later. Its corresponding source is the upstream source at <https://github.com/BeamMP/BeamMP-Launcher> (commit `92f41b6`, 2026-11-02) with the patch `app/src/main/assets/linux/beammp/0001-skynetemu-env.patch` of this repository applied. It was built for AArch64 Android with the NDK and static builds of OpenSSL 3.5.5, curl 8.24.0, zlib, cpp-httplib and nlohmann/json (see `NOTICE.txt` in the same folder). The BeamMP client mod, which the launcher downloads from BeamMP's servers when you join a server, is not distributed with the app. If you cannot obtain the source this way, ask the project (see the repository) and it will be sent to you.
