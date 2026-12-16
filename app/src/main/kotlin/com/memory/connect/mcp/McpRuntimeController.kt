package com.memory.connect.mcp

import android.content.Context
import com.memory.connect.access.AccessRepository
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.McpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.BindException

data class McpServerState(
    val running: Boolean = false,
    val starting: Boolean = false,
    val baseUrls: List<String> = emptyList(),
    val canonicalBaseUrl: String? = null,
    val error: String? = null,
)

class McpRuntimeController(
    private val context: Context,
    private val library: LibraryRepository,
    private val access: AccessRepository,
    private val preferences: AppPreferences,
) {
    private val mutex = Mutex()
    private var server: McpHttpServer? = null
    private val _state = MutableStateFlow(
        McpServerState(
            canonicalBaseUrl = runCatching { NetworkConfigResolver.resolveBaseUrls(preferences.mcpConfig).first() }
                .getOrNull(),
        ),
    )
    val state: StateFlow<McpServerState> = _state.asStateFlow()

    suspend fun startServer(): Boolean = mutex.withLock {
        if (server != null) return true
        _state.value = McpServerState(starting = true)
        val config = preferences.mcpConfig.copy(enabled = true)
        preferences.mcpConfig = config
        try {
            val baseUrls = withContext(Dispatchers.IO) { NetworkConfigResolver.resolveBaseUrls(config) }
            val newServer = McpHttpServer(library, access, config, baseUrls)
            withContext(Dispatchers.IO) { newServer.start() }
            server = newServer
            _state.value = McpServerState(
                running = true,
                baseUrls = baseUrls,
                canonicalBaseUrl = baseUrls.first(),
            )
            true
        } catch (error: Throwable) {
            preferences.mcpConfig = preferences.mcpConfig.copy(enabled = false)
            val bind = generateSequence(error) { it.cause }.any { it is BindException }
            val message = when {
                bind -> "端口 ${config.port} 已被占用，请在共享设置中更换端口"
                error.message?.contains("Address already in use", ignoreCase = true) == true ->
                    "端口 ${config.port} 已被占用，请在共享设置中更换端口"
                else -> "MCP 服务启动失败：${error.message ?: "未知错误"}"
            }
            _state.value = McpServerState(error = message)
            false
        }
    }

    suspend fun stopServer(disable: Boolean = true): Unit = mutex.withLock {
        runCatching { withContext(Dispatchers.IO) { server?.stop() } }
        server = null
        if (disable) {
            preferences.mcpConfig = preferences.mcpConfig.copy(enabled = false)
        }
        val config = preferences.mcpConfig
        val base = runCatching { NetworkConfigResolver.resolveBaseUrls(config).first() }.getOrNull()
        _state.value = McpServerState(canonicalBaseUrl = base)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun refreshBaseUrls() {
        if (_state.value.running) return
        val base = runCatching { NetworkConfigResolver.resolveBaseUrls(preferences.mcpConfig).first() }.getOrNull()
        _state.value = _state.value.copy(canonicalBaseUrl = base)
    }
}

