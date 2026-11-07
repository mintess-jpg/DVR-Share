package com.mintess.dvr

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.Locale

data class Addr(val iface: String, val ip: String)

object Net {

    // Mobile-data and virtual interfaces cannot be reached from a phone.
    private val ignored = listOf(
        "rmnet", "ccmni", "pdp", "dummy", "tun", "ppp", "v4-", "clat", "ifb", "sit", "ip6"
    )

    fun addresses(): List<Addr> {
        val out = ArrayList<Addr>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return out
            for (ni in Collections.list(interfaces)) {
                if (!ni.isUp || ni.isLoopback) continue
                val name = ni.name ?: continue
                val lower = name.lowercase(Locale.ROOT)
                if (ignored.any { lower.startsWith(it) }) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress) {
                        val host = a.hostAddress ?: continue
                        out.add(Addr(name, host))
                    }
                }
            }
        } catch (_: Exception) {
            // ignore, return what we have
        }
        return out.sortedBy { rank(it.iface) }
    }

    private fun rank(name: String): Int {
        val l = name.lowercase(Locale.ROOT)
        return when {
            l.startsWith("wlan") -> 0
            l.startsWith("ap") || l.startsWith("swlan") -> 1
            l.startsWith("eth") -> 2
            l.startsWith("rndis") || l.startsWith("usb") -> 3
            else -> 4
        }
    }

    fun label(name: String): String {
        val l = name.lowercase(Locale.ROOT)
        return when {
            l.startsWith("wlan") -> "Wi-Fi ($name)"
            l.startsWith("ap") || l.startsWith("swlan") -> "Hotspot ($name)"
            l.startsWith("eth") -> "Ethernet ($name)"
            l.startsWith("rndis") || l.startsWith("usb") -> "USB tethering ($name)"
            else -> name
        }
    }
}

object Fmt {
    fun size(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var i = -1
        do {
            value /= 1024.0
            i++
        } while (value >= 1024.0 && i < units.size - 1)
        return String.format(Locale.US, "%.1f %s", value, units[i])
    }
}
