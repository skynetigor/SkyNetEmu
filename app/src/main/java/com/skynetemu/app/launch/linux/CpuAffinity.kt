package com.skynetemu.app.launch.linux

/**
 * The CPU affinity mask of a container's core list ("4,5,6,7" is 0xf0), the same arithmetic as `ProcessHelper.getAffinityMask(String)`.
 * Repeated here because `ProcessHelper` loads a native library when the class initialises, so a plan that called it could not be built
 * on a JVM; a test holds the two equal for a list of odd inputs (negative, too big, trailing commas, text).
 */
object CpuAffinity {
    /** 0 for no list. A core number that is not a byte throws `NumberFormatException`, as the original does. */
    @JvmStatic
    fun mask(cpuList: String?): Int {
        if (cpuList == null || cpuList.isEmpty()) return 0
        var mask = 0
        // Java's String.split drops trailing empty parts, Kotlin's does not
        for (value in cpuList.split(",").dropLastWhile { it.isEmpty() }) {
            val index = java.lang.Byte.parseByte(value)
            mask = mask or Math.pow(2.0, index.toDouble()).toInt()
        }
        return mask
    }
}
