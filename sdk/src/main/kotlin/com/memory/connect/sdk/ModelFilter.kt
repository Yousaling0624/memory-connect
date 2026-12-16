package com.memory.connect.sdk

fun MemoryDto.filteredFor(scopes: Set<MemoryScope>): MemoryDto {
    val normalized = if (scopes.isEmpty()) emptySet() else MemoryScope.normalize(scopes)
    val canReadBasic = MemoryScope.BASIC in normalized
    val canReadSensitive = MemoryScope.SENSITIVE in normalized
    val canReadMedia = MemoryScope.MEDIA in normalized

    if (!canReadBasic) {
        return MemoryDto(
            uid = uid,
            memoryId = memoryId,
            provider = provider,
            createdTs = createdTs,
            hasSensitive = hasSensitive,
            hasMedia = hasMedia,
        )
    }

    return copy(
        cardInfo = if (canReadSensitive) cardInfo else null,
        attachments = if (canReadSensitive) attachments else null,
        addresses = if (canReadSensitive) addresses else null,
        entities = if (canReadSensitive) entities else null,
        bills = if (canReadSensitive) bills else null,
        todos = if (canReadSensitive) todos else null,
        pickupCodes = if (canReadSensitive) pickupCodes else null,
        screenshot = if (canReadMedia) screenshot else null,
        media = if (canReadMedia) media else emptyList(),
    )
}

