package com.memory.connect.access

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.memory.connect.data.AccessRequestRecord
import com.memory.connect.data.AccessLogEntry
import com.memory.connect.data.ClientRecord
import com.memory.connect.data.MemoDatabase
import com.memory.connect.data.OAuthPendingRecord
import com.memory.connect.data.SecretStore
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryContract
import com.memory.connect.util.AppJson
import com.memory.connect.util.sha256Hex
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class AccessRepository(
    private val databaseHelper: MemoDatabase,
    private val vault: SecretStore,
) {
    private val random = SecureRandom()

    fun createPairingClient(name: String, scopes: Set<MemoryScope>): Pair<ClientRecord, String> {
        val cleanName = name.trim().take(80).ifBlank {
            "MCP 客户端 ${listClients("pairing").size + 1}"
        }
        val wireScopes = MemoryScope.toWire(if (scopes.isEmpty()) setOf(MemoryScope.BASIC) else scopes)
        val rawToken = "mc_pat_${randomToken(32)}"
        val id = "pair_${randomToken(10)}"
        val now = System.currentTimeMillis()
        val client = ClientRecord(
            id = id,
            kind = "pairing",
            name = cleanName,
            scopes = wireScopes,
            secretHash = sha256Hex(rawToken),
            secretCipher = vault.encrypt(rawToken.toByteArray(Charsets.UTF_8)),
            createdAt = now,
        )
        val db = databaseHelper.writableDatabase
        db.insertOrThrow("clients", null, client.toValues())
        return client to rawToken
    }

    fun revealPairingToken(clientId: String): String? {
        val client = findClient(clientId) ?: return null
        if (client.kind != "pairing" || client.secretCipher.isNullOrBlank()) return null
        return runCatching { String(vault.decrypt(client.secretCipher), Charsets.UTF_8) }.getOrNull()
    }

    fun listClients(kind: String? = null, includeDisabled: Boolean = true): List<ClientRecord> {
        val db = databaseHelper.readableDatabase
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (kind != null) {
            where += "kind = ?"
            args += kind
        }
        if (!includeDisabled) where += "enabled = 1"
        val filter = if (where.isEmpty()) "" else " WHERE ${where.joinToString(" AND ")}"
        val sql = "SELECT * FROM clients$filter ORDER BY created_at DESC"
        val result = ArrayList<ClientRecord>()
        db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) result += cursor.toClient()
        }
        return result
    }

    fun findClient(id: String): ClientRecord? {
        val db = databaseHelper.readableDatabase
        return db.rawQuery("SELECT * FROM clients WHERE id = ? LIMIT 1", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.toClient() else null
        }
    }

    fun setClientEnabled(clientId: String, enabled: Boolean) {
        val values = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        databaseHelper.writableDatabase.update("clients", values, "id = ?", arrayOf(clientId))
        if (!enabled) {
            val revoked = ContentValues().apply { put("revoked", 1) }
            databaseHelper.writableDatabase.update("oauth_tokens", revoked, "client_id = ?", arrayOf(clientId))
        }
    }

    fun revokeClient(clientId: String) {
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("clients", "id = ?", arrayOf(clientId))
            db.delete("oauth_pending", "client_id = ?", arrayOf(clientId))
            val values = ContentValues().apply { put("revoked", 1) }
            db.update("oauth_tokens", values, "client_id = ?", arrayOf(clientId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertAppGrant(
        packageName: String,
        certSha256: String,
        clientName: String,
        scopes: Set<MemoryScope>,
    ): ClientRecord {
        val db = databaseHelper.writableDatabase
        val existing = databaseHelper.readableDatabase.rawQuery(
            "SELECT * FROM clients WHERE kind = 'app' AND package_name = ? AND cert_sha256 = ? LIMIT 1",
            arrayOf(packageName, certSha256),
        ).use { if (it.moveToFirst()) it.toClient() else null }
        val wireScopes = MemoryScope.toWire(MemoryScope.normalize(scopes.ifEmpty { setOf(MemoryScope.BASIC) }))
        val now = System.currentTimeMillis()
        return if (existing != null) {
            val values = ContentValues().apply {
                put("name", clientName.trim().take(80).ifBlank { existing.name })
                put("scopes", wireScopes.joinToString(","))
                put("enabled", 1)
                put("last_used_at", (null as Long?))
            }
            db.update("clients", values, "id = ?", arrayOf(existing.id))
            findClient(existing.id)!!
        } else {
            val record = ClientRecord(
                id = "app_${randomToken(10)}",
                kind = "app",
                name = clientName.trim().take(80).ifBlank { packageName },
                scopes = wireScopes,
                packageName = packageName,
                certSha256 = certSha256,
                createdAt = now,
            )
            db.insertOrThrow("clients", null, record.toValues())
            record
        }
    }

    fun findAppGrant(packageName: String, certSha256: String): ClientRecord? {
        val db = databaseHelper.readableDatabase
        return db.rawQuery(
            "SELECT * FROM clients WHERE kind = 'app' AND package_name = ? AND cert_sha256 = ?" +
                " AND enabled = 1 LIMIT 1",
            arrayOf(packageName, certSha256),
        ).use { if (it.moveToFirst()) it.toClient() else null }
    }

    fun createAccessRequest(
        packageName: String,
        certSha256: String,
        clientName: String,
        scopes: Set<MemoryScope>,
    ): AccessRequestRecord {
        require(packageName.isNotBlank() && packageName.length <= 255)
        require(certSha256.matches(Regex("[0-9a-f]{64}")))
        val now = System.currentTimeMillis()
        val record = AccessRequestRecord(
            id = "req_${randomToken(24)}",
            packageName = packageName,
            certSha256 = certSha256,
            clientName = clientName.trim().take(80).ifBlank { packageName },
            scopes = MemoryScope.toWire(scopes.ifEmpty { setOf(MemoryScope.BASIC) }),
            createdAt = now,
            expiresAt = now + ACCESS_REQUEST_TTL_MS,
        )
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("access_requests", "expires_at <= ?", arrayOf(now.toString()))
            val count = db.rawQuery("SELECT COUNT(*) FROM access_requests", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            if (count >= MAX_ACCESS_REQUESTS) {
                db.execSQL(
                    "DELETE FROM access_requests WHERE id IN " +
                        "(SELECT id FROM access_requests ORDER BY created_at ASC LIMIT ?)",
                    arrayOf(count - MAX_ACCESS_REQUESTS + 1),
                )
            }
            val values = ContentValues().apply {
                put("id", record.id)
                put("package_name", record.packageName)
                put("cert_sha256", record.certSha256)
                put("client_name", record.clientName)
                put("scopes", record.scopes.joinToString(","))
                put("created_at", record.createdAt)
                put("expires_at", record.expiresAt)
            }
            db.insertOrThrow("access_requests", null, values)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return record
    }

    fun findAccessRequest(id: String, now: Long = System.currentTimeMillis()): AccessRequestRecord? =
        databaseHelper.readableDatabase.rawQuery(
            "SELECT id, package_name, cert_sha256, client_name, scopes, created_at, expires_at" +
                " FROM access_requests WHERE id = ? AND expires_at > ? LIMIT 1",
            arrayOf(id, now.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else AccessRequestRecord(
                id = cursor.getString(0),
                packageName = cursor.getString(1),
                certSha256 = cursor.getString(2),
                clientName = cursor.getString(3),
                scopes = parseScopes(cursor.getString(4), defaultBasic = true).map { it.wireName },
                createdAt = cursor.getLong(5),
                expiresAt = cursor.getLong(6),
            )
        }

    fun finishAccessRequest(id: String): Boolean =
        databaseHelper.writableDatabase.delete("access_requests", "id = ?", arrayOf(id)) == 1

    fun registerOAuthClient(
        clientName: String,
        redirectUris: List<String>,
        tokenEndpointAuthMethod: String,
    ): RegisteredOAuthClient {
        if (redirectUris.isEmpty() || redirectUris.size > 10) {
            throw OAuthException("invalid_redirect_uri", "redirect_uris must contain 1 to 10 entries")
        }
        redirectUris.forEach(::validateRedirectUri)
        val db = databaseHelper.writableDatabase
        val existingCount = db.rawQuery(
            "SELECT COUNT(*) FROM clients WHERE kind = 'oauth'",
            null,
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (existingCount >= MAX_OAUTH_CLIENTS) {
            throw OAuthException(
                "invalid_client_metadata",
                "OAuth client limit reached; revoke unused clients before registering another",
            )
        }
        val authMethod = when (tokenEndpointAuthMethod.ifBlank { "none" }) {
            "none", "client_secret_basic", "client_secret_post" -> tokenEndpointAuthMethod.ifBlank { "none" }
            else -> throw OAuthException("invalid_client_metadata", "Unsupported token_endpoint_auth_method")
        }
        val clientId = "oauth_${randomToken(12)}"
        val clientSecret = if (authMethod == "none") null else "mc_cs_${randomToken(32)}"
        val name = clientName.trim().take(80).ifBlank { "OAuth 客户端" }
        val config = OAuthClientConfig(
            redirectUris = redirectUris.distinct(),
            tokenEndpointAuthMethod = authMethod,
        )
        val record = ClientRecord(
            id = clientId,
            kind = "oauth",
            name = name,
            scopes = emptyList(),
            secretHash = clientSecret?.let(::sha256Hex),
            configJson = AppJson.encodeToString(OAuthClientConfig.serializer(), config),
            createdAt = System.currentTimeMillis(),
        )
        db.insertOrThrow("clients", null, record.toValues())
        return RegisteredOAuthClient(
            clientId = clientId,
            clientSecret = clientSecret,
            clientName = name,
            redirectUris = config.redirectUris,
            tokenEndpointAuthMethod = authMethod,
        )
    }

    fun getOAuthClient(clientId: String): Pair<ClientRecord, OAuthClientConfig>? {
        val client = findClient(clientId) ?: return null
        if (client.kind != "oauth" || !client.enabled) return null
        val config = runCatching {
            AppJson.decodeFromString(OAuthClientConfig.serializer(), client.configJson ?: "")
        }.getOrNull() ?: return null
        return client to config
    }

    fun authenticateOAuthClient(clientId: String, clientSecret: String?): Pair<ClientRecord, OAuthClientConfig> {
        val pair = getOAuthClient(clientId) ?: throw OAuthException("invalid_client", "Unknown or disabled client")
        val (client, config) = pair
        if (config.tokenEndpointAuthMethod != "none") {
            if (clientSecret.isNullOrEmpty() || client.secretHash.isNullOrEmpty() ||
                !MessageDigest.isEqual(
                    client.secretHash.toByteArray(Charsets.UTF_8),
                    sha256Hex(clientSecret).toByteArray(Charsets.UTF_8),
                )
            ) {
                throw OAuthException("invalid_client", "Client authentication failed")
            }
        }
        return pair
    }

    fun createPendingOAuth(
        client: ClientRecord,
        config: OAuthClientConfig,
        redirectUri: String,
        state: String?,
        codeChallenge: String,
        scopes: Set<MemoryScope>,
        resource: String?,
    ): OAuthPendingRecord {
        if (redirectUri !in config.redirectUris) throw OAuthException("invalid_request", "redirect_uri is not registered")
        if (state != null && state.length > 1024) throw OAuthException("invalid_request", "state is too long")
        if (!codeChallenge.matches(Regex("[A-Za-z0-9_-]{43,128}"))) {
            throw OAuthException("invalid_request", "Invalid PKCE code_challenge")
        }
        val normalizedScopes = MemoryScope.toWire(MemoryScope.normalize(scopes.ifEmpty { setOf(MemoryScope.BASIC) }))
        val now = System.currentTimeMillis()
        val record = OAuthPendingRecord(
            id = randomToken(24),
            clientId = client.id,
            clientName = client.name,
            redirectUri = redirectUri,
            state = state,
            codeChallenge = codeChallenge,
            scopes = normalizedScopes,
            resource = resource?.take(500),
            status = "pending",
            createdAt = now,
            expiresAt = now + 10 * 60 * 1000L,
        )
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("oauth_pending", "expires_at <= ?", arrayOf(now.toString()))
            val pendingCount = db.rawQuery(
                "SELECT COUNT(*) FROM oauth_pending WHERE status = 'pending' AND expires_at > ?",
                arrayOf(now.toString()),
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (pendingCount >= MAX_PENDING_OAUTH) {
                throw OAuthException(
                    "temporarily_unavailable",
                    "Too many pending authorization requests; wait for existing requests to expire or resolve them first",
                )
            }
            val values = ContentValues().apply {
                put("id", record.id)
                put("client_id", record.clientId)
                put("client_name", record.clientName)
                put("redirect_uri", record.redirectUri)
                put("state", record.state)
                put("code_challenge", record.codeChallenge)
                put("scopes", record.scopes.joinToString(","))
                put("resource", record.resource)
                put("status", record.status)
                put("created_at", record.createdAt)
                put("expires_at", record.expiresAt)
            }
            db.insertOrThrow("oauth_pending", null, values)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return record
    }

    fun listPendingOAuth(now: Long = System.currentTimeMillis()): List<OAuthPendingRecord> {
        val result = ArrayList<OAuthPendingRecord>()
        databaseHelper.readableDatabase.rawQuery(
            "SELECT * FROM oauth_pending WHERE status = 'pending' AND expires_at > ? ORDER BY created_at DESC",
            arrayOf(now.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) result += cursor.toPending()
        }
        return result
    }

    fun resolvePendingOAuth(
        pendingId: String,
        approve: Boolean,
        approvedScopes: Set<MemoryScope> = emptySet(),
    ): Boolean {
        val now = System.currentTimeMillis()
        val db = databaseHelper.writableDatabase
        val pending = findPending(pendingId) ?: return false
        if (pending.status != "pending" || pending.expiresAt <= now) return false
        val requestedScopes = parseScopes(pending.scopes.joinToString(","), defaultBasic = true)
        val scopes = if (approve) {
            val allowed = approvedScopes.ifEmpty { requestedScopes }
            val effective = MemoryScope.normalize(allowed.intersect(requestedScopes))
            MemoryScope.toWire(effective.ifEmpty { setOf(MemoryScope.BASIC) })
        } else {
            pending.scopes
        }
        val values = ContentValues().apply {
            put("status", if (approve) "approved" else "denied")
            put("scopes", scopes.joinToString(","))
        }
        return db.update(
            "oauth_pending",
            values,
            "id = ? AND status = 'pending' AND expires_at > ?",
            arrayOf(pendingId, now.toString()),
        ) == 1
    }

    fun pollPendingOAuth(pendingId: String): OAuthPollResult? {
        val now = System.currentTimeMillis()
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            val pending = findPending(pendingId)
            val result = if (pending == null) {
                null
            } else if (pending.expiresAt <= now) {
                OAuthPollResult(status = "expired")
            } else {
                when (pending.status) {
                    "pending" -> OAuthPollResult(status = "pending")
                    "denied" -> OAuthPollResult(
                        status = "denied",
                        redirectUri = buildRedirect(
                            pending.redirectUri,
                            mapOf("error" to "access_denied", "state" to pending.state),
                        ),
                    )
                    "approved" -> {
                    val code = "mc_ac_${randomToken(32)}"
                    val values = ContentValues().apply {
                        put("code_hash", sha256Hex(code))
                        put("client_id", pending.clientId)
                        put("redirect_uri", pending.redirectUri)
                        put("code_challenge", pending.codeChallenge)
                        put("scopes", pending.scopes.joinToString(","))
                        put("resource", pending.resource)
                        put("expires_at", now + 5 * 60 * 1000L)
                        put("used", 0)
                    }
                    db.insertOrThrow("oauth_codes", null, values)
                    val update = ContentValues().apply { put("status", "delivered") }
                    db.update("oauth_pending", update, "id = ? AND status = 'approved'", arrayOf(pendingId))
                    val redirect = buildRedirect(
                        pending.redirectUri,
                        mapOf("code" to code, "state" to pending.state),
                    )
                    OAuthPollResult(
                        status = "approved",
                        redirectUri = redirect,
                        code = code,
                        state = pending.state,
                    )
                }
                "delivered" -> OAuthPollResult(status = "delivered")
                else -> OAuthPollResult(
                    status = "expired",
                    redirectUri = buildRedirect(pending.redirectUri, mapOf("error" to "invalid_request", "state" to pending.state)),
                )
                }
            }
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String?,
        code: String,
        redirectUri: String,
        codeVerifier: String,
        resource: String?,
        issuer: String,
    ): OAuthTokenResponse {
        authenticateOAuthClient(clientId, clientSecret)
        if (!codeVerifier.matches(Regex("[A-Za-z0-9\\-._~]{43,128}"))) {
            throw OAuthException("invalid_grant", "Invalid code_verifier")
        }
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII)))
        val now = System.currentTimeMillis()
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            val row = db.rawQuery(
                "SELECT client_id, redirect_uri, code_challenge, scopes, resource, expires_at, used" +
                    " FROM oauth_codes WHERE code_hash = ? LIMIT 1",
                arrayOf(sha256Hex(code)),
            ).use { cursor ->
                if (!cursor.moveToFirst()) null
                else CodeRow(
                    clientId = cursor.getString(0),
                    redirectUri = cursor.getString(1),
                    codeChallenge = cursor.getString(2),
                    scopes = parseScopes(cursor.getString(3)),
                    resource = cursor.getString(4),
                    expiresAt = cursor.getLong(5),
                    used = cursor.getInt(6) != 0,
                )
            } ?: throw OAuthException("invalid_grant", "Authorization code is invalid")
            if (row.used || row.expiresAt <= now || row.clientId != clientId) {
                throw OAuthException("invalid_grant", "Authorization code is invalid or expired")
            }
            if (row.redirectUri != redirectUri) throw OAuthException("invalid_grant", "redirect_uri mismatch")
            if (!MessageDigest.isEqual(
                    row.codeChallenge.toByteArray(Charsets.UTF_8),
                    challenge.toByteArray(Charsets.UTF_8),
                )
            ) {
                throw OAuthException("invalid_grant", "PKCE verification failed")
            }
            if (row.resource != null && row.resource != resource) {
                throw OAuthException("invalid_target", "resource does not match authorization request")
            }
            val updated = ContentValues().apply { put("used", 1) }
            val count = db.update(
                "oauth_codes",
                updated,
                "code_hash = ? AND used = 0",
                arrayOf(sha256Hex(code)),
            )
            if (count != 1) throw OAuthException("invalid_grant", "Authorization code was already used")
            val response = issueTokens(
                db = db,
                clientId = clientId,
                scopes = row.scopes,
                resource = row.resource ?: resource,
                accessExpiresAt = now + ACCESS_TOKEN_SECONDS * 1000L,
                refreshExpiresAt = now + REFRESH_TOKEN_SECONDS * 1000L,
                issuer = issuer,
            )
            db.setTransactionSuccessful()
            return response
        } finally {
            db.endTransaction()
        }
    }

    fun refreshOAuthToken(
        clientId: String,
        clientSecret: String?,
        refreshToken: String,
        requestedScope: Set<MemoryScope>?,
        resource: String?,
        issuer: String,
    ): OAuthTokenResponse {
        authenticateOAuthClient(clientId, clientSecret)
        val now = System.currentTimeMillis()
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            val hash = sha256Hex(refreshToken)
            val row = db.rawQuery(
                "SELECT client_id, scopes, resource, expires_at, revoked FROM oauth_tokens" +
                    " WHERE token_hash = ? AND kind = 'refresh' LIMIT 1",
                arrayOf(hash),
            ).use { cursor ->
                if (!cursor.moveToFirst()) null
                else TokenRow(
                    clientId = cursor.getString(0),
                    scopes = parseScopes(cursor.getString(1)),
                    resource = cursor.getString(2),
                    expiresAt = cursor.getLong(3),
                    revoked = cursor.getInt(4) != 0,
                )
            } ?: throw OAuthException("invalid_grant", "Refresh token is invalid")
            if (row.revoked || row.expiresAt <= now || row.clientId != clientId) {
                throw OAuthException("invalid_grant", "Refresh token is invalid or expired")
            }
            if (row.resource != null && resource != null && row.resource != resource) {
                throw OAuthException("invalid_target", "resource does not match the original grant")
            }
            val finalScopes = if (requestedScope.isNullOrEmpty()) {
                row.scopes
            } else {
                val subset = MemoryScope.normalize(requestedScope)
                if (!row.scopes.containsAll(subset)) {
                    throw OAuthException("invalid_scope", "Requested scope exceeds original grant")
                }
                subset
            }
            val updated = ContentValues().apply { put("revoked", 1) }
            db.update("oauth_tokens", updated, "token_hash = ? AND revoked = 0", arrayOf(hash))
            val response = issueTokens(
                db = db,
                clientId = clientId,
                scopes = finalScopes,
                resource = row.resource ?: resource,
                accessExpiresAt = now + ACCESS_TOKEN_SECONDS * 1000L,
                refreshExpiresAt = now + REFRESH_TOKEN_SECONDS * 1000L,
                issuer = issuer,
            )
            db.setTransactionSuccessful()
            return response
        } finally {
            db.endTransaction()
        }
    }

    fun revokeOAuthToken(clientId: String, clientSecret: String?, token: String) {
        authenticateOAuthClient(clientId, clientSecret)
        val values = ContentValues().apply { put("revoked", 1) }
        databaseHelper.writableDatabase.update(
            "oauth_tokens",
            values,
            "token_hash = ? AND client_id = ?",
            arrayOf(sha256Hex(token), clientId),
        )
    }

    fun authenticateBearer(
        rawToken: String?,
        now: Long = System.currentTimeMillis(),
        expectedResource: String? = null,
    ): AuthPrincipal? {
        if (rawToken.isNullOrBlank()) return null
        val hash = sha256Hex(rawToken)
        val db = databaseHelper.writableDatabase
        val pairing = db.rawQuery(
            "SELECT * FROM clients WHERE secret_hash = ? AND kind = 'pairing' AND enabled = 1 LIMIT 1",
            arrayOf(hash),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.toClient() else null
        }
        if (pairing != null) {
            db.update(
                "clients",
                ContentValues().apply { put("last_used_at", now) },
                "id = ?",
                arrayOf(pairing.id),
            )
            return AuthPrincipal(
                client = pairing,
                scopes = parseScopes(pairing.scopes.joinToString(","), defaultBasic = true),
                actorKey = "mcp:${pairing.id}",
            )
        }
        val resource = expectedResource?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        val resourceFilter = if (resource == null) "" else " AND (t.resource IS NULL OR t.resource = ?)"
        val resourceArgs = if (resource == null) emptyArray() else arrayOf(resource)
        val oauth = db.rawQuery(
            "SELECT t.client_id, t.scopes, c.kind, c.name, c.created_at, c.scopes AS client_scopes," +
                " c.enabled, c.last_used_at, c.config_json, c.package_name, c.cert_sha256, c.secret_hash," +
                " c.secret_cipher FROM oauth_tokens t JOIN clients c ON c.id = t.client_id" +
                " WHERE t.token_hash = ? AND t.kind = 'access' AND t.revoked = 0 AND t.expires_at > ?" +
                " AND c.enabled = 1$resourceFilter LIMIT 1",
            arrayOf(hash, now.toString()) + resourceArgs,
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else {
                val client = ClientRecord(
                    id = cursor.getString(0),
                    kind = cursor.getString(2),
                    name = cursor.getString(3),
                    scopes = parseScopes(cursor.getString(5)).map { it.wireName },
                    secretHash = cursor.getString(11),
                    secretCipher = cursor.getString(12),
                    packageName = cursor.getString(9),
                    certSha256 = cursor.getString(10),
                    enabled = cursor.getInt(6) != 0,
                    createdAt = cursor.getLong(4),
                    lastUsedAt = if (cursor.isNull(7)) null else cursor.getLong(7),
                    configJson = cursor.getString(8),
                )
                AuthPrincipal(
                    client = client,
                    scopes = parseScopes(cursor.getString(1), defaultBasic = true),
                    actorKey = "mcp:${client.id}",
                )
            }
        } ?: return null
        db.update(
            "clients",
            ContentValues().apply { put("last_used_at", now) },
            "id = ?",
            arrayOf(oauth.client.id),
        )
        return oauth
    }

    fun cleanupExpired(now: Long = System.currentTimeMillis()) {
        val db = databaseHelper.writableDatabase
        db.delete("oauth_pending", "expires_at < ?", arrayOf((now - 10 * 60 * 1000L).toString()))
        db.delete("oauth_codes", "expires_at < ?", arrayOf((now - 10 * 60 * 1000L).toString()))
        db.delete("oauth_tokens", "expires_at < ?", arrayOf((now - 7 * 24 * 3600 * 1000L).toString()))
    }

    fun logAccess(
        actor: String,
        actorName: String,
        operation: String,
        target: String?,
        detail: String?,
        result: String,
    ) {
        val db = databaseHelper.writableDatabase
        val values = ContentValues().apply {
            put("actor", actor)
            put("actor_name", actorName.take(120))
            put("operation", operation.take(80))
            put("target", target?.take(200))
            put("detail", detail?.take(300))
            put("result", result.take(40))
            put("created_at", System.currentTimeMillis())
        }
        db.insert("access_logs", null, values)
        db.execSQL(
            "DELETE FROM access_logs WHERE id NOT IN (SELECT id FROM access_logs ORDER BY id DESC LIMIT 1500)",
        )
    }

    fun listAccessLogs(limit: Int = 1500): List<AccessLogEntry> {
        val result = ArrayList<AccessLogEntry>()
        databaseHelper.readableDatabase.rawQuery(
            "SELECT id, actor, actor_name, operation, target, detail, result, created_at" +
                " FROM access_logs ORDER BY id DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 1500).toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += AccessLogEntry(
                    id = cursor.getLong(0),
                    actor = cursor.getString(1),
                    actorName = cursor.getString(2),
                    operation = cursor.getString(3),
                    target = cursor.getString(4),
                    detail = cursor.getString(5),
                    result = cursor.getString(6),
                    createdAt = cursor.getLong(7),
                )
            }
        }
        return result
    }

    private fun findPending(id: String): OAuthPendingRecord? =
        databaseHelper.writableDatabase.rawQuery(
            "SELECT * FROM oauth_pending WHERE id = ? LIMIT 1",
            arrayOf(id),
        ).use { if (it.moveToFirst()) it.toPending() else null }

    private fun issueTokens(
        db: SQLiteDatabase,
        clientId: String,
        scopes: Set<MemoryScope>,
        resource: String?,
        accessExpiresAt: Long,
        refreshExpiresAt: Long,
        issuer: String,
    ): OAuthTokenResponse {
        val now = System.currentTimeMillis()
        val access = "mc_at_${randomToken(32)}"
        val refresh = "mc_rt_${randomToken(32)}"
        val scopeString = MemoryScope.toWire(scopes).joinToString(" ")
        val common = ContentValues().apply {
            put("client_id", clientId)
            put("scopes", scopeString)
            put("resource", resource)
            put("created_at", now)
        }
        db.insertOrThrow(
            "oauth_tokens",
            null,
            ContentValues(common).apply {
                put("token_hash", sha256Hex(access))
                put("kind", "access")
                put("expires_at", accessExpiresAt)
                put("revoked", 0)
            },
        )
        db.insertOrThrow(
            "oauth_tokens",
            null,
            ContentValues(common).apply {
                put("token_hash", sha256Hex(refresh))
                put("kind", "refresh")
                put("expires_at", refreshExpiresAt)
                put("revoked", 0)
            },
        )
        return OAuthTokenResponse(
            accessToken = access,
            expiresIn = ACCESS_TOKEN_SECONDS,
            refreshToken = refresh,
            scope = scopeString,
        )
    }

    private fun parseScopes(raw: String?, defaultBasic: Boolean = false): Set<MemoryScope> {
        val parsed = raw.orEmpty().split(',', ' ')
            .mapNotNull { MemoryScope.parse(it) }
            .toSet()
        return when {
            parsed.isNotEmpty() -> MemoryScope.normalize(parsed)
            defaultBasic -> setOf(MemoryScope.BASIC)
            else -> emptySet()
        }
    }

    private fun ClientRecord.toValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("kind", kind)
        put("name", name)
        put("scopes", scopes.joinToString(","))
        put("secret_hash", secretHash)
        put("secret_cipher", secretCipher)
        put("package_name", packageName)
        put("cert_sha256", certSha256)
        put("enabled", if (enabled) 1 else 0)
        put("created_at", createdAt)
        put("last_used_at", lastUsedAt)
        put("config_json", configJson)
    }

    private fun Cursor.toClient(): ClientRecord = ClientRecord(
        id = getString(getColumnIndexOrThrow("id")),
        kind = getString(getColumnIndexOrThrow("kind")),
        name = getString(getColumnIndexOrThrow("name")),
        scopes = parseScopes(getString(getColumnIndexOrThrow("scopes"))).map { it.wireName },
        secretHash = getStringOrNull("secret_hash"),
        secretCipher = getStringOrNull("secret_cipher"),
        packageName = getStringOrNull("package_name"),
        certSha256 = getStringOrNull("cert_sha256"),
        enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        lastUsedAt = getLongOrNull("last_used_at"),
        configJson = getStringOrNull("config_json"),
    )

    private fun Cursor.toPending(): OAuthPendingRecord = OAuthPendingRecord(
        id = getString(getColumnIndexOrThrow("id")),
        clientId = getString(getColumnIndexOrThrow("client_id")),
        clientName = getString(getColumnIndexOrThrow("client_name")),
        redirectUri = getString(getColumnIndexOrThrow("redirect_uri")),
        state = getStringOrNull("state"),
        codeChallenge = getString(getColumnIndexOrThrow("code_challenge")),
        scopes = parseScopes(getString(getColumnIndexOrThrow("scopes")), defaultBasic = true)
            .map { it.wireName },
        resource = getStringOrNull("resource"),
        status = getString(getColumnIndexOrThrow("status")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        expiresAt = getLong(getColumnIndexOrThrow("expires_at")),
    )

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.getLongOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun validateRedirectUri(uri: String) {
        val parsed = try {
            URI(uri)
        } catch (_: Exception) {
            throw OAuthException("invalid_redirect_uri", "Malformed redirect URI")
        }
        val scheme = parsed.scheme?.lowercase()
        val host = parsed.host?.lowercase()
        val secure = scheme == "https" && !host.isNullOrBlank() && parsed.userInfo == null && parsed.fragment == null
        val loopback = scheme == "http" &&
            (host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]") &&
            parsed.userInfo == null && parsed.fragment == null
        if (!secure && !loopback) {
            throw OAuthException("invalid_redirect_uri", "redirect_uri must use HTTPS or an HTTP loopback address")
        }
    }

    private fun buildRedirect(base: String, params: Map<String, String?>): String {
        val pairs = params.entries.filter { it.value != null }.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value!!)}"
        }
        if (pairs.isEmpty()) return base
        return base + if ('?' in base) "&$pairs" else "?$pairs"
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun randomToken(bytes: Int): String {
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    }

    private data class CodeRow(
        val clientId: String,
        val redirectUri: String,
        val codeChallenge: String,
        val scopes: Set<MemoryScope>,
        val resource: String?,
        val expiresAt: Long,
        val used: Boolean,
    )

    private data class TokenRow(
        val clientId: String,
        val scopes: Set<MemoryScope>,
        val resource: String?,
        val expiresAt: Long,
        val revoked: Boolean,
    )

    companion object {
        const val ACCESS_TOKEN_SECONDS = 3600L
        const val REFRESH_TOKEN_SECONDS = 30L * 24 * 3600
        private const val ACCESS_REQUEST_TTL_MS = 10 * 60 * 1000L
        private const val MAX_ACCESS_REQUESTS = 64
        private const val MAX_OAUTH_CLIENTS = 256
        private const val MAX_PENDING_OAUTH = 128
    }
}

