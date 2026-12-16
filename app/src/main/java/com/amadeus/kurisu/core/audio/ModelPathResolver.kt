package com.amadeus.kurisu.core.audio

import android.content.Context
import android.os.Environment
import com.amadeus.kurisu.assets.AssetImporter
import java.io.File

/**
 * Resolves exact local model paths across:
 * 1. App-scoped external directory (Android/data/com.amadeus.kurisu/files/models/...)
 * 2. Imported external assets (Android/data/com.amadeus.kurisu/files/_amadeus_assets/models/...)
 * 3. Internal app models directory (files/amadeus/models/...)
 * 4. Shared storage legacy fallback (AmadeusKurisu/_amadeus_assets/models/...)
 */
object ModelPathResolver {

    const val GEMMA_MODEL_FILE = "gemma-3-4b-it-Q4_K_M.gguf"
    const val MMPROJ_MODEL_FILE = "mmproj-model-f16.gguf"
    const val WHISPER_MODEL_FILE = "ggml-small-q5_1.bin"
    const val SILERO_VAD_FILE = "silero_vad.onnx"
    const val SPEAKER_MODEL_FILE = "wespeaker_en_voxceleb_resnet34_LM.onnx"

    const val PIPER_DEFAULT_SUBDIR = "tts/vits-piper-it_IT-paola-medium"
    const val PIPER_DEFAULT_ONNX = "it_IT-paola-medium.onnx"
    const val PIPER_CUSTOM_KURISU_SUBDIR = "tts/kurisu_custom"
    const val PIPER_USER_CLONED_SUBDIR = "tts/user_cloned"
    const val KWS_MODEL_SUBDIR = "kws/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"

    data class PiperVoiceFiles(
        val modelOnnx: File,
        val tokensTxt: File,
        val espeakDataDir: File,
        val profileName: String
    ) {
        fun isValid(): Boolean =
            modelOnnx.exists() && tokensTxt.exists() && espeakDataDir.exists() && espeakDataDir.isDirectory
    }

    data class KwsModelFiles(
        val encoderOnnx: File,
        val decoderOnnx: File,
        val joinerOnnx: File,
        val tokensTxt: File,
        val keywordsTxt: File
    ) {
        fun isValid(): Boolean =
            encoderOnnx.exists() && decoderOnnx.exists() && joinerOnnx.exists() && tokensTxt.exists()
    }

    /**
     * Ordered candidate root directories for models.
     */
    fun getModelRootCandidates(context: Context): List<File> {
        val candidates = mutableListOf<File>()
        // 1. Primary user drop folder: Android/data/<pkg>/files/models
        context.getExternalFilesDir(null)?.let { extRoot ->
            candidates.add(File(extRoot, "models"))
            candidates.add(File(extRoot, "_amadeus_assets/models"))
        }
        // 2. Internal app models folder
        candidates.add(AssetImporter.getModelsDir(context))
        // 3. Shared legacy folder
        runCatching {
            File(Environment.getExternalStorageDirectory(), "AmadeusKurisu/_amadeus_assets/models")
        }.getOrNull()?.let { candidates.add(it) }

        return candidates.distinct()
    }

    fun resolveModelFile(context: Context, relativePath: String): File {
        val roots = getModelRootCandidates(context)
        for (root in roots) {
            val candidate = File(root, relativePath)
            if (candidate.exists()) return candidate
        }
        // Also check flat file name if nested subpath wasn't found
        val flatName = File(relativePath).name
        if (flatName != relativePath) {
            for (root in roots) {
                val candidate = File(root, flatName)
                if (candidate.exists()) return candidate
            }
        }
        // Default target location under primary external filesDir
        val primaryRoot = context.getExternalFilesDir(null)?.let { File(it, "models") }
            ?: AssetImporter.getModelsDir(context)
        return File(primaryRoot, relativePath)
    }

    fun resolveLlmModel(context: Context): File = resolveModelFile(context, GEMMA_MODEL_FILE)

    fun resolveMmprojModel(context: Context): File = resolveModelFile(context, MMPROJ_MODEL_FILE)

    fun resolveWhisperModel(context: Context): File = resolveModelFile(context, WHISPER_MODEL_FILE)

    fun resolveSileroVadModel(context: Context): File = resolveModelFile(context, SILERO_VAD_FILE)

    fun resolveSpeakerModel(context: Context): File {
        val nested = resolveModelFile(context, "speaker/$SPEAKER_MODEL_FILE")
        if (nested.exists()) return nested
        return resolveModelFile(context, SPEAKER_MODEL_FILE)
    }

    /**
     * Resolves Piper TTS files (`*.onnx`, `tokens.txt`, `espeak-ng-data/`) without `.onnx.json`.
     */
    fun resolvePiperVoice(
        context: Context,
        profile: TtsVoiceProfile,
        customDirPath: String? = null
    ): PiperVoiceFiles {
        if (profile == TtsVoiceProfile.CUSTOM_PATH && !customDirPath.isNullOrBlank()) {
            val customDir = File(customDirPath)
            resolvePiperInsideDir(customDir, "custom_path")?.let { return it }
        }

        val subdirs = when (profile) {
            TtsVoiceProfile.PAOLA_DEFAULT -> listOf(PIPER_DEFAULT_SUBDIR, "")
            TtsVoiceProfile.KURISU_CUSTOM -> listOf(PIPER_CUSTOM_KURISU_SUBDIR)
            TtsVoiceProfile.USER_CLONED   -> listOf(PIPER_USER_CLONED_SUBDIR)
            TtsVoiceProfile.CUSTOM_PATH   -> listOf(PIPER_CUSTOM_KURISU_SUBDIR, PIPER_DEFAULT_SUBDIR, "")
        }

        for (root in getModelRootCandidates(context)) {
            for (sub in subdirs) {
                val dir = if (sub.isEmpty()) root else File(root, sub)
                resolvePiperInsideDir(dir, profile.name)?.let {
                    if (it.isValid()) return it
                }
            }
        }

        // Fallback expected default locations
        val defaultRoot = context.getExternalFilesDir(null)?.let { File(it, "models/$PIPER_DEFAULT_SUBDIR") }
            ?: File(AssetImporter.getModelsDir(context), PIPER_DEFAULT_SUBDIR)
        return PiperVoiceFiles(
            modelOnnx = File(defaultRoot, PIPER_DEFAULT_ONNX),
            tokensTxt = File(defaultRoot, "tokens.txt"),
            espeakDataDir = File(defaultRoot, "espeak-ng-data"),
            profileName = profile.name
        )
    }

    private fun resolvePiperInsideDir(dir: File, profileName: String): PiperVoiceFiles? {
        if (!dir.exists() || !dir.isDirectory) return null
        val preferredOnnx = File(dir, PIPER_DEFAULT_ONNX)
        val onnxFile = if (preferredOnnx.exists()) {
            preferredOnnx
        } else {
            dir.listFiles()?.firstOrNull { file ->
                file.isFile &&
                    file.name.endsWith(".onnx", ignoreCase = true) &&
                    !file.name.contains("vad", ignoreCase = true) &&
                    !file.name.contains("wespeaker", ignoreCase = true) &&
                    !file.name.contains("encoder", ignoreCase = true) &&
                    !file.name.contains("decoder", ignoreCase = true) &&
                    !file.name.contains("joiner", ignoreCase = true)
            } ?: File(dir, PIPER_DEFAULT_ONNX)
        }
        return PiperVoiceFiles(
            modelOnnx = onnxFile,
            tokensTxt = File(dir, "tokens.txt"),
            espeakDataDir = File(dir, "espeak-ng-data"),
            profileName = profileName
        )
    }

    /**
     * Resolves Sherpa-ONNX KWS zipformer files (`sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`).
     */
    fun resolveKwsModel(context: Context): KwsModelFiles? {
        val candidateDirs = getModelRootCandidates(context).flatMap { root ->
            listOf(
                File(root, KWS_MODEL_SUBDIR),
                File(root, "kws"),
                root
            )
        }

        for (dir in candidateDirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            val encoder = files.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
            val decoder = files.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
            val joiner = files.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
            val tokens = File(dir, "tokens.txt")

            if (encoder != null && decoder != null && joiner != null && tokens.exists()) {
                val keywordsFile = File(dir, "keywords.txt").apply {
                    if (!exists()) {
                        // Auto-bootstrap keyword spotter entry for "Kurisu" (Gigaspeech BPE pieces)
                        runCatching {
                            writeText("▁KU RI SU @Kurisu\n▁CH RI S TI NA @Kurisu\n")
                        }
                    }
                }
                return KwsModelFiles(
                    encoderOnnx = encoder,
                    decoderOnnx = decoder,
                    joinerOnnx = joiner,
                    tokensTxt = tokens,
                    keywordsTxt = keywordsFile
                )
            }
        }
        return null
    }
}
