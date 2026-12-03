package com.whitewolf.ggsound

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    fun getLocalIpAddress(): String {
        return try {
            val candidates = mutableListOf<Pair<String, Int>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "یافت نشد"
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue

                val name = ni.name.lowercase()
                val isVpn = name.contains("tun") || name.contains("tap") || name.contains("ppp") || name.contains("wg")
                val isWifi = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap")

                var score = 0
                if (!isVpn) score += 100
                if (isWifi) score += 50

                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        candidates.add(ip to score)
                    }
                }
            }
            candidates.maxByOrNull { it.second }?.first ?: "یافت نشد"
        } catch (_: Exception) {
            "خطا در خواندن IP"
        }
    }
}
