package com.limelight.ui.data

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import com.limelight.grid.assets.DiskAssetLoader
import com.limelight.grid.assets.LoaderTuple
import com.limelight.grid.assets.NetworkAssetLoader
import com.limelight.grid.assets.ScaledBitmap
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * Box art in three levels, as before: memory LRU, the on-disk cache under
 * `cacheDir/boxart`, then the host over HTTPS (written to disk first). The
 * disk and network loaders do the I/O; this class keeps decoded images and palettes together.
 */
class CoverCache(private val context: Context) {
    private data class Key(val host: String, val appId: Int)

    private val memory = object : LruCache<Key, CoverArt.Image>(
        minOf(Runtime.getRuntime().maxMemory() / 16, 32L * 1024 * 1024).toInt(),
    ) {
        override fun sizeOf(key: Key, value: CoverArt.Image): Int = value.source!!.byteCount
    }
    private val disk = DiskAssetLoader(context)
    private val failures = LruCache<Key, Long>(512)
    private val cacheLock = Any()
    private val hostGenerations = HashMap<String, Any>()
    private var retryGeneration = 0
    // Requests for the same art share the disk file. Disjoint keys can still load in parallel.
    private val locks = Array(64) { Mutex() }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val diskIo = Dispatchers.IO.limitedParallelism(3)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val netIo = Dispatchers.IO.limitedParallelism(3)

    fun retryFailures(host: String? = null) = synchronized(cacheLock) {
        retryGeneration++
        if (host == null) {
            failures.evictAll()
        } else {
            failures.snapshot().keys.filter { it.host == host }.forEach { failures.remove(it) }
        }
    }

    fun deleteHost(host: String) = synchronized(cacheLock) {
        hostGenerations.remove(host)
        memory.snapshot().keys.filter { it.host == host }.forEach { memory.remove(it) }
        failures.snapshot().keys.filter { it.host == host }.forEach { failures.remove(it) }
        disk.deleteAssetsForComputer(host)
    }

    suspend fun load(computer: ComputerDetails, app: NvApp, uniqueId: String?): CoverArt {
        val tuple = LoaderTuple(computer, app)
        val key = Key(computer.uuid, app.appId)
        val hostGeneration = synchronized(cacheLock) {
            memory.get(key)?.let { return it }
            hostGenerations.getOrPut(key.host) { Any() }
        }
        return locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            val generation = synchronized(cacheLock) {
                if (hostGenerations[key.host] !== hostGeneration) return@withLock Missing
                memory.get(key)?.let { return@withLock it }
                if ((failures.get(key) ?: 0L) > SystemClock.elapsedRealtime()) return@withLock Missing
                retryGeneration
            }
            val fromDisk = withContext(diskIo) {
                disk.loadBitmapFromCache(tuple, 1)?.let(::wrap)
            }
            if (fromDisk != null) {
                return@withLock synchronized(cacheLock) {
                    if (hostGenerations[key.host] !== hostGeneration) return@synchronized Missing
                    memory.put(key, fromDisk)
                    fromDisk
                }
            }
            if (uniqueId == null) return@withLock Missing

            val fromNetwork = withContext(netIo) {
                val loader = NetworkAssetLoader(context, uniqueId)
                repeat(2) { attempt ->
                    currentCoroutineContext().ensureActive()
                    synchronized(cacheLock) {
                        if (hostGenerations[key.host] !== hostGeneration) return@withContext null
                    }
                    val stream = loader.getBitmapStream(tuple)
                    if (stream != null) {
                        var staged: File? = null
                        try {
                            val file = stream.use { disk.stageCacheWithStream(it).also { art -> staged = art } }
                            currentCoroutineContext().ensureActive()
                            val committed = synchronized(cacheLock) {
                                hostGenerations[key.host] === hostGeneration && disk.commitStagedAsset(tuple, file)
                            }
                            if (committed) disk.loadBitmapFromCache(tuple, 1)?.let { return@withContext wrap(it) }
                        } catch (_: IOException) {
                            // A fresh request may still succeed after an incomplete download.
                        } finally {
                            staged?.delete()
                        }
                    }
                    if (attempt == 0) delay(1_000)
                }
                null
            }
            synchronized(cacheLock) {
                if (hostGenerations[key.host] !== hostGeneration) return@synchronized Missing
                if (fromNetwork != null) {
                    memory.put(key, fromNetwork)
                    return@synchronized fromNetwork
                }
                if (retryGeneration == generation) {
                    failures.put(key, SystemClock.elapsedRealtime() + RETRY_AFTER_MS)
                }
                Missing
            }
        }
    }

    private fun wrap(bmp: ScaledBitmap): CoverArt.Image {
        val aspect = if (bmp.originalWidth > 0 && bmp.originalHeight > 0) bmp.originalWidth.toFloat() / bmp.originalHeight else 0f
        return CoverArt.Image(bmp.bitmap.asImageBitmap(), bmp.bitmap, paletteOf(bmp.bitmap), aspect)
    }

    companion object {
        internal const val RETRY_AFTER_MS = 30_000L
        val NeutralPalette = listOf(Color(0xFF232831), Color(0xFF3B4454), Color(0xFFDFE6F2), Color(0xFF7C8AA3))
        private val Missing = CoverArt.Missing(NeutralPalette)

        /**
         * Four ambient colours in the prototype's roles: c0 the overall base,
         * c1 the upper area, c2 the most vivid accent, c3 the lower area.
         */
        fun paletteOf(src: Bitmap): List<Color> {
            return try {
                val soft = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
                    src.copy(Bitmap.Config.ARGB_8888, false)
                } else src
                val small = Bitmap.createScaledBitmap(soft, 12, 18, true)
                val px = IntArray(12 * 18)
                small.getPixels(px, 0, 12, 0, 0, 12, 18)
                fun avg(from: Int, to: Int): Color {
                    var r = 0L; var g = 0L; var b = 0L; var n = 0
                    for (y in from until to) for (x in 0 until 12) {
                        val c = px[y * 12 + x]
                        r += (c shr 16) and 0xff; g += (c shr 8) and 0xff; b += c and 0xff; n++
                    }
                    return Color(r / n / 255f, g / n / 255f, b / n / 255f)
                }
                var vivid = px[0]
                var bestScore = -1f
                for (c in px) {
                    val r = ((c shr 16) and 0xff) / 255f
                    val g = ((c shr 8) and 0xff) / 255f
                    val b = (c and 0xff) / 255f
                    val mx = max(r, max(g, b))
                    val mn = min(r, min(g, b))
                    val score = (mx - mn) * mx
                    if (score > bestScore) { bestScore = score; vivid = c }
                }
                listOf(avg(0, 18), avg(0, 6), Color(vivid), avg(12, 18))
            } catch (e: Exception) {
                NeutralPalette
            }
        }
    }
}
