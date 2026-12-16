package com.memory.connect.sdk

enum class MemoryScope(val wireName: String) {
    BASIC("memories.basic"),
    SENSITIVE("memories.sensitive"),
    MEDIA("memories.media");

    companion object {
        fun parse(value: String?): MemoryScope? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireName == normalized } ?: when (normalized) {
                "basic", "memory.basic", "memory.read" -> BASIC
                "sensitive", "personal", "personal.records" -> SENSITIVE
                "media", "files", "attachments" -> MEDIA
                else -> null
            }
        }

        fun parseAll(values: Iterable<String>): Set<MemoryScope> =
            values.mapNotNull(::parse).toSet()

        fun defaultSet(): Set<MemoryScope> = setOf(BASIC)

        fun normalize(values: Iterable<MemoryScope>): Set<MemoryScope> {
            val result = values.toMutableSet()
            if (result.isNotEmpty()) result += BASIC
            return result
        }

        fun toWire(values: Iterable<MemoryScope>): List<String> =
            normalize(values).sortedBy { it.ordinal }.map { it.wireName }
    }
}

