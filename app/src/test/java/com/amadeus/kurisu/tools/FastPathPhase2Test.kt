package com.amadeus.kurisu.tools

import android.app.NotificationManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.tools.LocalMacroFastPath
import com.amadeus.kurisu.core.tools.MediaAndDeviceController
import com.amadeus.kurisu.core.tools.NavigationLauncher
import com.amadeus.kurisu.core.tools.ToolCall
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastPathPhase2Test {

    @Test
    fun testNavigationLauncherBuildsTurnByTurnUriAndFallsBackCleanly() {
        val context = mockk<Context>(relaxed = true)
        val launcher = NavigationLauncher(context)

        val createdUris = mutableListOf<String>()
        val startedIntents = mutableListOf<Intent>()
        launcher.intentFactory = { _, uri ->
            mockk<Intent>(relaxed = true)
        }
        launcher.activityStarter = { intent ->
            startedIntents.add(intent)
        }

        mockkStatic(Uri::class)
        try {
            every { Uri.encode(any()) } answers { firstArg<String>().replace(" ", "%20") }
            every { Uri.parse(any()) } answers {
                createdUris.add(firstArg())
                mockk(relaxed = true)
            }

            // Walking mode
            val walkRes = launcher.startNavigation("Piazza Duomo Milano", rawMode = "a piedi")
            assertTrue(walkRes.success)
            assertEquals("google.navigation:q=Piazza%20Duomo%20Milano&mode=w", walkRes.uriLaunched)
            verify { startedIntents.last().setPackage(NavigationLauncher.GOOGLE_MAPS_PACKAGE) }

            // Bicycling mode with fallback from Google Maps -> geo -> web Maps
            var attempt = 0
            launcher.activityStarter = { _ ->
                attempt++
                if (attempt < 3) throw ActivityNotFoundException("missing app")
            }
            val bikeRes = launcher.startNavigation("Parco Sempione", rawMode = "in bici")
            assertTrue(bikeRes.success)
            assertEquals(3, attempt)
            assertTrue(createdUris.contains("google.navigation:q=Parco%20Sempione&mode=b"))
            assertTrue(createdUris.contains("geo:0,0?q=Parco%20Sempione"))
            assertTrue(createdUris.any { it.startsWith("https://www.google.com/maps/search/?api=1&query=Parco%20Sempione") })
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun testMediaAndDeviceControllerYouTubeDirectPlayAndMusicIntentAndDndPrompt() = runBlocking {
        val audioManager = mockk<AudioManager>(relaxed = true)
        val notificationManager = mockk<NotificationManager>(relaxed = true) {
            every { isNotificationPolicyAccessGranted } returns false
        }
        val context = mockk<Context>(relaxed = true) {
            every { getSystemService(Context.AUDIO_SERVICE) } returns audioManager
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns notificationManager
        }

        val controller = MediaAndDeviceController(context)
        val capturedActions = mutableListOf<Pair<String, Intent>>()
        val capturedUris = mutableListOf<String>()
        controller.intentFactory = { action, _ ->
            val i = mockk<Intent>(relaxed = true)
            capturedActions.add(action to i)
            i
        }
        controller.activityStarter = { _ -> }
        controller.httpGetHtml = { _ -> """<html>{"videoId":"dQw4w9WgXcQ"}</html>""" }

        mockkStatic(Uri::class)
        try {
            every { Uri.encode(any()) } answers { firstArg<String>().replace(" ", "%20") }
            every { Uri.parse(any()) } answers {
                capturedUris.add(firstArg())
                mockk(relaxed = true)
            }

            // 1. Standard YouTube in CLOUD_API extracts videoId and opens /watch?v=... directly
            val ytRes = controller.playYouTube("Hacking to the Gate", isMusic = false, mode = AiEngineMode.CLOUD_API)
            assertTrue(ytRes.success)
            assertTrue(capturedUris.contains("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

            // 2. YouTube Music uses MEDIA_PLAY_FROM_SEARCH for automatic playback
            val ytmRes = controller.playYouTube("Gate of Steiner", isMusic = true, mode = AiEngineMode.CLOUD_API)
            assertTrue(ytmRes.success)
            val ytmIntent = capturedActions.first { it.first == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH }.second
            verify { ytmIntent.setPackage(MediaAndDeviceController.YOUTUBE_MUSIC_PACKAGE) }
            verify { ytmIntent.putExtra(SearchManager.QUERY, "Gate of Steiner") }

            // 3. Universal Media Keys dispatch Play / Next
            val dispatchedKeyCodes = mutableListOf<Int>()
            controller.mediaKeyDispatcher = { am, code ->
                dispatchedKeyCodes.add(code)
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            val nextRes = controller.dispatchMediaAction("next")
            assertTrue(nextRes.success)
            assertEquals(listOf(KeyEvent.KEYCODE_MEDIA_NEXT), dispatchedKeyCodes)
            verify(exactly = 2) { audioManager.dispatchMediaKeyEvent(any()) }

            // 4. DND when policy access is denied opens Notification Policy Settings gracefully
            val dndRes = controller.setDoNotDisturb(enable = true, openSettingsIfDenied = true)
            assertFalse(dndRes.success)
            assertTrue(capturedActions.any { it.first == Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS })
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun testFastPathMatchesPhase2CommandsRespectsSandboxAndForbidsWifiBt() {
        // Navigation modes
        val navWalk = LocalMacroFastPath.tryMatch("portami in piazza Duomo a piedi")
        assertNotNull(navWalk)
        assertTrue(navWalk!!.toolCall is ToolCall.StartNavigation)
        assertEquals("w", (navWalk.toolCall as ToolCall.StartNavigation).mode)
        assertEquals("piazza Duomo", (navWalk.toolCall as ToolCall.StartNavigation).destination)

        val navDrive = LocalMacroFastPath.tryMatch("imposta il navigatore per stazione centrale")
        assertTrue(navDrive?.toolCall is ToolCall.StartNavigation)
        assertEquals("d", (navDrive?.toolCall as ToolCall.StartNavigation).mode)

        // YouTube & YT Music
        val ytMusic = LocalMacroFastPath.tryMatch("apri YouTube Music e cerca Hacking to the Gate")
        assertTrue(ytMusic?.toolCall is ToolCall.PlayYouTube)
        assertTrue((ytMusic?.toolCall as ToolCall.PlayYouTube).isMusic)

        val ytVideo = LocalMacroFastPath.tryMatch("metti su YouTube Steins Gate OST")
        assertTrue(ytVideo?.toolCall is ToolCall.PlayYouTube)
        assertFalse((ytVideo?.toolCall as ToolCall.PlayYouTube).isMusic)

        // Media, volume, battery, shopping list, forget, routines
        assertEquals("pause", (LocalMacroFastPath.tryMatch("metti in pausa")?.toolCall as? ToolCall.ControlMedia)?.action)
        assertEquals("next", (LocalMacroFastPath.tryMatch("brano successivo")?.toolCall as? ToolCall.ControlMedia)?.action)
        assertEquals("volume_up", (LocalMacroFastPath.tryMatch("alza il volume")?.toolCall as? ToolCall.ControlDevice)?.action)
        assertEquals("battery", (LocalMacroFastPath.tryMatch("livello batteria")?.toolCall as? ToolCall.GetDeviceStatus)?.info)

        val shop = LocalMacroFastPath.tryMatch("aggiungi alla lista della spesa latte, caffè e dr pepper")
        assertTrue(shop?.toolCall is ToolCall.AddShoppingItem)
        assertEquals(listOf("latte", "caffè", "dr pepper"), (shop?.toolCall as ToolCall.AddShoppingItem).items)

        assertTrue(LocalMacroFastPath.tryMatch("dimentica l'ultimo messaggio")?.toolCall is ToolCall.ForgetLastTurn)
        assertEquals("buongiorno", (LocalMacroFastPath.tryMatch("Buongiorno Kurisu")?.toolCall as? ToolCall.RunRoutine)?.routineName)
        assertEquals("buonanotte", (LocalMacroFastPath.tryMatch("Buonanotte Kurisu")?.toolCall as? ToolCall.RunRoutine)?.routineName)

        // Zero-Action Sandbox strictly disables external device actions
        assertNull(LocalMacroFastPath.tryMatch("portami a Milano", zeroActionSandbox = true))
        assertNull(LocalMacroFastPath.tryMatch("metti in pausa", zeroActionSandbox = true))
        assertNull(LocalMacroFastPath.tryMatch("alza il volume", zeroActionSandbox = true))
        assertNull(LocalMacroFastPath.tryMatch("attiva non disturbare", zeroActionSandbox = true))
        assertNull(LocalMacroFastPath.tryMatch("apri WhatsApp", zeroActionSandbox = true))

        // Forbidden connectivity commands must NEVER match
        assertNull(LocalMacroFastPath.tryMatch("attiva il wifi"))
        assertNull(LocalMacroFastPath.tryMatch("spegni bluetooth"))
        assertNull(LocalMacroFastPath.tryMatch("attiva dati mobili"))
        assertNull(LocalMacroFastPath.tryMatch("metti modalità aereo"))
    }
}
