package com.memory.connect.mcp

import com.memory.connect.data.McpConfig
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI

object NetworkConfigResolver {
    fun resolveBaseUrls(config: McpConfig): List<String> {
        val configured = config.publicBaseUrl.trim().trimEnd('/')
        if (configured.isNotEmpty()) return listOf(normalizePublicBase(configured))
        val port = config.port.coerceIn(1024, 65535)
        if (!config.allowLan) return listOf("http://127.0.0.1:$port")
        val ips = localIpv4Addresses()
        val urls = ips.map { "http://$it:$port" }.toMutableList()
        if ("http://127.0.0.1:$port" !in urls) urls += "http://127.0.0.1:$port"
        return urls
    }

    fun normalizePublicBase(raw: String): String {
        val uri = URI(raw)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "https" || scheme == "http") { "公网地址必须以 http:// 或 https:// 开头" }
        val host = uri.host?.lowercase()
        require(!host.isNullOrBlank()) { "公网地址缺少主机名" }
        val loopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        require(scheme == "https" || loopback) {
            "公网地址必须使用 https://；本机调试可使用 http://127.0.0.1"
        }
        require(uri.userInfo == null && uri.fragment == null) { "公网地址不能包含用户信息或片段" }
        val path = uri.path.orEmpty().trimEnd('/')
        require(path.isEmpty()) { "公网地址暂时不支持子路径，请填写到域名/端口" }
        val portPart = if (uri.port == -1) "" else ":${uri.port}"
        return "$scheme://$host$portPart"
    }

    fun localIpv4Addresses(): List<String> {
        val found = ArrayList<Pair<Int, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        for (networkInterface in interfaces) {
            if (!networkInterface.isUp || networkInterface.isLoopback) continue
            for (address in networkInterface.inetAddresses) {
                if (address !is Inet4Address || address.isLoopbackAddress || address.isLinkLocalAddress) continue
                val ip = address.hostAddress ?: continue
                // Prefer ordinary LAN addresses, then CGNAT/Tailscale, VPN and other interfaces.
                val priority = when {
                    address.isSiteLocalAddress -> 0
                    ip.startsWith("100.") -> 1
                    else -> 2
                }
                found += priority to ip
            }
        }
        return found.distinctBy { it.second }.sortedBy { it.first }.map { it.second }
    }
}

