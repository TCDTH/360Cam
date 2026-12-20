package com.clearcam.app.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private val imageClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

/** 内存缓存：设备封面 / 事件缩略图大多是带签名的链接，同一链接短期内不变。 */
private val imageCache = object : LruCache<String, ImageBitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = key.length + value.width * value.height / 4096
}

/** 轻量远程图片加载（不引入第三方图片库）。加载失败或 url 为空时返回 null，由界面显示占位图标。 */
@Composable
fun rememberRemoteImage(url: String?): ImageBitmap? {
    val key = url.orEmpty()
    val bitmap by produceState<ImageBitmap?>(initialValue = if (key.isBlank()) null else imageCache.get(key), key) {
        if (key.isBlank()) {
            value = null
            return@produceState
        }
        value = imageCache.get(key) ?: withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(key)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
                    .build()
                imageClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body.bytes()
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            }.getOrNull()?.also { imageCache.put(key, it) }
        }
    }
    return bitmap
}

/** 缩略图地址是否可直接带签名/参数加载（裸 URL 或 AWS4 预签名/网页签名的链接）。 */
fun canLoadThumbUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val u = url.trim()
    if (!u.startsWith("http")) return false
    return u.contains("X-Amz-") || u.contains("sign=") ||
        (u.contains("q=") && u.contains("t=")) || !u.contains("?")
}
