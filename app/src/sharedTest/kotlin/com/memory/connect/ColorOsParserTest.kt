package com.memory.connect

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.extract.ColorOsParser
import com.memory.connect.util.sha256File
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ColorOsParserTest {
    private lateinit var context: Context
    private lateinit var workDir: File
    private lateinit var databaseFile: File
    private lateinit var mediaDir: File
    private lateinit var database: SQLiteDatabase

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(context.cacheDir, "parser-test-${UUID.randomUUID()}")
        workDir.mkdirs()
        databaseFile = File(workDir, "ai_memory.db")
        mediaDir = File(workDir, "media")
        File(mediaDir, "DataCenter").mkdirs()
        File(mediaDir, "Attachment").mkdirs()
        database = SQLiteDatabase.openOrCreateDatabase(databaseFile, null)
        createSchema()
        seedData()
    }

    @After
    fun tearDown() {
        database.close()
        workDir.deleteRecursively()
    }

    @Test
    fun parsesMemoriesCollectionsRecordsAndMediaLikeExportScript() {
        assertTrue(File(mediaDir, "Attachment/receipt.png").isFile)
        assertTrue(File(mediaDir, "DataCenter/shot.png").isFile)
        val parsed = ColorOsParser.parse(database, mediaDir, mediaIncluded = true)

        assertEquals(2, parsed.memories.size)
        assertEquals(listOf("m-new", "m-old"), parsed.memories.map { it.memoryId })
        val first = parsed.memories[0]
        assertEquals("coloros:m-new", first.uid)
        assertEquals("订单摘要", first.summary)
        assertEquals(listOf("订单", "咖啡"), first.keywords)
        assertEquals("2026-12-16 20:00:00", first.createdTime)
        assertEquals("示例应用", first.appName)
        assertEquals(listOf("收据"), first.labels)
        assertEquals(listOf("消费"), first.collections)
        assertEquals(listOf("c-food"), first.collectionIds)
        assertEquals(1, first.bills?.size)
        assertEquals(JsonPrimitive(128), first.bills!!.single()["amount"]?.jsonPrimitive)
        assertEquals(1, first.todos?.size)
        assertEquals(1, first.pickupCodes?.size)
        assertEquals(1, first.addresses?.size)
        assertEquals(1, first.entities?.size)
        assertEquals("需要报销", first.cardInfo?.jsonObject?.get("note")?.jsonPrimitive?.content)
        assertTrue(first.hasSensitive)
        assertTrue(first.hasMedia)
        assertEquals(1, first.attachments?.size)
        assertEquals(first.media.joinToString { "${it.kind}:${it.fileName}" }, 2, first.media.size)
        assertEquals(setOf("SCREENSHOT", "ATTACHMENT"), first.media.map { it.kind }.toSet())
        assertNotNull(first.screenshot)
        assertEquals("shot.png", first.screenshot?.fileName)
        assertEquals("image/png", first.screenshot?.mimeType)
        assertFalse(first.attachments.orEmpty().any { it.containsKey("path") })
        assertFalse(first.attachments.orEmpty().any { it.containsKey("local_file") })

        val second = parsed.memories[1]
        assertEquals("普通摘要", second.summary)
        assertFalse(second.hasSensitive)
        assertFalse(second.hasMedia)
        assertNull(second.screenshot)
        assertTrue(second.media.isEmpty())

        assertEquals(1, parsed.collections.size)
        val collection = parsed.collections.single { it.collectionId == "c-food" }
        assertEquals("消费", collection.name)
        assertEquals(listOf("m-new"), collection.memoryIds)
        assertEquals(1, collection.memoryCount)

        assertEquals(mapOf(
            "bills" to 2,
            "schedule_todos" to 1,
            "pickup_codes" to 1,
            "labels" to 1,
            "entities" to 1,
            "memory_address" to 1,
            "attachments" to 1,
            "insight_record" to 1,
        ), parsed.datasets.mapValues { it.value.size })
        val bills = parsed.datasets.getValue("bills")
        val newestBill = bills.first().jsonObject
        assertEquals(JsonPrimitive(128), newestBill["amount"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("餐饮"), newestBill["category_name"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("2026-12-16 20:00:00"), newestBill["transaction_time_str"]?.jsonPrimitive)
        assertFalse(parsed.datasets.getValue("attachments").single().jsonObject.containsKey("path"))

        assertEquals(2, parsed.media.size)
        for (item in parsed.media) {
            assertTrue(item.sourceFile.isFile)
            assertEquals(item.sourceFile.length(), item.row.sizeBytes)
            assertEquals(sha256File(item.sourceFile), item.row.sha256)
            assertTrue(item.row.relativePath.isEmpty())
        }
    }

    @Test
    fun noMediaModeStillParsesRecordsButOmitsMediaReferences() {
        val parsed = ColorOsParser.parse(database, mediaDir, mediaIncluded = false)

        val first = parsed.memories.single { it.memoryId == "m-new" }
        assertTrue(parsed.media.isEmpty())
        assertNull(first.screenshot)
        assertTrue(first.media.isEmpty())
        assertFalse(first.hasMedia)
        assertTrue(first.hasSensitive)
        assertEquals(2, parsed.datasets.getValue("bills").size)
    }

    @Test
    fun treatsNullDeletedFlagsAsActiveForSchemaCompatibility() {
        database.execSQL("INSERT INTO collections VALUES ('c-compat','兼容合集','','','',3000,4000,NULL,NULL)")
        database.execSQL("INSERT INTO labels VALUES ('l-compat','兼容标签')")
        database.execSQL("INSERT INTO collection_memory_cross_ref VALUES ('m-compat','c-compat',NULL)")
        database.execSQL("INSERT INTO memory_label_cross_ref VALUES ('m-compat','l-compat',NULL)")
        database.execSQL(
            "INSERT INTO memories VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                "m-compat", null, 1797200000000L, 1797200000000L, "示例应用", "com.example.app", "文本", "manual",
                """{"summary":"兼容摘要"}""", "兼容原文", null, null, null, null, null,
            ),
        )

        val parsed = ColorOsParser.parse(database, mediaDir, mediaIncluded = false)

        val memory = parsed.memories.single { it.memoryId == "m-compat" }
        assertEquals("兼容摘要", memory.summary)
        assertEquals(listOf("兼容合集"), memory.collections)
        assertEquals(listOf("兼容标签"), memory.labels)
        val collection = parsed.collections.single { it.collectionId == "c-compat" }
        assertEquals(listOf("m-compat"), collection.memoryIds)
    }

    private fun createSchema() {
        listOf(
            "CREATE TABLE collections (collection_id TEXT, collection_name TEXT, collection_description TEXT, collection_summary TEXT, collection_ai_summary TEXT, created_time INTEGER, update_time INTEGER, deleted INTEGER, a2_labels TEXT)",
            "CREATE TABLE labels (label_id TEXT, label_name TEXT)",
            "CREATE TABLE collection_memory_cross_ref (memory_id TEXT, collection_id TEXT, deleted INTEGER)",
            "CREATE TABLE memory_label_cross_ref (memory_id TEXT, label_id TEXT, `delete` INTEGER)",
            "CREATE TABLE attachments (attachment_id TEXT, associate_memory_id TEXT, path TEXT, file_name TEXT, size INTEGER)",
            "CREATE TABLE memory_address (address_id TEXT, memory_id TEXT, address TEXT)",
            "CREATE TABLE entities (entity_id TEXT, associate_memory_id TEXT, type TEXT, content TEXT, poi TEXT)",
            "CREATE TABLE bills (bill_id TEXT, associate_memory_id TEXT, status INTEGER, transaction_time INTEGER, create_time INTEGER, category TEXT, amount INTEGER, merchant_name TEXT)",
            "CREATE TABLE schedule_todos (todo_id TEXT, associate_memory_id TEXT, start_time INTEGER, title TEXT)",
            "CREATE TABLE pickup_codes (pickup_id TEXT, associate_memory_id TEXT, code TEXT, station TEXT)",
            "CREATE TABLE memories (memory_id TEXT, deleted INTEGER, created_time INTEGER, update_time INTEGER, app_name TEXT, package_name TEXT, scene_name TEXT, data_source TEXT, data_abstract TEXT, data_text TEXT, data_text_cleanup TEXT, notes TEXT, deeplink TEXT, screenshot TEXT, card_info TEXT)",
            "CREATE TABLE bill_category (category_id TEXT, content TEXT)",
            "CREATE TABLE insight_record (insight_id TEXT, content TEXT)",
        ).forEach(database::execSQL)
    }

    private fun seedData() {
        File(mediaDir, "DataCenter/shot.png").writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        File(mediaDir, "Attachment/receipt.png").writeBytes(byteArrayOf(9, 8, 7, 6))
        database.execSQL("INSERT INTO collections VALUES ('c-food','消费','描述','总结','AI 总结',1000,2000,0,'[\"美食\"]')")
        database.execSQL("INSERT INTO collections VALUES ('c-deleted','已删','','','',1000,2000,1,NULL)")
        database.execSQL("INSERT INTO labels VALUES ('l-receipt','收据')")
        database.execSQL("INSERT INTO collection_memory_cross_ref VALUES ('m-new','c-food',0)")
        database.execSQL("INSERT INTO collection_memory_cross_ref VALUES ('m-new','c-deleted',0)")
        database.execSQL("INSERT INTO collection_memory_cross_ref VALUES ('m-old','c-food',1)")
        database.execSQL("INSERT INTO memory_label_cross_ref VALUES ('m-new','l-receipt',0)")
        database.execSQL("INSERT INTO attachments VALUES ('att-1','m-new','/data/user/0/com.oplus.aimemory/files/Attachment/receipt.png','receipt.png',4)")
        database.execSQL("INSERT INTO memory_address VALUES ('addr-1','m-new','杭州市西湖区')")
        database.execSQL("INSERT INTO entities VALUES ('e-1','m-new','POI','西湖','{\"lat\":30}')")
        database.execSQL("INSERT INTO bill_category VALUES ('cat-food','餐饮')")
        database.execSQL("INSERT INTO bills VALUES ('bill-ok','m-new',0,1797422400000,1797422400000,'cat-food',128,'咖啡店')")
        database.execSQL("INSERT INTO bills VALUES ('bill-deleted','m-new',1,1797422300000,1797422300000,'cat-food',99,'已退')")
        database.execSQL("INSERT INTO schedule_todos VALUES ('todo-1','m-new',1797423600000,'买牛奶')")
        database.execSQL("INSERT INTO pickup_codes VALUES ('pickup-1','m-new','A-1024','驿站')")
        database.execSQL("INSERT INTO insight_record VALUES ('insight-1','本月消费稳定')")
        database.execSQL(
            "INSERT INTO memories VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                "m-new", 0, 1797422400000L, 1797422500000L, "示例应用", "com.example.app", "订单", "manual",
                """{"summary":"订单摘要","keywords":["订单","咖啡"],"highlightInfos":[{"x":1}]}""",
                "原文内容", "清理文本", "备注", "https://example.test/m", "/data/user/0/com.oplus.aimemory/files/DataCenter/shot.png",
                """{"note":"需要报销"}""",
            ),
        )
        database.execSQL(
            "INSERT INTO memories VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                "m-old", 0, 1797332400000L, 1797332400000L, "示例应用", "com.example.app", "文本", "manual",
                """{"summary":"普通摘要"}""", "旧原文", null, null, null, null, null,
            ),
        )
        database.execSQL(
            "INSERT INTO memories VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                "m-deleted", 1, 1797508800000L, 1797508800000L, "示例应用", "com.example.app", "文本", "manual",
                """{"summary":"已删除"}""", "已删除原文", null, null, null, null, null,
            ),
        )
    }
}
