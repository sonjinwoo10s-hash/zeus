package com.example

import android.app.Application
import android.content.Context
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.services.MediaService
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface EngineInitState {
    data object Initializing : EngineInitState
    data object Ready : EngineInitState
    data class Failed(val message: String) : EngineInitState
}

class ZeusApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            MediaService.cleanupStaleStagingCache(applicationContext)
            ensureEnginesInitialized(applicationContext)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_thumb_cache"))
                    .maxSizeBytes(40L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
    }

    companion object {
        private const val TAG = "ZeusApplication"
        private val initMutex = Mutex()

        private val _engineInitState = MutableStateFlow<EngineInitState>(EngineInitState.Initializing)
        val engineInitState: StateFlow<EngineInitState> = _engineInitState.asStateFlow()

        @Volatile
        private var initialized = false

        suspend fun ensureEnginesInitialized(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
            if (initialized) return@withContext Result.success(Unit)
            initMutex.withLock {
                if (initialized) return@withContext Result.success(Unit)
                _engineInitState.value = EngineInitState.Initializing
                return@withLock try {
                    YoutubeDL.getInstance().init(context.applicationContext)
                    FFmpeg.getInstance().init(context.applicationContext)
                    initialized = true
                    _engineInitState.value = EngineInitState.Ready
                    Result.success(Unit)
                } catch (e: YoutubeDLException) {
                    val msg = e.localizedMessage ?: "Failed to initialize yt-dlp / FFmpeg binaries"
                    Log.e(TAG, msg, e)
                    _engineInitState.value = EngineInitState.Failed(msg)
                    Result.failure(e)
                } catch (e: Throwable) {
                    val msg = e.localizedMessage ?: "Native media engine initialization error"
                    Log.e(TAG, msg, e)
                    _engineInitState.value = EngineInitState.Failed(msg)
                    Result.failure(e)
                }
            }
        }
    }
}
