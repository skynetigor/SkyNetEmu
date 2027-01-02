<p align="center">
  <img src="branding/banner.png" alt="SkyNetEmu" width="100%">
</p>

<h3 align="center">One Android app for Windows and Linux PC games. No PC, no streaming.</h3>

<p align="center">
  The games run on your phone or tablet itself. Sign in to Steam and install a game you own, or add one from your storage, and play.
</p>

<p align="center">
  <a href="https://github.com/skynetigor/SkyNetEmu/releases/latest"><b>Download</b></a> ·
  <a href="https://www.youtube.com/@SkyNetEmu"><b>Watch it run</b></a> ·
  <a href="https://t.me/SkyNetEmu"><b>Ask on Telegram</b></a>
</p>

<p align="center">
  Free and open source. Best on Snapdragon 8 Gen 2 or newer.
</p>

---

## Many PC platforms, one library

Many PC games come for more than one system, and the Windows version is not always the one that runs best on a phone. SkyNetEmu runs both Windows and Linux games, for x86 and ARM processors, so you can pick the version that works best. macOS games are next.

| Game made for | Status | How it runs |
| --- | --- | --- |
| **Windows x86 and x64** | ✅ Supported | Wine/Proton with Box64 or FEX |
| **Windows ARM64** | ✅ Supported | Wine/Proton, with no processor emulation |
| **Linux x86 and x64** | ✅ Supported | FEX or Box64 (32-bit games: FEX), no Wine needed |
| **Linux ARM64** | ✅ Supported, few games exist | Directly, with no processor emulation |
| **macOS ARM64 (Apple silicon)** | 🔜 Planned next | Not available yet |

You do not have to know which one you have. Pick the game's program, and the app detects the platform and prepares what it needs.

## Games that run

Measured on a RedMagic Astra 2 tablet (Snapdragon 8 Elite Gen 5), mostly at low settings and reduced resolution. Other devices will differ.

| Game | Platform | Status | Speed |
| --- | --- | --- | --- |
| BeamNG.drive 0.41 | Windows ARM64, Linux | ✅ Works | About 65 FPS without traffic; about 40 on West Coast with 6 cars (ARM64) |
| BeamNG.drive 0.40 | Linux | ✅ Works | About 73 FPS on West Coast without traffic (960x544) |
| BeamNG.drive 0.34 | Linux | ✅ Works | About 50 FPS on West Coast, parked, without traffic |
| Tomb Raider (2013) | Linux | ✅ Works | 88 FPS on average in the game's benchmark |
| Shadow of the Tomb Raider | Linux | ✅ Works | 45 to 57 FPS at about 1280x800 |
| Alien: Isolation | Linux | ✅ Works | 80 to 120 FPS at 1280x720 |
| Dead Island Definitive Edition | Linux | ✅ Works | 70 FPS or more at 1280x720 |
| Counter-Strike 2 | Linux | ✅ Works, needs Steam online | About 120 FPS alone on a map at 640x480; about 70 in a busy online match |
| Detroit: Become Human | Windows | 🟡 First chapter works, later ones not tested. Adreno 840 only, needs the driver "Turnip for Detroit" | Mostly 40 to 90 FPS at 1280x720 |
| Counter-Strike: Source | Linux | 🟡 Runs, online not tested | 350 to 400 FPS without bots |
| Euro Truck Simulator 2 | Linux | 🟡 Starts, driving not tested | |
| Metro Exodus | Linux | 🟡 Reaches the menu | |
| Rise of the Tomb Raider | Linux | 🔴 Starts, but gameplay is broken | |

"Works" means we started the game and played part of it, not that we finished it. Your game is not here? Try it and [tell us how it went](https://t.me/SkyNetEmu).

## Community-driven game adapters

A game adapter teaches SkyNetEmu about one game. It can bring fixes the game needs, on-screen controls made for it, and **game extensions that work out of the box**: turn on a switch in the game's settings, and the app sets up the rest.

| Game | Extension | What it adds |
| --- | --- | --- |
| BeamNG.drive | [BeamMP](https://beammp.com) | Multiplayer: drive with other people online |
| BeamNG.drive | [BeamNG.Earth](https://github.com/TecnaGamer/BeamNG.Earth) | The real world as a map, streamed while you drive |

Both are made by their own communities. See [BeamNG.drive on SkyNetEmu](docs/beamng.md) for what they need.

Adapters are open source and part of this repository, so anyone can improve one or add a new game. Send a [pull request](https://github.com/skynetigor/SkyNetEmu/pulls), or suggest a game or extension on [Telegram](https://t.me/SkyNetEmu).

## Will it run on my device?

You need **Android 9 or newer** on a 64-bit ARM device.

| Your device | What to expect |
| --- | --- |
| Snapdragon 8 Gen 2, 8 Gen 3, 8 Elite, 8 Elite Gen 5 | **Recommended.** The app picks a graphics driver for your GPU |
| Other Snapdragon with Adreno graphics | Lighter games will probably work |
| Exynos with Xclipse graphics | Experimental |
| Dimensity and other chips with Mali graphics | Experimental. Expect problems with some games |

Big games need a lot of memory: **12 GB of RAM or more** is best.

Tested on: RedMagic Astra 2, Samsung Galaxy Z Fold 8 Ultra, POCO F6, POCO F8 Pro and OnePlus 11.

## Install

1. **Download the APK** from the [latest release](https://github.com/skynetigor/SkyNetEmu/releases/latest). It is about 600 MB. Not sure which file? Take **vanilla**.
2. **Install it.** Google Play Protect may warn you because the app is built for an older Android version. Choose **More details**, then **Install anyway**.
3. **Open the app** and follow the setup. Linux games need one more download of about 1.2 GB, so use Wi-Fi.
4. **Add a game:** sign in to Steam in the library, or tap **Add game** and pick the game's program.

<details>
<summary><b>What are the other APK files for?</b></summary>

All of them are the same app. Only the package name differs: some phones give more performance to apps they know by name.

| File | Package name |
| --- | --- |
| `vanilla` | `com.skynetemu.dev` |
| `ludashi` | `com.ludashi.benchmark` |
| `antutu` | `com.antutu.ABenchMark` |
| `redmagic` | `com.tencent.ig` |

Each file installs as a separate app with its own games and settings, so choose one and stay with it. It cannot be installed beside the real app that uses the same package name.

</details>

## What you get

- **Steam built in:** sign in, see your library, download, pause, update and keep several versions of a game.
- **Settings prepared for you:** known games start with a prepared profile, and the graphics driver is chosen for your GPU.
- **Game extensions, ready to use:** community-driven adapters bring extras such as BeamMP multiplayer and BeamNG.Earth.
- **Smoother motion:** frame generation with the built-in ZeroFG engine, or with lsfg-vk and your own `Lossless.dll`.
- **Play your way:** on-screen controls, gamepad, or keyboard and mouse.
- **See what happens:** FPS, processor, graphics and memory on the screen while you play.
- **Room to tune:** every game has its own settings, and Wine, drivers and emulators update without a new APK.

## Good to know

- Not every game runs. Games that need kernel-level anti-cheat will not work.
- Big games make the device hot and use a lot of battery. The first start of a game can be slow.
- Steam Cloud does not sync the saves of every game yet. Back up saves you care about.

## Questions

<details>
<summary><b>Is it free?</b></summary>

Yes. The app is free and open source.

</details>

<details>
<summary><b>Do I need to own the games?</b></summary>

Yes. SkyNetEmu contains no games. Use your own copies, for example from your Steam library.

</details>

<details>
<summary><b>Do I need a PC or an internet connection?</b></summary>

You do not need a PC. You need the internet for the setup, for downloads and for online games. Steam games also need one online start before they can run offline, and some, like Counter-Strike 2, always need to be online.

</details>

<details>
<summary><b>Windows or Linux version: which one should I choose?</b></summary>

If the game is in the table above, use the platform listed there. If it is not, try both when the game has both.

</details>

<details>
<summary><b>How do I update without losing my games?</b></summary>

Install the new APK of the same kind (for example `vanilla` over `vanilla`) on top of the old one. Do not uninstall first: that deletes the app's data, which can include games and saves. Early prerelease builds were a separate app, so their games are not carried over.

</details>

<details>
<summary><b>My game crashes or shows a black screen. What now?</b></summary>

Start it once more, then try another graphics driver in the game's settings. If that does not help, ask on [Telegram](https://t.me/SkyNetEmu) or open an [issue](https://github.com/skynetigor/SkyNetEmu/issues). Tell us your device, the game and its version, and what you saw.

</details>

<details>
<summary><b>Does the app collect data?</b></summary>

Only if you allow it. It is off by default, and you can change it in Settings > Privacy. If you turn it on, the app sends your device model, which listed game and setup you used, speed, temperature, errors and a random ID. It never sends file names, logs or anything you type.

</details>

## Community

- **Telegram:** [@SkyNetEmu](https://t.me/SkyNetEmu)
- **YouTube:** [@SkyNetEmu](https://www.youtube.com/@SkyNetEmu)
- **Bugs:** [GitHub issues](https://github.com/skynetigor/SkyNetEmu/issues)

If SkyNetEmu runs your game, a star on GitHub helps other people find it.

## Building from source

Requirements: JDK 17, Android SDK 35 with NDK 29.0.14206865.

```sh
git clone --recursive https://github.com/skynetigor/SkyNetEmu.git
cd SkyNetEmu
./gradlew :app:assembleRelease
```

## Credits

Built on the work of [Winlator](https://github.com/brunodev85/winlator) (brunodev85), [Winlator Bionic](https://github.com/Pipetto-crypto/winlator) (Pipetto-crypto) and [Winlator Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi) (StevenMXZ), with ideas from [GameNative](https://github.com/utkarshdalal/GameNative). Thanks to the Wine, Box64, FEX, Mesa Turnip, DXVK, VKD3D-Proton, [lsfg-vk](https://github.com/PancakeTAS/lsfg-vk) and [ZeroFG](https://github.com/hy300leosquizz-ctrl/ZeroFG) projects.

## License

GPL-3.0-only, see [LICENSE](LICENSE). Third-party components and upstream attribution are listed in [NOTICE.md](NOTICE.md).

SkyNetEmu is not affiliated with Valve or with the makers of the games named here.
