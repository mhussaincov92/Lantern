package com.localchat.app

internal data class LanIpv4HostRange(
    val hosts: List<String>,
    val availableHostCount: Long,
    val truncated: Boolean,
    val prefixLength: Int
)

/**
 * Computes scan targets from the actual IPv4 prefix. Very large LANs are capped
 * to a local window so a /16 does not unexpectedly create hundreds of thousands
 * of HTTP probes.
 */
internal object LanIpv4Subnet {
    const val DEFAULT_MAX_HOSTS = 1024

    fun hosts(
        address: String,
        prefixLength: Int,
        maxHosts: Int = DEFAULT_MAX_HOSTS
    ): LanIpv4HostRange? {
        if (prefixLength !in 0..32 || maxHosts < 1) return null
        val octets = address.split('.').map { label ->
            if (label.isEmpty() || (label.length > 1 && label.startsWith('0')) ||
                !label.all(Char::isDigit)
            ) return null
            label.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        if (octets.size != 4) return null
        val ip = octets.fold(0L) { value, octet ->
            (value shl 8) or octet.toLong()
        }

        val mask = when (prefixLength) {
            0 -> 0L
            else -> (0xffff_ffffL shl (32 - prefixLength)) and 0xffff_ffffL
        }
        val network = ip and mask
        val broadcast = network or (mask xor 0xffff_ffffL)

        val first = when (prefixLength) {
            32 -> ip
            31 -> network
            else -> network + 1L
        }
        val last = when (prefixLength) {
            32 -> ip
            31 -> broadcast
            else -> broadcast - 1L
        }
        if (last < first) {
            return LanIpv4HostRange(emptyList(), 0L, false, prefixLength)
        }

        val available = (last - first + 1L).coerceAtLeast(0L)
        val localIsUsable = ip in first..last
        val scanAvailable = (available - if (localIsUsable) 1L else 0L).coerceAtLeast(0L)
        val truncated = scanAvailable > maxHosts
        val windowCount = minOf(available, maxHosts.toLong() + if (localIsUsable) 1L else 0L).toInt()

        val centre = ip.coerceIn(first, last)
        var start = (centre - windowCount / 2L).coerceAtLeast(first)
        val end = (start + windowCount - 1L).coerceAtMost(last)
        start = (end - windowCount + 1L).coerceAtLeast(first)

        val result = ArrayList<String>(minOf(scanAvailable, maxHosts.toLong()).toInt())
        var current = start
        while (current <= end && result.size < maxHosts) {
            if (current != ip) result += formatIpv4(current)
            current++
        }

        return LanIpv4HostRange(
            hosts = result,
            availableHostCount = scanAvailable,
            truncated = truncated,
            prefixLength = prefixLength
        )
    }

    private fun formatIpv4(value: Long): String =
        listOf(24, 16, 8, 0).joinToString(".") { shift ->
            ((value shr shift) and 0xffL).toString()
        }
}
