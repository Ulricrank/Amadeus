package com.amadeus.kurisu.ui.screens.main

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.core.llm.AiEngineMode
import kotlinx.coroutines.*

@Composable
internal fun DocumentAction(vm: MainViewModel) {
    val selected by vm.shared.collectAsStateWithLifecycle()
    val settings by vm.audioSettings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) vm.selectDocument(it)
    }
    TextButton(onClick = {
        picker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf", "text/plain"))
    }) { Text("Allega file") }
    val uri = selected ?: return
    key(uri) {
        val scope = rememberCoroutineScope()
        var name by remember { mutableStateOf("") }
        var question by remember { mutableStateOf("Estrai il testo e riassumi i punti principali.") }
        var result by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val online = settings.aiEngineMode == AiEngineMode.CLOUD_API
        LaunchedEffect(uri) {
            name = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull()?.take(120) ?: "File condiviso"
            }
        }
        AlertDialog(onDismissRequest = { vm.selectDocument(null) },
            title = { Text("Chiedi a Kurisu") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(name + " · " + uri.authority.orEmpty())
                Text(if (online) "Invierai il file intero e la domanda a Google Gemini. Massimo 6 MiB. La risposta non sarà salvata in chat."
                    else "L’analisi degli allegati richiede la modalità Gemini online.")
                OutlinedTextField(question, { question = it }, enabled = !busy, maxLines = 5)
                SelectionContainer { Text(result) }
            } },
            confirmButton = { TextButton(enabled = online && !busy && question.isNotBlank() && name.isNotEmpty(),
                onClick = {
                    busy = true
                    result = "Analisi in corso…"
                    scope.launch {
                        try {
                            result = vm.askDocument(uri, question)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            result = "Analisi fallita. Controlla tipo, dimensioni del file, modello e connessione."
                        } finally { busy = false }
                    }
                }) { Text("Invia a Gemini") } },
            dismissButton = { TextButton(onClick = { vm.selectDocument(null) }) { Text("Chiudi") } })
    }
}
