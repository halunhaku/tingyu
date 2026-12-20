package com.halunhaku.tingyu

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.halunhaku.tingyu.di.AppContainer

/** Process-wide owner of the manual dependency graph and Coil image loader. */
class TingyuApplication : Application(), ImageLoaderFactory {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(container.coverImageHttpClient)
            .crossfade(true)
            .build()
}
