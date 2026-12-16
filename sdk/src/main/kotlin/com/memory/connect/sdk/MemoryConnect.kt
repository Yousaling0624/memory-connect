package com.memory.connect.sdk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.security.MessageDigest

class MemoryException(
    val code: String,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

object MemoryConnect {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun isInstalled(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                MemoryContract.APP_PACKAGE,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(MemoryContract.APP_PACKAGE, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun callerCertificateSha256(context: Context): String {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        val signature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners?.firstOrNull()
                ?: packageInfo.signingInfo?.signingCertificateHistory?.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures?.firstOrNull()
        } ?: throw MemoryException("no_signature", "无法读取调用方应用签名")
        return MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun buildAccessRequestIntent(
        context: Context,
        requestedScopes: Set<MemoryScope>,
        clientName: String? = null,
    ): Intent {
        val appName = try {
            val info = context.applicationInfo
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            context.packageName
        }
        val extras = Bundle().apply {
            putString(MemoryContract.KEY_CLIENT_NAME, clientName?.takeIf { it.isNotBlank() } ?: appName)
            putStringArrayList(
                MemoryContract.KEY_REQUESTED_SCOPES,
                ArrayList(MemoryScope.toWire(requestedScopes.ifEmpty { setOf(MemoryScope.BASIC) })),
            )
        }
        val result = call(context, MemoryContract.METHOD_CREATE_ACCESS_REQUEST, extras)
        val requestId = result.getString(MemoryContract.KEY_REQUEST_ID)
            ?: throw MemoryException("request_failed", "Memory Connect 未能创建授权请求")
        return Intent(MemoryContract.ACTION_REQUEST_ACCESS).apply {
            setClassName(MemoryContract.APP_PACKAGE, MemoryContract.CONSENT_ACTIVITY)
            putExtra(MemoryContract.EXTRA_REQUEST_ID, requestId)
        }
    }

    fun parseAccessResult(resultCode: Int, data: Intent?): AccessResult? {
        if (data == null) return null
        return AccessResult(
            granted = resultCode == Activity.RESULT_OK &&
                data.getBooleanExtra(MemoryContract.EXTRA_GRANTED, false),
            scopes = data.getStringArrayListExtra(MemoryContract.EXTRA_GRANTED_SCOPES).orEmpty(),
        )
    }

    suspend fun getGrant(context: Context): GrantDto? = withContext(Dispatchers.IO) {
        val result = call(context, MemoryContract.METHOD_GET_GRANT, Bundle())
        if (!result.getBoolean(MemoryContract.KEY_FOUND, false)) return@withContext null
        json.decodeFromString<GrantDto>(result.getString(MemoryContract.KEY_JSON)!!)
    }

    suspend fun searchMemories(
        context: Context,
        query: String? = null,
        collectionId: String? = null,
        limit: Int = 20,
        offset: Int = 0,
    ): MemoryPageDto = withContext(Dispatchers.IO) {
        val extras = Bundle().apply {
            putString(MemoryContract.KEY_QUERY, query)
            putString(MemoryContract.KEY_COLLECTION_ID, collectionId)
            putInt(MemoryContract.KEY_LIMIT, limit.coerceIn(1, 100))
            putInt(MemoryContract.KEY_OFFSET, offset.coerceAtLeast(0))
        }
        val result = call(context, MemoryContract.METHOD_SEARCH_MEMORIES, extras)
        json.decodeFromString<MemoryPageDto>(result.getString(MemoryContract.KEY_JSON)!!)
    }

    suspend fun getMemory(context: Context, uid: String): MemoryDto? = withContext(Dispatchers.IO) {
        val extras = Bundle().apply { putString(MemoryContract.KEY_MEMORY_UID, uid) }
        val result = call(context, MemoryContract.METHOD_GET_MEMORY, extras)
        if (!result.getBoolean(MemoryContract.KEY_FOUND, false)) return@withContext null
        json.decodeFromString<MemoryDto>(result.getString(MemoryContract.KEY_JSON)!!)
    }

    suspend fun listCollections(context: Context): CollectionListDto = withContext(Dispatchers.IO) {
        val result = call(context, MemoryContract.METHOD_LIST_COLLECTIONS, Bundle())
        json.decodeFromString<CollectionListDto>(result.getString(MemoryContract.KEY_JSON)!!)
    }

    suspend fun listRecords(
        context: Context,
        dataset: String,
        limit: Int = 50,
        offset: Int = 0,
    ): DatasetPageDto = withContext(Dispatchers.IO) {
        require(dataset in MemoryContract.DATASETS) { "Unsupported dataset: $dataset" }
        val extras = Bundle().apply {
            putString(MemoryContract.KEY_DATASET, dataset)
            putInt(MemoryContract.KEY_LIMIT, limit.coerceIn(1, 200))
            putInt(MemoryContract.KEY_OFFSET, offset.coerceAtLeast(0))
        }
        val result = call(context, MemoryContract.METHOD_LIST_RECORDS, extras)
        json.decodeFromString<DatasetPageDto>(result.getString(MemoryContract.KEY_JSON)!!)
    }

    suspend fun openMedia(context: Context, mediaId: String): InputStream =
        withContext(Dispatchers.IO) {
            val uri = Uri.Builder()
                .scheme("content")
                .authority(MemoryContract.AUTHORITY)
                .appendPath("media")
                .appendPath(mediaId)
                .build()
            context.contentResolver.openInputStream(uri)
                ?: throw MemoryException("media_not_found", "无法打开媒体文件")
        }

    private fun call(context: Context, method: String, extras: Bundle): Bundle {
        val uri = Uri.parse("content://${MemoryContract.AUTHORITY}")
        val result = context.contentResolver.call(uri, method, null, extras)
            ?: throw MemoryException("no_response", "Memory Connect 未返回结果")
        val error = result.getString(MemoryContract.KEY_ERROR)
        if (error != null) {
            val code = result.getString(MemoryContract.KEY_ERROR_CODE) ?: "unknown"
            if (code == "permission_denied" || code == "no_grant") {
                throw SecurityException(error)
            }
            throw MemoryException(code, error)
        }
        return result
    }
}

