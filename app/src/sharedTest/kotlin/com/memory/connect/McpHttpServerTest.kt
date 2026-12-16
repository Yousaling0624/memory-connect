package com.memory.connect

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.access.AccessRepository
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.McpConfig
import com.memory.connect.data.MemoDatabase
import com.memory.connect.data.SecretStore
import com.memory.connect.extract.ExtractedMedia
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.mcp.McpHttpServer
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.util.AppJson
import com.memory.connect.util.sha256Hex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class McpHttpServerTest {
    private lateinit var context: Context
    private lateinit var workDir: File
    private lateinit var databaseName: String
    private lateinit var preferenceName: String
    private lateinit var database: MemoDatabase
    private lateinit var preferences: AppPreferences
    private lateinit var repository: LibraryRepository
    private lateinit var access: AccessRepository
    private lateinit var server: McpHttpServer
    private var port: Int = 0
    private lateinit var base: String
    private lateinit var aliasBase: String
    private lateinit var marker: String
    private lateinit var memoryUid: String
    private lateinit var mediaId: String

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        val runId = UUID.randomUUID().toString().take(8)
        workDir = File(context.cacheDir, "mcp-test-$runId").apply { mkdirs() }
        databaseName = "test-mcp-$runId.db"
        preferenceName = "test-mcp-$runId"
        database = MemoDatabase(context, databaseName)
        preferences = AppPreferences(context, preferenceName)
        repository = LibraryRepository(context, database, preferences, File(workDir, "library"))
        access = AccessRepository(database, TestSecretStore)
        port = ServerSocket(0).use { it.localPort }
        base = "http://127.0.0.1:$port"
        aliasBase = "http://localhost:$port"
        server = McpHttpServer(
            library = repository,
            access = access,
            config = McpConfig(port = port, allowLan = false),
            baseUrls = listOf(base, aliasBase),
        )
        seedLibrary()
        server.start()
        awaitHealth()
    }

    @After
    fun tearDown() {
        server.stop()
        database.close()
        context.deleteDatabase(databaseName)
        context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        workDir.deleteRecursively()
    }

    @Test
    fun httpHardeningMetadataAndLegacyMcpScopeEnforcement() {
        val health = request("GET", "/health")
        assertEquals(200, health.code)
        assertEquals("ok", health.json()["status"]?.jsonPrimitive?.content)

        val unauthorized = request(
            "POST",
            "/mcp",
            headers = mapOf("Content-Type" to "application/json"),
            body = rpcBody("tools/list").toByteArray(),
        )
        assertEquals(401, unauthorized.code)
        assertTrue(
            unauthorized.header("WWW-Authenticate").orEmpty()
                .contains("$base/.well-known/oauth-protected-resource"),
        )

        val resourceMetadata = request("GET", "/.well-known/oauth-protected-resource/mcp")
        assertEquals(200, resourceMetadata.code)
        assertEquals("$base/mcp", resourceMetadata.json()["resource"]?.jsonPrimitive?.content)
        val authorizationMetadata = request("GET", "/.well-known/oauth-authorization-server/mcp")
        assertEquals(200, authorizationMetadata.code)
        assertEquals("$base", authorizationMetadata.json()["issuer"]?.jsonPrimitive?.content)
        assertEquals("$base/oauth/token", authorizationMetadata.json()["token_endpoint"]?.jsonPrimitive?.content)

        val (_, token) = access.createPairingClient("Legacy Test", setOf(MemoryScope.BASIC))
        val auth = mapOf("Authorization" to "Bearer $token")
        val badOrigin = rawRequest(
            "POST",
            "/mcp",
            headers = auth + mapOf("Origin" to "https://evil.example", "Content-Type" to "application/json"),
            body = rpcBody("tools/list").toByteArray(),
        )
        assertEquals(403, badOrigin)
        val wrongContentType = request(
            "POST",
            "/mcp",
            headers = auth + mapOf("Content-Type" to "text/plain"),
            body = "{}".toByteArray(),
        )
        assertEquals(415, wrongContentType.code)
        val badAccept = request(
            "POST",
            "/mcp",
            headers = auth + mapOf("Content-Type" to "application/json", "Accept" to "text/plain"),
            body = rpcBody("tools/list").toByteArray(),
        )
        assertEquals(406, badAccept.code)
        val getMcp = request("GET", "/mcp", headers = auth)
        assertEquals(405, getMcp.code)
        assertEquals("POST", getMcp.header("Allow"))

        val initialize = postJson(
            "/mcp",
            rpcBody(
                "initialize",
                buildJsonObject {
                    put("protocolVersion", "2025-11-25")
                    putJsonObject("clientInfo") {
                        put("name", "instrumented-test")
                        put("version", "1")
                    }
                },
                1,
            ),
            auth,
        )
        assertEquals(200, initialize.code)
        val session = initialize.header("Mcp-Session-Id")
        assertNotNull(session)
        assertEquals(
            "2025-11-25",
            initialize.json()["result"]?.jsonObject?.get("protocolVersion")?.jsonPrimitive?.content,
        )
        val sessionHeaders = auth + mapOf("Mcp-Session-Id" to session!!)

        val missingSession = postJson("/mcp", rpcBody("tools/list", id = 2), auth)
        assertEquals(400, missingSession.code)
        val toolsList = postJson("/mcp", rpcBody("tools/list", id = 2), sessionHeaders)
        assertEquals(200, toolsList.code)
        val toolNames = toolsList.json()["result"]!!.jsonObject["tools"]!!.jsonArray
            .map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue("search_memories" in toolNames)
        assertTrue("get_memory_stats" in toolNames)

        val notification = postJson(
            "/mcp",
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "notifications/initialized")
            }.toString(),
            sessionHeaders,
        )
        assertEquals(202, notification.code)

        val search = postJson(
            "/mcp",
            rpcBody(
                "tools/call",
                buildJsonObject {
                    put("name", "search_memories")
                    putJsonObject("arguments") {
                        put("query", marker)
                    }
                },
                3,
            ),
            sessionHeaders,
        )
        assertEquals(200, search.code)
        val searchResult = search.json()["result"]!!.jsonObject
        assertFalse(searchResult["isError"]!!.jsonPrimitive.content.toBoolean())
        val item = searchResult["structuredContent"]!!.jsonObject["items"]!!.jsonArray.single().jsonObject
        assertEquals(marker, item["summary"]?.jsonPrimitive?.content)
        assertNull(item["bills"])
        assertNull(item["screenshot"])
        assertEquals(0, item["media"]?.jsonArray?.size)

        val sensitiveCall = legacyToolCall(
            sessionHeaders,
            "list_personal_records",
            buildJsonObject { put("dataset", "bills") },
            4,
        )
        assertTrue(sensitiveCall["isError"]!!.jsonPrimitive.content.toBoolean())

        val mediaCall = legacyToolCall(
            sessionHeaders,
            "get_memory_media",
            buildJsonObject { put("memory_id", "m1") },
            5,
        )
        assertTrue(mediaCall["isError"]!!.jsonPrimitive.content.toBoolean())

        val stats = legacyToolCall(sessionHeaders, "get_memory_stats", buildJsonObject {}, 6)
        val payload = stats["structuredContent"]!!.jsonObject
        assertEquals(1, payload["memories"]?.jsonPrimitive?.content?.toInt())
        assertNull(payload["media_files"])
        assertNull(payload["datasets"])
        assertNull(payload["memories_with_sensitive_data"])

        val oversized = request(
            "POST",
            "/mcp",
            headers = auth + mapOf("Content-Type" to "application/json"),
            body = ByteArray(2 * 1024 * 1024 + 1024) { ' '.code.toByte() },
        )
        assertEquals(413, oversized.code)
    }

    @Test
    fun modernProtocolNegotiationAndFullToolAccess() {
        val (_, token) = access.createPairingClient(
            "Modern Test",
            setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE, MemoryScope.MEDIA),
        )
        val discover = modernCall(
            token = token,
            id = 1,
            method = "server/discover",
            params = buildJsonObject {},
            extraHeaders = mapOf("Mcp-Method" to "server/discover"),
        )
        assertEquals(200, discover.code)
        assertEquals(MODERN_VERSION, discover.header("MCP-Protocol-Version"))
        val discoverResult = discover.json()["result"]!!.jsonObject
        assertEquals("complete", discoverResult["resultType"]!!.jsonPrimitive.content)
        assertEquals(
            MODERN_VERSION,
            discoverResult["supportedVersions"]!!.jsonArray.single().jsonPrimitive.content,
        )
        assertNotNull(discoverResult["_meta"])
        assertTrue(discoverResult["capabilities"]!!.jsonObject["tools"]!!.jsonObject.isEmpty())

        val list = modernCall(
            token = token,
            id = 2,
            method = "tools/list",
            params = buildJsonObject {},
            extraHeaders = mapOf("Mcp-Method" to "tools/list"),
        )
        assertEquals(200, list.code)
        assertTrue(list.json()["result"]!!.jsonObject["tools"]!!.jsonArray.size >= 8)

        val stats = modernToolCall(
            token = token,
            id = 3,
            tool = "get_memory_stats",
            arguments = buildJsonObject {},
        )
        assertEquals(200, stats.code)
        val payload = stats.json()["result"]!!.jsonObject["structuredContent"]!!.jsonObject
        assertEquals(1, payload["memories"]?.jsonPrimitive?.content?.toInt())
        assertEquals(1, payload["media_files"]?.jsonPrimitive?.content?.toInt())
        assertEquals(1, payload["memories_with_sensitive_data"]?.jsonPrimitive?.content?.toInt())
        assertEquals(1, payload["datasets"]!!.jsonObject["bills"]!!.jsonPrimitive.content.toInt())

        val image = modernToolCall(
            token = token,
            id = 4,
            tool = "get_memory_media",
            arguments = buildJsonObject { put("memory_id", "m1") },
        )
        val imageResult = image.json()["result"]!!.jsonObject
        assertFalse(imageResult["isError"]!!.jsonPrimitive.content.toBoolean())
        val content = imageResult["content"]!!.jsonArray
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image/png", content[1].jsonObject["mimeType"]!!.jsonPrimitive.content)

        val mismatch = modernCall(
            token = token,
            id = 5,
            method = "tools/call",
            params = buildJsonObject {
                put("name", "get_memory_stats")
                putJsonObject("arguments") {}
            },
            extraHeaders = mapOf(
                "Mcp-Method" to "tools/call",
                "Mcp-Name" to "list_recent_memories",
            ),
        )
        assertEquals(400, mismatch.code)

        val missingMeta = request(
            "POST",
            "/mcp",
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Content-Type" to "application/json",
                "MCP-Protocol-Version" to MODERN_VERSION,
            ),
            body = rpcBody("server/discover", id = 6).toByteArray(),
        )
        assertEquals(400, missingMeta.code)

        val missingCapabilities = request(
            "POST",
            "/mcp",
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Content-Type" to "application/json",
                "Accept" to "application/json, text/event-stream",
                "MCP-Protocol-Version" to MODERN_VERSION,
                "Mcp-Method" to "tools/list",
            ),
            body = rpcBody(
                method = "tools/list",
                params = buildJsonObject {
                    putJsonObject("_meta") {
                        put("io.modelcontextprotocol/protocolVersion", MODERN_VERSION)
                        putJsonObject("io.modelcontextprotocol/clientInfo") {
                            put("name", "instrumented-test")
                            put("version", "1")
                        }
                    }
                },
                id = 7,
            ).toByteArray(),
        )
        assertEquals(400, missingCapabilities.code)
        assertEquals(
            -32602,
            missingCapabilities.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt(),
        )

        val missingMethodHeader = modernCall(
            token = token,
            id = 8,
            method = "tools/list",
            params = buildJsonObject {},
        )
        assertEquals(400, missingMethodHeader.code)
        assertEquals(
            -32020,
            missingMethodHeader.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt(),
        )

        val unsupportedVersion = modernCall(
            token = token,
            id = 9,
            method = "tools/list",
            params = buildJsonObject {},
            extraHeaders = mapOf(
                "Mcp-Method" to "tools/list",
                "MCP-Protocol-Version" to "2099-01-01",
            ),
        )
        assertEquals(400, unsupportedVersion.code)
        assertEquals(
            -32022,
            unsupportedVersion.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt(),
        )
        assertTrue(
            unsupportedVersion.json()["error"]!!.jsonObject["data"]!!.jsonObject["supported"]!!
                .jsonArray.any { it.jsonPrimitive.content == MODERN_VERSION },
        )

        val legacyInitializeOnModern = modernCall(
            token = token,
            id = 10,
            method = "initialize",
            params = buildJsonObject { put("protocolVersion", "2025-11-25") },
            extraHeaders = mapOf("Mcp-Method" to "initialize"),
        )
        assertEquals(404, legacyInitializeOnModern.code)
        assertEquals(-32601, legacyInitializeOnModern.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun oauthDcrPkceApprovalRefreshRevocationAndResourceChecks() {
        val redirect = "http://127.0.0.1:45678/callback"
        val register = request(
            "POST",
            "/oauth/register",
            headers = mapOf("Content-Type" to "application/json"),
            body = buildJsonObject {
                put("client_name", "OAuth Instrumented")
                put("redirect_uris", buildJsonArray { add(JsonPrimitive(redirect)) })
                put("token_endpoint_auth_method", "none")
            }.toString().toByteArray(),
        )
        assertEquals(201, register.code)
        val clientId = register.json()["client_id"]!!.jsonPrimitive.content
        assertTrue(register.json()["scope"]!!.jsonPrimitive.content.contains("memories.media"))

        val invalidRegistration = request(
            "POST",
            "/oauth/register",
            headers = mapOf("Content-Type" to "application/json"),
            body = buildJsonObject {
                put("client_name", "Bad Redirect")
                put("redirect_uris", buildJsonArray { add(JsonPrimitive("http://example.com/callback")) })
            }.toString().toByteArray(),
        )
        assertEquals(400, invalidRegistration.code)
        assertEquals("invalid_redirect_uri", invalidRegistration.json()["error"]!!.jsonPrimitive.content)

        val invalidResource = request(
            "GET",
            "/oauth/authorize?" + query(
                "response_type" to "code",
                "client_id" to clientId,
                "redirect_uri" to redirect,
                "state" to "bad-resource",
                "code_challenge" to challenge(VERIFIER),
                "code_challenge_method" to "S256",
                "scope" to "memories.basic",
                "resource" to "https://evil.example/mcp",
            ),
        )
        assertEquals(302, invalidResource.code)
        assertTrue(invalidResource.header("Location").orEmpty().contains("error=invalid_target"))

        val invalidScope = request(
            "GET",
            "/oauth/authorize?" + query(
                "response_type" to "code",
                "client_id" to clientId,
                "redirect_uri" to redirect,
                "state" to "bad-scope",
                "code_challenge" to challenge(VERIFIER),
                "code_challenge_method" to "S256",
                "scope" to "memories.basic memories.write",
                "resource" to "$base/mcp",
            ),
        )
        assertEquals(302, invalidScope.code)
        assertTrue(invalidScope.header("Location").orEmpty().contains("error=invalid_scope"))

        val authorize = request(
            "GET",
            "/oauth/authorize?" + query(
                "response_type" to "code",
                "client_id" to clientId,
                "redirect_uri" to redirect,
                "state" to "oauth-state",
                "code_challenge" to challenge(VERIFIER),
                "code_challenge_method" to "S256",
                "scope" to "memories.basic memories.sensitive memories.media",
                "resource" to "$base/mcp",
            ),
        )
        assertEquals(200, authorize.code)
        val pendingId = Regex("""const requestId = "([A-Za-z0-9_-]+)"""").find(authorize.body)
            ?.groupValues?.get(1)
        assertNotNull(pendingId)

        val pendingStatus = request("GET", "/oauth/authorize/status?id=$pendingId")
        assertEquals("pending", pendingStatus.json()["status"]!!.jsonPrimitive.content)
        assertTrue(access.resolvePendingOAuth(pendingId!!, approve = true, approvedScopes = setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE)))

        val approvedStatus = request("GET", "/oauth/authorize/status?id=$pendingId")
        assertEquals("approved", approvedStatus.json()["status"]!!.jsonPrimitive.content)
        val callback = approvedStatus.json()["redirect"]!!.jsonPrimitive.content
        assertTrue(callback.startsWith(redirect))
        val callbackUri = Uri.parse(callback)
        assertEquals("oauth-state", callbackUri.getQueryParameter("state"))
        val code = callbackUri.getQueryParameter("code")!!
        val deliveredStatus = request("GET", "/oauth/authorize/status?id=$pendingId")
        assertEquals("delivered", deliveredStatus.json()["status"]!!.jsonPrimitive.content)
        assertNull(deliveredStatus.json()["redirect"])

        val wrongResourceToken = tokenRequest(
            buildMap {
                put("grant_type", "authorization_code")
                put("client_id", clientId)
                put("code", code)
                put("redirect_uri", redirect)
                put("code_verifier", VERIFIER)
                put("resource", "$aliasBase/mcp")
            },
        )
        assertEquals(400, wrongResourceToken.code)
        assertEquals("invalid_target", wrongResourceToken.json()["error"]!!.jsonPrimitive.content)

        val missingResourceToken = tokenRequest(
            buildMap {
                put("grant_type", "authorization_code")
                put("client_id", clientId)
                put("code", code)
                put("redirect_uri", redirect)
                put("code_verifier", VERIFIER)
            },
        )
        assertEquals(400, missingResourceToken.code)
        assertEquals("invalid_target", missingResourceToken.json()["error"]!!.jsonPrimitive.content)

        val tokenResponse = tokenRequest(
            buildMap {
                put("grant_type", "authorization_code")
                put("client_id", clientId)
                put("code", code)
                put("redirect_uri", redirect)
                put("code_verifier", VERIFIER)
                put("resource", "$base/mcp")
            },
        )
        assertEquals(200, tokenResponse.code)
        val accessToken = tokenResponse.json()["access_token"]!!.jsonPrimitive.content
        val refreshToken = tokenResponse.json()["refresh_token"]!!.jsonPrimitive.content
        assertEquals("memories.basic memories.sensitive", tokenResponse.json()["scope"]!!.jsonPrimitive.content)

        val wrongAudience = rawRequest(
            method = "POST",
            path = "/mcp",
            host = "localhost:$port",
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Content-Type" to "application/json",
                "Accept" to "application/json, text/event-stream",
            ),
            body = rpcBody("tools/list", id = 9).toByteArray(),
        )
        assertEquals(401, wrongAudience)

        val stats = modernToolCall(
            token = accessToken,
            id = 10,
            tool = "get_memory_stats",
            arguments = buildJsonObject {},
            resource = "$base/mcp",
        )
        val statsPayload = stats.json()["result"]!!.jsonObject["structuredContent"]!!.jsonObject
        assertEquals(1, statsPayload["memories_with_sensitive_data"]!!.jsonPrimitive.content.toInt())
        assertNull(statsPayload["media_files"])

        val invalidRefreshScope = tokenRequest(
            buildMap {
                put("grant_type", "refresh_token")
                put("client_id", clientId)
                put("refresh_token", refreshToken)
                put("scope", "memories.basic memories.media")
                put("resource", "$base/mcp")
            },
        )
        assertEquals(400, invalidRefreshScope.code)
        assertEquals("invalid_scope", invalidRefreshScope.json()["error"]!!.jsonPrimitive.content)

        val refreshed = tokenRequest(
            buildMap {
                put("grant_type", "refresh_token")
                put("client_id", clientId)
                put("refresh_token", refreshToken)
                put("scope", "memories.basic")
                put("resource", "$base/mcp")
            },
        )
        assertEquals(200, refreshed.code)
        val basicAccess = refreshed.json()["access_token"]!!.jsonPrimitive.content
        assertEquals("memories.basic", refreshed.json()["scope"]!!.jsonPrimitive.content)

        val reusedRefresh = tokenRequest(
            buildMap {
                put("grant_type", "refresh_token")
                put("client_id", clientId)
                put("refresh_token", refreshToken)
                put("resource", "$base/mcp")
            },
        )
        assertEquals(400, reusedRefresh.code)
        assertEquals("invalid_grant", reusedRefresh.json()["error"]!!.jsonPrimitive.content)

        val basicRecords = modernToolCall(
            token = basicAccess,
            id = 11,
            tool = "list_personal_records",
            arguments = buildJsonObject { put("dataset", "bills") },
            resource = "$base/mcp",
        )
        assertTrue(
            basicRecords.json()["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean(),
        )

        val revoke = request(
            "POST",
            "/oauth/revoke",
            headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            body = form(
                "client_id" to clientId,
                "token" to basicAccess,
            ).toByteArray(),
        )
        assertEquals(200, revoke.code)
        val afterRevoke = modernToolCall(
            token = basicAccess,
            id = 12,
            tool = "get_memory_stats",
            arguments = buildJsonObject {},
            resource = "$base/mcp",
        )
        assertEquals(401, afterRevoke.code)
    }

    private fun seedLibrary() {
        marker = "mcp-marker-${UUID.randomUUID()}"
        memoryUid = "coloros:m1"
        val mediaFile = File(workDir, "shot.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10))
        }
        mediaId = sha256Hex("$memoryUid-$marker").take(32)
        val mediaRef = ApiMediaRef(
            id = mediaId,
            kind = "SCREENSHOT",
            fileName = "shot.png",
            mimeType = "image/png",
            sizeBytes = mediaFile.length(),
        )
        val memory = MemoryDto(
            uid = memoryUid,
            memoryId = "m1",
            summary = marker,
            dataText = "测试正文 $marker",
            collections = listOf("MCP 测试合集"),
            collectionIds = listOf("mc1"),
            bills = listOf(buildJsonObject { put("amount", JsonPrimitive(99)) }),
            hasSensitive = true,
            screenshot = mediaRef,
            media = listOf(mediaRef),
            hasMedia = true,
        )
        repository.ingest(
            parsed = ParsedLibrary(
                memories = listOf(memory),
                collections = listOf(
                    CollectionDto(
                        collectionId = "mc1",
                        name = "MCP 测试合集",
                        memoryCount = 1,
                        memoryIds = listOf("m1"),
                    ),
                ),
                datasets = mapOf("bills" to listOf(buildJsonObject { put("amount", JsonPrimitive(99)) })),
                media = listOf(
                    ExtractedMedia(
                        row = com.memory.connect.data.MediaRow(
                            id = mediaId,
                            memoryUid = memoryUid,
                            kind = "SCREENSHOT",
                            relativePath = "",
                            fileName = "shot.png",
                            mimeType = "image/png",
                            sizeBytes = mediaFile.length(),
                            sha256 = sha256Hex(mediaFile.readBytes()),
                            attachmentId = null,
                        ),
                        sourceFile = mediaFile,
                    ),
                ),
            ),
            rawDatabase = null,
            mode = com.memory.connect.data.ImportMode.REPLACE,
        )
    }

    private fun awaitHealth() {
        var lastError: Throwable? = null
        repeat(30) {
            try {
                if (request("GET", "/health").code == 200) return
            } catch (error: Throwable) {
                lastError = error
                Thread.sleep(100)
            }
        }
        throw AssertionError("MCP server did not become ready", lastError)
    }

    private fun rpcBody(
        method: String,
        params: JsonObject? = null,
        id: Int = 1,
    ): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        if (params != null) put("params", params)
    }.toString()

    private fun postJson(
        path: String,
        body: String,
        headers: Map<String, String>,
    ): HttpResult = request(
        method = "POST",
        path = path,
        headers = headers + mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json, text/event-stream",
        ),
        body = body.toByteArray(),
    )

    private fun modernCall(
        token: String,
        id: Int,
        method: String,
        params: JsonObject,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResult {
        val withMeta = JsonObject(
            params + mapOf(
                "_meta" to buildJsonObject {
                    put("io.modelcontextprotocol/protocolVersion", MODERN_VERSION)
                    putJsonObject("io.modelcontextprotocol/clientCapabilities") {}
                    putJsonObject("io.modelcontextprotocol/clientInfo") {
                        put("name", "instrumented-test")
                        put("version", "1")
                    }
                },
            ),
        )
        return postJson(
            "/mcp",
            rpcBody(method, withMeta, id),
            mapOf(
                "Authorization" to "Bearer $token",
                "MCP-Protocol-Version" to MODERN_VERSION,
            ) + extraHeaders,
        )
    }

    private fun modernToolCall(
        token: String,
        id: Int,
        tool: String,
        arguments: JsonObject,
        resource: String? = null,
    ): HttpResult {
        val headers = buildMap {
            put("Mcp-Method", "tools/call")
            put("Mcp-Name", tool)
            if (resource != null) put("Mcp-Resource", resource)
        }
        return modernCall(
            token = token,
            id = id,
            method = "tools/call",
            params = buildJsonObject {
                put("name", tool)
                put("arguments", arguments)
            },
            extraHeaders = headers,
        )
    }

    private fun legacyToolCall(
        headers: Map<String, String>,
        tool: String,
        arguments: JsonObject,
        id: Int,
    ): JsonObject {
        val response = postJson(
            "/mcp",
            rpcBody(
                "tools/call",
                buildJsonObject {
                    put("name", tool)
                    put("arguments", arguments)
                },
                id,
            ),
            headers,
        )
        assertEquals(200, response.code)
        return response.json()["result"]!!.jsonObject
    }

    private fun tokenRequest(fields: Map<String, String>): HttpResult = request(
        "POST",
        "/oauth/token",
        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        body = fields.entries.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }
            .toByteArray(),
    )

    private fun request(
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): HttpResult {
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val responseBody = stream?.use { input ->
                ByteArrayOutputStream().also { output -> input.copyTo(output) }.toString(Charsets.UTF_8.name())
            }.orEmpty()
            val responseHeaders = linkedMapOf<String, MutableList<String>>()
            for ((key, values) in connection.headerFields) {
                if (key == null) continue
                responseHeaders.getOrPut(key.lowercase()) { mutableListOf() }.addAll(values)
            }
            return HttpResult(code, responseHeaders, responseBody)
        } finally {
            connection.disconnect()
        }
    }

    private fun rawRequest(
        method: String,
        path: String,
        headers: Map<String, String>,
        host: String = "127.0.0.1:$port",
        body: ByteArray? = null,
    ): Int {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            val requestHead = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $host\r\n")
                append("Connection: close\r\n")
                headers.forEach { (key, value) -> append("$key: $value\r\n") }
                if (body != null) append("Content-Length: ${body.size}\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(requestHead.toByteArray(Charsets.ISO_8859_1))
                if (body != null) write(body)
                flush()
            }
            val statusLine = socket.getInputStream()
                .bufferedReader(Charsets.ISO_8859_1)
                .readLine()
                .orEmpty()
            return statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                ?: throw AssertionError("Invalid HTTP status line: $statusLine")
        }
    }

    private fun query(vararg fields: Pair<String, String>): String =
        fields.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }

    private fun form(vararg fields: Pair<String, String>): String = query(*fields)

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )

    private data class HttpResult(
        val code: Int,
        val headers: Map<String, List<String>>,
        val body: String,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()

        fun json(): JsonObject = AppJson.parseToJsonElement(body).jsonObject
    }

    companion object {
        private const val MODERN_VERSION = "2026-07-28"
        private const val VERIFIER =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~"

        private val TestSecretStore = object : SecretStore {
            override fun encrypt(plain: ByteArray): String =
                Base64.getEncoder().encodeToString(plain)

            override fun decrypt(encoded: String): ByteArray =
                Base64.getDecoder().decode(encoded)
        }
    }
}
