package com.memory.connect

import android.app.Application
import android.content.Context
import com.memory.connect.access.AccessRepository
import com.memory.connect.archive.ArchiveManager
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.MemoDatabase
import com.memory.connect.data.SecretVault
import com.memory.connect.extract.ColorOsExtractor
import com.memory.connect.mcp.McpRuntimeController
import com.memory.connect.sync.MemorySyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MemoryApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }
}

class AppGraph(context: Context) {
    private val appContext = context.applicationContext
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database = MemoDatabase(appContext)
    val preferences = AppPreferences(appContext)
    val vault = SecretVault()
    val library = LibraryRepository(appContext, database, preferences)
    val access = AccessRepository(database, vault)
    val archive = ArchiveManager(appContext, library, preferences)
    val extractor = ColorOsExtractor(appContext)
    val sync = MemorySyncManager(extractor, library, preferences)
    val mcp = McpRuntimeController(appContext, library, access, preferences)

    companion object {
        fun from(context: Context): AppGraph =
            (context.applicationContext as MemoryApplication).graph
    }
}

