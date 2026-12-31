package com.nuptt.app.data

import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object PttUrlAndImageHelper {

    private const val AID_TABLE = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_"
    internal const val MAX_RESOLVED_IMAGE_CACHE_ENTRIES = 500

    private val ARTICLE_ID_REGEX = Regex("""([MG]\.(\d+)\.A\.([0-9A-Fa-f]{3}))""")
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""")
    private val IMGUR_DIRECT_REGEX = Regex(
        """^https?://i\.imgur\.com/([a-zA-Z0-9]{5,8})\.(jpg|jpeg|png|webp|gif)$""",
        RegexOption.IGNORE_CASE
    )
    private val IMGUR_PAGE_REGEX = Regex(
        """^https?://(?:m\.)?imgur\.com/(?:(?!(?:a|gallery)/)([a-zA-Z0-9]{5,8}))(?:\.(jpg|jpeg|png|webp|gif|gifv))?(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val IMGUR_GIFV_REGEX = Regex(
        """^https?://(?:i\.|m\.)?imgur\.com/([a-zA-Z0-9]{5,8})\.gifv(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val IMGUR_ALBUM_REGEX = Regex(
        """^https?://(?:m\.)?imgur\.com/(?:a|gallery)/([a-zA-Z0-9_-]{5,16})/?(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val MEEE_PAGE_REGEX = Regex(
        """^https?://meee\.com\.tw/([a-zA-Z0-9]{5,10})(?:\.(jpg|jpeg|png|webp|gif))?/?(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val MEEE_DIRECT_REGEX = Regex(
        """^https?://i\.meee\.com\.tw/([a-zA-Z0-9]{5,10})\.(jpg|jpeg|png|webp|gif)$""",
        RegexOption.IGNORE_CASE
    )
    private val GOOGLE_PHOTOS_CDN_REGEX = Regex(
        """^https?://lh[3-6]\.googleusercontent\.com/[^\s<>"']+$""",
        RegexOption.IGNORE_CASE
    )
    private val INDIRECT_IMAGE_PAGE_REGEX = Regex(
        """^https?://(?:www\.)?(?:ppt\.cc/[A-Za-z0-9@._-]+|lurl\.cc/[A-Za-z0-9_-]+|myppt\.cc/[A-Za-z0-9_-]+|duk\.tw/[A-Za-z0-9_-]+|ibb\.co/[A-Za-z0-9_-]+|postimg\.cc/[A-Za-z0-9_-]+)(?:/[^\s?#]*)?(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val SHORTENER_URL_REGEX = Regex(
        """^https?://(?:www\.)?(?:pse\.is|reurl\.cc|tinyurl\.com|bit\.ly)/[A-Za-z0-9_-]+/?(?:\?.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val IMAGE_EXT_REGEX = Regex("""\.(jpg|jpeg|png|webp|gif)(\?.*)?$""", RegexOption.IGNORE_CASE)
    private val GIF_URL_REGEX = Regex("""\.gif(\?.*)?$|[?&]format=gif(&|$)""", RegexOption.IGNORE_CASE)

    // Session cache of winning direct URLs (e.g. meee.com.tw .jpg -> .png) so repeat loads skip 404 retries
    private val resolvedImageUrlCache = ConcurrentHashMap<String, String>()

    private val YOUTUBE_WATCH_REGEX = Regex(
        """^https?://(?:www\.|m\.|music\.)?youtube\.com/watch\?(?:.*&)?v=([A-Za-z0-9_-]{11})(?:[&#?].*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTUBE_SHORT_URL_REGEX = Regex(
        """^https?://youtu\.be/([A-Za-z0-9_-]{11})(?:[?#].*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTUBE_PATH_REGEX = Regex(
        """^https?://(?:www\.|m\.)?youtube\.com/(?:shorts|live|embed)/([A-Za-z0-9_-]{11})(?:[?/#].*)?$""",
        RegexOption.IGNORE_CASE
    )

    val BOARD_CHINESE_NAMES: Map<String, String> = mapOf(
        "gossiping" to "八卦",
        "stock" to "股票",
        "c_chat" to "希洽",
        "hatepolitics" to "政黑",
        "baseball" to "棒球",
        "nba" to "NBA",
        "lifeismoney" to "省錢",
        "beauty" to "表特",
        "tainan" to "台南",
        "kaohsiung" to "高雄",
        "taichungbun" to "台中",
        "hsinchu" to "新竹",
        "mobilecomm" to "通訊",
        "car" to "汽車",
        "biker" to "機車",
        "bicycle" to "單車",
        "broad_band" to "寬頻",
        "movie" to "電影",
        "joke" to "就可",
        "stupidclown" to "笨板",
        "japan_travel" to "日旅",
        "tech_job" to "科技",
        "soft_job" to "軟工",
        "womentalk" to "女孩",
        "boy-girl" to "男女",
        "marriage" to "婚姻",
        "babymother" to "媽寶",
        "e-shopping" to "網購",
        "macshop" to "麥蝦",
        "pc_shopping" to "電蝦",
        "hardwaresale" to "硬交",
        "mobilesales" to "機交",
        "playstation" to "PS",
        "nswitch" to "NS",
        "steam" to "Steam",
        "lol" to "LoL",
        "home-sale" to "房板",
        "creditcard" to "卡板",
        "bank_service" to "銀行",
        "korea_star" to "韓星",
        "koreadrama" to "韓劇",
        "japandrama" to "日劇",
        "taiwandrama" to "台劇",
        "china-drama" to "陸劇",
        "marvel" to "媽佛",
        "military" to "軍武",
        "baseballxxxx" to "四叉",
        "alltogether" to "歐兔",
        "food" to "美食",
        "cookclub" to "廚藝",
        "cvs" to "超商",
        "fastfood" to "速食",
        "cat" to "貓板",
        "dog" to "狗板",
        "ac_in" to "裏洽",
        "sex" to "西斯",
        "android" to "安卓",
        "androiddev" to "安卓開發",
        "ios" to "iOS",
        "mac" to "Mac",
        "windows" to "Windows",
        "linux" to "Linux"
    )

    fun resolveBoardLabel(boardName: String, rawTitle: String = ""): String {
        BOARD_CHINESE_NAMES[boardName.lowercase(Locale.ROOT)]?.let { return it }
        val bracketMatch = Regex("""\[([^\]]{1,4})]""").find(rawTitle)
        if (bracketMatch != null) {
            return bracketMatch.groupValues[1].trim()
        }
        return boardName.take(4).uppercase(Locale.ROOT)
    }

    fun extractAuthorId(rawAuthorField: String): String {
        val trimmed = rawAuthorField.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.substringBefore(' ').substringBefore('(').trim()
    }

    fun extractThreadBaseTitle(rawTitle: String): String {
        var t = rawTitle.trim()
        while (true) {
            val next = when {
                t.startsWith("Re:", ignoreCase = true) -> t.substring(3).trim()
                t.startsWith("Fw:", ignoreCase = true) -> t.substring(3).trim()
                else -> t
            }
            if (next == t) break
            t = next
        }
        return t
    }

    fun extractArticleId(urlOrFilename: String): String {
        val match = ARTICLE_ID_REGEX.find(urlOrFilename)
        return match?.groupValues?.get(1)
            ?: urlOrFilename.substringAfterLast('/').removeSuffix(".html")
    }

    fun extractTimestampSeconds(urlOrFilename: String): Long {
        val match = ARTICLE_ID_REGEX.find(urlOrFilename)
        return match?.groupValues?.get(2)?.toLongOrNull() ?: 0L
    }

    fun filenameToAid(urlOrFilename: String): String? {
        val match = ARTICLE_ID_REGEX.find(urlOrFilename) ?: return null
        val full = match.groupValues[1]
        val type = when {
            full.startsWith("M.") -> 0L
            full.startsWith("G.") -> 1L
            else -> return null
        }
        val v1 = match.groupValues[2].toLongOrNull() ?: return null
        val v2 = match.groupValues[3].toLongOrNull(16) ?: return null
        val aidu = ((type and 0xFL) shl 44) or ((v1 and 0xFFFFFFFFL) shl 12) or (v2 and 0xFFFL)

        val chars = CharArray(8)
        var value = aidu
        for (i in 7 downTo 0) {
            chars[i] = AID_TABLE[(value and 0x3FL).toInt()]
            value = value ushr 6
        }
        return "#" + String(chars)
    }

    /**
     * Exact mathematical inverse of [filenameToAid]:
     * Converts a PTT 8-char AID (e.g. `#1h2fk_4i`) into `M.1795857343.A.12C` so brand-new
     * PTT BBS articles not yet exported to Web HTML still have deterministic IDs, timestamps & URLs.
     */
    fun aidToArticleId(aidRaw: String): String? {
        val clean = aidRaw.trim().removePrefix("#")
        if (clean.length != 8) return null
        var aidu = 0L
        for (ch in clean) {
            val idx = AID_TABLE.indexOf(ch)
            if (idx < 0) return null
            aidu = (aidu shl 6) or idx.toLong()
        }
        val type = ((aidu ushr 44) and 0xFL).toInt()
        val prefix = when (type) {
            0 -> "M"
            1 -> "G"
            else -> return null
        }
        val v1 = (aidu ushr 12) and 0xFFFFFFFFL
        val v2 = (aidu and 0xFFFL).toInt()
        val hex3 = String.format(Locale.US, "%03X", v2)
        return "$prefix.$v1.A.$hex3"
    }

    fun aidToUrl(board: String, aidRaw: String): String? {
        val articleId = aidToArticleId(aidRaw) ?: return null
        return "https://www.ptt.cc/bbs/${board.trim()}/$articleId.html"
    }

    fun extractUrlsFromText(text: String): List<String> {
        return URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ')', ']', '>', ';') }
            .toList()
    }

    fun extractYoutubeVideoId(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        YOUTUBE_WATCH_REGEX.matchEntire(trimmed)?.let { return it.groupValues[1] }
        YOUTUBE_SHORT_URL_REGEX.matchEntire(trimmed)?.let { return it.groupValues[1] }
        YOUTUBE_PATH_REGEX.matchEntire(trimmed)?.let { return it.groupValues[1] }
        return null
    }

    fun youtubeThumbnailUrl(videoId: String): String =
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    fun normalizeImageUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
        val httpsUrl = if (trimmed.startsWith("http://")) {
            "https://" + trimmed.removePrefix("http://")
        } else {
            trimmed
        }

        IMGUR_GIFV_REGEX.matchEntire(httpsUrl)?.let { m ->
            return "https://i.imgur.com/${m.groupValues[1]}.gif"
        }
        IMGUR_PAGE_REGEX.matchEntire(httpsUrl)?.let { m ->
            val ext = m.groupValues[2].lowercase(Locale.ROOT).let {
                when {
                    it == "gifv" -> "gif"
                    it.isNotEmpty() -> it
                    else -> "jpg"
                }
            }
            return "https://i.imgur.com/${m.groupValues[1]}.$ext"
        }
        MEEE_PAGE_REGEX.matchEntire(httpsUrl)?.let { m ->
            val ext = m.groupValues[2].lowercase(Locale.ROOT).ifEmpty { "jpg" }
            return "https://i.meee.com.tw/${m.groupValues[1]}.$ext"
        }
        if (GOOGLE_PHOTOS_CDN_REGEX.matches(httpsUrl)) {
            return httpsUrl
        }

        if (IMAGE_EXT_REGEX.containsMatchIn(httpsUrl)) {
            return httpsUrl
        }
        if (httpsUrl.contains("pbs.twimg.com/media/", ignoreCase = true)) {
            return httpsUrl
        }
        return null
    }

    fun isImgurAlbumUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        return IMGUR_ALBUM_REGEX.matches(trimmed)
    }

    fun isIndirectImagePageUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (isImgurAlbumUrl(trimmed)) return true
        return INDIRECT_IMAGE_PAGE_REGEX.matches(trimmed)
    }

    fun isShortenerUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        return SHORTENER_URL_REGEX.matches(trimmed)
    }

    /**
     * Returns true when [rawUrl] is not directly renderable as an image yet,
     * but is in our whitelist of indirect image-host pages or link shorteners
     * worth resolving lazily when scrolled into view.
     */
    fun isResolvableIndirectUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (normalizeImageUrl(trimmed) != null) return false
        return isIndirectImagePageUrl(trimmed) || isShortenerUrl(trimmed)
    }

    private val ASCII_URL_SCAN_REGEX = Regex("""https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+""")

    fun extractResolvableIndirectUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in ASCII_URL_SCAN_REGEX.findAll(text)) {
            val cleaned = match.value.trimEnd('.', ',', ';', ')', ']', '>', '!', '?')
            if (isResolvableIndirectUrl(cleaned)) {
                seen.add(cleaned)
            }
        }
        return seen.toList()
    }

    fun isGifUrl(url: String): Boolean = GIF_URL_REGEX.containsMatchIn(url.trim())

    fun rememberResolvedImageUrl(originalKey: String, winningUrl: String) {
        if (originalKey.isNotBlank() && winningUrl.isNotBlank() && !winningUrl.startsWith("https://wsrv.nl/")) {
            if (resolvedImageUrlCache.size >= MAX_RESOLVED_IMAGE_CACHE_ENTRIES) {
                resolvedImageUrlCache.clear()
            }
            resolvedImageUrlCache[originalKey] = winningUrl
        }
    }

    internal fun resolvedImageUrlCacheSize(): Int = resolvedImageUrlCache.size

    private fun rewriteTwitterMediaUrl(url: String, sizeName: String, preferWebp: Boolean): String {
        if (!url.contains("pbs.twimg.com/media/", ignoreCase = true)) return url
        var out = url
        if (preferWebp && !isGifUrl(out)) {
            out = when {
                out.contains("format=", ignoreCase = true) ->
                    out.replace(Regex("""format=(jpg|jpeg|png)""", RegexOption.IGNORE_CASE), "format=webp")
                Regex("""\.(jpg|jpeg|png)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(out) -> {
                    val base = out.substringBefore('?')
                    val query = out.substringAfter('?', "")
                    val stripped = base.replace(Regex("""\.(jpg|jpeg|png)$""", RegexOption.IGNORE_CASE), "")
                    if (query.isEmpty()) "$stripped?format=webp" else "$stripped?format=webp&$query"
                }
                else -> out
            }
        }
        return when {
            out.contains("name=", ignoreCase = true) ->
                out.replace(Regex("""name=[a-zA-Z0-9_]+""", RegexOption.IGNORE_CASE), "name=$sizeName")
            out.contains("?") -> "$out&name=$sizeName"
            else -> "$out?name=$sizeName"
        }
    }

    private fun rewriteDiscordMediaUrl(url: String, width: Int): String {
        if (isGifUrl(url)) return url
        val lower = url.lowercase(Locale.ROOT)
        if (!lower.contains("cdn.discordapp.com/attachments/") && !lower.contains("media.discordapp.net/attachments/")) {
            return url
        }
        var out = url.replaceFirst(Regex("""^https?://cdn\.discordapp\.com/""", RegexOption.IGNORE_CASE), "https://media.discordapp.net/")
        if (!out.contains("format=", ignoreCase = true)) {
            out += if (out.contains("?")) "&format=webp" else "?format=webp"
        }
        out = if (out.contains("width=", ignoreCase = true)) {
            out.replace(Regex("""width=\d+""", RegexOption.IGNORE_CASE), "width=$width")
        } else {
            "$out&width=$width"
        }
        return out
    }

    /**
     * Inline article thumbnail URL:
     * - Preserves GIFs untouched so animations play automatically
     * - Imgur: `h.jpg` (1024px)
     * - Twitter/X: `format=webp&name=medium` (60-75% smaller than `name=large` JPEG)
     * - Discord: `media.discordapp.net` WebP capped at 1080px
     */
    fun toThumbnailUrl(originalImageUrl: String): String {
        val normalized = normalizeImageUrl(originalImageUrl) ?: originalImageUrl
        if (isGifUrl(normalized)) return normalized
        IMGUR_DIRECT_REGEX.matchEntire(normalized)?.let { m ->
            val id = m.groupValues[1]
            if (id.length == 5 || id.length == 7) {
                return "https://i.imgur.com/${id}h.jpg"
            }
        }
        if (normalized.contains("pbs.twimg.com/media/", ignoreCase = true)) {
            return rewriteTwitterMediaUrl(normalized, sizeName = "medium", preferWebp = true)
        }
        if (normalized.contains("discordapp.com/attachments/", ignoreCase = true) ||
            normalized.contains("discordapp.net/attachments/", ignoreCase = true)
        ) {
            return rewriteDiscordMediaUrl(normalized, width = 1080)
        }
        return normalized
    }

    /**
     * Compact banner thumbnail URL for Cover Story cards:
     * - Imgur: `l.jpg` (640px, ~3x smaller than `h.jpg`, sharp on 2.35:1 cards)
     * - Twitter/X: `format=webp&name=small`
     * - Discord: `media.discordapp.net` WebP capped at 720px
     */
    fun toCoverThumbnailUrl(originalImageUrl: String): String {
        val normalized = normalizeImageUrl(originalImageUrl) ?: originalImageUrl
        if (isGifUrl(normalized)) return normalized
        IMGUR_DIRECT_REGEX.matchEntire(normalized)?.let { m ->
            val id = m.groupValues[1]
            if (id.length == 5 || id.length == 7) {
                return "https://i.imgur.com/${id}l.jpg"
            }
        }
        if (normalized.contains("pbs.twimg.com/media/", ignoreCase = true)) {
            return rewriteTwitterMediaUrl(normalized, sizeName = "small", preferWebp = true)
        }
        if (normalized.contains("discordapp.com/attachments/", ignoreCase = true) ||
            normalized.contains("discordapp.net/attachments/", ignoreCase = true)
        ) {
            return rewriteDiscordMediaUrl(normalized, width = 720)
        }
        return toThumbnailUrl(normalized)
    }

    /**
     * Full-resolution original URL for the pinch-to-zoom fullscreen viewer.
     */
    fun toOriginalHighResUrl(originalImageUrl: String): String {
        val cached = resolvedImageUrlCache[originalImageUrl]
        if (cached != null) return cached
        val normalized = normalizeImageUrl(originalImageUrl) ?: originalImageUrl
        if (normalized.contains("pbs.twimg.com/media/", ignoreCase = true)) {
            return rewriteTwitterMediaUrl(normalized, sizeName = "orig", preferWebp = false)
        }
        return normalized
    }

    fun isEligibleForCloudProxy(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return false
        if (isGifUrl(trimmed)) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        // Skip already-proxied URLs and Google edge-cached YouTube thumbnails
        if (lower.startsWith("https://wsrv.nl/") || lower.contains("://i.ytimg.com/")) return false
        return true
    }

    fun toCloudProxyUrl(directUrl: String, maxWidth: Int = 1080): String {
        if (!isEligibleForCloudProxy(directUrl)) return directUrl
        val encoded = URLEncoder.encode(directUrl, "UTF-8")
        return "https://wsrv.nl/?url=$encoded&w=$maxWidth&output=webp&q=82&we"
    }

    /**
     * Builds an ordered, deduplicated fallback URL chain for fast & resilient image loading:
     * 1. Cached winning URL (if previously resolved, e.g. meee `.png`)
     * 2. Optional Cloudflare-backed `wsrv.nl` WebP proxy (ONLY when [useCloudProxy] is true & non-GIF)
     * 3. Optimized direct thumbnail URL
     * 4. `meee.com.tw` alternate extensions (`.png` / `.webp`) when `.jpg` fails
     * 5. Normalized original URL (safety net if CDN thumbnail variant returns 404)
     */
    fun buildImageFallbackCandidates(
        thumbnailUrl: String,
        originalUrl: String,
        useCloudProxy: Boolean,
        proxyWidth: Int = 1080
    ): List<String> {
        val out = LinkedHashSet<String>()
        val cachedDirect = resolvedImageUrlCache[originalUrl] ?: resolvedImageUrlCache[thumbnailUrl]
        val primaryDirect = cachedDirect ?: thumbnailUrl

        if (useCloudProxy && isEligibleForCloudProxy(primaryDirect)) {
            out.add(toCloudProxyUrl(primaryDirect, maxWidth = proxyWidth))
        }
        if (primaryDirect.isNotBlank()) out.add(primaryDirect)
        if (thumbnailUrl.isNotBlank()) out.add(thumbnailUrl)

        MEEE_DIRECT_REGEX.matchEntire(primaryDirect)?.let { m ->
            val id = m.groupValues[1]
            val ext = m.groupValues[2].lowercase(Locale.ROOT)
            for (alt in listOf("jpg", "png", "webp")) {
                if (alt != ext) {
                    out.add("https://i.meee.com.tw/$id.$alt")
                }
            }
        }

        val normalizedOrig = normalizeImageUrl(originalUrl) ?: originalUrl
        if (normalizedOrig.isNotBlank()) out.add(normalizedOrig)

        // Last-resort Cloudflare-backed wsrv.nl rescue fallback when ALL direct URLs fail
        // (e.g. Imgur 429 rate-limiting on mobile carrier CGNAT IPs or strict hotlink/TLS hosts).
        val rescueTarget = normalizedOrig.ifBlank { primaryDirect }
        if (!useCloudProxy && isEligibleForCloudProxy(rescueTarget)) {
            out.add(toCloudProxyUrl(rescueTarget, maxWidth = proxyWidth))
        }
        return out.toList()
    }

    /**
     * Splits a long push message into PTT-safe segments based on BBS terminal display width
     * (ASCII = 1 col, CJK/fullwidth = 2 cols; max 44 cols ≈ 22 Chinese chars per push line).
     */
    fun splitPushCommentSegments(rawText: String, maxColsPerSegment: Int = 44): List<String> {
        val clean = rawText.trim().replace(Regex("""\s+"""), " ")
        if (clean.isEmpty()) return emptyList()

        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var currentCols = 0

        for (ch in clean) {
            val w = if (ch.code < 0x80) 1 else 2
            if (currentCols + w > maxColsPerSegment && current.isNotEmpty()) {
                segments.add(current.toString().trim())
                current.clear()
                currentCols = 0
                if (ch == ' ') continue
            }
            current.append(ch)
            currentCols += w
        }
        if (current.isNotEmpty()) {
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) segments.add(tail)
        }
        return segments
    }

    fun splitCategoryAndTitle(rawTitle: String): Pair<String, String> {
        val trimmed = rawTitle.trim()
        val rePrefix = when {
            trimmed.startsWith("Re:", ignoreCase = true) -> "Re: "
            trimmed.startsWith("Fw:", ignoreCase = true) -> "Fw: "
            else -> ""
        }
        val rest = if (rePrefix.isNotEmpty()) trimmed.substring(3).trim() else trimmed
        val match = Regex("""^\[([^\]]{1,6})]\s*(.*)$""").find(rest)
        return if (match != null) {
            val cat = match.groupValues[1].trim()
            val body = (rePrefix + match.groupValues[2].trim()).ifEmpty { trimmed }
            cat to body
        } else {
            "" to trimmed
        }
    }

    fun parsePushScore(pushText: String): Int {
        val t = pushText.trim()
        return when {
            t == "爆" -> 100
            t == "XX" -> -100
            t.startsWith("X") -> -(t.removePrefix("X").toIntOrNull()?.times(10) ?: 10)
            else -> t.toIntOrNull() ?: 0
        }
    }

    fun formatRelativeTime(timestampSeconds: Long, nowSeconds: Long = System.currentTimeMillis() / 1000L): String {
        if (timestampSeconds <= 0L) return ""
        val diff = (nowSeconds - timestampSeconds).coerceAtLeast(0L)
        return when {
            diff < 60L -> "剛剛"
            diff < 3600L -> "${diff / 60L}分鐘前"
            diff < 86400L -> "${diff / 3600L}小時前"
            diff < 86400L * 30L -> "${diff / 86400L}天前"
            else -> "${diff / (86400L * 30L)}個月前"
        }
    }

    private val PTT_POST_TIME_REGEX = Regex(
        """^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s+([A-Z][a-z]{2})\s+(\d{1,2})\s+(\d{2}):(\d{2})(?::\d{2})?\s+(\d{4})$""",
        RegexOption.IGNORE_CASE
    )
    private val MONTH_MAP = mapOf(
        "jan" to "01", "feb" to "02", "mar" to "03", "apr" to "04",
        "may" to "05", "jun" to "06", "jul" to "07", "aug" to "08",
        "sep" to "09", "oct" to "10", "nov" to "11", "dec" to "12"
    )

    /**
     * Converts PTT post time (e.g. `Wed Dec 23 19:38:28 2026`) into compact `2026/12/23 19:38` (no seconds).
     */
    fun formatCompactPostTime(rawPostTime: String): String {
        val trimmed = rawPostTime.trim()
        if (trimmed.isEmpty()) return ""
        val m = PTT_POST_TIME_REGEX.matchEntire(trimmed) ?: return trimmed
        val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return trimmed
        val day = m.groupValues[2].padStart(2, '0')
        val hour = m.groupValues[3]
        val minute = m.groupValues[4]
        val year = m.groupValues[5]
        return "$year/$month/$day $hour:$minute"
    }
}
