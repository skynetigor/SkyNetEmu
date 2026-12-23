package com.skynetemu.games.beamng.earth

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * The name servers a program in FEX's root filesystem resolves with. The root filesystem has no `/etc/resolv.conf` (Android has no such file
 * and a glibc program cannot ask Android's resolver), so a Python or C program there cannot look up a name. For a session that starts
 * BeamNG.Earth the file is written from what Android uses right now (the active network's DNS servers), at every session start, so it
 * follows the network the device is on; no other session gets one.
 */
object EarthDns {
    /** The last resort when Android names no server and the network has no gateway either. */
    private const val FALLBACK = "8.8.8.8"

    /** The DNS servers of the active network, else its default gateway (a router answers DNS), else [FALLBACK]. At most three. */
    @JvmStatic
    fun servers(context: Context): List<String> {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val properties = manager.activeNetwork?.let { manager.getLinkProperties(it) }
        val dns = properties?.dnsServers.orEmpty().mapNotNull { usable(it) }
        if (dns.isNotEmpty()) return dns.take(3)
        val gateways = properties?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway }.mapNotNull { usable(it) }
        if (gateways.isNotEmpty()) return gateways.take(2)
        return listOf(FALLBACK)
    }

    /** The text of the address a resolver can use, or null: a loopback, link-local or unspecified address is not one a program can reach. */
    private fun usable(address: InetAddress): String? {
        if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress || address.isMulticastAddress) return null
        return when (address) {
            is Inet4Address, is Inet6Address -> address.hostAddress?.substringBefore('%')
            else -> null
        }
    }

    /** Replaces `<rootfs>/etc/resolv.conf` (a stale file or link of an earlier session included) with [servers]. */
    @JvmStatic
    @Throws(IOException::class)
    fun write(rootfsDir: File, servers: List<String>) {
        val etc = File(rootfsDir, "etc")
        etc.mkdirs()
        val file = File(etc, "resolv.conf")
        val temp = File(etc, "resolv.conf.new")
        temp.writeText(servers.joinToString("") { "nameserver $it\n" } + "options timeout:2 attempts:2\n")
        if (file.exists() || java.nio.file.Files.isSymbolicLink(file.toPath())) file.delete()
        if (!temp.renameTo(file)) throw IOException("cannot write " + file.path)
    }
}
