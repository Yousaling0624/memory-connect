package com.memory.connect

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.data.MemoDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RobolectricSmokeTest {
    @Test
    fun androidFrameworkAndSqliteRunOnJvm() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "robolectric-smoke-${UUID.randomUUID()}.db"
        val database = MemoDatabase(context, name)
        try {
            database.writableDatabase.execSQL("INSERT INTO datasets(name, payload_json, item_count, updated_at) VALUES ('probe', '[]', 0, 1)")
            val count = database.readableDatabase.rawQuery("SELECT COUNT(*) FROM datasets", null).use {
                assertTrue(it.moveToFirst())
                it.getInt(0)
            }
            assertEquals(1, count)
            assertTrue(context.packageName.isNotBlank())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}
