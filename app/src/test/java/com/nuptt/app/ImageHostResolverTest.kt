package com.nuptt.app

import com.nuptt.app.data.IndirectImageLinkResolver
import com.nuptt.app.data.IndirectLinkLruCache
import com.nuptt.app.data.PttUrlAndImageHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageHostResolverTest {

    @Test
    fun normalizeImageUrl_handlesExtendedDirectRules() {
        assertEquals(
            "https://i.imgur.com/AbCdE12.gif",
            PttUrlAndImageHelper.normalizeImageUrl("https://i.imgur.com/AbCdE12.gifv")
        )
        assertEquals(
            "https://i.imgur.com/AbCdE12.gif",
            PttUrlAndImageHelper.normalizeImageUrl("http://imgur.com/AbCdE12.gifv")
        )
        assertEquals(
            "https://i.meee.com.tw/xYz1234.png",
            PttUrlAndImageHelper.normalizeImageUrl("https://meee.com.tw/xYz1234.png")
        )
        assertEquals(
            "https://lh3.googleusercontent.com/pw/AP1GczTestPhoto=w1200-h800",
            PttUrlAndImageHelper.normalizeImageUrl("https://lh3.googleusercontent.com/pw/AP1GczTestPhoto=w1200-h800")
        )
    }

    @Test
    fun indirectClassifiers_detectWhitelistHostsAccurately() {
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://pse.is/a3vb7d"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://reurl.cc/abc123"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://tinyurl.com/test123"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://bit.ly/3xyz"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://ppt.cc/f1234x"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://lurl.cc/AbCdE"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://myppt.cc/9xYz"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://duk.tw/xyz99"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://ibb.co/AbCd123"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://postimg.cc/AbCd123"))
        assertTrue(PttUrlAndImageHelper.isResolvableIndirectUrl("https://imgur.com/a/abc1234"))
        assertTrue(PttUrlAndImageHelper.isImgurAlbumUrl("https://imgur.com/gallery/abc1234"))

        // Already-direct URLs and arbitrary news pages must NOT trigger indirect resolution
        assertFalse(PttUrlAndImageHelper.isResolvableIndirectUrl("https://i.imgur.com/AbCdE12.jpg"))
        assertFalse(PttUrlAndImageHelper.isResolvableIndirectUrl("https://news.ltn.com.tw/news/life/123"))
        assertEquals(
            listOf("https://pse.is/a3vb7d", "https://lurl.cc/AbCdE"),
            PttUrlAndImageHelper.extractResolvableIndirectUrls("看這張 https://pse.is/a3vb7d，還有 https://lurl.cc/AbCdE。")
        )
    }

    @Test
    fun extractOgImageUrl_parsesStandardAndReversedMetaTags() {
        val standard = """
            <html><head>
            <meta property="og:image" content="https://i.ibb.co/sample/photo.jpg?foo=1&amp;bar=2" />
            </head></html>
        """.trimIndent()
        assertEquals(
            "https://i.ibb.co/sample/photo.jpg?foo=1&bar=2",
            IndirectImageLinkResolver.extractOgImageUrl(standard, "https://ibb.co/sample")
        )

        val reversed = """
            <html><head>
            <meta content="//i.postimg.cc/abc/pic.png" name="twitter:image">
            </head></html>
        """.trimIndent()
        assertEquals(
            "https://i.postimg.cc/abc/pic.png",
            IndirectImageLinkResolver.extractOgImageUrl(reversed, "https://postimg.cc/abc")
        )
    }

    @Test
    fun lruCache_evictsOverMaxAndRespectsPositiveNegativeTtl() {
        var fakeNow = 1_000_000L
        val cache = IndirectLinkLruCache(
            maxEntries = 3,
            positiveTtlMs = 7L * 24L * 60L * 60L * 1000L,
            negativeTtlMs = 60L * 60L * 1000L,
            nowMs = { fakeNow }
        )

        cache.put("u1", "https://img/1.jpg")
        cache.put("u2", "https://img/2.jpg")
        cache.put("u3", null) // negative cache
        // Touch u1 so u2 becomes least-recently-used
        assertNotNull(cache.get("u1"))
        cache.put("u4", "https://img/4.jpg")

        assertEquals(3, cache.size())
        assertNull(cache.get("u2")) // evicted by LRU
        assertNotNull(cache.get("u1"))
        assertNotNull(cache.get("u3"))

        // Advance 2 hours -> negative entry u3 expires, positive entries remain
        fakeNow += 2L * 60L * 60L * 1000L
        assertNull(cache.get("u3"))
        assertEquals("https://img/1.jpg", cache.get("u1")?.imageUrl)

        // Advance 8 days -> positive entries expire
        fakeNow += 8L * 24L * 60L * 60L * 1000L
        assertNull(cache.get("u1"))
    }
}
