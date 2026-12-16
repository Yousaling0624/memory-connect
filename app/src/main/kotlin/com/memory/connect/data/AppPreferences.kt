package com.memory.connect.data

import android.content.Context
import com.memory.connect.util.AppJson

class AppPreferences(
    context: Context,
    preferenceName: String = PREFERENCES_NAME,
) {
    private val prefs = context.applicationContext
        .getSharedPreferences(preferenceName, Context.MODE_PRIVATE)

    var mcpConfig: McpConfig
        get() = decodeMcp(prefs.getString(KEY_MCP_CONFIG, null))
        set(value) = prefs.edit().putString(KEY_MCP_CONFIG, AppJson.encodeToString(McpConfig.serializer(), value)).apply()

    var dynamicColor: Boolean
        get() = prefs.getBoolean(KEY_DYNAMIC_COLOR, true)
        set(value) = prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()

    var onboardingSeen: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_SEEN, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_SEEN, value).apply()

    var extractionMeta: ExtractionMeta?
        get() = prefs.getString(KEY_EXTRACTION_META, null)?.let {
            runCatching { AppJson.decodeFromString(ExtractionMeta.serializer(), it) }.getOrNull()
        }
        set(value) {
            if (value == null) {
                prefs.edit().remove(KEY_EXTRACTION_META).apply()
            } else {
                prefs.edit()
                    .putString(KEY_EXTRACTION_META, AppJson.encodeToString(ExtractionMeta.serializer(), value))
                    .apply()
            }
        }

    private fun decodeMcp(raw: String?): McpConfig {
        if (raw.isNullOrBlank()) return McpConfig()
        return runCatching { AppJson.decodeFromString(McpConfig.serializer(), raw) }.getOrDefault(McpConfig())
    }

    private companion object {
        const val PREFERENCES_NAME = "memory_preferences"
        const val KEY_MCP_CONFIG = "mcp_config"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_ONBOARDING_SEEN = "onboarding_seen"
        const val KEY_EXTRACTION_META = "extraction_meta"
    }
}

