package com.amadeus.kurisu.ui.screens.main

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.amadeus.kurisu.core.export.PortableBackup
import kotlinx.coroutines.launch

@Composable
internal fun BackupDialog(backup: PortableBackup, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    fun transfer(uri: Uri?, restore: Boolean) {
        if (uri == null || working || password.length < 12) return
        val secret = password.toCharArray()
        password = ""
        repeat = ""
        working = true
        status = "Operazione in corso…"
        scope.launch {
            try {
                status = backup.runTransfer(resolver, uri, secret, restore)
            } catch (e: Exception) {
                status = if (restore) "Ripristino fallito. Controlla password, file e spazio libero."
                    else "Backup non verificato. Conserva la copia precedente e controlla spazio e dimensioni."
            } finally {
                secret.fill('\u0000')
                working = false
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        transfer(it, false)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { transfer(it, true) }
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text("Archivio cifrato") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Chat, note, impegni, spesa, memorie, profilo e alcune preferenze. Massimo 8 MiB. Esclusi chiavi API, voci, suonerie e allegati. Conserva la password separatamente.")
                Row {
                    TextButton(enabled = !working, onClick = { importing = false }) { Text("Crea") }
                    TextButton(enabled = !working, onClick = { importing = true }) { Text("Ripristina") }
                }
                if (importing) Text("Solo su archivio vuoto. Le preferenze esistenti prevalgono. Le chiamate restano sospese.")
                OutlinedTextField(password, { password = it }, singleLine = true, enabled = !working,
                    label = { Text("Password (minimo 12 caratteri)") }, visualTransformation = PasswordVisualTransformation())
                if (!importing) OutlinedTextField(repeat, { repeat = it }, singleLine = true, enabled = !working,
                    label = { Text("Ripeti password") }, visualTransformation = PasswordVisualTransformation())
                Text(status)
            }
        },
        confirmButton = {
            TextButton(enabled = !working && password.length >= 12 && (importing || password == repeat),
                onClick = {
                    if (importing) open.launch(arrayOf("*/*"))
                    else create.launch("Amadeus-${System.currentTimeMillis()}.amadeus")
                }) { Text(if (importing) "Scegli e ripristina" else "Salva backup") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("Chiudi") } }
    )
}
