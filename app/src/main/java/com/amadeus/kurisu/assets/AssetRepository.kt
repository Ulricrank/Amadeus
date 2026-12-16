package com.amadeus.kurisu.assets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.util.Log
import com.amadeus.kurisu.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Singleton
class AssetRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val TAG = "AssetRepository"
        private const val CACHE_MAX_SIZE = 16
    }

    // ── LRU Bitmap Cache ──────────────────────────────────────────────────────
    private val bitmapCache: LinkedHashMap<String, Bitmap> =
        object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, Bitmap>): Boolean {
                return size > CACHE_MAX_SIZE
            }
        }

    private val _assetsLoaded = MutableStateFlow(false)
    val assetsLoaded: StateFlow<Boolean> = _assetsLoaded.asStateFlow()

    private val spritesDir: File get() = AssetImporter.getSpritesDir(context)
    private val soundsDir: File get() = AssetImporter.getSoundsDir(context)

    // ── Sprite Resolution ─────────────────────────────────────────────────────

    /**
     * Resolves and returns the Bitmap for Kurisu's current mood and mouth position.
     * [mouthState]: 1 = closed, 2 = half-open, 3 = open.
     */
    @Synchronized
    fun getMoodSprite(mood: String, mouthState: Int): Bitmap? {
        val stateClamped = mouthState.coerceIn(1, 3)
        val normalizedMood = mood.uppercase()

        val candidateNames = when (normalizedMood) {
            "NEUTRAL"                    -> listOf("kurisu_normal$stateClamped", "mood_neutral")
            "ANNOYED", "ANGRY", "TIRED"  -> listOf("kurisu_annoyed$stateClamped", "mood_annoyed")
            "BLUSH"                      -> listOf("kurisu_blush$stateClamped", "mood_blush")
            "SMUG", "WINK", "HAPPY"      -> listOf("kurisu_happy$stateClamped", "mood_smug")
            "THINKING", "SERIOUS", "SAD", "DEADPAN" -> listOf("kurisu_sided_thinking$stateClamped", "mood_thinking")
            "SURPRISED", "CURIOUS"       -> listOf("kurisu_sided_surprised$stateClamped", "mood_surprised")
            else                         -> listOf("kurisu_normal$stateClamped", "mood_neutral")
        }

        for (name in candidateNames) {
            getSprite(name)?.let { return it }
        }
        return null
    }

    @Synchronized
    fun getSprite(name: String): Bitmap? {
        bitmapCache[name]?.let { return it }

        val file = File(spritesDir, "$name.png")
        if (file.exists()) {
            return try {
                BitmapFactory.decodeFile(file.absolutePath)?.also {
                    bitmapCache[name] = it
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode sprite $name: ${e.message}")
                null
            }
        }
        return null
    }

    // ── Sounds & Farewell Clips ───────────────────────────────────────────────

    fun getSoundFile(name: String): File? {
        val file = File(soundsDir, "$name.ogg")
        return if (file.exists()) file else null
    }

    /**
     * Returns a random pre-synthesized farewell voice clip file for incoming calls.
     */
    fun getRandomFarewellClip(): File? {
        val candidates = listOf(
            "goodbye_real_call_1",
            "goodbye_real_call_2",
            "goodbye_real_call_3",
            "goodbye_real_call_4"
        ).mapNotNull { getSoundFile(it) }

        return if (candidates.isNotEmpty()) {
            candidates[Random.nextInt(candidates.size)]
        } else {
            getSoundFile("tone") ?: getSoundFile("boot_sound")
        }
    }

    fun getRandomFarewellText(): String {
        val index = Random.nextInt(AssetImporter.FAREWELL_CLIPS_TEXT.size)
        return AssetImporter.FAREWELL_CLIPS_TEXT[index]
    }

    /**
     * Plays a sound file immediately (< 50ms latency).
     */
    fun playSoundFast(file: File, onComplete: () -> Unit = {}) {
        try {
            val player = MediaPlayer()
            player.setDataSource(file.absolutePath)
            player.prepare()
            player.setOnCompletionListener {
                it.release()
                onComplete()
            }
            player.start()
        } catch (e: Exception) {
            Log.e(TAG, "Fast sound playback error: ${e.message}")
            onComplete()
        }
    }

    // ── Cache Management ──────────────────────────────────────────────────────

    @Synchronized
    fun clearCache() {
        bitmapCache.values.forEach {
            if (!it.isRecycled) it.recycle()
        }
        bitmapCache.clear()
        Log.d(TAG, "AssetRepository bitmap cache purged")
    }

    fun verifyAndSignalLoaded() {
        val hasSprites = spritesDir.exists() && (spritesDir.list()?.isNotEmpty() == true)
        val hasSounds = soundsDir.exists() && (soundsDir.list()?.isNotEmpty() == true)
        _assetsLoaded.value = hasSprites || hasSounds
        Log.i(TAG, "Asset verification status: loaded=${_assetsLoaded.value} (sprites=$hasSprites, sounds=$hasSounds)")
    }
}
