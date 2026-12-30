package dev.serika.toka

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dev.serika.toka.data.Store
import dev.serika.toka.push.Notifier
import dev.serika.toka.push.Push
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath

class TokaApp : Application(), SingletonImageLoader.Factory {
    val store by lazy { Store(this) }

    override fun onCreate() {
        super.onCreate()
        Push.init(this)
        // The first requests go out while the window is still being drawn.
        if (store.signedIn || store.guest) store.scope.launch { store.forYou.refresh() }
        store.scope.launch { store.loadConfig() }
        store.beforeSignOut = { Push.forget(store) }
        store.scope.launch(Dispatchers.IO) { Notifier.channels(this@TokaApp) }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { store.api.http }))
            if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.22).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images").toOkioPath()).maxSizeBytes(250L * 1024 * 1024).build() }
        .build()
}
