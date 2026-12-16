package com.memory.connect.mcp

import com.memory.connect.data.McpConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NetworkConfigResolverTest {
    @Test
    fun publicBaseUrlNormalizesTrailingSlash() {
        assertEquals(
            "https://memory.example.com:8443",
            NetworkConfigResolver.normalizePublicBase("HTTPS://Memory.Example.com:8443/"),
        )
    }

    @Test
    fun publicBaseUrlRejectsSubpathAndUserInfo() {
        assertThrows(IllegalArgumentException::class.java) {
            NetworkConfigResolver.normalizePublicBase("https://example.com/memory")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkConfigResolver.normalizePublicBase("https://user:credential@example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkConfigResolver.normalizePublicBase("ftp://example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkConfigResolver.normalizePublicBase("http://example.com")
        }
        assertEquals(
            "http://127.0.0.1:8765",
            NetworkConfigResolver.normalizePublicBase("http://127.0.0.1:8765/"),
        )
    }

    @Test
    fun loopbackOnlyConfigStaysOnLoopback() {
        assertEquals(
            listOf("http://127.0.0.1:8765"),
            NetworkConfigResolver.resolveBaseUrls(McpConfig(port = 8765, allowLan = false)),
        )
    }

    @Test
    fun publicBaseTakesPriorityOverLanAddresses() {
        assertEquals(
            listOf("https://memory.example.com"),
            NetworkConfigResolver.resolveBaseUrls(
                McpConfig(allowLan = true, publicBaseUrl = "https://memory.example.com/"),
            ),
        )
    }
}
