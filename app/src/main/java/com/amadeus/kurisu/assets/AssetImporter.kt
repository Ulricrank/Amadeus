package com.amadeus.kurisu.assets

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object AssetImporter {

    private const val TAG = "AssetImporter"

    // ── External source paths ─────────────────────────────────────────────────
    // Priority 1: Scoped external app directory (Android/data/com.amadeus.kurisu/files/_amadeus_assets)
    // Priority 2: Shared storage root (AmadeusKurisu/_amadeus_assets)
    const val EXTERNAL_SHARED_PATH = "AmadeusKurisu/_amadeus_assets"
    const val APP_EXTERNAL_PATH = "_amadeus_assets"

    val FAREWELL_CLIPS_TEXT = listOf(
        "Oh, ti stanno chiamando. Ti lascio rispondere, parliamo dopo.",
        "Ehi, squilla il telefono. Vai pure, ci sentiamo dopo.",
        "Chiamata in arrivo! Vai pure a rispondere, ti aspetto qui.",
        "Aspetta, ti cercano al telefono. Vai pure, ci sentiamo più tardi."
    )

    val SPRITE_NAMES = listOf(
        "mood_neutral",
        "mood_annoyed",
        "mood_blush",
        "mood_smug",
        "mood_thinking",
        "mood_surprised",
        "mouth_closed",
        "mouth_half",
        "mouth_open",
        "amadeus_logo",
        "kurisu_normal1",
        "kurisu_normal2",
        "kurisu_normal3",
        "kurisu_annoyed1",
        "kurisu_annoyed2",
        "kurisu_annoyed3",
        "kurisu_blush1",
        "kurisu_blush2",
        "kurisu_blush3",
        "kurisu_happy1",
        "kurisu_happy2",
        "kurisu_happy3",
        "kurisu_sided_thinking1",
        "kurisu_sided_thinking2",
        "kurisu_sided_thinking3",
        "kurisu_sided_surprised1",
        "kurisu_sided_surprised2",
        "kurisu_sided_surprised3"
    )

    val SOUND_NAMES = listOf(
        "boot_sound",
        "ready_sound",
        "notification_sound",
        "goodbye_real_call_1",
        "goodbye_real_call_2",
        "goodbye_real_call_3",
        "goodbye_real_call_4"
    )

    fun getSpritesDir(context: Context): File =
        File(context.filesDir, "amadeus/sprites").also { it.mkdirs() }

    fun getSoundsDir(context: Context): File =
        File(context.filesDir, "amadeus/sounds").also { it.mkdirs() }

    fun getFarewellClipsDir(context: Context): File =
        File(context.filesDir, "amadeus/sounds/farewell").also { it.mkdirs() }

    fun getModelsDir(context: Context): File =
        File(context.filesDir, "amadeus/models").also { it.mkdirs() }

    fun getBlacklistDir(context: Context): File =
        File(context.filesDir, "amadeus/blacklist").also { it.mkdirs() }

    /**
     * Resolves the source base directory where the user placed `_amadeus_assets`.
     */
    fun findSourceBaseDirectory(context: Context): File? {
        // 1. App scoped external storage (recommended on Android 11+)
        val appExt = context.getExternalFilesDir(null)?.let { File(it, APP_EXTERNAL_PATH) }
        if (appExt != null && appExt.exists() && appExt.isDirectory) {
            return appExt
        }

        // 2. Shared storage legacy/root directory
        val sharedExt = File(Environment.getExternalStorageDirectory(), EXTERNAL_SHARED_PATH)
        if (sharedExt.exists() && sharedExt.isDirectory) {
            return sharedExt
        }

        // 3. Fallback: app private amadeus directory if pre-populated
        val internalAmadeus = File(context.filesDir, "amadeus")
        if (internalAmadeus.exists() && internalAmadeus.isDirectory) {
            return internalAmadeus
        }

        return null
    }

    /**
     * Imports all sprites, sounds and models from the detected source folder.
     */
    fun importAll(context: Context): AssetImportResult {
        val imported = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val sourceBase = findSourceBaseDirectory(context)
        if (sourceBase == null) {
            Log.w(TAG, "No _amadeus_assets source directory found.")
            SPRITE_NAMES.forEach { missing.add("sprite/$it.png") }
            SOUND_NAMES.forEach { missing.add("sound/$it.ogg") }
            return AssetImportResult(imported, missing, errors)
        }

        Log.i(TAG, "Importing assets from source directory: ${sourceBase.absolutePath}")

        // ── Sprites ───────────────────────────────────────────────────────────
        val spriteSrc = File(sourceBase, "sprites")
        val spriteDst = getSpritesDir(context)
        for (name in SPRITE_NAMES) {
            val srcFile = File(spriteSrc, "$name.png")
            val dstFile = File(spriteDst, "$name.png")
            if (srcFile.exists()) {
                try {
                    srcFile.copyTo(dstFile, overwrite = true)
                    imported.add("sprite/$name.png")
                } catch (e: Exception) {
                    errors.add("sprite/$name.png: ${e.message}")
                }
            } else if (!dstFile.exists()) {
                missing.add("sprite/$name.png")
            }
        }

        // ── Sounds ────────────────────────────────────────────────────────────
        val soundSrc = File(sourceBase, "sounds")
        val soundDst = getSoundsDir(context)
        for (name in SOUND_NAMES) {
            val srcFile = File(soundSrc, "$name.ogg")
            val dstFile = File(soundDst, "$name.ogg")
            if (srcFile.exists()) {
                try {
                    srcFile.copyTo(dstFile, overwrite = true)
                    imported.add("sound/$name.ogg")
                } catch (e: Exception) {
                    errors.add("sound/$name.ogg: ${e.message}")
                }
            } else if (!dstFile.exists()) {
                missing.add("sound/$name.ogg")
            }
        }

        Log.i(TAG, "Import complete: ${imported.size} imported, ${missing.size} missing, ${errors.size} errors")
        return AssetImportResult(imported, missing, errors)
    }

    data class AssetImportResult(
        val imported: List<String>,
        val missing: List<String>,
        val errors: List<String>
    )
}
