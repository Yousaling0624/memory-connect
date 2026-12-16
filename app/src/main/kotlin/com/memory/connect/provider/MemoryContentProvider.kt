package com.memory.connect.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.memory.connect.AppGraph
import com.memory.connect.access.AccessRepository
import com.memory.connect.data.ClientRecord
import com.memory.connect.data.LibraryRepository
import com.memory.connect.sdk.GrantDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryContract
import com.memory.connect.sdk.MemoryConnect
import com.memory.connect.util.PackageSignatures
import java.io.FileNotFoundException

class MemoryContentProvider : ContentProvider() {
    private lateinit var graph: AppGraph

    override fun onCreate(): Boolean {
        graph = AppGraph.from(requireNotNull(context))
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = throw UnsupportedOperationException("Memory Connect 只提供 SDK/ContentProvider.call 接口")

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Memory Connect 是只读数据源")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Memory Connect 是只读数据源")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Memory Connect 是只读数据源")

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        return try {
            when (method) {
                MemoryContract.METHOD_CREATE_ACCESS_REQUEST -> createAccessRequest(extras ?: Bundle())
                MemoryContract.METHOD_GET_GRANT -> getGrantBundle()
                MemoryContract.METHOD_SEARCH_MEMORIES -> searchMemories(extras ?: Bundle())
                MemoryContract.METHOD_GET_MEMORY -> getMemory(extras ?: Bundle())
                MemoryContract.METHOD_LIST_COLLECTIONS -> listCollections()
                MemoryContract.METHOD_LIST_RECORDS -> listRecords(extras ?: Bundle())
                else -> errorBundle("unknown_method", "不支持的接口：$method")
            }
        } catch (error: ProviderDenied) {
            errorBundle(error.code, error.message ?: "没有读取权限")
        } catch (_: Throwable) {
            errorBundle("internal_error", "Memory Connect 处理请求失败")
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("媒体只允许只读访问")
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != "media") throw FileNotFoundException("无效的媒体地址")
        val mediaId = segments[1]
        val principal = requireGrant(MediaAccessNeeded)
        if (MemoryScope.MEDIA !in principal.scopes) {
            log(principal, "open_media", mediaId, "denied")
            throw SecurityException("此应用未获授权读取媒体文件")
        }
        val row = graph.library.getMediaRow(mediaId) ?: run {
            log(principal, "open_media", mediaId, "not_found")
            throw FileNotFoundException("媒体文件不存在")
        }
        val file = graph.library.mediaFile(row) ?: run {
            log(principal, "open_media", mediaId, "not_found")
            throw FileNotFoundException("媒体文件不存在")
        }
        log(principal, "open_media", mediaId, "ok")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun getGrantBundle(): Bundle {
        val grant = findCallerGrant()
        if (grant == null) return Bundle().apply { putBoolean(MemoryContract.KEY_FOUND, false) }
        val dto = GrantDto(
            packageName = grant.client.packageName.orEmpty(),
            clientName = grant.client.name,
            scopes = MemoryScope.toWire(grant.scopes),
            grantedAt = grant.client.createdAt,
            lastUsedAt = grant.client.lastUsedAt,
            certSha256 = grant.client.certSha256.orEmpty(),
        )
        return Bundle().apply {
            putBoolean(MemoryContract.KEY_FOUND, true)
            putString(MemoryContract.KEY_JSON, MemoryConnect.json.encodeToString(GrantDto.serializer(), dto))
        }
    }

    private fun createAccessRequest(extras: Bundle): Bundle {
        val context = requireNotNull(context)
        val callerUid = Binder.getCallingUid()
        val packages = context.packageManager.getPackagesForUid(callerUid).orEmpty()
        val packageName = packages.firstOrNull()
            ?: throw ProviderDenied("invalid_caller", "无法识别调用方应用")
        val cert = PackageSignatures.sha256(context.packageManager, packageName)
            ?: throw ProviderDenied("invalid_caller", "无法读取调用方签名")
        val requestedRaw = extras.getStringArrayList(MemoryContract.KEY_REQUESTED_SCOPES).orEmpty()
        val parsed = MemoryScope.parseAll(requestedRaw)
        if (requestedRaw.isNotEmpty() && parsed.isEmpty()) {
            throw ProviderDenied("invalid_argument", "请求的权限范围无效")
        }
        val request = graph.access.createAccessRequest(
            packageName = packageName,
            certSha256 = cert,
            clientName = extras.getString(MemoryContract.KEY_CLIENT_NAME).orEmpty(),
            scopes = parsed.ifEmpty { setOf(MemoryScope.BASIC) },
        )
        return Bundle().apply { putString(MemoryContract.KEY_REQUEST_ID, request.id) }
    }

    private fun searchMemories(extras: Bundle): Bundle {
        val principal = requireGrant(BasicAccessNeeded)
        val query = extras.getString(MemoryContract.KEY_QUERY)
        val collectionId = extras.getString(MemoryContract.KEY_COLLECTION_ID)
        val limit = extras.getInt(MemoryContract.KEY_LIMIT, 20)
        val offset = extras.getInt(MemoryContract.KEY_OFFSET, 0)
        val page = graph.library.searchMemories(
            query = query,
            collectionId = collectionId,
            limit = limit,
            offset = offset,
            scopes = principal.scopes,
        )
        log(principal, "search_memories", collectionId, "ok")
        return Bundle().apply {
            putString(MemoryContract.KEY_JSON, MemoryConnect.json.encodeToString(com.memory.connect.sdk.MemoryPageDto.serializer(), page))
        }
    }

    private fun getMemory(extras: Bundle): Bundle {
        val principal = requireGrant(BasicAccessNeeded)
        val uid = extras.getString(MemoryContract.KEY_MEMORY_UID).orEmpty()
        val memory = graph.library.getMemory(uid, principal.scopes)
        log(principal, "get_memory", uid, if (memory == null) "not_found" else "ok")
        return Bundle().apply {
            putBoolean(MemoryContract.KEY_FOUND, memory != null)
            if (memory != null) {
                putString(MemoryContract.KEY_JSON, MemoryConnect.json.encodeToString(com.memory.connect.sdk.MemoryDto.serializer(), memory))
            }
        }
    }

    private fun listCollections(): Bundle {
        val principal = requireGrant(BasicAccessNeeded)
        val collections = graph.library.listCollections()
        log(principal, "list_collections", null, "ok")
        return Bundle().apply {
            putString(MemoryContract.KEY_JSON, MemoryConnect.json.encodeToString(com.memory.connect.sdk.CollectionListDto.serializer(), collections))
        }
    }

    private fun listRecords(extras: Bundle): Bundle {
        val principal = requireGrant(SensitiveAccessNeeded)
        if (MemoryScope.SENSITIVE !in principal.scopes) {
            log(principal, "list_records", extras.getString(MemoryContract.KEY_DATASET), "denied")
            throw ProviderDenied("permission_denied", "此应用未获授权读取敏感信息")
        }
        val dataset = extras.getString(MemoryContract.KEY_DATASET).orEmpty()
        if (dataset !in MemoryContract.DATASETS) throw ProviderDenied("invalid_argument", "不支持的数据集")
        val limit = extras.getInt(MemoryContract.KEY_LIMIT, 50)
        val offset = extras.getInt(MemoryContract.KEY_OFFSET, 0)
        val page = graph.library.listDataset(dataset, limit, offset)
        log(principal, "list_records", dataset, "ok")
        return Bundle().apply {
            putString(MemoryContract.KEY_JSON, MemoryConnect.json.encodeToString(com.memory.connect.sdk.DatasetPageDto.serializer(), page))
        }
    }

    private fun requireGrant(minimum: MemoryScope): CallerGrant {
        val grant = findCallerGrant() ?: throw ProviderDenied("no_grant", "此应用尚未在 Memory Connect 中获得授权")
        if (minimum !in grant.scopes) throw ProviderDenied("permission_denied", "此应用没有读取该数据类别的权限")
        return grant
    }

    private fun findCallerGrant(updateLastUsed: Boolean = true): CallerGrant? {
        val context = requireNotNull(context)
        val callerUid = Binder.getCallingUid()
        val packages = context.packageManager.getPackagesForUid(callerUid).orEmpty()
        for (packageName in packages) {
            val cert = PackageSignatures.sha256(context.packageManager, packageName) ?: continue
            val record = graph.access.findAppGrant(packageName, cert) ?: continue
            if (updateLastUsed) {
                graph.database.writableDatabase.execSQL(
                    "UPDATE clients SET last_used_at = ? WHERE id = ?",
                    arrayOf<Any>(System.currentTimeMillis(), record.id),
                )
            }
            val scopes = record.scopes.mapNotNull(MemoryScope::parse).toSet().ifEmpty { setOf(MemoryScope.BASIC) }
            return CallerGrant(record, if (MemoryScope.BASIC in scopes) scopes else scopes + MemoryScope.BASIC)
        }
        return null
    }

    private fun log(principal: CallerGrant, operation: String, target: String?, result: String) {
        graph.access.logAccess(
            actor = "app:${principal.client.packageName}",
            actorName = principal.client.name,
            operation = "provider:$operation",
            target = target,
            detail = null,
            result = result,
        )
    }

    private fun errorBundle(code: String, message: String): Bundle = Bundle().apply {
        putString(MemoryContract.KEY_ERROR_CODE, code)
        putString(MemoryContract.KEY_ERROR, message)
    }

    private data class CallerGrant(
        val client: ClientRecord,
        val scopes: Set<MemoryScope>,
    )

    private class ProviderDenied(val code: String, message: String) : SecurityException(message)

    private companion object {
        val BasicAccessNeeded = MemoryScope.BASIC
        val SensitiveAccessNeeded = MemoryScope.BASIC
        val MediaAccessNeeded = MemoryScope.BASIC
    }
}

