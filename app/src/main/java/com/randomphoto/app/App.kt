package com.randomphoto.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.randomphoto.app.data.LiveCache

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        LiveCache.onAppStart(this)
    }

    override fun newImageLoader(): ImageLoader {
        val memoryClassMb = (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).memoryClass
        val maxBytes = minOf(memoryClassMb.toLong() * 1024L * 1024L / 5L, 64L * 1024L * 1024L).toInt()
        return ImageLoader.Builder(this)
            .diskCache(null)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(maxBytes)
                    .build()
            }
            .build()
    }
}
