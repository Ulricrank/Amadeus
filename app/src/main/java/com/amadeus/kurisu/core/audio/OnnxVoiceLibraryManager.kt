package com.amadeus.kurisu.core.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

enum class OnnxVoiceStatus {
    READY,
    MISSING_ONNX,
    MISSING_TOKENS,
    MISSING_ESPEAK_DATA
}

data class OnnxVoiceEntry(
    val id: String,
    val name: String,
    val directoryPath: String,
    val modelPath: String?,
    val tokensPath: String?,
    val espeakDataPath: String?,
    val status: OnnxVoiceStatus,
    val sizeBytes: Long,
    val createdAt: Long
) {
    val isReady: Boolean get() = status == OnnxVoiceStatus.READY

    fun statusLabel(): String = when (status) {
        OnnxVoiceStatus.READY -> "Pronta"
        OnnxVoiceStatus.MISSING_ONNX -> "Manca file .onnx"
        OnnxVoiceStatus.MISSING_TOKENS -> "Manca tokens.txt"
        OnnxVoiceStatus.MISSING_ESPEAK_DATA -> "Manca espeak-ng-data"
    }
}

/**
 * Manages imported local Piper/VITS ONNX voice models inside private app storage
 * (`filesDir/voices/`), without requiring broad storage permissions (SAF OpenDocument).
 */
@Singleton
class OnnxVoiceLibraryManager internal constructor(
    private val voicesRootDir: File
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "voices"))

    private val sharedEspeakDir: File get() = File(voicesRootDir, SHARED_ESPEAK_DIR_NAME)

    private val _voices = MutableStateFlow<List<OnnxVoiceEntry>>(emptyList())
    val voices: StateFlow<List<OnnxVoiceEntry>> = _voices.asStateFlow()

    private val _hasSharedEspeak = MutableStateFlow(false)
    val hasSharedEspeak: StateFlow<Boolean> = _hasSharedEspeak.asStateFlow()

    init {
        voicesRootDir.mkdirs()
        refresh()
    }

    fun refresh(): List<OnnxVoiceEntry> {
        voicesRootDir.mkdirs()
        val sharedReady = isValidEspeakDir(sharedEspeakDir)
        _hasSharedEspeak.value = sharedReady

        val entries = voicesRootDir.listFiles()
            ?.filter { it.isDirectory && it.name != SHARED_ESPEAK_DIR_NAME && !it.name.startsWith(".") }
            ?.mapNotNull { dir -> inspectVoiceDirectory(dir, sharedReady) }
            ?.sortedByDescending { it.createdAt }
            ?: emptyList()

        _voices.value = entries
        return entries
    }

    fun listVoices(): List<OnnxVoiceEntry> = refresh()

    fun getVoice(voiceId: String): OnnxVoiceEntry? =
        refresh().firstOrNull { it.id == voiceId }

    fun hasSharedEspeakData(): Boolean = isValidEspeakDir(sharedEspeakDir)

    fun sharedEspeakDataPath(): String? =
        sharedEspeakDir.takeIf { isValidEspeakDir(it) }?.absolutePath

    fun importZipBundle(
        inputStream: InputStream,
        suggestedName: String? = null
    ): Result<OnnxVoiceEntry> = runCatching {
        voicesRootDir.mkdirs()
        val voiceId = generateVoiceId()
        val voiceDir = File(voicesRootDir, voiceId).apply { mkdirs() }
        val stagingDir = File(voiceDir, "_extract").apply { mkdirs() }

        try {
            unzipSafe(inputStream, stagingDir)
            val allFiles = stagingDir.walkTopDown().filter { it.isFile }.toList()
            if (allFiles.isEmpty()) {
                throw IllegalArgumentException("Archivio .zip vuoto o non leggibile.")
            }

            // Locate primary .onnx model
            val onnxFiles = allFiles.filter { it.extension.equals("onnx", ignoreCase = true) }
            val chosenOnnx = onnxFiles.maxByOrNull { it.length() }
            if (chosenOnnx != null) {
                chosenOnnx.copyTo(File(voiceDir, sanitizeFileName(chosenOnnx.name, "model.onnx")), overwrite = true)
            }

            // Locate tokens.txt or convert Piper .onnx.json -> tokens.txt
            val tokensFile = allFiles.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) }
            if (tokensFile != null) {
                tokensFile.copyTo(File(voiceDir, "tokens.txt"), overwrite = true)
            } else {
                val piperJson = allFiles.firstOrNull {
                    it.name.endsWith(".onnx.json", ignoreCase = true) ||
                        (it.extension.equals("json", ignoreCase = true) &&
                            it.readText(Charsets.UTF_8).contains("\"phoneme_id_map\""))
                }
                if (piperJson != null) {
                    val converted = convertPiperJsonToTokensTxt(piperJson.readText(Charsets.UTF_8))
                        .getOrThrow()
                    File(voiceDir, "tokens.txt").writeText(converted, Charsets.UTF_8)
                }
            }

            // Locate espeak-ng-data directory inside the zip if present
            val espeakSourceDir = allFiles
                .firstOrNull { file ->
                    file.relativeTo(stagingDir).path.replace('\\', '/')
                        .split('/')
                        .any { it.equals(SHARED_ESPEAK_DIR_NAME, ignoreCase = true) }
                }
                ?.let { sampleFile ->
                    var cur: File? = sampleFile.parentFile
                    while (cur != null && !cur.name.equals(SHARED_ESPEAK_DIR_NAME, ignoreCase = true)) {
                        cur = cur.parentFile
                    }
                    cur
                }

            if (espeakSourceDir != null && isValidEspeakDir(espeakSourceDir)) {
                val destEspeak = File(voiceDir, SHARED_ESPEAK_DIR_NAME)
                espeakSourceDir.copyRecursively(destEspeak, overwrite = true)
            }

            val baseName = cleanDisplayName(
                suggestedName?.removeSuffix(".zip")
                    ?: chosenOnnx?.nameWithoutExtension
                    ?: "Voce ONNX"
            )
            writeMeta(voiceDir, VoiceMeta(id = voiceId, name = baseName, createdAt = System.currentTimeMillis()))
            refresh()
            inspectVoiceDirectory(voiceDir, hasSharedEspeakData())
                ?: throw IllegalStateException("Impossibile leggere la voce importata.")
        } catch (t: Throwable) {
            voiceDir.deleteRecursively()
            throw t
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    fun importOnnxModel(
        inputStream: InputStream,
        fileName: String,
        targetVoiceId: String? = null
    ): Result<OnnxVoiceEntry> = runCatching {
        voicesRootDir.mkdirs()
        val safeName = sanitizeFileName(fileName, "model.onnx")
        if (!safeName.endsWith(".onnx", ignoreCase = true)) {
            throw IllegalArgumentException("Il file selezionato non ha estensione .onnx.")
        }

        val existingDir = targetVoiceId?.let { File(voicesRootDir, it) }?.takeIf { it.isDirectory }
        val voiceId = existingDir?.name ?: generateVoiceId()
        val voiceDir = existingDir ?: File(voicesRootDir, voiceId).apply { mkdirs() }

        // Remove previous .onnx file in this voice folder when replacing
        voiceDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
            ?.forEach { it.delete() }

        val targetFile = File(voiceDir, safeName)
        copyStreamToFile(inputStream, targetFile)
        if (targetFile.length() < MIN_ONNX_BYTES) {
            if (existingDir == null) voiceDir.deleteRecursively() else targetFile.delete()
            throw IllegalArgumentException("Il file .onnx è troppo piccolo o vuoto.")
        }

        val currentMeta = readMeta(voiceDir)
        val displayName = currentMeta?.name ?: cleanDisplayName(safeName.removeSuffix(".onnx"))
        writeMeta(
            voiceDir,
            VoiceMeta(
                id = voiceId,
                name = displayName,
                createdAt = currentMeta?.createdAt ?: System.currentTimeMillis()
            )
        )
        refresh()
        inspectVoiceDirectory(voiceDir, hasSharedEspeakData())
            ?: throw IllegalStateException("Impossibile leggere la voce aggiornata.")
    }

    fun importTokensOrPiperJson(
        inputStream: InputStream,
        fileName: String,
        targetVoiceId: String
    ): Result<OnnxVoiceEntry> = runCatching {
        val voiceDir = File(voicesRootDir, targetVoiceId)
        if (!voiceDir.isDirectory) {
            throw IllegalArgumentException("Voce di destinazione non trovata.")
        }

        val rawText = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val trimmed = rawText.trimStart()
        val isJson = fileName.endsWith(".json", ignoreCase = true) || trimmed.startsWith("{")

        val tokensContent = if (isJson) {
            convertPiperJsonToTokensTxt(rawText).getOrThrow()
        } else {
            validateTokensTxt(rawText).getOrThrow()
            rawText
        }

        File(voiceDir, "tokens.txt").writeText(tokensContent, Charsets.UTF_8)
        refresh()
        inspectVoiceDirectory(voiceDir, hasSharedEspeakData())
            ?: throw IllegalStateException("Impossibile aggiornare la voce.")
    }

    fun importSharedEspeakDataZip(inputStream: InputStream): Result<File> = runCatching {
        voicesRootDir.mkdirs()
        val tempDir = File(voicesRootDir, ".tmp_espeak_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            unzipSafe(inputStream, tempDir)
            val allFiles = tempDir.walkTopDown().filter { it.isFile }.toList()
            if (allFiles.isEmpty()) {
                throw IllegalArgumentException("L'archivio espeak-ng-data.zip è vuoto.")
            }

            // Detect whether archive already wraps files in an espeak-ng-data/ root folder
            val nestedEspeakDir = tempDir.walkTopDown()
                .firstOrNull { it.isDirectory && it.name.equals(SHARED_ESPEAK_DIR_NAME, ignoreCase = true) && isValidEspeakDir(it) }
            val sourceDir = nestedEspeakDir ?: tempDir
            if (!isValidEspeakDir(sourceDir)) {
                throw IllegalArgumentException(
                    "Archivio espeak-ng-data non valido (mancano phontab/phondata o cartelle lingue)."
                )
            }

            sharedEspeakDir.deleteRecursively()
            sourceDir.copyRecursively(sharedEspeakDir, overwrite = true)
            refresh()
            sharedEspeakDir
        } finally {
            tempDir.deleteRecursively()
        }
    }

    fun renameVoice(voiceId: String, newName: String): Boolean {
        val clean = cleanDisplayName(newName)
        if (clean.isBlank()) return false
        val voiceDir = File(voicesRootDir, voiceId)
        if (!voiceDir.isDirectory) return false
        val current = readMeta(voiceDir)
        writeMeta(
            voiceDir,
            VoiceMeta(
                id = voiceId,
                name = clean,
                createdAt = current?.createdAt ?: System.currentTimeMillis()
            )
        )
        refresh()
        return true
    }

    fun deleteVoice(voiceId: String): Boolean {
        val voiceDir = File(voicesRootDir, voiceId)
        val deleted = if (voiceDir.exists()) voiceDir.deleteRecursively() else false
        refresh()
        return deleted
    }

    fun resolveDisplayName(context: Context, uri: Uri, fallback: String): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun inspectVoiceDirectory(dir: File, sharedEspeakReady: Boolean): OnnxVoiceEntry? {
        val meta = readMeta(dir)
        val onnxFile = dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
            ?.maxByOrNull { it.length() }
        val tokensFile = File(dir, "tokens.txt").takeIf { it.isFile && it.length() > 0L }
        val localEspeak = File(dir, SHARED_ESPEAK_DIR_NAME).takeIf { isValidEspeakDir(it) }
        val effectiveEspeak = localEspeak ?: sharedEspeakDir.takeIf { sharedEspeakReady }

        if (meta == null && onnxFile == null && tokensFile == null) {
            return null
        }

        val status = when {
            onnxFile == null -> OnnxVoiceStatus.MISSING_ONNX
            tokensFile == null -> OnnxVoiceStatus.MISSING_TOKENS
            effectiveEspeak == null -> OnnxVoiceStatus.MISSING_ESPEAK_DATA
            else -> OnnxVoiceStatus.READY
        }

        val sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return OnnxVoiceEntry(
            id = dir.name,
            name = meta?.name ?: cleanDisplayName(onnxFile?.nameWithoutExtension ?: dir.name),
            directoryPath = dir.absolutePath,
            modelPath = onnxFile?.absolutePath,
            tokensPath = tokensFile?.absolutePath,
            espeakDataPath = effectiveEspeak?.absolutePath,
            status = status,
            sizeBytes = sizeBytes,
            createdAt = meta?.createdAt ?: dir.lastModified()
        )
    }

    private fun unzipSafe(inputStream: InputStream, destRoot: File) {
        val canonicalDest = destRoot.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            val buffer = ByteArray(16 * 1024)
            while (entry != null) {
                val entryName = entry.name
                if (!entryName.startsWith("__MACOSX/") && !entryName.contains("/._")) {
                    val outFile = File(destRoot, entryName)
                    val canonicalOut = outFile.canonicalPath
                    val matchesDestRoot = canonicalOut == destRoot.canonicalPath
                    if (!matchesDestRoot && !canonicalOut.startsWith(canonicalDest)) {
                        throw SecurityException("Percorso zip non sicuro: $entryName")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun copyStreamToFile(inputStream: InputStream, dest: File) {
        dest.parentFile?.mkdirs()
        FileOutputStream(dest).use { out ->
            inputStream.copyTo(out, bufferSize = 16 * 1024)
        }
    }

    private fun isValidEspeakDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val phontab = File(dir, "phontab")
        val phondata = File(dir, "phondata")
        val langDir = File(dir, "lang")
        val voicesDir = File(dir, "voices")
        return (phontab.isFile && phondata.isFile) ||
            (langDir.isDirectory && voicesDir.isDirectory && (langDir.listFiles()?.isNotEmpty() == true))
    }

    private fun readMeta(dir: File): VoiceMeta? {
        val metaFile = File(dir, META_FILE_NAME)
        if (!metaFile.isFile) return null
        return runCatching {
            val json = JSONObject(metaFile.readText(Charsets.UTF_8))
            VoiceMeta(
                id = json.optString("id", dir.name),
                name = json.optString("name", dir.name),
                createdAt = json.optLong("createdAt", dir.lastModified())
            )
        }.getOrNull()
    }

    private fun writeMeta(dir: File, meta: VoiceMeta) {
        val json = JSONObject().apply {
            put("id", meta.id)
            put("name", meta.name)
            put("createdAt", meta.createdAt)
        }
        File(dir, META_FILE_NAME).writeText(json.toString(2), Charsets.UTF_8)
    }

    private fun generateVoiceId(): String =
        "voice_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"

    private fun sanitizeFileName(raw: String, fallback: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._\-]"""), "_")
            .trim('_')
        return leaf.ifBlank { fallback }
    }

    private fun cleanDisplayName(raw: String): String {
        return raw.replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(64)
            .ifBlank { "Voce ONNX" }
    }

    private data class VoiceMeta(
        val id: String,
        val name: String,
        val createdAt: Long
    )

    companion object {
        private const val SHARED_ESPEAK_DIR_NAME = "espeak-ng-data"
        private const val META_FILE_NAME = "voice.meta.json"
        private const val MIN_ONNX_BYTES = 1024L

        fun createForTest(rootDir: File): OnnxVoiceLibraryManager = OnnxVoiceLibraryManager(rootDir)

        /**
         * Converts a Piper `.onnx.json` config (containing `phoneme_id_map`) into
         * Sherpa-ONNX `tokens.txt` (`<symbol> <id>` per line, ordered by id).
         */
        fun convertPiperJsonToTokensTxt(jsonContent: String): Result<String> = runCatching {
            val root = JSONObject(jsonContent)
            val phonemeMap = root.optJSONObject("phoneme_id_map")
                ?: throw IllegalArgumentException(
                    "File JSON non valido: manca il campo 'phoneme_id_map' del formato Piper."
                )

            val pairs = mutableListOf<Pair<String, Int>>()
            val keys = phonemeMap.keys()
            while (keys.hasNext()) {
                val symbol = keys.next()
                if (symbol.isEmpty() || symbol.contains('\n') || symbol.contains('\r')) continue
                val idsArray = phonemeMap.optJSONArray(symbol) ?: continue
                if (idsArray.length() == 0) continue
                val id = idsArray.optInt(0, -1)
                if (id >= 0) {
                    pairs.add(symbol to id)
                }
            }

            if (pairs.isEmpty()) {
                throw IllegalArgumentException("Nessun fonema valido trovato in 'phoneme_id_map'.")
            }

            pairs.sortedBy { it.second }
                .joinToString(separator = "\n", postfix = "\n") { (sym, id) -> "$sym $id" }
        }

        fun validateTokensTxt(content: String): Result<Unit> = runCatching {
            val nonEmptyLines = content.lineSequence().filter { it.isNotEmpty() }.toList()
            if (nonEmptyLines.isEmpty()) {
                throw IllegalArgumentException("Il file tokens.txt è vuoto.")
            }
            val validLineCount = nonEmptyLines.count { line ->
                val lastSpace = line.lastIndexOf(' ')
                if (lastSpace <= 0 || lastSpace == line.lastIndex) return@count false
                line.substring(lastSpace + 1).trim().toIntOrNull() != null
            }
            if (validLineCount == 0) {
                throw IllegalArgumentException(
                    "Formato tokens.txt non riconosciuto (atteso '<simbolo> <id>' per riga)."
                )
            }
        }
    }
}
