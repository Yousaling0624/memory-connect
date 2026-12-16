package com.memory.connect.mcp

import com.memory.connect.access.AccessRepository
import com.memory.connect.access.OAuthException
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.McpConfig
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.util.AppJson
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseQueryString
import io.ktor.utils.io.readAvailable
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.contentType
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.SecureRandom
import java.util.Base64 as JdkBase64
import java.util.concurrent.ConcurrentHashMap

class McpHttpServer(
    private val library: LibraryRepository,
    private val access: AccessRepository,
    private val config: McpConfig,
    private val baseUrls: List<String>,
) {
    private val protocol = McpProtocolHandler(library, access)
    private val sessions = ConcurrentHashMap<String, LegacySession>()
    private val random = SecureRandom()
    private val normalizedBases = baseUrls.map { it.trimEnd('/') }.filter { it.isNotBlank() }.distinct()
        .ifEmpty { listOf("http://127.0.0.1:${config.port}") }
    private val canonicalBase = normalizedBases.first()
    private val canonicalResource = "$canonicalBase/mcp"
    private val allowedOriginList = (normalizedBases.mapNotNull(::originOf) + listOf(
        "http://127.0.0.1:${config.port}",
        "http://localhost:${config.port}",
        "http://[::1]:${config.port}",
    )).map { it.lowercase() }.distinct()
    private val allowedOrigins = allowedOriginList.toSet()
    private val allowedResources = (allowedOriginList.map { "$it/mcp" } + canonicalResource).toSet()
    private var stopAction: (() -> Unit)? = null

    fun start() {
        if (stopAction != null) return
        val host = if (config.allowLan) "0.0.0.0" else "127.0.0.1"
        val server = embeddedServer(CIO, host = host, port = config.port) {
            routing {
                get("/health") { call.respondJson(HttpStatusCode.OK, buildJsonObject { put("status", "ok") }) }
                get("/.well-known/oauth-protected-resource") {
                    call.respondJson(HttpStatusCode.OK, protectedResourceMetadata(requestBase(call)))
                }
                get("/.well-known/oauth-protected-resource/mcp") {
                    call.respondJson(HttpStatusCode.OK, protectedResourceMetadata(requestBase(call)))
                }
                get("/.well-known/oauth-authorization-server") {
                    call.respondJson(HttpStatusCode.OK, authorizationServerMetadata(requestBase(call)))
                }
                get("/.well-known/oauth-authorization-server/mcp") {
                    call.respondJson(HttpStatusCode.OK, authorizationServerMetadata(requestBase(call)))
                }
                get("/.well-known/openid-configuration") {
                    call.respondJson(HttpStatusCode.OK, authorizationServerMetadata(requestBase(call)))
                }

                post("/oauth/register") { handleRegister(call) }
                get("/oauth/authorize") { handleAuthorizePage(call) }
                get("/oauth/authorize/status") { handleAuthorizeStatus(call) }
                post("/oauth/token") { handleToken(call) }
                post("/oauth/revoke") { handleRevoke(call) }

                post("/mcp") { handleMcpPost(call) }
                get("/mcp") {
                    call.response.headers.append(HttpHeaders.Allow, "POST")
                    call.respondJson(
                        HttpStatusCode.MethodNotAllowed,
                        errorJson("method_not_allowed", "此 MCP 服务仅支持 Streamable HTTP POST"),
                    )
                }
            }
        }
        server.start(wait = false)
        stopAction = {
            runBlocking { server.stop(500, 2_000) }
        }
        access.cleanupExpired()
    }

    fun stop() {
        val action = stopAction ?: return
        stopAction = null
        runCatching { action() }
        sessions.clear()
    }

    private suspend fun handleMcpPost(call: ApplicationCall) {
        val origin = call.request.headers[HttpHeaders.Origin]
        if (origin != null && origin.lowercase() !in allowedOrigins) {
            call.respondJson(
                HttpStatusCode.Forbidden,
                errorJson("invalid_origin", "Origin 不在允许列表中"),
            )
            return
        }
        val bearer = bearerToken(call.request.headers[HttpHeaders.Authorization])
        val requestBase = requestBase(call)
        val principal = access.authenticateBearer(bearer, expectedResource = "$requestBase/mcp")
        if (principal == null) {
            call.response.headers.append(
                HttpHeaders.WWWAuthenticate,
                "Bearer resource_metadata=\"$requestBase/.well-known/oauth-protected-resource\", scope=\"memories.basic\"",
            )
            call.respondJson(
                HttpStatusCode.Unauthorized,
                errorJson("invalid_token", "需要有效的 Bearer Token 或 OAuth 访问令牌"),
            )
            return
        }
        val contentType = call.request.contentType()
        if (contentType.match(ContentType.Application.Json).not()) {
            call.respondJson(
                HttpStatusCode.UnsupportedMediaType,
                errorJson("invalid_content_type", "Content-Type 必须是 application/json"),
            )
            return
        }
        val accept = call.request.headers[HttpHeaders.Accept].orEmpty()
        if (accept.isNotBlank() &&
            "application/json" !in accept && "*/*" !in accept && "text/event-stream" !in accept
        ) {
            call.respondJson(
                HttpStatusCode.NotAcceptable,
                errorJson("invalid_accept", "Accept 必须包含 application/json"),
            )
            return
        }
        val rawBody = receiveLimitedText(call, MAX_RPC_BODY_BYTES) ?: run {
            call.respondJson(
                HttpStatusCode.PayloadTooLarge,
                rpcErrorResponse(JsonNull, -32600, "Request body too large"),
            )
            return
        }
        val request = runCatching { AppJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull()
        if (request == null) {
            call.respondJson(
                HttpStatusCode.BadRequest,
                rpcErrorResponse(JsonNull, -32700, "Parse error"),
            )
            return
        }
        val method = request["method"]?.let { (it as? JsonPrimitive)?.contentOrNull }
        val params = request["params"] as? JsonObject
        val requestId = request["id"] ?: JsonNull
        val meta = (params?.get("_meta") as? JsonObject) ?: (request["_meta"] as? JsonObject)
        val metaVersion = meta?.let {
            it.stringOrNull("io.modelcontextprotocol/protocolVersion") ?: it.stringOrNull("protocolVersion")
        }
        val headerVersion = call.request.headers["MCP-Protocol-Version"]
        val supportedVersions = listOf(McpProtocolHandler.MODERN_VERSION) +
            McpProtocolHandler.LEGACY_VERSIONS
        val supportedVersionSet = supportedVersions.toSet()
        val unsupportedVersion = listOfNotNull(metaVersion, headerVersion)
            .firstOrNull { it !in supportedVersionSet }
        if (unsupportedVersion != null) {
            call.respondJson(
                HttpStatusCode.BadRequest,
                rpcErrorResponse(
                    id = requestId,
                    code = ERROR_UNSUPPORTED_PROTOCOL_VERSION,
                    message = "不支持的 MCP 协议版本：$unsupportedVersion",
                    data = buildJsonObject {
                        putJsonArray("supported") {
                            supportedVersions.forEach { add(JsonPrimitive(it)) }
                        }
                        put("requested", unsupportedVersion)
                    },
                ),
            )
            return
        }
        val usingModern = metaVersion == McpProtocolHandler.MODERN_VERSION
        if (usingModern != (headerVersion == McpProtocolHandler.MODERN_VERSION)) {
            call.respondJson(
                HttpStatusCode.BadRequest,
                rpcErrorResponse(
                    requestId,
                    ERROR_HEADER_MISMATCH,
                    "params._meta 与 MCP-Protocol-Version 必须同时声明 ${
                        McpProtocolHandler.MODERN_VERSION
                    }",
                ),
            )
            return
        }
        val sessionHeader = call.request.headers["Mcp-Session-Id"]
        val negotiatedLegacyVersion: String

        if (usingModern) {
            val clientCapabilities = meta.get("io.modelcontextprotocol/clientCapabilities")
            if (clientCapabilities !is JsonObject) {
                call.respondJson(
                    HttpStatusCode.BadRequest,
                    rpcErrorResponse(
                        requestId,
                        -32602,
                        "现代协议请求必须在 params._meta 中提供 io.modelcontextprotocol/clientCapabilities 对象",
                    ),
                )
                return
            }
            val methodHeader = call.request.headers["Mcp-Method"]
            if (methodHeader == null || methodHeader != method) {
                call.respondJson(
                    HttpStatusCode.BadRequest,
                    rpcErrorResponse(
                        requestId,
                        ERROR_HEADER_MISMATCH,
                        "Mcp-Method 请求头必须与 JSON-RPC method 一致",
                    ),
                )
                return
            }
            if (method == "tools/call") {
                val toolName = params?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
                val nameHeader = call.request.headers["Mcp-Name"]
                if (nameHeader == null || nameHeader != toolName) {
                    call.respondJson(
                        HttpStatusCode.BadRequest,
                        rpcErrorResponse(
                            requestId,
                            ERROR_HEADER_MISMATCH,
                            "Mcp-Name 请求头必须与 tools/call 的工具名一致",
                        ),
                    )
                    return
                }
            }
            negotiatedLegacyVersion = McpProtocolHandler.LEGACY_LATEST
        } else {
            if (method == "initialize") {
                negotiatedLegacyVersion = params?.stringOrNull("protocolVersion")
                    ?.takeIf { it in McpProtocolHandler.LEGACY_VERSIONS }
                    ?: McpProtocolHandler.LEGACY_LATEST
            } else {
                if (sessionHeader.isNullOrBlank()) {
                    call.respondJson(
                        HttpStatusCode.BadRequest,
                        rpcErrorResponse(requestId, -32600, "缺少 Mcp-Session-Id"),
                    )
                    return
                }
                val session = sessions[sessionHeader]
                    ?.takeIf { System.currentTimeMillis() - it.createdAt <= SESSION_TTL_MS }
                if (session == null) {
                    sessions.remove(sessionHeader)
                    call.respondJson(
                        HttpStatusCode.NotFound,
                        rpcErrorResponse(requestId, -32600, "Mcp-Session-Id 无效或已过期"),
                    )
                    return
                }
                negotiatedLegacyVersion = session.protocolVersion
                if (headerVersion != null && headerVersion != negotiatedLegacyVersion) {
                    call.respondJson(
                        HttpStatusCode.BadRequest,
                        rpcErrorResponse(
                            requestId,
                            ERROR_HEADER_MISMATCH,
                            "MCP-Protocol-Version 与会话协商的版本不一致",
                        ),
                    )
                    return
                }
            }
        }

        val outcome = protocol.handle(
            principal = principal,
            request = request,
            modern = usingModern,
            legacyVersion = negotiatedLegacyVersion,
        )
        var newSessionId: String? = null
        if (!usingModern && method == "initialize" && outcome.response?.containsKey("result") == true) {
            newSessionId = randomToken(24)
            val now = System.currentTimeMillis()
            sessions.entries.removeIf { now - it.value.createdAt > SESSION_TTL_MS }
            while (sessions.size >= MAX_SESSIONS) {
                val oldest = sessions.entries.minByOrNull { it.value.createdAt } ?: break
                sessions.remove(oldest.key, oldest.value)
            }
            sessions[newSessionId] = LegacySession(negotiatedLegacyVersion, now)
            call.response.headers.append("Mcp-Session-Id", newSessionId)
        } else if (!usingModern && sessionHeader != null) {
            call.response.headers.append("MCP-Protocol-Version", negotiatedLegacyVersion)
        }
        if (usingModern) {
            call.response.headers.append("MCP-Protocol-Version", McpProtocolHandler.MODERN_VERSION)
        }
        if (outcome.httpStatus == 404) {
            call.respondJson(HttpStatusCode.NotFound, outcome.response ?: JsonObject(emptyMap()))
        } else if (outcome.httpStatus != 200) {
            call.respondJson(
                HttpStatusCode.fromValue(outcome.httpStatus),
                outcome.response ?: JsonObject(emptyMap()),
            )
        } else if (outcome.isNotification || outcome.response == null) {
            call.respond(HttpStatusCode.Accepted)
        } else {
            call.respondJson(HttpStatusCode.OK, outcome.response)
        }
    }

    private suspend fun handleRegister(call: ApplicationCall) {
        val raw = receiveLimitedText(call, MAX_OAUTH_BODY_BYTES) ?: run {
            call.respondJson(HttpStatusCode.PayloadTooLarge, errorJson("invalid_request", "Request too large"))
            return
        }
        val body = runCatching { AppJson.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (body == null) {
            call.respondJson(HttpStatusCode.BadRequest, errorJson("invalid_client_metadata", "Invalid JSON"))
            return
        }
        val redirectUris = (body["redirect_uris"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        val name = body.stringOrNull("client_name") ?: "OAuth 客户端"
        val authMethod = body.stringOrNull("token_endpoint_auth_method") ?: "none"
        try {
            val registered = access.registerOAuthClient(name, redirectUris, authMethod)
            call.respondJson(
                HttpStatusCode.Created,
                buildJsonObject {
                    put("client_id", registered.clientId)
                    registered.clientSecret?.let { put("client_secret", it) }
                    put("client_id_issued_at", System.currentTimeMillis() / 1000)
                    if (registered.clientSecret != null) put("client_secret_expires_at", 0)
                    put("client_name", registered.clientName)
                    put("redirect_uris", buildJsonArray { registered.redirectUris.forEach { add(JsonPrimitive(it)) } })
                    put("grant_types", buildJsonArray {
                        add(JsonPrimitive("authorization_code"))
                        add(JsonPrimitive("refresh_token"))
                    })
                    put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
                    put("token_endpoint_auth_method", registered.tokenEndpointAuthMethod)
                    put("scope", SCOPE_STRING)
                },
            )
        } catch (error: OAuthException) {
            call.respondJson(HttpStatusCode.BadRequest, errorJson(error.error, error.message))
        }
    }

    private suspend fun handleAuthorizePage(call: ApplicationCall) {
        val params = call.request.queryParameters
        val clientId = params["client_id"].orEmpty()
        val redirectUri = params["redirect_uri"].orEmpty()
        val pair = access.getOAuthClient(clientId)
        if (pair == null) {
            call.respondHtml(HttpStatusCode.BadRequest, simplePage("授权失败", "未知或已停用的 OAuth 客户端。"))
            return
        }
        val (client, config) = pair
        if (redirectUri !in config.redirectUris) {
            call.respondHtml(HttpStatusCode.BadRequest, simplePage("授权失败", "redirect_uri 未注册。"))
            return
        }
        val state = params["state"]
        if (params["response_type"] != "code") {
            respondRedirectError(call, redirectUri, "unsupported_response_type", "仅支持 response_type=code", state)
            return
        }
        val codeChallenge = params["code_challenge"].orEmpty()
        if (params["code_challenge_method"] != "S256" || !codeChallenge.matches(Regex("[A-Za-z0-9_-]{43,128}"))) {
            respondRedirectError(call, redirectUri, "invalid_request", "必须使用 PKCE S256", state)
            return
        }
        val rawScope = params["scope"]
        val resource = params["resource"]?.takeIf { it.isNotBlank() }?.trimEnd('/')
        if (resource != null && resource !in allowedResources) {
            respondRedirectError(call, redirectUri, "invalid_target", "resource 与服务地址不匹配", state)
            return
        }
        val requestedScopes = if (rawScope.isNullOrBlank()) {
            setOf(MemoryScope.BASIC)
        } else {
            val tokens = rawScope.split(' ', ',').filter { it.isNotBlank() }
            val parsed = MemoryScope.parseAll(tokens)
            if (parsed.isEmpty() || tokens.any { MemoryScope.parse(it) == null }) {
                respondRedirectError(call, redirectUri, "invalid_scope", "包含不支持的 scope", state)
                return
            }
            MemoryScope.normalize(parsed)
        }
        val pending = try {
            access.createPendingOAuth(
                client = client,
                config = config,
                redirectUri = redirectUri,
                state = state,
                codeChallenge = codeChallenge,
                scopes = requestedScopes,
                resource = resource,
            )
        } catch (error: OAuthException) {
            respondRedirectError(call, redirectUri, error.error, error.message, state)
            return
        }
        call.respondHtml(HttpStatusCode.OK, authorizePage(pending.id, client.name, requestedScopes, pending.expiresAt))
    }

    private suspend fun respondRedirectError(
        call: ApplicationCall,
        redirectUri: String,
        code: String,
        description: String,
        state: String?,
    ) {
        val query = buildList {
            add("error=${urlEncode(code)}")
            add("error_description=${urlEncode(description)}")
            if (!state.isNullOrEmpty()) add("state=${urlEncode(state)}")
        }.joinToString("&")
        val location = redirectUri + if ('?' in redirectUri) "&$query" else "?$query"
        call.response.headers.append(
            HttpHeaders.Location,
            addAuthorizationIssuer(location, requestBase(call)),
        )
        call.respond(HttpStatusCode.Found)
    }

    private suspend fun handleAuthorizeStatus(call: ApplicationCall) {
        val id = call.request.queryParameters["id"].orEmpty()
        if (!id.matches(Regex("[A-Za-z0-9_-]{16,80}"))) {
            call.respondJson(HttpStatusCode.BadRequest, errorJson("invalid_request", "缺少有效的授权请求 ID"))
            return
        }
        val result = access.pollPendingOAuth(id)
        if (result == null) {
            call.respondJson(HttpStatusCode.OK, buildJsonObject { put("status", "expired") })
            return
        }
        call.respondJson(
            HttpStatusCode.OK,
            buildJsonObject {
                put("status", result.status)
                result.redirectUri?.let {
                    put("redirect", addAuthorizationIssuer(it, requestBase(call)))
                }
            },
        )
    }

    private suspend fun handleToken(call: ApplicationCall) {
        val raw = receiveLimitedText(call, MAX_OAUTH_BODY_BYTES) ?: run {
            call.respondJson(HttpStatusCode.PayloadTooLarge, errorJson("invalid_request", "Request too large"))
            return
        }
        val form = parseQueryString(raw)
        val basic = parseBasicAuth(call.request.headers[HttpHeaders.Authorization])
        val clientId = basic?.first ?: form["client_id"].orEmpty()
        val clientSecret = basic?.second ?: form["client_secret"]
        val grantType = form["grant_type"].orEmpty()
        val resource = form["resource"]?.trim()?.takeIf { it.isNotEmpty() }?.trimEnd('/')
        if (resource != null && resource !in allowedResources) {
            call.respondJson(
                HttpStatusCode.BadRequest,
                errorJson("invalid_target", "resource 与服务地址不匹配"),
            )
            return
        }
        try {
            val tokens = when (grantType) {
                "authorization_code" -> access.exchangeAuthorizationCode(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    code = form["code"].orEmpty(),
                    redirectUri = form["redirect_uri"].orEmpty(),
                    codeVerifier = form["code_verifier"].orEmpty(),
                    resource = resource,
                    issuer = canonicalBase,
                )
                "refresh_token" -> {
                    val scopeRaw = form["scope"]
                    val requestedScope = if (scopeRaw.isNullOrBlank()) {
                        null
                    } else {
                        val tokens = scopeRaw.split(' ', ',').filter { it.isNotBlank() }
                        val parsed = tokens.map { it to MemoryScope.parse(it) }
                        if (parsed.isEmpty() || parsed.any { it.second == null }) {
                            throw OAuthException("invalid_scope", "包含不支持的 scope")
                        }
                        parsed.mapNotNull { it.second }.toSet()
                    }
                    access.refreshOAuthToken(
                        clientId = clientId,
                        clientSecret = clientSecret,
                        refreshToken = form["refresh_token"].orEmpty(),
                        requestedScope = requestedScope,
                        resource = resource,
                        issuer = canonicalBase,
                    )
                }
                else -> throw OAuthException("unsupported_grant_type", "Unsupported grant_type")
            }
            call.respondJson(
                HttpStatusCode.OK,
                buildJsonObject {
                    put("access_token", tokens.accessToken)
                    put("token_type", tokens.tokenType)
                    put("expires_in", tokens.expiresIn)
                    put("refresh_token", tokens.refreshToken)
                    put("scope", tokens.scope)
                },
            )
        } catch (error: OAuthException) {
            val status = if (error.error == "invalid_client") HttpStatusCode.Unauthorized else HttpStatusCode.BadRequest
            if (status == HttpStatusCode.Unauthorized) {
                call.response.headers.append(HttpHeaders.WWWAuthenticate, "Basic realm=\"memory-connect\"")
            }
            call.respondJson(status, errorJson(error.error, error.message))
        }
    }

    private suspend fun handleRevoke(call: ApplicationCall) {
        val raw = receiveLimitedText(call, MAX_OAUTH_BODY_BYTES) ?: run {
            call.respondJson(HttpStatusCode.PayloadTooLarge, errorJson("invalid_request", "Request too large"))
            return
        }
        val form = parseQueryString(raw)
        val basic = parseBasicAuth(call.request.headers[HttpHeaders.Authorization])
        val clientId = basic?.first ?: form["client_id"].orEmpty()
        val clientSecret = basic?.second ?: form["client_secret"]
        try {
            access.revokeOAuthToken(clientId, clientSecret, form["token"].orEmpty())
            call.respond(HttpStatusCode.OK)
        } catch (error: OAuthException) {
            val status = if (error.error == "invalid_client") HttpStatusCode.Unauthorized else HttpStatusCode.BadRequest
            call.respondJson(status, errorJson(error.error, error.message))
        }
    }

    private fun protectedResourceMetadata(base: String): JsonObject = buildJsonObject {
        put("resource", "$base/mcp")
        put("authorization_servers", buildJsonArray { add(JsonPrimitive(base)) })
        put("scopes_supported", buildJsonArray {
            MemoryScope.entries.forEach { add(JsonPrimitive(it.wireName)) }
        })
        put("bearer_methods_supported", buildJsonArray { add(JsonPrimitive("header")) })
        put("resource_name", "Memory Connect MCP")
    }

    private fun authorizationServerMetadata(base: String): JsonObject = buildJsonObject {
        put("issuer", base)
        put("authorization_endpoint", "$base/oauth/authorize")
        put("token_endpoint", "$base/oauth/token")
        put("registration_endpoint", "$base/oauth/register")
        put("revocation_endpoint", "$base/oauth/revoke")
        put("response_types_supported", buildJsonArray { add(JsonPrimitive("code")) })
        put("grant_types_supported", buildJsonArray {
            add(JsonPrimitive("authorization_code"))
            add(JsonPrimitive("refresh_token"))
        })
        put("token_endpoint_auth_methods_supported", buildJsonArray {
            add(JsonPrimitive("none"))
            add(JsonPrimitive("client_secret_basic"))
            add(JsonPrimitive("client_secret_post"))
        })
        put("revocation_endpoint_auth_methods_supported", buildJsonArray {
            add(JsonPrimitive("none"))
            add(JsonPrimitive("client_secret_basic"))
            add(JsonPrimitive("client_secret_post"))
        })
        put("code_challenge_methods_supported", buildJsonArray { add(JsonPrimitive("S256")) })
        put(
            "authorization_response_iss_parameter_supported",
            base.startsWith("https://", ignoreCase = true),
        )
        put("scopes_supported", buildJsonArray {
            MemoryScope.entries.forEach { add(JsonPrimitive(it.wireName)) }
        })
    }

    private fun authorizePage(
        pendingId: String,
        clientName: String,
        scopes: Set<MemoryScope>,
        expiresAt: Long,
    ): String {
        val scopeItems = scopes.sortedBy { it.ordinal }.joinToString("") { scope ->
            "<li><b>${escapeHtml(scopeTitle(scope))}</b><span>${escapeHtml(scopeDescription(scope))}</span></li>"
        }
        val expiresMinutes = ((expiresAt - System.currentTimeMillis()).coerceAtLeast(0) / 60000).coerceAtLeast(1)
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>Memory Connect 授权</title>
              <style>
                :root { color-scheme: light dark; --primary:#6750a4; --surface:#fef7ff; --on-surface:#1d1b20; --outline:#cac4d0; }
                @media (prefers-color-scheme: dark) { :root { --surface:#141218; --on-surface:#e6e0e9; --outline:#49454f; } }
                * { box-sizing:border-box; } body { margin:0; font-family:system-ui,-apple-system,"Segoe UI",sans-serif; background:var(--surface); color:var(--on-surface); }
                main { max-width:560px; margin:0 auto; padding:40px 20px; } .card { border:1px solid var(--outline); border-radius:24px; padding:24px; }
                h1 { font-size:24px; margin:0 0 8px; } h2 { font-size:18px; margin:0 0 12px; } p { line-height:1.6; }
                ul { list-style:none; padding:0; margin:16px 0; } li { padding:12px 0; border-top:1px solid var(--outline); }
                li:first-child { border-top:0; } li b { display:block; margin-bottom:4px; } li span { opacity:.8; font-size:14px; }
                .badge { display:inline-block; padding:6px 12px; border-radius:999px; background:var(--primary); color:white; font-size:13px; margin-bottom:18px; }
                .note { padding:14px; border-radius:16px; background:color-mix(in srgb,var(--primary) 10%,transparent); }
                .status { margin-top:18px; font-size:14px; opacity:.8; } code { font-family:ui-monospace,monospace; }
              </style>
            </head>
            <body><main><div class="card">
              <div class="badge">Memory Connect</div>
              <h1>授权请求</h1>
              <p><b>${escapeHtml(clientName)}</b> 请求只读访问你的 Memory Connect 资料库。</p>
              <h2>请求的权限</h2>
              <ul>$scopeItems</ul>
              <div class="note">请在已解锁手机上的 <b>Memory Connect → 共享 → 应用授权</b> 中批准或拒绝。本页面会在 ${expiresMinutes} 分钟内自动继续。</div>
              <div class="status" id="status">等待手机端确认…</div>
            </div></main>
            <script>
              const requestId = "${escapeJs(pendingId)}";
              const statusEl = document.getElementById('status');
              async function poll() {
                try {
                  const response = await fetch('/oauth/authorize/status?id=' + encodeURIComponent(requestId), { cache: 'no-store' });
                  const data = await response.json();
                  if (data.redirect) { statusEl.textContent = '已处理，正在返回应用…'; location.replace(data.redirect); return; }
                  if (data.status === 'delivered') { statusEl.textContent = '授权已处理，请返回应用。'; return; }
                  if (data.status === 'expired') { statusEl.textContent = '授权请求已过期，请回到应用重新发起连接。'; return; }
                  statusEl.textContent = '等待手机端确认…';
                } catch (_) { statusEl.textContent = '正在重试连接…'; }
                setTimeout(poll, 1500);
              }
              poll();
            </script>
            </body></html>
        """.trimIndent()
    }

    private fun simplePage(title: String, message: String): String = """
        <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>${escapeHtml(title)}</title></head>
        <body style="font-family:system-ui,sans-serif;max-width:520px;margin:48px auto;padding:0 20px">
        <h1>${escapeHtml(title)}</h1><p>${escapeHtml(message)}</p>
        </body></html>
    """.trimIndent()

    private fun scopeTitle(scope: MemoryScope): String = when (scope) {
        MemoryScope.BASIC -> "基础记忆"
        MemoryScope.SENSITIVE -> "个人敏感记录"
        MemoryScope.MEDIA -> "截图与媒体"
    }

    private fun scopeDescription(scope: MemoryScope): String = when (scope) {
        MemoryScope.BASIC -> "摘要、原文、时间、来源、关键词、合集与标签"
        MemoryScope.SENSITIVE -> "账单、取件码、地址、实体与个人记录"
        MemoryScope.MEDIA -> "查看截图和图片附件"
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun escapeJs(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

    private suspend fun receiveLimitedText(call: ApplicationCall, maxBytes: Int): String? {
        val declaredLength = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declaredLength != null && declaredLength > maxBytes) return null
        val channel = call.receiveChannel()
        val buffer = ByteArray(8 * 1024)
        val output = ByteArrayOutputStream()
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read == -1) break
            if (read == 0) continue
            if (output.size() + read > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private suspend fun ApplicationCall.respondJson(status: HttpStatusCode, body: JsonObject) {
        response.headers.append(HttpHeaders.CacheControl, "no-store")
        respondText(body.toString(), ContentType.Application.Json, status)
    }

    private suspend fun ApplicationCall.respondHtml(status: HttpStatusCode, html: String) {
        response.headers.append(HttpHeaders.CacheControl, "no-store")
        response.headers.append("X-Content-Type-Options", "nosniff")
        response.headers.append("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'")
        response.headers.append("Referrer-Policy", "no-referrer")
        respondText(html, ContentType.Text.Html.withParameter("charset", "utf-8"), status)
    }

    private fun bearerToken(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val prefix = "Bearer "
        if (!header.startsWith(prefix, ignoreCase = true)) return null
        return header.substring(prefix.length).trim().takeIf { it.isNotEmpty() }
    }

    private fun parseBasicAuth(header: String?): Pair<String, String>? {
        if (header.isNullOrBlank() || !header.startsWith("Basic ", ignoreCase = true)) return null
        return runCatching {
            val decoded = String(JdkBase64.getDecoder().decode(header.substringAfter(' ').trim()), Charsets.UTF_8)
            val index = decoded.indexOf(':')
            if (index < 0) null else decoded.substring(0, index) to decoded.substring(index + 1)
        }.getOrNull()
    }

    private fun errorJson(code: String, description: String): JsonObject = buildJsonObject {
        put("error", code)
        put("error_description", description)
    }

    private fun rpcErrorResponse(
        id: JsonElement,
        code: Int,
        message: String,
        data: JsonElement? = null,
    ): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
            if (data != null) put("data", data)
        }
    }

    private fun originOf(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme.lowercase()
        val host = uri.host?.lowercase() ?: return@runCatching null
        val port = when {
            uri.port == -1 -> ""
            scheme == "http" && uri.port == 80 -> ""
            scheme == "https" && uri.port == 443 -> ""
            else -> ":${uri.port}"
        }
        "$scheme://$host$port"
    }.getOrNull()

    private fun requestBase(call: ApplicationCall): String {
        val origin = call.request.headers[HttpHeaders.Origin]?.trim()?.trimEnd('/')?.lowercase()
        if (origin != null && origin in allowedOrigins) return origin
        val hostHeader = call.request.headers[HttpHeaders.Host]?.trim()?.lowercase()
        if (!hostHeader.isNullOrBlank()) {
            allowedOriginList.firstOrNull { originAuthority(it) == hostHeader }?.let { return it }
        }
        return canonicalBase
    }

    private fun originAuthority(origin: String): String =
        origin.substringAfter("://", missingDelimiterValue = "")

    private fun urlEncode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun addAuthorizationIssuer(redirectUri: String, base: String): String {
        if (!base.startsWith("https://", ignoreCase = true)) return redirectUri
        val separator = if ('?' in redirectUri) "&" else "?"
        return "$redirectUri${separator}iss=${urlEncode(base)}"
    }

    private fun randomToken(bytes: Int): String {
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return JdkBase64.getUrlEncoder().withoutPadding().encodeToString(data)
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull
    }

    private data class LegacySession(
        val protocolVersion: String,
        val createdAt: Long,
    )

    companion object {
        private const val ERROR_HEADER_MISMATCH = -32020
        private const val ERROR_UNSUPPORTED_PROTOCOL_VERSION = -32022
        private const val MAX_RPC_BODY_BYTES = 2 * 1024 * 1024
        private const val MAX_OAUTH_BODY_BYTES = 128 * 1024
        private const val MAX_SESSIONS = 512
        private const val SESSION_TTL_MS = 24 * 3600 * 1000L
        private const val SCOPE_STRING = "memories.basic memories.sensitive memories.media"
    }
}

