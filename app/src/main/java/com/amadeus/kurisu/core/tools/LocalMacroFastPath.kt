package com.amadeus.kurisu.core.tools

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zero-token deterministic Macro Fast-Path for frequent local queries & safe device actions:
 * - Current time & date
 * - Deterministic arithmetic calculator
 * - Flashlight ON/OFF
 * - Google Maps navigation (`google.navigation:q=...`)
 * - YouTube / YouTube Music direct playback
 * - Universal Media keys (play, pause, next, previous) & volume controls
 * - Battery status, Do Not Disturb, app launches
 * - Quick shopping list item addition
 * - Forget last conversation turn (`dimentica l'ultimo messaggio`)
 * - Morning / Night routines (`Buongiorno Kurisu` / `Buonanotte Kurisu`)
 *
 * Strictly forbids any Wi-Fi, Bluetooth, Mobile Data, or Airplane Mode control.
 * Respects `zeroActionSandbox = true` by disabling external device actions.
 */
object LocalMacroFastPath {

    data class FastPathMatch(
        val pose: KurisuPose,
        val mood: KurisuMood,
        val spokenText: String,
        val toolCall: ToolCall? = null
    )

    private val TIME_PATTERNS = listOf(
        "che ore sono", "che ora è", "che ora e", "dimmi l'ora", "dimmi l ora"
    )
    private val DATE_PATTERNS = listOf(
        "che giorno è", "che giorno e", "che data è", "che data e", "data di oggi", "oggi che giorno"
    )
    private val BATTERY_PATTERNS = listOf(
        "livello batteria", "livello della batteria", "stato batteria", "stato della batteria",
        "percentuale batteria", "percentuale della batteria", "quanta batteria"
    )
    private val FORGET_PATTERNS = listOf(
        "dimentica l'ultimo messaggio", "dimentica l ultimo messaggio",
        "dimentica l'ultimo turno", "dimentica l ultimo turno",
        "dimentica quello che ho appena detto", "scorda l'ultimo messaggio", "scorda l ultimo messaggio"
    )

    private val FORBIDDEN_CONNECTIVITY_PATTERNS = listOf(
        "wi-fi", "wifi", "bluetooth", "dati mobili", "modalità aereo", "modalita aereo", "hotspot"
    )

    fun tryMatch(
        userInput: String,
        nowMillis: Long = System.currentTimeMillis(),
        zeroActionSandbox: Boolean = false
    ): FastPathMatch? {
        val trimmed = userInput.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ITALIAN)

        // Never handle Wi-Fi / Bluetooth / Mobile Data / Airplane Mode commands
        if (FORBIDDEN_CONNECTIVITY_PATTERNS.any { lower.contains(it) }) {
            return null
        }

        // 1. Time query (read-only)
        if (TIME_PATTERNS.any { lower.contains(it) }) {
            val timeStr = SimpleDateFormat("HH:mm", Locale.ITALIAN).format(Date(nowMillis))
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Sono le $timeStr. Non hai un orologio sul polso o sul display?",
                toolCall = if (zeroActionSandbox) null else ToolCall.GetDeviceStatus("time")
            )
        }

        // 2. Date query (read-only)
        if (DATE_PATTERNS.any { lower.contains(it) }) {
            val dateStr = SimpleDateFormat("EEEE d MMMM yyyy", Locale.ITALIAN).format(Date(nowMillis))
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Oggi è $dateStr.",
                toolCall = if (zeroActionSandbox) null else ToolCall.GetDeviceStatus("date")
            )
        }

        // 3. Arithmetic calculator (zero-side-effect local math)
        if (lower.startsWith("calcola ") || lower.startsWith("quanto fa ")) {
            val expr = extractMathExpression(trimmed)
            if (expr != null) {
                return when (val res = DeterministicCalculator.evaluate(expr)) {
                    is DeterministicCalculator.Result.Success -> FastPathMatch(
                        pose = KurisuPose.CROSSED,
                        mood = KurisuMood.THINKING,
                        spokenText = "Fa ${res.formatted}. Calcolo elementare, direi.",
                        toolCall = null
                    )
                    is DeterministicCalculator.Result.Error -> FastPathMatch(
                        pose = KurisuPose.CROSSED,
                        mood = KurisuMood.DEADPAN,
                        spokenText = "L'espressione '$expr' non è valida: ${res.message}.",
                        toolCall = null
                    )
                }
            }
        }

        // 4. Memory hygiene: Forget last user+assistant pair (0 tokens)
        if (FORGET_PATTERNS.any { lower.contains(it) }) {
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Ricevuto, ho cancellato la nostra ultima interazione dalla memoria della sessione. Come se non avessimo detto nulla.",
                toolCall = ToolCall.ForgetLastTurn
            )
        }

        // 5. Morning / Night routines ("Buongiorno Kurisu" / "Buonanotte Kurisu")
        if (lower.startsWith("buongiorno kurisu") || lower.startsWith("buongiorno amadeus") || lower == "buongiorno") {
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.HAPPY,
                spokenText = "Buongiorno! Fammi raccogliere subito batteria, meteo e impegni di oggi.",
                toolCall = ToolCall.RunRoutine("buongiorno")
            )
        }
        if (lower.startsWith("buonanotte kurisu") || lower.startsWith("buonanotte amadeus") || lower == "buonanotte") {
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.HAPPY,
                spokenText = "Buonanotte... preparo subito il riepilogo della giornata e libero la memoria temporanea.",
                toolCall = ToolCall.RunRoutine("buonanotte")
            )
        }

        // 6. Battery level query
        if (!zeroActionSandbox && BATTERY_PATTERNS.any { lower.contains(it) }) {
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Controllo subito lo stato della batteria.",
                toolCall = ToolCall.GetDeviceStatus("battery")
            )
        }

        // 7. Quick encrypted shopping list addition
        extractShoppingItems(trimmed, lower)?.let { items ->
            val joined = items.joinToString(", ")
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Aggiunto alla lista della spesa: $joined. Non dire che ti faccio pure da segretaria, chiaro?",
                toolCall = ToolCall.AddShoppingItem(items)
            )
        }

        // All remaining actions touch external device / apps -> strictly blocked when Zero-Action Sandbox is ON
        if (zeroActionSandbox) return null

        // 8. Flashlight toggle
        if (lower.contains("torcia")) {
            val turnOn = lower.contains("accendi") || lower.contains("attiva")
            val turnOff = lower.contains("spegni") || lower.contains("disattiva")
            if (turnOn xor turnOff) {
                return FastPathMatch(
                    pose = KurisuPose.FRONT,
                    mood = KurisuMood.NEUTRAL,
                    spokenText = if (turnOn) "Torcia accesa." else "Torcia spenta.",
                    toolCall = ToolCall.ToggleFlashlight(state = turnOn)
                )
            }
        }

        // 9. Google Maps direct navigation ("imposta il navigatore...", "portami a...", "naviga verso...")
        extractNavigationCommand(trimmed, lower)?.let { (destination, mode) ->
            return FastPathMatch(
                pose = KurisuPose.CROSSED,
                mood = KurisuMood.WINK,
                spokenText = "Avvio subito Google Maps verso $destination. Occhi sulla strada!",
                toolCall = ToolCall.StartNavigation(destination = destination, mode = mode)
            )
        }

        // 10. YouTube / YouTube Music direct play
        extractYouTubeQuery(trimmed, lower)?.let { (query, isMusic) ->
            val appLabel = if (isMusic) "YouTube Music" else "YouTube"
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.HAPPY,
                spokenText = "Cerco e avvio '$query' su $appLabel.",
                toolCall = ToolCall.PlayYouTube(query = query, isMusic = isMusic)
            )
        }

        // 11. Universal Media keys
        extractMediaAction(lower)?.let { (action, spoken) ->
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = spoken,
                toolCall = ToolCall.ControlMedia(action)
            )
        }

        // 12. Media / Ring volume controls
        extractVolumeAction(lower)?.let { (action, spoken) ->
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = spoken,
                toolCall = ToolCall.ControlDevice(action = action, value = "")
            )
        }

        // 13. Do Not Disturb toggle
        if (lower.contains("non disturbare")) {
            val enable = lower.contains("attiva") || lower.contains("metti")
            val disable = lower.contains("disattiva") || lower.contains("togli") || lower.contains("spegni")
            if (enable xor disable) {
                return FastPathMatch(
                    pose = KurisuPose.FRONT,
                    mood = KurisuMood.NEUTRAL,
                    spokenText = if (enable) "Attivo il Non Disturbare." else "Disattivo il Non Disturbare.",
                    toolCall = ToolCall.ControlDevice(action = "dnd", value = enable.toString())
                )
            }
        }

        // 14. App launch ("apri <app>")
        extractOpenAppName(trimmed, lower)?.let { appName ->
            return FastPathMatch(
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL,
                spokenText = "Apro $appName.",
                toolCall = ToolCall.OpenApp(appName)
            )
        }

        return null
    }

    private fun extractShoppingItems(original: String, lower: String): List<String>? {
        val markers = listOf("alla lista della spesa", "nella lista della spesa", "lista della spesa")
        if (!markers.any { lower.contains(it) }) return null
        if (!lower.contains("aggiungi") && !lower.contains("metti") && !lower.contains("segna")) return null

        val afterPhraseMatch = Regex(
            """(?:aggiungi|metti|segna)\s+(?:alla|nella|in)\s+lista della spesa[:\s]+(.+)""",
            RegexOption.IGNORE_CASE
        ).find(original)

        val beforePhraseMatch = Regex(
            """(?:aggiungi|metti|segna)\s+(.+?)\s+(?:alla|nella|in)\s+lista della spesa""",
            RegexOption.IGNORE_CASE
        ).find(original)

        val rawBody = (afterPhraseMatch?.groupValues?.getOrNull(1)
            ?: beforePhraseMatch?.groupValues?.getOrNull(1))
            ?.trim()
            ?: return null
        if (rawBody.isEmpty()) return null
        val items = rawBody
            .split(Regex("""\s*,\s*|\s+e\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim().trimEnd('.', '!') }
            .filter { it.isNotBlank() }
        return items.takeIf { it.isNotEmpty() }
    }

    private fun extractNavigationCommand(original: String, lower: String): Pair<String, String>? {
        val triggers = listOf(
            "imposta il navigatore",
            "avvia il navigatore",
            "portami a ",
            "portami al ",
            "portami alla ",
            "portami in ",
            "portami verso ",
            "naviga verso ",
            "indicazioni per "
        )
        if (triggers.none { lower.contains(it) }) return null

        val destRegex = Regex(
            """(?:devo andare\s+(?:a|al|alla|all'|ai|alle|in|verso)\s+|imposta il navigatore(?:\s+per|\s+verso|\s+a|\s*[:\-])?\s*|avvia il navigatore(?:\s+per|\s+verso|\s+a|\s*[:\-])?\s*|portami\s+(?:a|al|alla|all'|ai|alle|in|verso)\s+|naviga verso\s+|indicazioni per\s+)(.+)""",
            RegexOption.IGNORE_CASE
        )
        val rawDest = destRegex.find(original)?.groupValues?.getOrNull(1)?.trim() ?: return null

        var mode = "d"
        var cleanDest = rawDest
        if (cleanDest.contains(" a piedi", ignoreCase = true)) {
            mode = "w"
            cleanDest = cleanDest.replace(Regex("""\s*\ba piedi\b""", RegexOption.IGNORE_CASE), "")
        } else if (cleanDest.contains(" in bici", ignoreCase = true) ||
            cleanDest.contains(" in bicicletta", ignoreCase = true)
        ) {
            mode = "b"
            cleanDest = cleanDest.replace(
                Regex("""\s*\bin (?:bici|bicicletta)\b""", RegexOption.IGNORE_CASE),
                ""
            )
        } else if (cleanDest.contains(" in auto", ignoreCase = true) ||
            cleanDest.contains(" in macchina", ignoreCase = true)
        ) {
            mode = "d"
            cleanDest = cleanDest.replace(
                Regex("""\s*\bin (?:auto|macchina)\b""", RegexOption.IGNORE_CASE),
                ""
            )
        }

        cleanDest = cleanDest
            .replace(Regex("""^(?:devo andare\s+(?:a|in)\s+|a\s+)""", RegexOption.IGNORE_CASE), "")
            .trim()
            .trimEnd('.', '!', '?')
        return if (cleanDest.isNotBlank()) cleanDest to mode else null
    }

    private fun extractYouTubeQuery(original: String, lower: String): Pair<String, Boolean>? {
        val isMusic = lower.contains("youtube music")
        val regex = Regex(
            """(?:apri youtube(?:\s+music)?\s+e\s+cerca|cerca\s+su\s+youtube(?:\s+music)?|metti\s+su\s+youtube(?:\s+music)?|riproduci\s+su\s+youtube(?:\s+music)?|ascolta\s+su\s+youtube(?:\s+music)?)\s+(.+)""",
            RegexOption.IGNORE_CASE
        )
        val found = regex.find(original)?.groupValues?.getOrNull(1)?.trim()?.trimEnd('.', '!')
        if (!found.isNullOrBlank()) return found to isMusic

        if ((lower.contains("su youtube") || lower.contains("youtube music")) &&
            (lower.startsWith("metti ") || lower.startsWith("riproduci ") || lower.startsWith("cerca "))
        ) {
            val cleaned = original
                .replace(Regex("""^(?:metti|riproduci|cerca)\s+""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+su youtube(?:\s+music)?.*$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .trimEnd('.', '!')
            if (cleaned.isNotBlank()) return cleaned to isMusic
        }
        return null
    }

    private fun extractMediaAction(lower: String): Pair<String, String>? = when {
        lower in listOf("metti in pausa", "pausa", "pausa musica", "metti in pausa la musica", "ferma la musica") ->
            "pause" to "Metto in pausa."
        lower in listOf("riprendi", "riprendi musica", "play", "play musica", "riprendi la musica", "avvia la musica") ->
            "play" to "Riprendo la riproduzione."
        lower.contains("brano successivo") || lower.contains("prossima canzone") ||
            lower.contains("canzone successiva") || lower.contains("prossimo brano") ||
            lower.contains("salta brano") ->
            "next" to "Passo al brano successivo."
        lower.contains("brano precedente") || lower.contains("canzone precedente") ||
            lower.contains("torna al brano") ->
            "previous" to "Torno al brano precedente."
        else -> null
    }

    private fun extractVolumeAction(lower: String): Pair<String, String>? {
        if (!lower.contains("volume") && !lower.contains("suoneria")) return null
        val isRing = lower.contains("suoneria")
        val raise = lower.contains("alza") || lower.contains("aumenta")
        val lowerVol = lower.contains("abbassa") || lower.contains("riduci")
        if (!(raise xor lowerVol)) return null
        val action = when {
            isRing && raise -> "ring_up"
            isRing && lowerVol -> "ring_down"
            raise -> "volume_up"
            else -> "volume_down"
        }
        val spoken = when (action) {
            "ring_up" -> "Alzo il volume della suoneria."
            "ring_down" -> "Abbasso il volume della suoneria."
            "volume_up" -> "Alzo il volume multimediale."
            else -> "Abbasso il volume multimediale."
        }
        return action to spoken
    }

    private fun extractOpenAppName(original: String, lower: String): String? {
        if (lower.contains("youtube") || lower.contains("navigatore") ||
            lower.contains("le mie note") || lower.contains("lista della spesa") ||
            lower.contains("calendario") || lower.contains("impostazioni")
        ) {
            return null
        }
        val match = Regex("""^apri\s+(?:l['\s]+app\s+)?([A-Za-z0-9À-ÿ ._+\-]{2,40})[.!?]*$""", RegexOption.IGNORE_CASE)
            .find(original) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotBlank() }
    }

    private fun extractMathExpression(input: String): String? {
        val normalized = input
            .replace("più", "+", ignoreCase = true)
            .replace("meno", "-", ignoreCase = true)
            .replace("per", "*", ignoreCase = true)
            .replace("diviso", "/", ignoreCase = true)
            .replace("x", "*", ignoreCase = true)
            .replace(',', '.')
        val cleaned = normalized
            .replace(Regex("""[^0-9+\-*/().\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.takeIf { it.any(Char::isDigit) && it.any { ch -> ch in "+-*/" } }
    }
}
