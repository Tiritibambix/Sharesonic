package com.tiritibambix.sharesonic.ui.common

import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.intercept.Interceptor
import coil.key.Keyer
import coil.request.ImageResult
import coil.request.Options

/**
 * Cache key of a Velvet cover or artist picture: its URL without the token (a thumbnail keeps its `compress`
 * parameter, so it is never mistaken for the full-size cover). The token changes at every
 * launch, and as part of the key it made every cover a new image to download again.
 * Null for any other URL (Coil then uses its default key).
 */
private fun coverCacheKey(url: String): String? =
    if (PICTURE_PATHS.any { it in url } && TOKEN_PARAM.containsMatchIn(url)) url.replace(TOKEN_PARAM, "") else null

private val PICTURE_PATHS = listOf("/album-art/", "/api/v1/artists/images/")

private val TOKEN_PARAM = Regex("[?&]token=[^&]*")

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
