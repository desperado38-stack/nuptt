package com.nuptt.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ResolvedImageLink(
    val imageUrl: String,
    val isAlbum: Boolean = false
)

/**
 * Pure JVM LRU cache with separate positive/negative TTLs (max 500 entries, 7 days positive,
 * 60 minutes negative). Safe to share across threads via synchronization.
 */
internal class IndirectLinkLruCache(
    private val maxEntries: Int = MAX_ENTRIES,
    private val positiveTtlMs: Long = POSITIVE_TTL_MS,
    private val negativeTtlMs: Long = NEGATIVE_TTL_MS,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    companion object {
        const val MAX_ENTRIES = 500
        const val POSITIVE_TTL_MS = 7L * 24L * 60L * 60L * 1000L // 7 days
        const val NEGATIVE_TTL_MS = 60L * 60L * 1000L            // 60 minutes
    }

    data class CacheEntry(
        val imageUrl: String?, // null = negative cache (non-image / password / failed)
        val isAlbum: Boolean,
        val cachedAtMs: Long
    )

    private val map = object : LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(url: String): CacheEntry? {
        val entry = map[url] ?: return null
        val ttl = if (entry.imageUrl != null) positiveTtlMs else negativeTtlMs
        if (nowMs() - entry.cachedAtMs > ttl) {
            map.remove(url)
            return null
        }
        return entry
    }

    @Synchronized
    fun put(url: String, imageUrl: String?, isAlbum: Boolean = false, timestampMs: Long = nowMs()) {
        map[url] = CacheEntry(imageUrl = imageUrl, isAlbum = isAlbum, cachedAtMs = timestampMs)
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun toJson(): String {
        val now = nowMs()
        val arr = JSONArray()
        for ((key, entry) in map.entries) {
            val ttl = if (entry.imageUrl != null) positiveTtlMs else negativeTtlMs
            if (now - entry.cachedAtMs > ttl) continue
            // Persist positive entries (and avoid cluttering disk with transient failures)
            if (entry.imageUrl == null) continue
            arr.put(
                JSONObject()
                    .put("u", key)
                    .put("i", entry.imageUrl)
                    .put("a", entry.isAlbum)
                    .put("t", entry.cachedAtMs)
            )
        }
        return arr.toString()
    }

    @Synchronized
    fun loadJson(raw: String?) {
        if (raw.isNullOrBlank()) return
        runCatching {
            val now = nowMs()
            val arr = JSONArray(raw)
            for (idx in 0 until arr.length()) {
                val obj = arr.optJSONObject(idx) ?: continue
                val key = obj.optString("u").takeIf { it.isNotBlank() } ?: continue
                val img = obj.optString("i").takeIf { it.isNotBlank() } ?: continue
                val isAlbum = obj.optBoolean("a", false)
                val ts = obj.optLong("t", 0L)
                if (now - ts <= positiveTtlMs) {
                    map[key] = CacheEntry(imageUrl = img, isAlbum = isAlbum, cachedAtMs = ts)
                }
            }
        }
    }
}

/**
 * Lazily resolves indirect PTT image-host pages (`ppt.cc`, `lurl.cc`, `myppt.cc`, `duk.tw`,
 * `ibb.co`, `postimg.cc`, `imgur.com/a/`, `imgur.com/gallery/`) and common link shorteners
 * (`pse.is`, `reurl.cc`, `tinyurl.com`, `bit.ly`) into direct image URLs.
 */
object IndirectImageLinkResolver {

    private const val PREFS_NAME = "nuptt_indirect_image_cache"
    private const val PREFS_KEY = "entries_v1"
    private const val MAX_HTML_BYTES = 256 * 1024
    private const val CHROME_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val OG_IMAGE_META_REGEX = Regex(
        """<meta\s+[^>]*?(?:property|name)\s*=\s*["'](?:og:image(?::secure_url)?|twitter:image)["'][^>]*?content\s*=\s*["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val OG_IMAGE_META_REVERSED_REGEX = Regex(
        """<meta\s+[^>]*?content\s*=\s*["']([^"']+)["'][^>]*?(?:property|name)\s*=\s*["'](?:og:image(?::secure_url)?|twitter:image)["']""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val IMGUR_ALBUM_IMG_REGEX = Regex(
        """https?://i\.imgur\.com/([a-zA-Z0-9]{5,8})\.(jpg|jpeg|png|webp|gif)""",
        RegexOption.IGNORE_CASE
    )

    private val cache = IndirectLinkLruCache()
    private val concurrencySemaphore = Semaphore(4)
    @Volatile
    private var prefs: SharedPreferences? = null

    private val noRedirectClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private val pageClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        cache.loadJson(sp.getString(PREFS_KEY, null))
    }

    private fun persistCacheAsync() {
        val sp = prefs ?: return
        val snapshot = cache.toJson()
        sp.edit().putString(PREFS_KEY, snapshot).apply()
    }

    fun getCached(rawUrl: String): ResolvedImageLink? {
        val entry = cache.get(rawUrl.trim()) ?: return null
        val img = entry.imageUrl ?: return null
        return ResolvedImageLink(img, entry.isAlbum)
    }

    suspend fun resolve(rawUrl: String): ResolvedImageLink? = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return@withContext null

        // Direct rule check first
        PttUrlAndImageHelper.normalizeImageUrl(url)?.let { direct ->
            return@withContext ResolvedImageLink(direct, isAlbum = false)
        }

        // Check persistent LRU cache (both positive and negative hits)
        cache.get(url)?.let { cached ->
            return@withContext cached.imageUrl?.let { ResolvedImageLink(it, cached.isAlbum) }
        }

        if (!PttUrlAndImageHelper.isResolvableIndirectUrl(url)) {
            return@withContext null
        }

        val resolved = concurrencySemaphore.withPermit {
            // Double-check after acquiring semaphore
            cache.get(url)?.let { cached ->
                return@withPermit cached.imageUrl?.let { ResolvedImageLink(it, cached.isAlbum) }
            }
            runCatching { resolveNetwork(url, depth = 0) }.getOrNull()
        }

        cache.put(url, resolved?.imageUrl, resolved?.isAlbum ?: false)
        if (resolved != null) {
            persistCacheAsync()
        }
        resolved
    }

    private fun resolveNetwork(url: String, depth: Int): ResolvedImageLink? {
        if (depth > 2) return null

        // 1. General shorteners: lightweight HEAD 302 check (no body download)
        if (PttUrlAndImageHelper.isShortenerUrl(url)) {
            val location = fetchRedirectLocation(url) ?: return null
            PttUrlAndImageHelper.normalizeImageUrl(location)?.let { direct ->
                return ResolvedImageLink(direct, isAlbum = false)
            }
            if (PttUrlAndImageHelper.isIndirectImagePageUrl(location) ||
                PttUrlAndImageHelper.isShortenerUrl(location)
            ) {
                return resolveNetwork(location, depth + 1)
            }
            return null
        }

        // 2. Imgur album / gallery page
        if (PttUrlAndImageHelper.isImgurAlbumUrl(url)) {
            val html = fetchLimitedHtml(url) ?: return null
            val og = extractOgImageUrl(html, url)
            val candidate = og?.takeIf { !it.contains("imgur.com/s/imgs/", ignoreCase = true) }
                ?: IMGUR_ALBUM_IMG_REGEX.find(html)?.value
                ?: return null
            val normalized = PttUrlAndImageHelper.normalizeImageUrl(candidate) ?: candidate
            return ResolvedImageLink(normalized, isAlbum = true)
        }

        // 3. ppt.cc shortcut: many ppt.cc image links work directly with "@.jpg"
        if (url.contains("ppt.cc/", ignoreCase = true) && !url.contains("@.")) {
            val directAttempt = "$url@.jpg"
            if (isImageContentType(directAttempt)) {
                return ResolvedImageLink(directAttempt, isAlbum = false)
            }
        }

        // 4. Indirect image host pages: parse og:image / twitter:image
        val html = fetchLimitedHtml(url) ?: return null
        val og = extractOgImageUrl(html, url) ?: return null
        val normalized = PttUrlAndImageHelper.normalizeImageUrl(og) ?: og
        return if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
            ResolvedImageLink(normalized, isAlbum = false)
        } else null
    }

    private fun fetchRedirectLocation(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", CHROME_MOBILE_UA)
            .build()
        return noRedirectClient.newCall(req).execute().use { resp ->
            val code = resp.code
            if (code in 300..399) {
                val loc = resp.header("Location")?.trim() ?: return@use null
                resolveRelativeUrl(url, loc)
            } else {
                null
            }
        }
    }

    private fun isImageContentType(url: String): Boolean {
        val req = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", CHROME_MOBILE_UA)
            .build()
        return pageClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use false
            val ct = resp.header("Content-Type")?.lowercase(Locale.ROOT).orEmpty()
            ct.startsWith("image/")
        }
    }

    private fun fetchLimitedHtml(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", CHROME_MOBILE_UA)
            .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            .build()
        return pageClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val body = resp.body ?: return@use null
            val ct = body.contentType()?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (ct.startsWith("image/")) {
                return@use """<meta property="og:image" content="${resp.request.url}" />"""
            }
            val source = body.source()
            source.request(MAX_HTML_BYTES.toLong())
            val bytes = source.buffer.snapshot(minOf(source.buffer.size.toInt(), MAX_HTML_BYTES)).toByteArray()
            bytes.toString(Charsets.UTF_8)
        }
    }

    internal fun extractOgImageUrl(html: String, pageUrl: String): String? {
        if (html.isBlank()) return null
        val raw = OG_IMAGE_META_REGEX.find(html)?.groupValues?.get(1)
            ?: OG_IMAGE_META_REVERSED_REGEX.find(html)?.groupValues?.get(1)
            ?: return null
        val decoded = raw
            .replace("&amp;", "&")
            .trim()
        if (decoded.isEmpty()) return null
        return resolveRelativeUrl(pageUrl, decoded)
    }

    internal fun resolveRelativeUrl(baseUrl: String, target: String): String? {
        return runCatching {
            val resolved = when {
                target.startsWith("//") -> "https:$target"
                target.startsWith("http://") || target.startsWith("https://") -> target
                else -> URI(baseUrl).resolve(target).toString()
            }
            if (resolved.startsWith("http://")) {
                "https://" + resolved.removePrefix("http://")
            } else resolved
        }.getOrNull()
    }
}
