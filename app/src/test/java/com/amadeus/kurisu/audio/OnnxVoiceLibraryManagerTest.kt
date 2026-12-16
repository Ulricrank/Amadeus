package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.OnnxVoiceLibraryManager
import com.amadeus.kurisu.core.audio.OnnxVoiceStatus
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OnnxVoiceLibraryManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun testPiperJsonConversionAndCompleteZipImport() {
        val piperJson = """
            {
              "audio": {"sample_rate": 22050},
              "phoneme_id_map": {
                "_": [0],
                "^": [1],
                "$": [2],
                " ": [3],
                "a": [14],
                "e": [18]
              }
            }
        """.trimIndent()

        val fakeOnnxBytes = ByteArray(4096) { 0x42 }
        val zipBytes = buildZipBytes(
            mapOf(
                "it_IT-paola-medium.onnx" to fakeOnnxBytes,
                "it_IT-paola-medium.onnx.json" to piperJson.toByteArray(),
                "espeak-ng-data/phontab" to byteArrayOf(1, 2, 3),
                "espeak-ng-data/phondata" to byteArrayOf(4, 5, 6)
            )
        )

        val manager = OnnxVoiceLibraryManager.createForTest(tempFolder.newFolder("voices"))
        val res = manager.importZipBundle(ByteArrayInputStream(zipBytes), "Paola Custom.zip")

        assertTrue(res.isSuccess)
        val entry = res.getOrThrow()
        assertEquals(OnnxVoiceStatus.READY, entry.status)
        assertEquals("Pronta", entry.statusLabel())
        assertTrue(entry.isReady)
        assertNotNull(entry.modelPath)
        assertNotNull(entry.tokensPath)
        assertNotNull(entry.espeakDataPath)

        val tokensText = java.io.File(entry.tokensPath!!).readText()
        assertTrue(tokensText.contains("_ 0"))
        assertTrue(tokensText.contains("a 14"))
        assertTrue(tokensText.contains("e 18"))
    }

    @Test
    fun testSeparateImportsStatusProgressionRenameDeleteAndZipSlipGuard() {
        val manager = OnnxVoiceLibraryManager.createForTest(tempFolder.newFolder("voices_sep"))

        // 1. Import .onnx alone -> MISSING_TOKENS
        val onnxOnly = manager.importOnnxModel(
            ByteArrayInputStream(ByteArray(2048) { 0x11 }),
            "kurisu_ita.onnx"
        ).getOrThrow()
        assertEquals(OnnxVoiceStatus.MISSING_TOKENS, onnxOnly.status)
        assertEquals("Manca tokens.txt", onnxOnly.statusLabel())

        // 2. Import Piper .onnx.json -> converts to tokens.txt -> MISSING_ESPEAK_DATA
        val jsonContent = """{"phoneme_id_map": {"_": [0], "k": [20]}}"""
        val afterJson = manager.importTokensOrPiperJson(
            ByteArrayInputStream(jsonContent.toByteArray()),
            "kurisu_ita.onnx.json",
            onnxOnly.id
        ).getOrThrow()
        assertEquals(OnnxVoiceStatus.MISSING_ESPEAK_DATA, afterJson.status)
        assertEquals("Manca espeak-ng-data", afterJson.statusLabel())

        // 3. Import shared espeak-ng-data.zip -> becomes READY
        val espeakZip = buildZipBytes(
            mapOf(
                "espeak-ng-data/phontab" to byteArrayOf(1),
                "espeak-ng-data/phondata" to byteArrayOf(2)
            )
        )
        assertTrue(manager.importSharedEspeakDataZip(ByteArrayInputStream(espeakZip)).isSuccess)
        assertTrue(manager.hasSharedEspeakData())

        val readyEntry = manager.getVoice(onnxOnly.id)!!
        assertEquals(OnnxVoiceStatus.READY, readyEntry.status)

        // 4. Rename and delete
        assertTrue(manager.renameVoice(onnxOnly.id, "Kurisu Neural v2"))
        assertEquals("Kurisu Neural v2", manager.getVoice(onnxOnly.id)!!.name)
        assertTrue(manager.deleteVoice(onnxOnly.id))
        assertNull(manager.getVoice(onnxOnly.id))

        // 5. Zip Slip security check
        val maliciousZip = buildZipBytes(
            mapOf("../../outside_escape.txt" to "evil".toByteArray())
        )
        val zipSlipAttempt = manager.importZipBundle(ByteArrayInputStream(maliciousZip), "bad.zip")
        assertTrue(zipSlipAttempt.isFailure)
    }
}
