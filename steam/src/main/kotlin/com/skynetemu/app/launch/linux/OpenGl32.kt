package com.skynetemu.app.launch.linux

/** What a 32-bit x86 program needs in its environment to draw with OpenGL on the GPU (the root filesystem's i386 Mesa, Zink over the 32-bit Vulkan thunk). */
object OpenGl32 {
    /** The session variable that holds the container's choice of the graphics card's maker (`linuxGlVendor`). */
    const val VENDOR = "SKY_FEX_GL_VENDOR"

    /**
     * A program that makes its context with glXCreateContext asks for a compatibility profile; the container's usual version override (3.3) is a core one, which fails as
     * GLXBadFBConfig. Feral's ports choose their workarounds and defaults by the maker's name: as "Mesa / zink / Adreno" Tomb Raider (2013) ran at its lowest settings and drew
     * black patches on lit surfaces; as an NVIDIA card it draws as intended. (Mesa reads its driconf options from the environment too.)
     */
    @JvmStatic
    fun environment(vendor: String?): Map<String, String> {
        val env = linkedMapOf("MESA_LOADER_DRIVER_OVERRIDE" to "zink", "GALLIUM_DRIVER" to "zink", "MESA_GL_VERSION_OVERRIDE" to "4.6COMPAT", "MESA_GLSL_VERSION_OVERRIDE" to "460")
        when (vendor) {
            "nvidia" -> {
                env["force_gl_vendor"] = "NVIDIA Corporation"
                env["force_gl_renderer"] = "NVIDIA GeForce GTX 1060 6GB/PCIe/SSE2"
            }
            "amd" -> {
                env["force_gl_vendor"] = "AMD"
                env["force_gl_renderer"] = "AMD Radeon RX 580 Series (radeonsi, polaris10, LLVM 19.1.1, DRM 3.59, 6.8.0)"
            }
        }
        return env
    }
}
