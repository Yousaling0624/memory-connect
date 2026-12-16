package com.memory.connect.sdk

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilterTest {
    private val mediaRef = ApiMediaRef(
        id = "media_12345678",
        kind = "SCREENSHOT",
        fileName = "screen.png",
        mimeType = "image/png",
    )

    private val memory = MemoryDto(
        uid = "coloros:m1",
        memoryId = "m1",
        summary = "周末去杭州",
        dataText = "完整原文",
        hasSensitive = true,
        hasMedia = true,
        cardInfo = buildJsonObject { put("amount", JsonPrimitive(12.5)) },
        bills = listOf(buildJsonObject { put("amount", JsonPrimitive(12.5)) }),
        todos = listOf(buildJsonObject { put("title", JsonPrimitive("买票")) }),
        pickupCodes = listOf(buildJsonObject { put("code", JsonPrimitive("1234")) }),
        addresses = listOf(buildJsonObject { put("city", JsonPrimitive("杭州")) }),
        entities = listOf(JsonPrimitive("西湖")),
        attachments = listOf(buildJsonObject { put("name", JsonPrimitive("ticket.png")) }),
        screenshot = mediaRef,
        media = listOf(mediaRef),
    )

    @Test
    fun basicOnlyRemovesSensitiveAndMediaDetails() {
        val filtered = memory.filteredFor(setOf(MemoryScope.BASIC))

        assertEquals("周末去杭州", filtered.summary)
        assertEquals("完整原文", filtered.dataText)
        assertNull(filtered.cardInfo)
        assertNull(filtered.bills)
        assertNull(filtered.todos)
        assertNull(filtered.pickupCodes)
        assertNull(filtered.addresses)
        assertNull(filtered.entities)
        assertNull(filtered.attachments)
        assertNull(filtered.screenshot)
        assertTrue(filtered.media.isEmpty())
        assertTrue(filtered.hasSensitive)
        assertTrue(filtered.hasMedia)
    }

    @Test
    fun sensitiveScopeKeepsStructuredDataButNotMedia() {
        val filtered = memory.filteredFor(setOf(MemoryScope.BASIC, MemoryScope.SENSITIVE))

        assertNotNull(filtered.bills)
        assertNotNull(filtered.todos)
        assertNotNull(filtered.pickupCodes)
        assertNotNull(filtered.cardInfo)
        assertNull(filtered.screenshot)
        assertTrue(filtered.media.isEmpty())
    }

    @Test
    fun mediaScopeAloneAutomaticallyIncludesBasicButNotSensitive() {
        val filtered = memory.filteredFor(setOf(MemoryScope.MEDIA))

        assertEquals("周末去杭州", filtered.summary)
        assertEquals(listOf(mediaRef), filtered.media)
        assertNotNull(filtered.screenshot)
        assertNull(filtered.bills)
        assertNull(filtered.cardInfo)
    }

    @Test
    fun emptyScopesExposeOnlyOpaqueMetadata() {
        val filtered = memory.filteredFor(emptySet())

        assertEquals("coloros:m1", filtered.uid)
        assertEquals("m1", filtered.memoryId)
        assertNull(filtered.summary)
        assertEquals(emptyList<String>(), filtered.keywords)
        assertFalse(filtered.hasMedia.not())
    }
}
