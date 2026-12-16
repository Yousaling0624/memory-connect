package com.memory.connect

import android.content.Context
import android.content.pm.Signature
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.data.ImportMode
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.provider.MemoryContentProvider
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryConnect
import com.memory.connect.sdk.MemoryContract
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import org.robolectric.Shadows.shadowOf
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27])
class ProviderSdkIntegrationTest {
    private lateinit var context: Context
    private lateinit var graph: AppGraph
    private lateinit var provider: MemoryContentProvider
    private val runId = UUID.randomUUID().toString().take(8)
    private val memoryId = "provider-test-$runId"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        graph = AppGraph.from(context)
        graph.library.clearLibrary()
        graph.access.listClients("app").forEach { graph.access.revokeClient(it.id) }
        provider = Robolectric.setupContentProvider(
            MemoryContentProvider::class.java,
            MemoryContract.AUTHORITY,
        )
        val signature = Signature("memory-provider-test-$runId".toByteArray())
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0).apply {
            @Suppress("DEPRECATION")
            signatures = arrayOf(signature)
        }
        shadowOf(context.packageManager).apply {
            installPackage(packageInfo)
            getInternalMutablePackageInfo(context.packageName).apply {
                @Suppress("DEPRECATION")
                signatures = arrayOf(signature)
            }
            setPackagesForUid(context.applicationInfo.uid, context.packageName)
        }
        ShadowBinder.setCallingUid(context.applicationInfo.uid)
    }

    @After
    fun tearDown() {
        ShadowBinder.reset()
        graph.library.clearLibrary()
        graph.access.listClients("app").forEach { graph.access.revokeClient(it.id) }
        graph.database.close()
    }

    @Test
    fun sdkReadsThroughProviderAndScopeRevocationIsImmediate() {
        runBlocking {
            val cert = MemoryConnect.callerCertificateSha256(context)
            graph.library.ingest(
                parsed = ParsedLibrary(
                    memories = listOf(
                        MemoryDto(
                            uid = "coloros:$memoryId",
                            memoryId = memoryId,
                            summary = "provider integration searchable summary",
                            dataText = "provider integration body",
                            bills = listOf(buildJsonObject { put("amount", 42) }),
                            hasSensitive = true,
                        ),
                    ),
                    collections = emptyList(),
                    datasets = emptyMap(),
                    media = emptyList(),
                ),
                rawDatabase = null,
                mode = ImportMode.REPLACE,
            )

            graph.access.upsertAppGrant(
                packageName = context.packageName,
                certSha256 = cert,
                clientName = "Provider Integration Test",
                scopes = setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE),
            )

            val grant = MemoryConnect.getGrant(context)
            assertNotNull(grant)
            assertTrue(MemoryScope.SENSITIVE.wireName in grant!!.scopes)

            val fullPage = MemoryConnect.searchMemories(
                context = context,
                query = "provider integration",
                limit = 20,
            )
            assertEquals(1, fullPage.total)
            assertNotNull(fullPage.items.single().bills)

            graph.access.upsertAppGrant(
                packageName = context.packageName,
                certSha256 = cert,
                clientName = "Provider Integration Test",
                scopes = setOf(MemoryScope.BASIC),
            )
            val basicPage = MemoryConnect.searchMemories(
                context = context,
                query = "provider integration",
                limit = 20,
            )
            assertEquals(1, basicPage.total)
            assertNull(basicPage.items.single().bills)

            val revoke = graph.access.findAppGrant(context.packageName, cert)!!
            graph.access.revokeClient(revoke.id)
            assertThrows(SecurityException::class.java) {
                runBlocking {
                    MemoryConnect.searchMemories(context, query = "provider integration", limit = 20)
                }
            }
        }
    }

    @Test
    fun accessRequestIsBoundToCallerIdentityAndReturnsExplicitActivity() {
        val intent = MemoryConnect.buildAccessRequestIntent(
            context = context,
            requestedScopes = setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE, MemoryScope.MEDIA),
            clientName = "Provider Integration Test",
        )
        assertEquals(MemoryContract.APP_PACKAGE, intent.component?.packageName)
        assertEquals(MemoryContract.CONSENT_ACTIVITY, intent.component?.className)

        val requestId = intent.getStringExtra(MemoryContract.EXTRA_REQUEST_ID)
        assertNotNull(requestId)
        val request = graph.access.findAccessRequest(requestId!!)
        assertNotNull(request)
        assertEquals(context.packageName, request!!.packageName)
        assertEquals(MemoryConnect.callerCertificateSha256(context), request.certSha256)
        assertEquals(
            setOf(
                MemoryScope.BASIC.wireName,
                MemoryScope.SENSITIVE.wireName,
                MemoryScope.MEDIA.wireName,
            ),
            request.scopes.toSet(),
        )
    }

    @Test
    fun providerRejectsGenericContentProviderMutationApis() {
        val uri = android.net.Uri.parse("content://${MemoryContract.AUTHORITY}")
        val error = assertThrows(UnsupportedOperationException::class.java) {
            provider.query(uri, null, null, null, null)
        }
        assertEquals("Memory Connect 只提供 SDK/ContentProvider.call 接口", error.message)
        assertThrows(UnsupportedOperationException::class.java) {
            provider.insert(uri, null)
        }
    }
}
