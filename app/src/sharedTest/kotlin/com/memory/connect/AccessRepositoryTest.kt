package com.memory.connect

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.access.AccessRepository
import com.memory.connect.access.OAuthException
import com.memory.connect.data.AccessRequestRecord
import com.memory.connect.data.ClientRecord
import com.memory.connect.data.ImportMode
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.MemoDatabase
import com.memory.connect.data.SecretStore
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AccessRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: MemoDatabase
    private lateinit var repository: AccessRepository
    private val createdClients = mutableListOf<String>()
    private val runId = UUID.randomUUID().toString().take(8)
    private lateinit var databaseName: String

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "test-access-$runId.db"
        database = MemoDatabase(context, databaseName)
        repository = AccessRepository(database, TestSecretStore)
    }

    @After
    fun tearDown() {
        createdClients.forEach(repository::revokeClient)
        database.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun pairingTokenLifecycleAndScopeEnforcement() {
        val (client, token) = repository.createPairingClient(
            "Instrumented $runId",
            setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE),
        )
        createdClients += client.id

        assertTrue(token.startsWith("mc_pat_"))
        assertEquals(token, repository.revealPairingToken(client.id))
        val principal = repository.authenticateBearer(token)
        assertNotNull(principal)
        assertEquals(setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE), principal!!.scopes)

        repository.setClientEnabled(client.id, false)
        assertNull(repository.authenticateBearer(token))

        repository.setClientEnabled(client.id, true)
        assertNotNull(repository.authenticateBearer(token))

        repository.revokeClient(client.id)
        assertNull(repository.authenticateBearer(token))
        assertNull(repository.revealPairingToken(client.id))
    }

    @Test
    fun oauthPkceRefreshRotationAndRevocation() {
        val redirect = "http://127.0.0.1:45678/callback"
        val registered = repository.registerOAuthClient(
            clientName = "Inst OAuth $runId",
            redirectUris = listOf(redirect),
            tokenEndpointAuthMethod = "none",
        )
        createdClients += registered.clientId
        val client = repository.findClient(registered.clientId)!!
        val config = repository.getOAuthClient(registered.clientId)!!.second

        val verifier = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(48) { (it * 13 + runId.length).toByte() })
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )
        val pending = repository.createPendingOAuth(
            client = client,
            config = config,
            redirectUri = redirect,
            state = "state-$runId",
            codeChallenge = challenge,
            scopes = setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE),
            resource = null,
        )
        assertEquals("pending", repository.pollPendingOAuth(pending.id)?.status)
        assertTrue(
            repository.resolvePendingOAuth(
                pending.id,
                approve = true,
                approvedScopes = setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE),
            ),
        )
        val approved = repository.pollPendingOAuth(pending.id)
        assertEquals("approved", approved?.status)
        assertNotNull(approved?.code)
        assertTrue(approved!!.redirectUri!!.contains("code="))
        assertTrue(approved.redirectUri.contains("state=state-$runId"))

        val tokens = repository.exchangeAuthorizationCode(
            clientId = registered.clientId,
            clientSecret = null,
            code = approved.code!!,
            redirectUri = redirect,
            codeVerifier = verifier,
            resource = null,
            issuer = "http://127.0.0.1",
        )
        val principal = repository.authenticateBearer(tokens.accessToken)
        assertNotNull(principal)
        assertEquals(setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE), principal!!.scopes)

        val refreshed = repository.refreshOAuthToken(
            clientId = registered.clientId,
            clientSecret = null,
            refreshToken = tokens.refreshToken,
            requestedScope = setOf(MemoryScope.BASIC),
            resource = null,
            issuer = "http://127.0.0.1",
        )
        assertEquals(setOf(MemoryScope.BASIC), repository.authenticateBearer(refreshed.accessToken)!!.scopes)
        assertThrows(OAuthException::class.java) {
            repository.refreshOAuthToken(
                clientId = registered.clientId,
                clientSecret = null,
                refreshToken = tokens.refreshToken,
                requestedScope = null,
                resource = null,
                issuer = "http://127.0.0.1",
            )
        }

        repository.revokeOAuthToken(registered.clientId, null, refreshed.accessToken)
        assertNull(repository.authenticateBearer(refreshed.accessToken))
    }

    @Test
    fun oauthApprovalIsCappedToRequestedScopesAndDeliveredOnce() {
        val redirect = "http://127.0.0.1:45679/callback"
        val registered = repository.registerOAuthClient(
            clientName = "Scope Test $runId",
            redirectUris = listOf(redirect),
            tokenEndpointAuthMethod = "none",
        )
        createdClients += registered.clientId
        val client = repository.findClient(registered.clientId)!!
        val config = repository.getOAuthClient(registered.clientId)!!.second
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(48) { 7 })
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )
        val pending = repository.createPendingOAuth(
            client = client,
            config = config,
            redirectUri = redirect,
            state = "scope-state",
            codeChallenge = challenge,
            scopes = setOf(MemoryScope.BASIC, MemoryScope.MEDIA),
            resource = null,
        )

        assertTrue(
            repository.resolvePendingOAuth(
                pending.id,
                approve = true,
                approvedScopes = setOf(MemoryScope.SENSITIVE, MemoryScope.MEDIA),
            ),
        )
        val delivered = repository.pollPendingOAuth(pending.id)
        assertEquals("approved", delivered?.status)
        assertNotNull(delivered?.code)
        assertEquals("delivered", repository.pollPendingOAuth(pending.id)?.status)

        val tokens = repository.exchangeAuthorizationCode(
            clientId = registered.clientId,
            clientSecret = null,
            code = delivered!!.code!!,
            redirectUri = redirect,
            codeVerifier = verifier,
            resource = null,
            issuer = "http://127.0.0.1",
        )
        assertEquals(
            setOf(MemoryScope.BASIC, MemoryScope.MEDIA),
            repository.authenticateBearer(tokens.accessToken)!!.scopes,
        )
    }

    @Test
    fun accessRequestIsScopedAndExpires() {
        val cert = "a".repeat(64)
        val request: AccessRequestRecord = repository.createAccessRequest(
            packageName = "com.example.$runId",
            certSha256 = cert,
            clientName = "Example App",
            scopes = setOf(MemoryScope.MEDIA),
        )
        val found = repository.findAccessRequest(request.id)
        assertNotNull(found)
        assertEquals(listOf("memories.basic", "memories.media"), found!!.scopes)
        assertNull(repository.findAccessRequest(request.id, System.currentTimeMillis() + 60 * 60 * 1000))
        assertTrue(repository.finishAccessRequest(request.id))
        assertNull(repository.findAccessRequest(request.id))
    }

    private companion object {
        val TestSecretStore = object : SecretStore {
            override fun encrypt(plain: ByteArray): String =
                Base64.getEncoder().encodeToString(plain)

            override fun decrypt(encoded: String): ByteArray =
                Base64.getDecoder().decode(encoded)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class LibraryRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: MemoDatabase
    private lateinit var repository: LibraryRepository
    private val uid = "coloros:instrumented-${UUID.randomUUID()}"
    private val runId = UUID.randomUUID().toString().take(8)
    private lateinit var databaseName: String
    private lateinit var libraryDirectory: java.io.File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "test-library-$runId.db"
        database = MemoDatabase(context, databaseName)
        libraryDirectory = java.io.File(context.cacheDir, "test-library-$runId")
        repository = LibraryRepository(
            context,
            database,
            com.memory.connect.data.AppPreferences(context, "test-library-$runId"),
            libraryDirectory,
        )
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseName)
        libraryDirectory.deleteRecursively()
    }

    @Test
    fun ingestSearchAndScopeFiltering() = runBlocking {
        val marker = "unique-marker-${UUID.randomUUID()}"
        val memory = MemoryDto(
            uid = uid,
            memoryId = marker,
            summary = "测试 $marker",
            dataText = "原文 $marker",
            hasSensitive = true,
            bills = listOf(kotlinx.serialization.json.buildJsonObject {
                put("amount", kotlinx.serialization.json.JsonPrimitive(42))
            }),
        )
        val summary = repository.ingest(
            parsed = ParsedLibrary(listOf(memory), emptyList(), emptyMap(), emptyList()),
            rawDatabase = null,
            mode = ImportMode.MERGE,
        )
        assertEquals(1, summary.memoriesAdded + summary.memoriesUpdated)

        val basic = repository.searchMemories(
            query = marker,
            collectionId = null,
            limit = 10,
            offset = 0,
            scopes = setOf(MemoryScope.BASIC),
        )
        assertEquals(1, basic.total)
        assertNull(basic.items.single().bills)

        val sensitive = repository.getMemory(uid, setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE))
        assertEquals(1, sensitive?.bills?.size)
    }
}
