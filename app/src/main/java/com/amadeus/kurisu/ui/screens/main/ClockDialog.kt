package com.amadeus.kurisu.ui.screens.main

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.amadeus.kurisu.core.tools.InternalClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun ClockDialog(vm: MainViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val clock = remember { InternalClock(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(clock.list()) }
    var input by remember { mutableStateOf("") }
    var timer by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val importAudio = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) scope.launch { status = vm.importRingtone(uri) } }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2000)
            entries = clock.list()
        }
    }
    AlertDialog(
        onDismissRequest = close, title = { Text("Sveglie e timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Avvisi sonori tramite notifiche. Per fermarli apri o rimuovi la notifica.")
                Row {
                    TextButton(onClick = { timer = false; input = "" }) { Text("Sveglia") }
                    TextButton(onClick = { timer = true; input = "" }) { Text("Timer") }
                }
                OutlinedTextField(input, { input = it }, singleLine = true,
                    label = { Text(if (timer) "Timer in secondi" else "Sveglia (HH:mm)") })
                Button(enabled = !busy, onClick = {
                    val at = runCatching {
                        if (timer) {
                            val seconds = input.trim().toInt()
                            require(seconds > 0)
                            System.currentTimeMillis() + seconds * 1000L
                        } else {
                            val time = java.time.LocalTime.parse(input.trim(),
                                com.amadeus.kurisu.ui.screens.notes.eventTimeFormat)
                            InternalClock.nextAlarm(time.hour, time.minute)
                        }
                    }.getOrNull()
                    if (at == null) status = "Valore non valido."
                    else {
                        busy = true
                        val kind = timer
                        scope.launch {
                            status = withContext(Dispatchers.IO) { clock.schedule(kind, at, "") } ?: "Avviso programmato."
                            entries = clock.list()
                            busy = false
                        }
                    }
                }) { Text("Programma") }
                Text(status)
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                }) { Text("Impostazioni notifiche") }
                if (Build.VERSION.SDK_INT >= 31) TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + context.packageName))) }
                }) { Text("Permesso sveglie esatte") }
                HorizontalDivider()
                Text("Amadeus Calling")
                TextButton(onClick = { importAudio.launch(arrayOf("audio/*")) }) { Text("Scegli suoneria") }
                if (Build.VERSION.SDK_INT >= 34) TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:" + context.packageName))) }
                        .onFailure { status = "Impostazione non disponibile." }
                }) { Text("Accesso a schermo intero") }
                TextButton(onClick = {
                    val nm = context.getSystemService(android.app.NotificationManager::class.java)
                    status = when {
                        nm?.areNotificationsEnabled() != true -> "Abilita le notifiche."
                        Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent() -> "Abilita l’accesso a schermo intero."
                        else -> vm.testIncomingCall()
                    }
                }) { Text("Prova chiamata fra 5 secondi") }
                entries.forEach { item ->
                    TextButton(onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { clock.cancel(item) }
                            status = if (ok) "Avviso annullato" else "Annullamento fallito"
                            entries = clock.list()
                        }
                    }) { Text(item.display() + " · Annulla") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Chiudi") } }
    )
}
