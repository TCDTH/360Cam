package com.clearcam.app.data.store

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * 统一的本地保存入口：截图 / 卡录像下载都存到公共 Download/360Cam 文件夹。
 * Android 10+ 用 MediaStore 写入（无需存储权限）；低版本回退到公共目录 File 写入。
 */
object DownloadStore {
    const val FOLDER = "Download/360Cam"
    private const val DIR_NAME = "360Cam"

    /** 截图保存：PNG 位图 → Download/360Cam/<name>。返回展示给用户的位置描述，失败返回 null。 */
    fun savePng(context: Context, displayName: String, compress: (OutputStream) -> Boolean): String? =
        save(context, displayName, "image/png", compress)

    /** 把已录好的本地文件复制进 Download/360Cam（播放器录制先写应用私有目录，完成后搬到公共目录）。 */
    fun copyFileToDownload(context: Context, source: File, displayName: String): String? =
        save(context, displayName, "video/mp4") { out ->
            runCatching {
                source.inputStream().use { input -> input.copyTo(out, bufferSize = 64 * 1024) }
                true
            }.getOrDefault(false)
        }

    private fun save(
        context: Context,
        displayName: String,
        mimeType: String,
        writer: (OutputStream) -> Boolean,
    ): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                // 统一落到公共 Download/360Cam，而不是 Pictures/Movies 子目录
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DIR_NAME")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            // 必须统一用 Downloads 集合：Images/Video 集合只允许 DCIM/Pictures 等主目录，
            // RELATIVE_PATH 写 Download/... 会被拒（Primary directory Download not allowed）。
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri: Uri = context.contentResolver.insert(collection, values) ?: return null
            var ok = false
            try {
                context.contentResolver.openOutputStream(uri)?.use { ok = writer(it) }
            } finally {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                runCatching { context.contentResolver.update(uri, done, null, null) }
                if (!ok) runCatching { context.contentResolver.delete(uri, null, null) }
            }
            if (ok) "$FOLDER/$displayName" else null
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                DIR_NAME,
            ).apply { if (!exists()) mkdirs() }
            val file = File(dir, displayName)
            val ok = file.outputStream().use { writer(it) }
            if (ok) "$FOLDER/$displayName" else null
        }
    }.getOrNull()
}
