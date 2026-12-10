# Vendored ZeroFG

- Upstream: https://github.com/hy300leosquizz-ctrl/ZeroFG
- Tag v1.2.2, commit 7f7774937d338f91ffb383de3efecf30456e181b
- Licence: dual, Apache-2.0 OR GPL-2.0-or-later (LICENSE and LICENSE-GPL-2.0 kept). SkyNetEmu takes it under Apache-2.0
  (compatible with the app's GPL-3.0-only). The three BSD-3-Clause Xenia files (and their LICENSE-Xenia) live in upstream
  `host/xendroid/`, which is not vendored, so no BSD-3 notice is carried here.
- Copied: CMakeLists.txt, include/, src/, shaders/ (sources and prebuilt SPIR-V), tools/, README.md, INTEGRATION.md.
- Not copied: host/ (presenters, XenDroid, ARMSX2 glue), docs/, legacy/ (neither directory exists in this tree).
- Unmodified. Built with ZEROFG_PREBUILT_SHADERS=ON, so no shader tools are needed.
- Used through `app/src/main/cpp/winlator/renderer/vulkan/lsfg/vkr_zerofg.cpp` (Balanced mode only).
