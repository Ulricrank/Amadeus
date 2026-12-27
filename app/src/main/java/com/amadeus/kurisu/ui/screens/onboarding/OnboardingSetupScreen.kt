package com.amadeus.kurisu.ui.screens.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.VoiceEngineChoice
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.ui.components.AmadeusCard
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.theme.*

@Composable
fun OnboardingSetupScreen(
    viewModel: MainViewModel,
    onFinishOnboarding: () -> Unit
) {
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()
    val apiKeyMasked by viewModel.apiKeyMasked.collectAsStateWithLifecycle()
    val hasApiKey by viewModel.hasApiKeyState.collectAsStateWithLifecycle()
    val apiConnectionStatus by viewModel.apiConnectionStatus.collectAsStateWithLifecycle()
    val isTestingConnection by viewModel.isTestingApiConnection.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val onnxVoices by viewModel.onnxVoices.collectAsStateWithLifecycle()
    val hasSharedEspeak by viewModel.hasSharedEspeakData.collectAsStateWithLifecycle()
    val androidVoices by viewModel.androidVoices.collectAsStateWithLifecycle()
    val voiceStatusMessage by viewModel.voiceStatusMessage.collectAsStateWithLifecycle()

    var currentStep by remember { mutableIntStateOf(0) }

    // Step 1 drafts
    var draftApiKey by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var selectedPrimaryModel by remember(audioSettings.geminiPrimaryModel) {
        mutableStateOf(audioSettings.geminiPrimaryModel)
    }
    var selectedFallbackModel by remember(audioSettings.geminiFallbackModel) {
        mutableStateOf(audioSettings.geminiFallbackModel)
    }
    var customModel by remember(audioSettings.geminiCustomModel) {
        mutableStateOf(audioSettings.geminiCustomModel)
    }

    // Step 2 drafts
    var userName by remember(userProfile.userName) { mutableStateOf(userProfile.userName) }
    var userBio by remember(userProfile.userBio) { mutableStateOf(userProfile.userBio) }

    // SAF Pickers for Step 3
    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importOnnxZipUri(uri)
    }
    val espeakPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSharedEspeakZipUri(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshVoicesList()
    }

    fun persistDrafts() {
        if (draftApiKey.isNotBlank()) {
            viewModel.saveApiKey(draftApiKey)
            draftApiKey = ""
        }
        viewModel.updateGeminiModels(selectedPrimaryModel, selectedFallbackModel, customModel)
        viewModel.saveUserProfile(userName, userBio)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepBlack)
            .crtScanlines(alpha = 0.08f)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "◈ CONFIGURAZIONE AMADEUS",
                        color = AmadeusGreen,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "PASSO ${currentStep + 1} DI 3 · KURISU ONLINE BYOK",
                        color = TerminalGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }

                TextButton(
                    onClick = {
                        persistDrafts()
                        viewModel.completeOnboarding()
                        onFinishOnboarding()
                    }
                ) {
                    Text(
                        text = "Più tardi",
                        color = WarningAmber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            LinearProgressIndicator(
                progress = { (currentStep + 1) / 3f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = AmadeusGreen,
                trackColor = CardSurface
            )

            Spacer(Modifier.height(14.dp))

            // Main scrollable body
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(key(currentStep) { rememberScrollState() }),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (currentStep) {
                    0 -> {
                        AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "1. CHIAVE API GEMINI (BYOK)",
                                color = AmadeusGreen,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Amadeus Online usa la tua chiave personale Google AI Studio. Viene cifrata localmente in Android Keystore2 e inviata solo ai server Gemini.",
                                color = Color.LightGray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(10.dp))

                            if (hasApiKey && !apiKeyMasked.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = TerminalGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Chiave attiva: $apiKeyMasked",
                                        color = TerminalGreen,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }

                            OutlinedTextField(
                                value = draftApiKey,
                                onValueChange = { draftApiKey = it },
                                label = { Text("Incolla chiave API Gemini", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                placeholder = { Text("Inserisci chiave AI Studio...", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                singleLine = true,
                                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showApiKey = !showApiKey }) {
                                        Icon(
                                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Mostra o nascondi chiave",
                                            tint = AmadeusGreen
                                        )
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(Modifier.height(10.dp))

                            Text(
                                text = "Modello primario (default consigliato: ${AudioSettingsRepository.DEFAULT_GEMINI_PRIMARY_MODEL})",
                                color = Color.LightGray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(6.dp))

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                AudioSettingsRepository.PRESET_GEMINI_MODELS.forEach { preset ->
                                    val selected = selectedPrimaryModel == preset && customModel.isBlank()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (selected) AmadeusGreen.copy(alpha = 0.16f) else CardSurface,
                                                RoundedCornerShape(6.dp)
                                            )
                                            .border(
                                                1.dp,
                                                if (selected) AmadeusGreen else AmadeusGreen.copy(alpha = 0.25f),
                                                RoundedCornerShape(6.dp)
                                            )
                                            .clickable {
                                                selectedPrimaryModel = preset
                                                customModel = ""
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = preset,
                                        modifier = Modifier.weight(1f),
                                            color = if (selected) AmadeusGreen else Color.White,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 12.sp
                                        )
                                        if (selected) {
                                            Text("ATTIVO", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            OutlinedTextField(
                                value = customModel,
                                onValueChange = { customModel = it },
                                label = { Text("Modello personalizzato (opzionale)", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (draftApiKey.isNotBlank()) {
                                            viewModel.saveApiKey(draftApiKey)
                                        }
                                        viewModel.updateGeminiModels(selectedPrimaryModel, selectedFallbackModel, customModel)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Salva", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                }

                                Button(
                                    enabled = !isTestingConnection,
                                    onClick = {
                                        val effectiveModel = customModel.trim().ifBlank { selectedPrimaryModel }
                                        if (draftApiKey.isNotBlank()) {
                                            viewModel.saveApiKey(draftApiKey)
                                        }
                                        viewModel.updateGeminiModels(selectedPrimaryModel, selectedFallbackModel, customModel)
                                        viewModel.testGeminiConnection(
                                            draftKey = draftApiKey.takeIf { it.isNotBlank() },
                                            draftModel = effectiveModel
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AmadeusGreen,
                                        contentColor = DeepBlack
                                    ),
                                    modifier = Modifier.weight(1.3f)
                                ) {
                                    Text(
                                        text = if (isTestingConnection) "Test in corso..." else "Testa Connessione",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }

                            if (!apiConnectionStatus.isNullOrBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = apiConnectionStatus.orEmpty(),
                                    color = if (apiConnectionStatus!!.startsWith("Connesso") || apiConnectionStatus!!.startsWith("Chiave salvata")) {
                                        TerminalGreen
                                    } else {
                                        WarningAmber
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    1 -> {
                        AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "2. CHI SEI PER KURISU?",
                                color = AmadeusGreen,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Racconta liberamente chi sei, i tuoi interessi, il lavoro o i tuoi progetti. Kurisu adatterà riferimenti, tono e risposte alla persona con cui parla.",
                                color = Color.LightGray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(10.dp))

                            OutlinedTextField(
                                value = userName,
                                onValueChange = { if (it.length <= UserProfileRepository.MAX_USER_NAME_CHARS) userName = it },
                                label = { Text("Nome o nickname", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                placeholder = { Text("Es. Okabe / Marco", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(Modifier.height(10.dp))

                            OutlinedTextField(
                                value = userBio,
                                onValueChange = { if (it.length <= UserProfileRepository.MAX_USER_BIO_CHARS) userBio = it },
                                label = { Text("Su di te (passioni, stile, progetti)", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                placeholder = {
                                    Text(
                                        "Es. Sviluppatore curioso, appassionato di fisica, retro-tech e anime. Preferisco risposte dirette e ragionamenti lucidi.",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    )
                                },
                                minLines = 5,
                                maxLines = 9,
                                supportingText = {
                                    Text(
                                        text = "${userBio.length} / ${UserProfileRepository.MAX_USER_BIO_CHARS} caratteri (opzionale)",
                                        color = Color.Gray,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    else -> {
                        AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "3. VOCE PREDEFINITA & MODALITÀ",
                                color = AmadeusGreen,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val androidSelected = audioSettings.voiceEngineChoice == VoiceEngineChoice.ANDROID_TTS
                                FilterChip(
                                    selected = androidSelected,
                                    onClick = { viewModel.selectVoiceEngine(VoiceEngineChoice.ANDROID_TTS) },
                                    label = { Text("Android TTS", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = !androidSelected,
                                    onClick = { viewModel.selectVoiceEngine(VoiceEngineChoice.ONNX_LOCAL) },
                                    label = { Text("ONNX Locale", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Spacer(Modifier.height(8.dp))

                            if (audioSettings.voiceEngineChoice == VoiceEngineChoice.ANDROID_TTS) {
                                Text(
                                    text = "Voci italiane di sistema rilevate: ${androidVoices.size}",
                                    color = TerminalGreen,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                androidVoices.take(4).forEach { v ->
                                    val isSel = audioSettings.androidTtsVoiceName == v.name
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp)
                                            .background(
                                                if (isSel) AmadeusGreen.copy(alpha = 0.16f) else CardSurface,
                                                RoundedCornerShape(4.dp)
                                            )
                                            .clickable { viewModel.selectAndroidVoice(v.name) }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = v.name.take(34),
                                            color = if (isSel) AmadeusGreen else Color.White,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        )
                                        Text(v.localeTag, color = Color.Gray, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                    }
                                }
                            } else {
                                Text(
                                    text = "Voci ONNX importate: ${onnxVoices.size} · espeak-ng-data: ${if (hasSharedEspeak) "OK ✓" else "Mancante"}",
                                    color = if (hasSharedEspeak) TerminalGreen else WarningAmber,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { zipPickerLauncher.launch(arrayOf("*/*")) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Importa .zip", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = AmadeusGreen)
                                    }
                                    OutlinedButton(
                                        onClick = { espeakPickerLauncher.launch(arrayOf("*/*")) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("espeak .zip", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TerminalGreen)
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { viewModel.testVoicePlayback() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("▶ Testa Voce Selezionata", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            }

                            if (!voiceStatusMessage.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = voiceStatusMessage.orEmpty(),
                                    color = WarningAmber,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = AmadeusGreen.copy(alpha = 0.25f)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Solo Chat (Zero-Action Sandbox)",
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "Blocca qualsiasi azione automatica sul telefono.",
                                        color = Color.Gray,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                }
                                Switch(
                                    checked = audioSettings.zeroActionSandboxEnabled,
                                    onCheckedChange = { viewModel.setZeroActionSandbox(it) }
                                )
                            }

                            Spacer(Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Macro Fast-Path Locale (0 token)",
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "Ora, data, calcolatrice e torcia senza chiamare Gemini.",
                                        color = Color.Gray,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                }
                                Switch(
                                    checked = audioSettings.macroFastPathEnabled,
                                    onCheckedChange = { viewModel.setMacroFastPath(it) }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Footer Navigation Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (currentStep > 0) {
                    OutlinedButton(
                        onClick = {
                            persistDrafts()
                            currentStep--
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Indietro", color = AmadeusGreen, fontFamily = FontFamily.Monospace)
                    }
                }

                Button(
                    onClick = {
                        persistDrafts()
                        if (currentStep < 2) {
                            currentStep++
                        } else {
                            viewModel.completeOnboarding()
                            onFinishOnboarding()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmadeusGreen,
                        contentColor = DeepBlack
                    ),
                    modifier = Modifier.weight(1.5f)
                ) {
                    Text(
                        text = if (currentStep < 2) "Avanti →" else "Avvia Amadeus",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
