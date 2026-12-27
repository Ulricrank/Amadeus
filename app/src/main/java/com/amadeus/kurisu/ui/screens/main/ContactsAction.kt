package com.amadeus.kurisu.ui.screens.main

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.Contacts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
internal fun ContactsAction() {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var vcard by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }
            .onFailure { status = "Operazione non disponibile. Prova con l’app Contatti." }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
        val bytes = vcard
        vcard = null
        if (uri != null && bytes != null) scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    "Contatto esportato."
                }.getOrDefault("Esportazione fallita.")
            }
        }
    }
    val pickForExport = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    val lookup = resolver.query(uri, arrayOf(Contacts.LOOKUP_KEY), null, null, null)
                        ?.use { check(it.moveToFirst()); it.getString(0) }
                    val src = Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, Uri.encode(checkNotNull(lookup)))
                    checkNotNull(resolver.openInputStream(src)).use { it.readBytes() }
                }.getOrNull()
            }
            busy = false
            if (bytes != null && bytes.isNotEmpty()) {
                vcard = bytes
                create.launch("Contatto.vcf")
            } else status = "Il dispositivo non consente questa esportazione. Usa Condividi nell’app Contatti."
        }
    }
    val edit = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) open(Intent(Intent.ACTION_EDIT, uri))
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) open(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/x-vcard")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    TextButton(onClick = { shown = true }) { Text("Rubrica") }
    if (shown) AlertDialog(
        onDismissRequest = { shown = false }, title = { Text("Rubrica del telefono") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Conferma i cambiamenti nell’app Contatti. Le destinazioni disponibili, inclusa la SIM, dipendono dal dispositivo. I file VCF sono leggibili senza password.")
            TextButton(onClick = { open(Intent(Intent.ACTION_INSERT, Contacts.CONTENT_URI)) }) { Text("Nuovo contatto") }
            TextButton(onClick = { edit.launch(null) }) { Text("Modifica contatto") }
            TextButton(onClick = { importFile.launch(arrayOf("text/x-vcard", "text/vcard")) }) { Text("Importa file VCF") }
            TextButton(enabled = !busy, onClick = { pickForExport.launch(null) }) { Text("Esporta un contatto in VCF") }
            TextButton(onClick = { open(Intent(Intent.ACTION_VIEW, Contacts.CONTENT_URI)) }) { Text("Apri Contatti per gestire le liste") }
            Text(status)
        } },
        confirmButton = { TextButton(onClick = { shown = false }) { Text("Chiudi") } }
    )
}
