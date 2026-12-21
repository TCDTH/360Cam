package com.clearcam.app.data.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 全局共享的宽松 JSON 解析器：忽略未知字段、允许非严格格式。 */
val LenientJson: Json = Json { ignoreUnknownKeys = true; isLenient = true }

/** 递归遍历 JSON 对象树（含数组中的对象），对每个对象回调一次。 */
fun walkJson(element: JsonElement, visit: (JsonObject) -> Unit) {
    when (element) {
        is JsonObject -> {
            visit(element)
            element.values.forEach { walkJson(it, visit) }
        }
        is JsonArray -> element.forEach { walkJson(it, visit) }
        else -> Unit
    }
}

/** 按候选键依次取值，返回首个非空字符串（字段名在不同接口里常有多种写法）。 */
fun firstString(obj: JsonObject, vararg keys: String): String? {
    for (key in keys) {
        val value = obj[key] as? JsonPrimitive ?: continue
        val text = value.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        if (text != null) return text
    }
    return null
}
