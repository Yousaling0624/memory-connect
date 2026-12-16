package com.memory.connect.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryScopeTest {
    @Test
    fun parsesWireNamesAndAliases() {
        assertEquals(MemoryScope.BASIC, MemoryScope.parse("memories.basic"))
        assertEquals(MemoryScope.SENSITIVE, MemoryScope.parse(" personal.records "))
        assertEquals(MemoryScope.MEDIA, MemoryScope.parse("FILES"))
        assertNull(MemoryScope.parse("memories.write"))
    }

    @Test
    fun normalizationAlwaysAddsBasicForNonEmptyScopeSet() {
        assertEquals(
            listOf("memories.basic", "memories.sensitive"),
            MemoryScope.toWire(setOf(MemoryScope.SENSITIVE)),
        )
        assertEquals(emptyList<String>(), MemoryScope.toWire(emptySet()))
    }
}
