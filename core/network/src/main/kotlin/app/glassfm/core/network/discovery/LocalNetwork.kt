package app.glassfm.core.network.discovery

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Локальная сеть телефона: интерфейс (wlan0, eth0, точка доступа), свой адрес и маска. */
data class LocalNetwork(val interfaceName: String, val address: Inet4Address, val prefix: Int) {
    /** Сеть шире /24 целиком — тысячи адресов и минуты ожидания; дальних найдёт mDNS. */
    private val scanned = prefix.coerceIn(24, 32)
    private val base = toLong(address) and (0xFFFFFFFFL shl (32 - scanned)) and 0xFFFFFFFFL

    /**
     * Кого опрашивать: подсеть /24 вокруг своего адреса (или меньше, если маска уже). Свой
     * адрес тоже: на телефоне бывают Termux и серверы в proot.
     */
    fun hosts(): List<Inet4Address> {
        val size = 1L shl (32 - scanned)
        // Адрес сети и широковещательный — не узлы (кроме сетей /31 и /32).
        val range = if (size <= 2) base until base + size else base + 1 until base + size - 1
        return range.map(::fromLong)
    }

    /** «192.168.1.0/24» — что именно проверяется. */
    val subnet: String get() = fromLong(base).hostAddress + "/$scanned"

    companion object {
        private fun toLong(a: Inet4Address) = a.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }

        private fun fromLong(v: Long) = InetAddress.getByAddress(ByteArray(4) { i -> (v ushr (24 - 8 * i)).toByte() }) as Inet4Address

        /** Не локальные сети: мобильная связь, VPN, служебные туннели. */
        private val SKIP = listOf("rmnet", "ccmni", "v4-", "clat", "tun", "ppp", "ipsec", "dummy", "ip6tnl", "sit", "lo")

        /** Порядок: Wi-Fi, Ethernet, точка доступа, USB-модем, остальное. */
        private fun rank(name: String) = when {
            name.startsWith("wlan") -> 0
            name.startsWith("eth") -> 1
            name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> 2
            name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("ncm") -> 3
            else -> 4
        }

        /** Сети, в которых можно искать серверы: частные IPv4 (192.168/16, 10/8, 172.16/12). */
        fun detect(): List<LocalNetwork> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { ni -> runCatching { ni.isUp && !ni.isLoopback && !ni.isPointToPoint }.getOrDefault(false) }
                .filter { ni -> SKIP.none { ni.name.startsWith(it) } }
                .flatMap { ni ->
                    ni.interfaceAddresses.mapNotNull { a ->
                        val ip = a.address as? Inet4Address ?: return@mapNotNull null
                        if (!ip.isSiteLocalAddress) return@mapNotNull null
                        LocalNetwork(ni.name, ip, a.networkPrefixLength.toInt())
                    }
                }
                .sortedBy { rank(it.interfaceName) }
        }.getOrDefault(emptyList())
    }
}
