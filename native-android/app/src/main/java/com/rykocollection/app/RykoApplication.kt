package com.rykocollection.app

import android.app.Application
import coil.ImageLoader
import com.rykocollection.app.core.images.RykoImageLoaderFactory

/** Application-level owner for resources shared across Compose screens. */
class RykoApplication : Application(), coil.ImageLoaderFactory {
    private val imageLoaderFactory by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        RykoImageLoaderFactory(applicationContext)
    }

    override fun newImageLoader(): ImageLoader =
        imageLoaderFactory.newImageLoader()
}