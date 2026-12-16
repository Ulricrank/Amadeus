package com.amadeus.kurisu.assets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.mood.KurisuPoseAndMoodController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers all bundled `kurisu_*` and HD UI drawables via `R.drawable` reflection once,
 * making [KurisuPoseAndMoodController] 100% plug-and-play whenever new assets are added.
 */
object KurisuDrawableCatalog {
    private const val TAG = "KurisuDrawableCatalog"

    private val nameToResId: Map<String, Int> by lazy {
        val map = LinkedHashMap<String, Int>()
        try {
            for (field in R.drawable::class.java.fields) {
                val name = field.name
                if (name.startsWith("kurisu_") ||
                    name == "bg_amadeus" ||
                    name == "amadeus_header_logo" ||
                    name.startsWith("connect_") ||
                    name.startsWith("cancel_")
                ) {
                    runCatching {
                        val id = field.getInt(null)
                        if (id != 0) map[name] = id
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Drawable catalog scan warning: ${t.message}")
        }
        map
    }

    fun getDrawableId(name: String): Int? = nameToResId[name]

    fun getKurisuDrawableNames(): Set<String> {
        val discovered = nameToResId.keys.filter { it.startsWith("kurisu_") }.toSet()
        return if (discovered.isNotEmpty()) discovered else KurisuPoseAndMoodController.DEFAULT_BUNDLED_DRAWABLES
    }
}

/**
 * Lightweight bounded LRU Bitmap cache for Kurisu's HD static sprites and talking PNG sequences.
 * Registered with [MemoryOrchestrator] so `TRIM_MEMORY_UI_HIDDEN` / `onLowMemory()` immediately
 * purges decoded frames from RAM.
 */
@Singleton
class KurisuFrameCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryOrchestrator: MemoryOrchestrator
) {
    companion object {
        private const val TAG = "KurisuFrameCache"
        private const val MAX_CACHED_FRAMES = 36
    }

    private val lruCache = object : LinkedHashMap<String, Bitmap>(40, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > MAX_CACHED_FRAMES
        }
    }

    init {
        memoryOrchestrator.registerUiTrimCallback {
            clear()
        }
    }

    @Synchronized
    fun getOrLoad(drawableName: String): Bitmap? {
        lruCache[drawableName]?.let { cached ->
            if (!cached.isRecycled) return cached
            lruCache.remove(drawableName)
        }

        val resId = KurisuDrawableCatalog.getDrawableId(drawableName) ?: return null
        return try {
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(context.resources, resId, opts)?.also { bmp ->
                lruCache[drawableName] = bmp
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed decoding frame $drawableName: ${t.message}")
            null
        }
    }

    @Synchronized
    fun preloadSequence(frameNames: List<String>) {
        for (name in frameNames.take(MAX_CACHED_FRAMES - 4)) {
            if (name !in lruCache) {
                getOrLoad(name)
            }
        }
    }

    @Synchronized
    fun clear() {
        val count = lruCache.size
        lruCache.clear()
        if (count > 0) {
            Log.i(TAG, "Purged $count cached Kurisu frames on memory trim")
        }
    }

    @Synchronized
    fun size(): Int = lruCache.size
}
