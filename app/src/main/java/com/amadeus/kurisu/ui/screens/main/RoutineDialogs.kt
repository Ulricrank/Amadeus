package com.amadeus.kurisu.ui.screens.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.core.llm.AiEngineMode

@Composable
internal fun RoutineDialogs(vm: MainViewModel, options: Boolean, close: () -> Unit) {
    val settings by vm.audioSettings.collectAsStateWithLifecycle()
    val night by vm.nightConsent.collectAsStateWithLifecycle()
    val proposal by vm.proposal.collectAsStateWithLifecycle()
    if (options) {
        var city by remember { mutableStateOf(settings.weatherCity) }
        var morning by remember { mutableStateOf(settings.dndAutoDisableOnMorning) }
        var evening by remember { mutableStateOf(settings.dndAutoEnableOnNight) }
        AlertDialog(onDismissRequest = close, title = { Text("Routine manuali") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Buongiorno Kurisu · batteria, impegni e meteo. In modalità online la città viene cercata su Open-Meteo.")
                OutlinedTextField(city, { city = it }, label = { Text("Città facoltativa") }, singleLine = true)
                Row { Checkbox(morning, { morning = it }); Text("Disattiva Non disturbare al buongiorno") }
                Row { Checkbox(evening, { evening = it }); Text("Attiva Non disturbare alla buonanotte") }
                Text("Puoi chiedere anche “Che impegni ho domani?”, “Leggi le mie note” e “Cosa devo ancora comprare?”.")
            } },
            confirmButton = { TextButton(onClick = {
                vm.saveRoutineOptions(city, morning, evening)
                close()
            }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = close) { Text("Annulla") } })
    }
    if (night) AlertDialog(
        onDismissRequest = { vm.cancelNight() },
        title = { Text("Buonanotte Kurisu") },
        text = { Text("La routine locale libera la cache. Il riepilogo online invia a Gemini profilo ed estratti delle chat di oggi. Le modifiche al profilo richiedono conferma.") },
        confirmButton = { Column {
            TextButton(onClick = { vm.finishNight(false) }) { Text("Solo locale") }
            if (settings.aiEngineMode == AiEngineMode.CLOUD_API)
                TextButton(onClick = { vm.finishNight(true) }) { Text("Invia a Gemini e riassumi") }
        } },
        dismissButton = { TextButton(onClick = vm::cancelNight) { Text("Annulla") } })
    proposal?.let { change ->
        AlertDialog(onDismissRequest = { vm.decideProfile(false) }, title = { Text("Aggiornare il profilo?") },
            text = { Text(change.proposedBioUpdate, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { vm.decideProfile(true) }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { vm.decideProfile(false) }) { Text("Scarta") } })
    }
}
