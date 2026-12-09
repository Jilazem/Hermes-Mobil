package com.hermes.mobile.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.compose.SubcomposeAsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.ui.theme.HermesColors
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Merkezi Coil 3 görsel önbellek ve yükleme hattı (v9).
 *
 * - Paylaşımlı [SharedHttp.client] havuzunu kullanır (yeni OkHttpClient açmaz).
 * - Bellek önbelleği (%20 RAM) + 64 MB disk önbelleği (`cacheDir/coil3_cache`).
 */
object ImagePipeline {
    @Volatile
    private var loader: ImageLoader? = null

    fun loader(context: Context): ImageLoader =
        loader ?: synchronized(this) {
            loader ?: ImageLoader.Builder(context.applicationContext)
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { SharedHttp.client }))
                }
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizePercent(context.applicationContext, 0.20)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(context.applicationContext.cacheDir, "coil3_cache").toOkioPath())
                        .maxSizeBytes(64L * 1024L * 1024L)
                        .build()
                }
                .crossfade(180)
                .build()
                .also { loader = it }
        }
}

@Composable
fun HermesAsyncImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    authToken: String? = null,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { ImagePipeline.loader(context) }
    val request = remember(context, url, authToken) {
        ImageRequest.Builder(context)
            .data(url)
            .apply {
                if (!authToken.isNullOrBlank()) {
                    // Özel sunucu görselleri için yalnız güvenli Authorization başlığı
                    httpHeaders(
                        coil3.network.NetworkHeaders.Builder()
                            .set("Authorization", "Bearer $authToken")
                            .build()
                    )
                }
            }
            .build()
    }
    SubcomposeAsyncImage(
        model = request,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = modifier,
        loading = { Box(Modifier.fillMaxSize().background(HermesColors.Skeleton)) },
        error = { Box(Modifier.fillMaxSize().background(HermesColors.SurfaceDim)) },
    )
}
