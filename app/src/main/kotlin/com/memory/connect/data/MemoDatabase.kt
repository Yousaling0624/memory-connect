package com.memory.connect.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class MemoDatabase(
    context: Context,
    databaseName: String = DATABASE_NAME,
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseName,
    null,
    DATABASE_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        SCHEMA.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first public schema. Future releases should add migrations here.
    }

    companion object {
        const val DATABASE_NAME = "memory.db"
        const val DATABASE_VERSION = 1

        private val SCHEMA = listOf(
            """
            CREATE TABLE memories (
                uid TEXT PRIMARY KEY NOT NULL,
                provider TEXT NOT NULL,
                memory_id TEXT NOT NULL,
                created_ts INTEGER NOT NULL DEFAULT 0,
                updated_ts INTEGER,
                app_name TEXT,
                package_name TEXT,
                summary TEXT,
                data_text TEXT,
                search_text TEXT NOT NULL DEFAULT '',
                has_sensitive INTEGER NOT NULL DEFAULT 0,
                has_media INTEGER NOT NULL DEFAULT 0,
                payload_json TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX idx_memories_created ON memories(created_ts DESC)",
            "CREATE INDEX idx_memories_app ON memories(app_name)",
            """
            CREATE TABLE memory_collections (
                memory_uid TEXT NOT NULL,
                collection_id TEXT NOT NULL,
                PRIMARY KEY(memory_uid, collection_id)
            )
            """.trimIndent(),
            "CREATE INDEX idx_memory_collections_collection ON memory_collections(collection_id)",
            """
            CREATE TABLE media (
                id TEXT PRIMARY KEY NOT NULL,
                memory_uid TEXT NOT NULL,
                kind TEXT NOT NULL,
                relative_path TEXT NOT NULL,
                file_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                sha256 TEXT,
                attachment_id TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX idx_media_memory ON media(memory_uid)",
            """
            CREATE TABLE collections (
                uid TEXT PRIMARY KEY NOT NULL,
                collection_id TEXT NOT NULL,
                provider TEXT NOT NULL,
                name TEXT,
                summary TEXT,
                memory_count INTEGER NOT NULL DEFAULT 0,
                updated_ts INTEGER,
                payload_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE datasets (
                name TEXT PRIMARY KEY NOT NULL,
                payload_json TEXT NOT NULL,
                item_count INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE clients (
                id TEXT PRIMARY KEY NOT NULL,
                kind TEXT NOT NULL,
                name TEXT NOT NULL,
                scopes TEXT NOT NULL,
                secret_hash TEXT,
                secret_cipher TEXT,
                package_name TEXT,
                cert_sha256 TEXT,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER,
                config_json TEXT
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX idx_clients_package_cert ON clients(package_name, cert_sha256) WHERE kind = 'app'",
            "CREATE INDEX idx_clients_secret_hash ON clients(secret_hash)",
            """
            CREATE TABLE oauth_pending (
                id TEXT PRIMARY KEY NOT NULL,
                client_id TEXT NOT NULL,
                client_name TEXT NOT NULL,
                redirect_uri TEXT NOT NULL,
                state TEXT,
                code_challenge TEXT NOT NULL,
                scopes TEXT NOT NULL,
                resource TEXT,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX idx_oauth_pending_status ON oauth_pending(status, expires_at)",
            """
            CREATE TABLE access_requests (
                id TEXT PRIMARY KEY NOT NULL,
                package_name TEXT NOT NULL,
                cert_sha256 TEXT NOT NULL,
                client_name TEXT NOT NULL,
                scopes TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX idx_access_requests_expires ON access_requests(expires_at)",
            """
            CREATE TABLE oauth_codes (
                code_hash TEXT PRIMARY KEY NOT NULL,
                client_id TEXT NOT NULL,
                redirect_uri TEXT NOT NULL,
                code_challenge TEXT NOT NULL,
                scopes TEXT NOT NULL,
                resource TEXT,
                expires_at INTEGER NOT NULL,
                used INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            """
            CREATE TABLE oauth_tokens (
                token_hash TEXT PRIMARY KEY NOT NULL,
                kind TEXT NOT NULL,
                client_id TEXT NOT NULL,
                scopes TEXT NOT NULL,
                resource TEXT,
                expires_at INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                revoked INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            "CREATE INDEX idx_oauth_tokens_client ON oauth_tokens(client_id, kind)",
            """
            CREATE TABLE access_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                actor TEXT NOT NULL,
                actor_name TEXT NOT NULL,
                operation TEXT NOT NULL,
                target TEXT,
                detail TEXT,
                result TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX idx_access_logs_time ON access_logs(created_at DESC)",
        )
    }
}

