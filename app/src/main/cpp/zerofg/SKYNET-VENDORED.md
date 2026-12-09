# Vendored ZeroFG (spike)

- Upstream: https://github.com/hy300leosquizz-ctrl/ZeroFG
- Tag v1.2.2, commit 7f7774937d338f91ffb383de3efecf30456e181b
- Licence: dual, Apache-2.0 OR GPL-2.0-or-later (LICENSE, LICENSE-GPL-2.0 kept). The Xenia BSD files live in
  upstream `host/`, which is not vendored here.
- Copied: CMakeLists.txt, include/, src/, shaders/ (sources and prebuilt SPIR-V), tools/, README.md, INTEGRATION.md.
- Not copied: host/ (presenters, XenDroid, ARMSX2 glue), docs/, legacy.
- Unmodified. Built with ZEROFG_PREBUILT_SHADERS=ON, so no shader tools are needed.
