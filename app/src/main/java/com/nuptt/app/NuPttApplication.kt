package com.nuptt.app

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class NuPttApplication : Application(), ImageLoaderFactory {

    lateinit var sharedHttpClient: OkHttpClient
        private set

    lateinit var imageHttpClient: OkHttpClient
        private set

    companion object {
        private const val DNS_CACHE_TTL_MS = 5L * 60_000L
        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val PREWARM_IMAGE_HOSTS = listOf(
            "i.imgur.com",
            "i.urusai.cc",
            "l.urusai.cc",
            "i.meee.com.tw",
            "pbs.twimg.com",
            "i.ytimg.com",
            "media.discordapp.net"
        )
    }

    private data class DnsCacheEntry(val addresses: List<InetAddress>, val cachedAtMs: Long)

    private val dnsCache = ConcurrentHashMap<String, DnsCacheEntry>()

    // Prefer IPv4 ahead of IPv6 + cache DNS results for 5 minutes so Cloudflare & image CDNs
    // skip repeated system resolver latency and broken ISP IPv6 stalls.
    private val cachedIpv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val key = hostname.lowercase(Locale.ROOT)
            val now = System.currentTimeMillis()
            dnsCache[key]?.let { entry ->
                if (now - entry.cachedAtMs <= DNS_CACHE_TTL_MS && entry.addresses.isNotEmpty()) {
                    return entry.addresses
                }
            }
            val resolved = Dns.SYSTEM.lookup(hostname).sortedBy { it is Inet6Address }
            if (resolved.isNotEmpty()) {
                dnsCache[key] = DnsCacheEntry(resolved, now)
            }
            return resolved
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.nuptt.app.data.CrashLogStore.install(this)
        com.nuptt.app.data.IndirectImageLinkResolver.init(this)
        val pttDispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 24
        }

        sharedHttpClient = OkHttpClient.Builder()
            .dns(cachedIpv4FirstDns)
            .dispatcher(pttDispatcher)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(10, 2, TimeUnit.MINUTES))
            .cache(Cache(File(cacheDir, "ptt_http_cache"), 30L * 1024L * 1024L))
            .retryOnConnectionFailure(true)
            .build()

        // Dedicated image OkHttpClient: separate ConnectionPool (24 keep-alive HTTP/2 sockets) &
        // separate Dispatcher so heavy image bursts never compete with PTT HTML requests!
        val imageDispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        }
        imageHttpClient = OkHttpClient.Builder()
            .dns(cachedIpv4FirstDns)
            .dispatcher(imageDispatcher)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val host = original.url.host.lowercase(Locale.ROOT)
                val builder = original.newBuilder()
                    .header("User-Agent", CHROME_MOBILE_UA)
                    .header("Accept", "image/webp,image/avif,image/*,*/*;q=0.8")
                when {
                    host == "i.pximg.net" || host.endsWith(".pximg.net") ->
                        builder.header("Referer", "https://www.pixiv.net/")
                    host == "truth.bahamut.com.tw" || host == "p2.bahamut.com.tw" ->
                        builder.header("Referer", "https://forum.gamer.com.tw/")
                    host == "i.imgur.com" || host == "imgur.com" ->
                        builder.removeHeader("Referer")
                }
                chain.proceed(builder.build())
            }
            .build()

        // Non-blocking background DNS warm-up for popular PTT image hosts (zero background schedule)
        thread(start = true, isDaemon = true, name = "nuptt-dns-warmup") {
            for (host in PREWARM_IMAGE_HOSTS) {
                runCatching { cachedIpv4FirstDns.lookup(host) }
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            // Always honor local disk cache for immutable PTT image URLs even if a host/CDN
            // omits or restricts Cache-Control headers (prevents re-downloading on scroll-back!)
            .respectCacheHeaders(false)
            .crossfade(100)
            // Keep full 32-bit ARGB_8888 fidelity so compressed thumbnails stay crisp without color banding
            .allowRgb565(false)
            .allowHardware(true)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.35)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "ptt_image_disk_cache"))
                    .maxSizeBytes(200L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
