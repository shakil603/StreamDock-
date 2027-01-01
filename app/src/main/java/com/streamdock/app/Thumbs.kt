package com.streamdock.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tiny thumbnail loader (replaces Coil to keep the APK lean).
 *
 * Downloads through the app's existing OkHttp client on an IO thread,
 * memory-caches decoded bitmaps, and — most importantly for speed and
 * memory — downsamples while decoding: source thumbnails can be
 * 1920x1080 while every slot in this app is well under 200dp, so
 * decoding them at full size just burned RAM and GC time while
 * scrolling. Failed/empty loads show the same neutral placeholder
 * drawable the app used before.
 */
private object ThumbMemoryCache {

    private val maxKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 8L)
        .toInt()
        .coerceIn(8 * 1024, 64 * 1024)

    private val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun get(url: String): Bitmap? = cache.get(url)

    fun put(url: String, bitmap: Bitmap) {
        cache.put(url, bitmap)
    }
}

private fun loadThumbBitmap(url: String): Bitmap? {
    val builder = okhttp3.Request.Builder()
        .url(url)
        .header("User-Agent", HttpClients.USER_AGENT)
    // Bilibili's image CDN rejects hotlinking without its own Referer.
    if (url.contains("hdslb.com", ignoreCase = true) ||
        url.contains("bilibili.com", ignoreCase = true)
    ) {
        builder.header("Referer", "https://www.bilibili.com/")
    }
    val request = builder.get().build()
    HttpClients.client.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val bytes = resp.body?.bytes() ?: return null
        if (bytes.isEmpty()) return null
        // Decode bounds first, then sample down to roughly the slot size
        // (512px source is still crisp on high-density small slots).
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 512 && bounds.outHeight / (sample * 2) >= 512) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}

@Composable
fun RemoteThumb(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    var bitmap by remember(url) {
        mutableStateOf<Bitmap?>(url?.trim()?.takeIf { it.isNotEmpty() }?.let { ThumbMemoryCache.get(it) })
    }

    LaunchedEffect(url) {
        val target = url?.trim().orEmpty()
        if (target.isEmpty() || bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching { loadThumbBitmap(target) }.getOrNull()
        }
        if (loaded != null) {
            ThumbMemoryCache.put(target, loaded)
            bitmap = loaded
        }
    }

    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    } else {
        Image(
            painter = painterResource(R.drawable.thumb_placeholder),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    }
}
