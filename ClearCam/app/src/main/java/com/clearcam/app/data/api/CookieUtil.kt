package com.clearcam.app.data.api

/**
 * 解析 `k=v` 形式的 Cookie / 查询串。
 *
 * @param raw 原始串，如 "Q=xxx; T=yyy" 或 "a=1&b=2"
 * @param separators 分隔字符集：普通 Cookie 用 ";"，360 登录串里同时含 "&"
 * @return 保序键值对，同名键保留首次出现的值
 */
fun parseCookiePairs(raw: String, separators: String = ";"): Map<String, String> {
    if (raw.isBlank()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (part in raw.split(*separators.toCharArray())) {
        val kv = part.trim()
        val idx = kv.indexOf('=')
        if (idx <= 0) continue
        val key = kv.substring(0, idx).trim()
        val value = kv.substring(idx + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty()) out.putIfAbsent(key, value)
    }
    return out
}

/** 合并两组键值对，同名键保留先出现的值（后到的 Cookie 不覆盖已有凭据）。 */
fun MutableMap<String, String>.putAllAbsent(other: Map<String, String>) {
    for ((k, v) in other) putIfAbsent(k, v)
}

/** 按名称（忽略大小写）取 Cookie 值，取不到返回空串。 */
fun Map<String, String>.cookieValue(name: String): String =
    entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
