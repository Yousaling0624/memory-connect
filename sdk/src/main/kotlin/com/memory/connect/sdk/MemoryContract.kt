package com.memory.connect.sdk

object MemoryContract {
    const val APP_PACKAGE = "com.memory.connect"
    const val CONSENT_ACTIVITY = "com.memory.connect.ui.consent.RequestAccessActivity"
    const val AUTHORITY = "com.memory.connect.provider"
    const val ACTION_REQUEST_ACCESS = "com.memory.connect.action.REQUEST_ACCESS"
    const val ACTION_CONSUME_GRANT = "com.memory.connect.action.CONSUME_GRANT"

    const val EXTRA_REQUEST_ID = "com.memory.connect.extra.REQUEST_ID"
    const val EXTRA_CLIENT_NAME = "com.memory.connect.extra.CLIENT_NAME"
    const val EXTRA_REQUESTED_SCOPES = "com.memory.connect.extra.REQUESTED_SCOPES"
    const val EXTRA_GRANTED = "com.memory.connect.extra.GRANTED"
    const val EXTRA_GRANTED_SCOPES = "com.memory.connect.extra.GRANTED_SCOPES"

    const val METHOD_CREATE_ACCESS_REQUEST = "create_access_request"
    const val METHOD_SEARCH_MEMORIES = "search_memories"
    const val METHOD_GET_MEMORY = "get_memory"
    const val METHOD_LIST_COLLECTIONS = "list_collections"
    const val METHOD_LIST_RECORDS = "list_records"
    const val METHOD_GET_GRANT = "get_grant"

    const val KEY_QUERY = "query"
    const val KEY_REQUEST_ID = "request_id"
    const val KEY_CLIENT_NAME = "client_name"
    const val KEY_REQUESTED_SCOPES = "requested_scopes"
    const val KEY_COLLECTION_ID = "collection_id"
    const val KEY_LIMIT = "limit"
    const val KEY_OFFSET = "offset"
    const val KEY_MEMORY_UID = "memory_uid"
    const val KEY_DATASET = "dataset"
    const val KEY_JSON = "json"
    const val KEY_FOUND = "found"
    const val KEY_ERROR = "error"
    const val KEY_ERROR_CODE = "error_code"

    const val DATASET_BILLS = "bills"
    const val DATASET_TODOS = "schedule_todos"
    const val DATASET_PICKUP_CODES = "pickup_codes"
    const val DATASET_ADDRESSES = "memory_address"
    const val DATASET_ENTITIES = "entities"
    const val DATASET_INSIGHTS = "insight_record"
    const val DATASET_LABELS = "labels"

    val DATASETS = listOf(
        DATASET_BILLS,
        DATASET_TODOS,
        DATASET_PICKUP_CODES,
        DATASET_ADDRESSES,
        DATASET_ENTITIES,
        DATASET_INSIGHTS,
    )
}

