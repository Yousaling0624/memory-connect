package com.memory.connect

import com.memory.connect.ui.records.RecordDataset
import com.memory.connect.ui.records.formatBillAmount
import com.memory.connect.ui.records.formatRecordFieldValue
import com.memory.connect.ui.records.recordDetailEntries
import com.memory.connect.ui.records.recordLong
import com.memory.connect.ui.records.recordText
import com.memory.connect.ui.records.recordTimestamp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordFormattingTest {
    @Test
    fun datasetsMapToExpectedKeys() {
        assertEquals(RecordDataset.BILLS, RecordDataset.fromKey("bills"))
        assertEquals(RecordDataset.TODOS, RecordDataset.fromKey("schedule_todos"))
        assertEquals(RecordDataset.PICKUPS, RecordDataset.fromKey("pickup_codes"))
        assertNull(RecordDataset.fromKey("unknown"))
    }

    @Test
    fun amountFormattingHandlesIntegersAndDecimals() {
        assertEquals("¥128", formatBillAmount("128"))
        assertEquals("¥12.50", formatBillAmount("12.5"))
        assertEquals("面议", formatBillAmount("面议"))
        assertNull(formatBillAmount("  "))
    }

    @Test
    fun recordTextAndLongIgnoreBlankAndMissingValues() {
        val record = buildJsonObject {
            put("merchant_name", "  ")
            put("product_name", "拿铁")
            put("start_time", 1797423600000L)
        }
        assertEquals("拿铁", record.recordText("merchant_name", "product_name"))
        assertEquals(1797423600000L, record.recordLong("start_time"))
        assertNull(record.recordText("missing"))
    }

    @Test
    fun timestampPrefersPreformattedTextAndConvertsSeconds() {
        val bill = buildJsonObject {
            put("transaction_time", 1797422400000L)
            put("transaction_time_str", "2026-12-16 20:00:00")
        }
        assertEquals(
            "2026-12-16 20:00:00",
            recordTimestamp(bill, listOf("transaction_time"), listOf("transaction_time_str")),
        )
        assertEquals(
            "2026-12-16 20:00:00",
            recordTimestamp(bill, listOf("transaction_time"), emptyList()),
        )
        val todo = buildJsonObject { put("start_time", 1797423600L) }
        assertEquals(
            "2026-12-16 20:20:00",
            recordTimestamp(todo, listOf("start_time"), emptyList()),
        )
    }

    @Test
    fun detailEntriesSkipRawTimestampWhenFormattedValueExists() {
        val bill = buildJsonObject {
            put("bill_id", "bill-1")
            put("merchant_name", "咖啡店")
            put("amount", 128)
            put("transaction_time", 1797422400000L)
            put("transaction_time_str", "2026-12-16 20:00:00")
        }
        val entries = recordDetailEntries(bill).toMap()
        assertEquals("¥128", entries["金额"])
        assertEquals("咖啡店", entries["商户"])
        assertEquals("2026-12-16 20:00:00", entries["交易时间"])
        assertEquals("¥128", formatRecordFieldValue("amount", JsonPrimitive(128)))
    }
}
