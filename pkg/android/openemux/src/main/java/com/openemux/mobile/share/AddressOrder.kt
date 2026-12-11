package com.openemux.mobile.share

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Which of a peer's addresses to try first (spec §6, issue 1365): the ones on a
 * subnet of one of this phone's own interfaces, then the rest in the order the
 * peer list gave. A computer advertises its LAN address next to bridges no phone
 * can reach; the one on the phone's own Wi-Fi subnet is the one that answers.
 */
object AddressOrder {
    /** One of this device's networks: [address] with a [prefix]-bit mask. */
    data class Network(val address: ByteArray, val prefix: Int) {
        fun contains(other: ByteArray): Boolean {
            if (other.size != address.size || prefix < 0 || prefix > address.size * 8) return false
            var bits = prefix
            for (i in address.indices) {
                if (bits <= 0) return true
                val mask = if (bits >= 8) 0xFF else (0xFF shl (8 - bits)) and 0xFF
                if ((address[i].toInt() and mask) != (other[i].toInt() and mask)) return false
                bits -= 8
            }
            return true
        }

        override fun equals(other: Any?) = other is Network && address.contentEquals(other.address) && prefix == other.prefix
        override fun hashCode() = address.contentHashCode() * 31 + prefix
    }

    /** [addresses] with the ones on one of [networks] first, the order kept otherwise. */
    fun reachableFirst(addresses: List<String>, networks: List<Network>): List<String> {
        val (local, rest) = addresses.partition { address ->
            val bytes = literal(address) ?: return@partition false
            networks.any { it.contains(bytes) }
        }
        return local + rest
    }

    /** The IPv4 networks of this device's interfaces that are up; empty when they cannot be read. */
    fun localNetworks(
        interfaces: () -> List<NetworkInterface> = { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() },
    ): List<Network> = try {
        interfaces()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { entry -> (entry.address as? Inet4Address)?.let { Network(it.address, entry.networkPrefixLength.toInt()) } }
    } catch (_: Exception) {
        emptyList()
    }

    /** The bytes of an IPv4 or IPv6 literal; null for anything else, never a DNS lookup. */
    fun literal(address: String): ByteArray? {
        val ipv4 = address.split('.')
        if (ipv4.size == 4) {
            val bytes = ipv4.map { part -> part.toIntOrNull()?.takeIf { part.length in 1..3 && it in 0..255 } ?: return null }
            return ByteArray(4) { bytes[it].toByte() }
        }
        if (':' !in address || address.any { !(it.isLetterOrDigit() || it in ":.%") }) return null
        return try {
            InetAddress.getByName(address.substringBefore('%')).address
        } catch (_: Exception) {
            null
        }
    }
}
