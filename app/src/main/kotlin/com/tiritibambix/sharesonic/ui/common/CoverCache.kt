package com.tiritibambix.sharesonic.ui.common

import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.intercept.Interceptor
import coil.key.Keyer
import coil.request.ImageResult
import coil.request.Options

/**
 * Cache key of a Velvet cover: its URL without the token. The token changes at every
 * launch, and as part of the key it made every cover a new image to download again.
 * Null for any other URL (Coil then uses its default key).
 */
private fun coverCacheKey(url: String): String? =
    if (url.contains("/album-art/") && url.contains("?token=")) url.substringBefore("?token=") else null

private object CoverKeyer : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? = coverCacheKey(data.toString())
}

private object CoverDiskKeyInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val key = coverCacheKey(request.data.toString()) ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().diskCacheKey(key).build())
    }
}

/** The app-wide Coil loader, with token-independent cover caching (memory and disk). */
fun coverImageLoader(context: Context): ImageLoader =
    ImageLoader.Builder(context)
        .components {
            add(CoverKeyer)
            add(CoverDiskKeyInterceptor)
        }
        .build()
