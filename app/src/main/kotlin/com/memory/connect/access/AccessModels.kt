package com.memory.connect.access

import com.memory.connect.data.ClientRecord
import com.memory.connect.sdk.MemoryScope
import kotlinx.serialization.Serializable

@Serializable
data class OAuthClientConfig(
    val redirectUris: List<String>,
    val tokenEndpointAuthMethod: String = "none",
    val grantTypes: List<String> = listOf("authorization_code", "refresh_token"),
)

data class RegisteredOAuthClient(
    val clientId: String,
    val clientSecret: String?,
    val clientName: String,
    val redirectUris: List<String>,
    val tokenEndpointAuthMethod: String,
)

data class OAuthTokenResponse(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long,
    val refreshToken: String,
    val scope: String,
)

data class OAuthPollResult(
    val status: String,
    val redirectUri: String? = null,
    val code: String? = null,
    val state: String? = null,
    val error: String? = null,
)

data class AuthPrincipal(
    val client: ClientRecord,
    val scopes: Set<MemoryScope>,
    val actorKey: String,
)

class OAuthException(
    val error: String,
    override val message: String,
) : Exception(message)

