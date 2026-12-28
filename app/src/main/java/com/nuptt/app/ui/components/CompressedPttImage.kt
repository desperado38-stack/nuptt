package com.nuptt.app.ui.components

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.Disposable
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttTextSecondary
import java.util.concurrent.ConcurrentHashMap

/**
 * Provided at root by MainActivity so all inline & cover image components observe
 * the optional Cloud Image Proxy (`wsrv.nl`, default OFF) setting without prop drilling.
 */
val LocalCloudImageProxyEnabled = compositionLocalOf { false }

/**
 * Article-scoped synchronous LRU cache of already-decoded static [ImageBitmap]s.
 * Once an inline/push image finishes loading, it is pinned here for the lifetime of the open
 * article so LazyColumn scrolling up & down renders it synchronously on Frame 0 (zero flash,
 * zero blank frame, zero Coil re-execution), and is cleared immediately upon leaving the article.
 */
class ArticleBitmapCache(private val maxEntries: Int = 30) {
    private val map = object : LinkedHashMap<String, ImageBitmap>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: String): ImageBitmap? = map[key]

    @Synchronized
    fun put(key: String, bitmap: ImageBitmap) {
        map[key] = bitmap
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}

val LocalArticleBitmapCache = compositionLocalOf<ArticleBitmapCache?> { null }

/**
 * Remembers intrinsic width/height ratios of loaded inline images so scrolling back up in a
 * LazyColumn locks the exact original image height on frame 1 (zero layout jump / zero flicker).
 */
private val imageAspectRatioCache = ConcurrentHashMap<String, Float>()

private fun recordAspectRatio(originalUrl: String, width: Int, height: Int): Float? {
    if (width <= 0 || height <= 0) return null
    val ratio = (width.toFloat() / height.toFloat()).coerceIn(0.25f, 4.0f)
    if (imageAspectRatioCache.size > 600) {
        imageAspectRatioCache.clear()
    }
    imageAspectRatioCache[originalUrl] = ratio
    return ratio
}

private fun extractStaticImageBitmap(drawable: android.graphics.drawable.Drawable, originalUrl: String): ImageBitmap? {
    if (PttUrlAndImageHelper.isGifUrl(originalUrl)) return null
    val bmp = (drawable as? BitmapDrawable)?.bitmap ?: return null
    if (bmp.isRecycled) return null
    return runCatching { bmp.asImageBitmap() }.getOrNull()
}

/**
 * Enqueues an article-scoped Coil prefetch using the exact same memory & disk cache keys
 * as [InlineCompressedImage]. Static images are also pinned into [bitmapCache] upon completion
 * so scrolling into them renders synchronously on Frame 0 with zero flash.
 */
fun prefetchInlineImage(
    context: Context,
    thumbnailUrl: String,
    originalUrl: String,
    useCloudProxy: Boolean,
    bitmapCache: ArticleBitmapCache? = null
): Disposable? {
    if (bitmapCache?.get(originalUrl) != null) return null
    val firstUrl = PttUrlAndImageHelper.buildImageFallbackCandidates(
        thumbnailUrl = thumbnailUrl,
        originalUrl = originalUrl,
        useCloudProxy = useCloudProxy,
        proxyWidth = 1080
    ).firstOrNull() ?: return null
    val req = ImageRequest.Builder(context)
        .data(firstUrl)
        .memoryCacheKey("inline:$firstUrl")
        .diskCacheKey(firstUrl)
        .size(1080, 1920)
        .precision(Precision.INEXACT)
        .scale(Scale.FIT)
        .allowRgb565(false)
        .diskCachePolicy(CachePolicy.ENABLED)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .listener(
            onSuccess = { _, result ->
                val d = result.drawable
                recordAspectRatio(originalUrl, d.intrinsicWidth, d.intrinsicHeight)
                PttUrlAndImageHelper.rememberResolvedImageUrl(originalUrl, firstUrl)
                extractStaticImageBitmap(d, originalUrl)?.let { imgBmp ->
                    bitmapCache?.put(originalUrl, imgBmp)
                }
            }
        )
        .build()
    return context.imageLoader.enqueue(req)
}

/**
 * Enqueues a non-blocking Coil prefetch matching [CoverBannerImage]'s exact cache key & decode size.
 */
fun prefetchCoverImage(
    context: Context,
    coverUrl: String,
    useCloudProxy: Boolean
) {
    val normalizedCover = PttUrlAndImageHelper.toCoverThumbnailUrl(coverUrl)
    val firstUrl = PttUrlAndImageHelper.buildImageFallbackCandidates(
        thumbnailUrl = normalizedCover,
        originalUrl = coverUrl,
        useCloudProxy = useCloudProxy,
        proxyWidth = 720
    ).firstOrNull() ?: return
    val req = ImageRequest.Builder(context)
        .data(firstUrl)
        .memoryCacheKey("cover:$firstUrl")
        .diskCacheKey(firstUrl)
        .size(960, 540)
        .precision(Precision.INEXACT)
        .scale(Scale.FILL)
        .allowRgb565(false)
        .diskCachePolicy(CachePolicy.ENABLED)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .build()
    context.imageLoader.enqueue(req)
}

/**
 * Rock-solid, zero-flash compressed inline image:
 * - Once loaded, static images (JPG/PNG/WebP) are pinned as [ImageBitmap] in [ArticleBitmapCache]
 *   and drawn synchronously on Frame 0 whenever scrolling back — bypassing AsyncImagePainter's
 *   1-frame Empty state completely!
 * - Animated GIFs stay on Coil's [AsyncImagePainter] so animations keep playing automatically.
 * - Locks cached intrinsic aspect ratio so LazyColumn recycling never collapses or jumps height.
 * - Auto-falls back across proxy -> optimized thumbnail -> meee `.png`/`.webp` -> original URL.
 */
@Composable
fun InlineCompressedImage(
    thumbnailUrl: String,
    originalUrl: String,
    onOpenOriginal: (originalUrl: String, previewThumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val useCloudProxy = LocalCloudImageProxyEnabled.current
    val articleBitmapCache = LocalArticleBitmapCache.current
    val isGif = remember(originalUrl) { PttUrlAndImageHelper.isGifUrl(originalUrl) }

    val candidates = remember(thumbnailUrl, originalUrl, useCloudProxy) {
        PttUrlAndImageHelper.buildImageFallbackCandidates(
            thumbnailUrl = thumbnailUrl,
            originalUrl = originalUrl,
            useCloudProxy = useCloudProxy,
            proxyWidth = 1080
        )
    }
    var candidateIndex by remember(candidates) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrElse(candidateIndex) { originalUrl }
    val inlineCacheKey = "inline:$activeUrl"

    // Check synchronous pinned bitmap FIRST (0ms Frame 0 render — zero flash on scroll up/down!)
    var pinnedBitmap by remember(originalUrl, articleBitmapCache) {
        val fromArticle = if (!isGif) articleBitmapCache?.get(originalUrl) else null
        val fromCoilRam = if (fromArticle == null && !isGif) {
            context.imageLoader.memoryCache
                ?.get(MemoryCache.Key(inlineCacheKey))
                ?.bitmap
                ?.takeIf { !it.isRecycled }
                ?.let { bmp ->
                    runCatching { bmp.asImageBitmap() }.getOrNull()?.also { imgBmp ->
                        articleBitmapCache?.put(originalUrl, imgBmp)
                        recordAspectRatio(originalUrl, bmp.width, bmp.height)
                    }
                }
        } else null
        mutableStateOf(fromArticle ?: fromCoilRam)
    }
    var knownAspectRatio by remember(originalUrl) {
        mutableStateOf(imageAspectRatioCache[originalUrl])
    }

    if (pinnedBitmap != null && !isGif) {
        val bmp = pinnedBitmap!!
        val ratio = knownAspectRatio
            ?: recordAspectRatio(originalUrl, bmp.width, bmp.height)
            ?: 1.33f
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF101218))
                .aspectRatio(ratio)
                .clickable { onOpenOriginal(originalUrl, inlineCacheKey) },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bmp,
                contentDescription = "文章內嵌圖片",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
            OriginalImageBadge(modifier = Modifier.align(Alignment.BottomEnd))
        }
        return
    }

    // Not yet pinned in RAM (first load, or animated GIF): load via Coil with explicit diskCacheKey
    val request = remember(activeUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .memoryCacheKey(inlineCacheKey)
            .diskCacheKey(activeUrl)
            .size(1080, 1920)
            .precision(Precision.INEXACT)
            .scale(Scale.FIT)
            .allowRgb565(false)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(0)
            .build()
    }

    val painter = rememberAsyncImagePainter(
        model = request,
        contentScale = ContentScale.FillWidth
    )
    val painterState = painter.state

    LaunchedEffect(painterState, candidateIndex, activeUrl) {
        when (painterState) {
            is AsyncImagePainter.State.Error -> {
                if (candidateIndex + 1 < candidates.size) {
                    candidateIndex += 1
                }
            }
            is AsyncImagePainter.State.Success -> {
                PttUrlAndImageHelper.rememberResolvedImageUrl(originalUrl, activeUrl)
                val d = painterState.result.drawable
                recordAspectRatio(originalUrl, d.intrinsicWidth, d.intrinsicHeight)?.let {
                    knownAspectRatio = it
                }
                extractStaticImageBitmap(d, originalUrl)?.let { imgBmp ->
                    articleBitmapCache?.put(originalUrl, imgBmp)
                    pinnedBitmap = imgBmp
                }
            }
            else -> Unit
        }
    }

    val isFinalError = painterState is AsyncImagePainter.State.Error && candidateIndex >= candidates.lastIndex
    val isLoading = painterState is AsyncImagePainter.State.Loading || painterState is AsyncImagePainter.State.Empty

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF101218))
            .then(
                when {
                    knownAspectRatio != null && !isFinalError -> Modifier.aspectRatio(knownAspectRatio!!)
                    isLoading && !isFinalError -> Modifier.heightIn(min = 160.dp)
                    else -> Modifier
                }
            )
            .clickable {
                val previewKey = if (painterState is AsyncImagePainter.State.Success) inlineCacheKey else null
                onOpenOriginal(originalUrl, previewKey)
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painter,
            contentDescription = "文章內嵌圖片",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth()
        )

        if (isLoading && !isFinalError) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = NuPttTextSecondary,
                modifier = Modifier.size(30.dp)
            )
        } else if (isFinalError) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.BrokenImage,
                    contentDescription = null,
                    tint = NuPttTextSecondary
                )
                Spacer(Modifier.height(4.dp))
                Text("縮圖載入失敗（點此嘗試原圖）", color = NuPttTextSecondary, fontSize = 12.sp)
            }
        }

        OriginalImageBadge(modifier = Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun OriginalImageBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .padding(8.dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.ZoomIn,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = " 原圖",
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 11.sp
        )
    }
}

/**
 * Fast, lightweight 960x540 compressed banner image for Cover Story cards.
 * Uses compact Imgur `l.jpg` / Twitter `small` WebP + automatic meee/proxy fallback.
 */
@Composable
fun CoverBannerImage(
    thumbnailUrl: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val useCloudProxy = LocalCloudImageProxyEnabled.current
    val coverUrl = remember(thumbnailUrl) {
        PttUrlAndImageHelper.toCoverThumbnailUrl(thumbnailUrl)
    }
    val candidates = remember(coverUrl, thumbnailUrl, useCloudProxy) {
        PttUrlAndImageHelper.buildImageFallbackCandidates(
            thumbnailUrl = coverUrl,
            originalUrl = thumbnailUrl,
            useCloudProxy = useCloudProxy,
            proxyWidth = 720
        )
    }
    var candidateIndex by remember(candidates) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrElse(candidateIndex) { coverUrl }
    val coverCacheKey = "cover:$activeUrl"
    val cachedCoverBitmap = remember(coverCacheKey) {
        context.imageLoader.memoryCache
            ?.get(MemoryCache.Key(coverCacheKey))
            ?.bitmap
            ?.takeIf { !it.isRecycled }
            ?.let { runCatching { it.asImageBitmap() }.getOrNull() }
    }

    if (cachedCoverBitmap != null) {
        Image(
            bitmap = cachedCoverBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .background(NuPttCardBg)
        )
        return
    }

    var isLoaded by remember(candidates) { mutableStateOf(false) }
    var isFailed by remember(candidates) { mutableStateOf(false) }
    val request = remember(activeUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .memoryCacheKey(coverCacheKey)
            .diskCacheKey(activeUrl)
            .size(960, 540)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .allowRgb565(false)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(0)
            .build()
    }

    Box(
        modifier = modifier
            .background(NuPttCardBg),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onState = { state ->
                when (state) {
                    is AsyncImagePainter.State.Error -> {
                        if (candidateIndex + 1 < candidates.size) {
                            candidateIndex += 1
                        } else {
                            isFailed = true
                        }
                    }
                    is AsyncImagePainter.State.Success -> {
                        PttUrlAndImageHelper.rememberResolvedImageUrl(thumbnailUrl, activeUrl)
                        isLoaded = true
                        isFailed = false
                    }
                    else -> Unit
                }
            }
        )
        if (!isLoaded && !isFailed) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = NuPttTextSecondary,
                modifier = Modifier.size(24.dp)
            )
        } else if (isFailed) {
            Icon(
                imageVector = Icons.Default.BrokenImage,
                contentDescription = "圖片載入失敗",
                tint = NuPttTextSecondary.copy(alpha = 0.55f),
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

/**
 * Static 16:9 YouTube thumbnail preview card (never auto-plays video or audio; opens externally on tap).
 */
@Composable
fun YoutubeStaticPreviewCard(
    thumbnailUrl: String,
    onOpenVideo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val request = remember(thumbnailUrl) {
        ImageRequest.Builder(context)
            .data(thumbnailUrl)
            .memoryCacheKey("yt:$thumbnailUrl")
            .diskCacheKey(thumbnailUrl)
            .size(960, 540)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .allowRgb565(false)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(0)
            .build()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF101218))
            .clickable(onClick = onOpenVideo),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = request,
            contentDescription = "YouTube 影片縮圖",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f))
        )

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFFD32F2F).copy(alpha = 0.92f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = " YouTube 影片（點擊開啟）",
                color = Color.White,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
fun FullscreenZoomableImageDialog(
    imageUrl: String,
    previewThumbnailUrl: String? = null,
    isSaving: Boolean = false,
    onSaveToGallery: () -> Unit = {},
    onShareUrl: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    val highResCandidates = remember(imageUrl) {
        val highRes = PttUrlAndImageHelper.toOriginalHighResUrl(imageUrl)
        PttUrlAndImageHelper.buildImageFallbackCandidates(
            thumbnailUrl = highRes,
            originalUrl = imageUrl,
            useCloudProxy = false
        )
    }
    var candidateIndex by remember(highResCandidates) { mutableIntStateOf(0) }
    var isFullLoading by remember(highResCandidates) { mutableStateOf(true) }
    val activeUrl = highResCandidates.getOrElse(candidateIndex) { imageUrl }

    val fullRequest = remember(activeUrl, previewThumbnailUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .diskCacheKey(activeUrl)
            .apply {
                if (!previewThumbnailUrl.isNullOrBlank()) {
                    placeholderMemoryCacheKey(MemoryCache.Key(previewThumbnailUrl))
                }
            }
            .allowRgb565(false)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        },
                        onTap = {
                            if (scale <= 1.05f) onDismiss()
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = newScale
                        offset = if (newScale > 1f) {
                            Offset(
                                x = (offset.x + pan.x).coerceIn(-1600f, 1600f),
                                y = (offset.y + pan.y).coerceIn(-2200f, 2200f)
                            )
                        } else {
                            Offset.Zero
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = fullRequest,
                contentDescription = "高畫質原圖",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    ),
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Error -> {
                            if (candidateIndex + 1 < highResCandidates.size) {
                                candidateIndex += 1
                            } else {
                                isFullLoading = false
                            }
                        }
                        is AsyncImagePainter.State.Success -> {
                            PttUrlAndImageHelper.rememberResolvedImageUrl(imageUrl, activeUrl)
                            isFullLoading = false
                        }
                        is AsyncImagePainter.State.Loading -> {
                            isFullLoading = true
                        }
                        else -> Unit
                    }
                }
            )

            if (isFullLoading) {
                CircularProgressIndicator(
                    color = Color.White.copy(alpha = 0.85f),
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(34.dp)
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    enabled = !isSaving,
                    onClick = onSaveToGallery,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape)
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(Icons.Default.Download, contentDescription = "儲存圖片至相簿", tint = Color.White)
                    }
                }

                IconButton(
                    onClick = onShareUrl,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape)
                ) {
                    Icon(Icons.Default.Share, contentDescription = "分享圖片", tint = Color.White)
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "關閉", tint = Color.White)
                }
            }
        }
    }
}
