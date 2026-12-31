package com.nuptt.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Uploads user-selected images to a free, anonymous short-URL image host (Catbox)
 * and returns a short direct image link (e.g. `https://files.catbox.moe/abc123.jpg`)
 * that fits in a single PTT push line and previews inline in NuPTT & other PTT clients.
 */
object ImageUploadService {

    private const val CATBOX_API_URL = "https://catbox.moe/user/api.php"
    private const val LITTERBOX_API_URL = "https://litterbox.catbox.moe/resources/internals/api.php"
    private const val MAX_IMAGE_DIMENSION = 2048
    private const val MAX_GIF_BYTES = 20 * 1024 * 1024
    private const val JPEG_QUALITY = 85

    data class UploadResult(
        val url: String,
        val isTemporaryBackup: Boolean = false
    )

    private val uploadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun uploadImage(context: Context, uri: Uri): Result<String> =
        uploadImageWithMeta(context, uri).map { it.url }

    suspend fun uploadImageWithMeta(context: Context, uri: Uri): Result<UploadResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = prepareImagePayload(context, uri)
                try {
                    UploadResult(
                        url = uploadToCatbox(payload.bytes, payload.fileName, payload.mimeType),
                        isTemporaryBackup = false
                    )
                } catch (catboxErr: Exception) {
                    val backupUrl = runCatching {
                        uploadToLitterbox(payload.bytes, payload.fileName, payload.mimeType)
                    }.getOrElse {
                        throw catboxErr
                    }
                    UploadResult(url = backupUrl, isTemporaryBackup = true)
                }
            }
        }

    private data class PreparedImage(
        val bytes: ByteArray,
        val fileName: String,
        val mimeType: String
    )

    private fun prepareImagePayload(context: Context, uri: Uri): PreparedImage {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()

        // Preserve animated GIFs without re-encoding
        if (rawMime == "image/gif") {
            val gifBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("無法讀取選取的圖片")
            if (gifBytes.isEmpty()) throw IOException("圖片檔案為空")
            if (gifBytes.size > MAX_GIF_BYTES) {
                throw IOException("GIF 檔案過大（上限 20 MB）")
            }
            return PreparedImage(
                bytes = gifBytes,
                fileName = "nuptt_${System.currentTimeMillis()}.gif",
                mimeType = "image/gif"
            )
        }

        // Probe dimensions first so very large camera photos don't OOM
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // Fallback: upload raw bytes if BitmapFactory can't decode (e.g. unusual format)
            val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("無法讀取選取的圖片")
            if (rawBytes.isEmpty()) throw IOException("圖片檔案為空")
            val ext = when {
                rawMime.contains("png") -> "png"
                rawMime.contains("webp") -> "webp"
                else -> "jpg"
            }
            val mime = if (rawMime.startsWith("image/")) rawMime else "image/jpeg"
            return PreparedImage(rawBytes, "nuptt_${System.currentTimeMillis()}.$ext", mime)
        }

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_IMAGE_DIMENSION * 2 ||
            bounds.outHeight / sampleSize > MAX_IMAGE_DIMENSION * 2
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: throw IOException("無法解碼圖片")

        val scaled = scaleDownIfNeeded(decoded, MAX_IMAGE_DIMENSION)
        val out = ByteArrayOutputStream()
        val keepPng = rawMime == "image/png" && scaled.hasAlpha()
        val (format, ext, mime) = if (keepPng) {
            Triple(Bitmap.CompressFormat.PNG, "png", "image/png")
        } else {
            Triple(Bitmap.CompressFormat.JPEG, "jpg", "image/jpeg")
        }
        scaled.compress(format, JPEG_QUALITY, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()

        return PreparedImage(
            bytes = out.toByteArray(),
            fileName = "nuptt_${System.currentTimeMillis()}.$ext",
            mimeType = mime
        )
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun uploadToCatbox(bytes: ByteArray, fileName: String, mimeType: String): String {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("reqtype", "fileupload")
            .addFormDataPart(
                "fileToUpload",
                fileName,
                bytes.toRequestBody(mimeType.toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url(CATBOX_API_URL)
            .header("User-Agent", "NuPTT-Android")
            .post(multipart)
            .build()

        uploadClient.newCall(request).execute().use { resp ->
            val bodyText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("圖床上傳失敗（HTTP ${resp.code}）")
            }
            return parseUploadResponse(bodyText)
                ?: throw IOException("圖床回傳格式異常：${bodyText.take(80)}")
        }
    }

    private fun uploadToLitterbox(bytes: ByteArray, fileName: String, mimeType: String): String {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("reqtype", "fileupload")
            .addFormDataPart("time", "72h")
            .addFormDataPart(
                "fileToUpload",
                fileName,
                bytes.toRequestBody(mimeType.toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url(LITTERBOX_API_URL)
            .header("User-Agent", "NuPTT-Android")
            .post(multipart)
            .build()

        uploadClient.newCall(request).execute().use { resp ->
            val bodyText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("備援圖床上傳失敗（HTTP ${resp.code}）")
            }
            return parseUploadResponse(bodyText)
                ?: throw IOException("備援圖床回傳格式異常：${bodyText.take(80)}")
        }
    }

    internal fun parseUploadResponse(rawBody: String): String? {
        val trimmed = rawBody.trim()
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return trimmed
        }
        return null
    }

    /**
     * Inserts an uploaded short image URL into either a single-line push comment
     * or a multi-line article reply body.
     */
    fun appendUploadedImageUrl(
        currentText: String,
        imageUrl: String,
        singleLineMode: Boolean
    ): String {
        val url = imageUrl.trim()
        if (url.isEmpty()) return currentText
        return if (singleLineMode) {
            val base = currentText.trimEnd()
            if (base.isEmpty()) url else "$base $url"
        } else {
            val base = currentText.trimEnd()
            if (base.isEmpty()) "$url\n" else "$base\n$url\n"
        }
    }
}
