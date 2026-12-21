package com.clearcam.app.data.api

import java.security.MessageDigest

/** 计算 UTF-8 字符串的 MD5 十六进制摘要（小写，32 位）。 */
internal fun md5Hex(text: String): String {
    val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    val out = CharArray(digest.size * 2)
    for (i in digest.indices) {
        val v = digest[i].toInt() and 0xFF
        out[i * 2] = hex[v shr 4]
        out[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(out)
}
