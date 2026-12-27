package com.amadeus.kurisu.ui.screens.main

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import kotlinx.coroutines.launch

@Composable
internal fun ChatReader(vm: MainViewModel, close: () -> Unit) {
    val session by vm.activeSessionId.collectAsStateWithLifecycle()
    val messages by vm.activeSessionMessages.collectAsStateWithLifecycle()
    val rows = messages.filter { it.sessionId == session }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var editing by remember(session) { mutableStateOf<ConversationMessage?>(null) }
    var value by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching { vm.exportChats(uri, if (all) null else session) }.getOrDefault(false)
            status = if (ok) "Esportazione completata" else "Impossibile esportare le chat"
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = close) { Text("Chiudi") }
                    TextButton(onClick = { all = false; confirm = true }) { Text("Esporta chat") }
                    TextButton(onClick = { all = true; confirm = true }) { Text("Esporta tutte") }
                    TextButton(onClick = vm::onStopTts) { Text("Stop voce") }
                }
                if (status.isNotEmpty()) Text(status)
                if (rows.isEmpty()) Text("Nessun messaggio in questa conversazione.")
                LazyColumn(Modifier.weight(1f), reverseLayout = true) {
                    items(rows.asReversed(), key = { it.id }) { row ->
                        val user = row.role == "USER"
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(if (user) "Tu" else "Kurisu", color = MaterialTheme.colorScheme.primary)
                            SelectionContainer { Text(row.content) }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton(onClick = { clipboard.setText(AnnotatedString(row.content)) }) { Text("Copia") }
                                TextButton(onClick = { editing = row; value = row.content }) { Text("Modifica") }
                                if (user) {
                                    TextButton(onClick = { vm.regenerate(row); close() }) { Text("Rigenera solo testo") }
                                } else {
                                    TextButton(onClick = { vm.replay(row) }) { Text("Riascolta") }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (all) "Esportare tutte le chat?" else "Esportare questa chat?") },
            text = { Text("Il JSON è leggibile senza password e può contenere dati personali.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                save.launch("Amadeus-${System.currentTimeMillis()}.json")
            }) { Text("Esporta") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annulla") } }
        )
        editing?.let { row ->
            AlertDialog(onDismissRequest = { editing = null }, title = { Text("Modifica testo") },
                text = { OutlinedTextField(value, { value = it }, maxLines = 10) },
                confirmButton = { TextButton(enabled = value.isNotBlank(), onClick = {
                    scope.launch {
                        status = if (runCatching { vm.editMessage(row, value) }.getOrDefault(false))
                            "Testo aggiornato" else "Modifica non salvata. Attendi e riprova."
                        editing = null
                    }
                }) { Text("Salva") } },
                dismissButton = { TextButton(onClick = { editing = null }) { Text("Annulla") } })
        }
    }
}
