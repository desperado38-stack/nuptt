package com.nuptt.app

import com.nuptt.app.data.ImageUploadService
import com.nuptt.app.data.PttUrlAndImageHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageUploadServiceTest {

    @Test
    fun parseUploadResponse_acceptsValidShortUrls() {
        assertEquals(
            "https://files.catbox.moe/abc123.jpg",
            ImageUploadService.parseUploadResponse("  https://files.catbox.moe/abc123.jpg\n")
        )
        assertNull(ImageUploadService.parseUploadResponse("Error: invalid file"))
        assertNull(ImageUploadService.parseUploadResponse(""))
    }

    @Test
    fun appendUploadedImageUrl_singleLinePushMode() {
        val url = "https://files.catbox.moe/abc123.jpg"
        assertEquals(url, ImageUploadService.appendUploadedImageUrl("", url, singleLineMode = true))
        assertEquals(
            "推 $url",
            ImageUploadService.appendUploadedImageUrl("推 ", url, singleLineMode = true)
        )
    }

    @Test
    fun appendUploadedImageUrl_multiLineReplyMode() {
        val url = "https://files.catbox.moe/abc123.jpg"
        assertEquals("$url\n", ImageUploadService.appendUploadedImageUrl("", url, singleLineMode = false))
        assertEquals(
            "附圖支援\n$url\n",
            ImageUploadService.appendUploadedImageUrl("附圖支援\n", url, singleLineMode = false)
        )
    }

    @Test
    fun uploadedCatboxUrl_isRecognizedAsDirectImageAndFitsSinglePushLine() {
        val url = "https://files.catbox.moe/abc123.jpg"
        assertEquals(url, PttUrlAndImageHelper.normalizeImageUrl(url))
        val segments = PttUrlAndImageHelper.splitPushCommentSegments(url)
        assertEquals(listOf(url), segments)
    }
}
