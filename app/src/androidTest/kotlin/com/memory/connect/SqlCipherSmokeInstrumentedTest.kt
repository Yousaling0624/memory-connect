package com.memory.connect

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SqlCipherSmokeInstrumentedTest {
    private lateinit var workDir: File

    @Before
    fun setUp() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(context.cacheDir, "sqlcipher-test-${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        workDir.deleteRecursively()
    }

    @Test
    fun nativeLibraryLoadsAndRawKeyRoundTrips() {
        System.loadLibrary("sqlcipher")
        val file = File(workDir, "encrypted.db")
        val keyHex = "00112233445566778899aabbccddeeff102132435465768798a9bacbdcedfe0f"
        val key = "x'$keyHex'".toByteArray(Charsets.US_ASCII)
        var database: SQLiteDatabase? = null
        try {
            database = SQLiteDatabase.openDatabase(
                file.absolutePath,
                key,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY,
                null,
                null,
            )
            database.execSQL("CREATE TABLE probe (value TEXT NOT NULL)")
            database.execSQL("INSERT INTO probe(value) VALUES ('memory-sqlcipher-ok')")
            database.close()
            database = null

            val header = file.readBytes().copyOfRange(0, 16)
            assertFalse(header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))

            database = SQLiteDatabase.openDatabase(
                file.absolutePath,
                key,
                null,
                SQLiteDatabase.OPEN_READONLY,
                null,
                null,
            )
            val value = database.rawQuery("SELECT value FROM probe LIMIT 1", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getString(0)
            }
            assertEquals("memory-sqlcipher-ok", value)
        } finally {
            key.fill(0)
            runCatching { database?.close() }
        }
    }
}
