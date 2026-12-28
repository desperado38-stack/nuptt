package com.nuptt.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

object ImageGallerySaver {

    /**
     * Downloads original image bytes (reusing OkHttp cache when available) and writes them
     * cleanly into the system Pictures/NuPTT album via MediaStore (zero permission prompt on API 29+).
     */
    suspend fun saveImageToGallery(
        context: Context,
        httpClient: OkHttpClient,
        imageUrl: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(imageUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                .build()

            val (bytes, contentType) = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("圖片下載失敗 (HTTP ${resp.code})")
                }
                val bodyBytes = resp.body?.bytes() ?: throw IllegalStateException("圖片內容為空")
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                bodyBytes to mime
            }

            val ext = when {
                contentType.contains("png", true) || imageUrl.contains(".png", true) -> "png"
                contentType.contains("gif", true) || imageUrl.contains(".gif", true) -> "gif"
                contentType.contains("webp", true) || imageUrl.contains(".webp", true) -> "webp"
                else -> "jpg"
            }
            val mimeType = when (ext) {
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val filename = "NuPTT_${System.currentTimeMillis()}.$ext"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/NuPTT")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("無法建立相簿檔案")

                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                } ?: throw IllegalStateException("無法寫入相簿檔案")

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "已儲存至相簿 (Pictures/NuPTT/$filename)"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "NuPTT"
                ).apply { mkdirs() }
                val target = File(dir, filename)
                FileOutputStream(target).use { it.write(bytes) }
                "已儲存至 ${target.absolutePath}"
            }
        }
    }
}
