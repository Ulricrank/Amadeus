package com.amadeus.kurisu.assets

import org.junit.Assert.*
import org.junit.Test

/**
 * Validates AssetImporter configuration, expected sprite and sound manifests,
 * and pre-synthesized farewell voice clips for incoming real calls.
 */
class AssetImporterTest {

    @Test
    fun testExpectedSpriteNamesIntegrity() {
        val names = AssetImporter.SPRITE_NAMES
        assertTrue(names.contains("mood_neutral"))
        assertTrue(names.contains("mood_annoyed"))
        assertTrue(names.contains("mood_blush"))
        assertTrue(names.contains("mood_smug"))
        assertTrue(names.contains("mood_thinking"))
        assertTrue(names.contains("mood_surprised"))
        assertTrue(names.contains("mouth_closed"))
        assertTrue(names.contains("mouth_half"))
        assertTrue(names.contains("mouth_open"))
        assertTrue(names.contains("amadeus_logo"))
        assertTrue(names.contains("kurisu_normal1"))
        assertTrue(names.contains("kurisu_normal2"))
        assertTrue(names.contains("kurisu_normal3"))
    }

    @Test
    fun testFarewellClipsIntegrity() {
        val clips = AssetImporter.FAREWELL_CLIPS_TEXT
        assertEquals(4, clips.size)
        clips.forEach { clip ->
            assertTrue("Farewell clip cannot be empty", clip.isNotBlank())
            assertTrue(
                "Farewell clip must mention phone call or interruption",
                clip.contains("chiamando", ignoreCase = true) ||
                        clip.contains("chiamata", ignoreCase = true) ||
                        clip.contains("telefono", ignoreCase = true) ||
                        clip.contains("cercano", ignoreCase = true)
            )
        }
    }

    @Test
    fun testSoundNamesManifest() {
        val sounds = AssetImporter.SOUND_NAMES
        assertTrue(sounds.contains("boot_sound"))
        assertTrue(sounds.contains("ready_sound"))
        assertTrue(sounds.contains("notification_sound"))
        assertTrue(sounds.contains("goodbye_real_call_1"))
        assertTrue(sounds.contains("goodbye_real_call_2"))
        assertTrue(sounds.contains("goodbye_real_call_3"))
        assertTrue(sounds.contains("goodbye_real_call_4"))
    }
}
