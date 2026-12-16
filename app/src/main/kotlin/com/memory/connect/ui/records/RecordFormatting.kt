package com.memory.connect.ui.records

import com.memory.connect.util.formatTimestamp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale

enum class RecordDataset(
    val key: String,
    val label: String,
) {
    BILLS("bills", "账单"),
    TODOS("schedule_todos", "待办"),
    PICKUPS("pickup_codes", "取件码");

    companion object {
        fun fromKey(key: String?): RecordDataset? = entries.firstOrNull { it.key == key }
    }
}

private val FIELD_LABELS = mapOf(
    "bill_id" to "账单 ID",
    "todo_id" to "待办 ID",
    "pickup_id" to "取件码 ID",
    "associate_memory_id" to "关联记忆",
    "status" to "状态",
    "transaction_time" to "交易时间",
    "transaction_time_str" to "交易时间",
    "create_time" to "创建时间",
    "create_time_str" to "创建时间",
    "start_time" to "开始时间",
    "end_time" to "结束时间",
    "remind_time" to "提醒时间",
    "category" to "分类 ID",
    "category_name" to "分类",
    "amount" to "金额",
    "merchant_name" to "商户",
    "product_name" to "商品",
    "transaction_type" to "交易类型",
    "payment_source" to "支付来源",
    "payment_method" to "支付方式",
    "transaction_status" to "交易状态",
    "remarks" to "备注",
    "title" to "标题",
    "content" to "内容",
    "description" to "描述",
    "remark" to "备注",
    "code" to "取件码",
    "pickup_code" to "取件码",
    "station" to "驿站 / 地点",
    "address" to "地址",
    "phone" to "手机号",
)

private val TIME_KEYS = setOf(
    "transaction_time",
    "create_time",
    "start_time",
    "end_time",
    "remind_time",
    "pickup_time",
)

fun JsonObject.recordText(vararg keys: String): String? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        val content = primitive.content.trim()
        if (content.isNotEmpty()) return content
    }
    return null
}

fun JsonObject.recordLong(vararg keys: String): Long? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        primitive.longOrNull?.let { return it }
    }
    return null
}

fun formatBillAmount(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val number = text.toDoubleOrNull() ?: return text
    return if (number == number.toLong().toDouble()) {
        "¥${number.toLong()}"
    } else {
        String.format(Locale.US, "¥%.2f", number)
    }
}

fun recordTimestamp(obj: JsonObject, timeKeys: List<String>, textKeys: List<String>): String? {
    for (key in textKeys) {
        val primitive = obj[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        val content = primitive.content.trim()
        if (content.isNotEmpty()) return content
    }
    for (key in timeKeys) {
        val value = obj.recordLong(key) ?: continue
        val formatted = formatTimestamp(if (value in 1..9_999_999_999L) value * 1000 else value)
        if (formatted != null) return formatted
    }
    return null
}

fun formatRecordFieldValue(key: String, element: JsonElement?): String? {
    if (element == null || element is JsonNull) return null
    val primitive = element as? JsonPrimitive ?: return element.toString().takeIf { it.isNotBlank() }
    val content = primitive.content.trim().takeIf { it.isNotEmpty() } ?: return null
    if (key == "amount") return formatBillAmount(content) ?: content
    if (key in TIME_KEYS) {
        val value = content.toLongOrNull()
        if (value != null) {
            val ms = if (value in 1..9_999_999_999L) value * 1000 else value
            return formatTimestamp(ms) ?: content
        }
    }
    return content
}

fun recordFieldLabel(key: String): String = FIELD_LABELS[key] ?: key

fun recordDetailEntries(obj: JsonObject): List<Pair<String, String>> {
    val entries = ArrayList<Pair<String, String>>()
    for ((key, element) in obj) {
        val value = formatRecordFieldValue(key, element) ?: continue
        if (key == "transaction_time" && obj.recordText("transaction_time_str") != null) continue
        if (key == "create_time" && obj.recordText("create_time_str") != null) continue
        entries += recordFieldLabel(key) to value
    }
    return entries
}
