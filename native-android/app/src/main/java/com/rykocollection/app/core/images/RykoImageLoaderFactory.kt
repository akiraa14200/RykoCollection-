package com.rykocollection.app.core.images

import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * One app-scoped Coil loader for all poster, banner and thumbnail requests.
 * Explicit bounds prevent image caching from growing without limit.
 */
class RykoImageLoaderFactory(private val appContext: Context) : ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve("ryko_image_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .crossfade(150)
            .respectCacheHeaders(true)
            .build()
}