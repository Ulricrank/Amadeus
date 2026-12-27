package com.amadeus.kurisu.ui.screens.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.OnnxVoiceEntry
import com.amadeus.kurisu.core.audio.OnnxVoiceStatus
import com.amadeus.kurisu.core.audio.VoiceEngineChoice
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.data.database.entities.SpamBlacklist
import com.amadeus.kurisu.telephony.SpamBlacklistRepository
import com.amadeus.kurisu.telephony.SpamSource
import com.amadeus.kurisu.ui.components.AmadeusCard
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsAndBlacklistScreen(
    spamRepository: SpamBlacklistRepository,
    mainViewModel: MainViewModel? = null,
    reactionDelayMs: Long = AudioSettingsRepository.DEFAULT_REACTION_DELAY_MS,
    onReactionDelayChange: (Long) -> Unit = {},
    onPermissionsUpdated: () -> Unit = {},
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val blacklistEntries by spamRepository.getAllEntries().collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(mainViewModel) {
        mainViewModel?.refreshVoicesList()
    }

    // ── Input fields for adding manual spam number ────────────────────────────
    var inputPhone by remember { mutableStateOf("") }
    var inputReason by remember { mutableStateOf("") }
    var importStatusMessage by remember { mutableStateOf<String?>(null) }

    // ── Permission states ─────────────────────────────────────────────────────
    var hasMic by remember { mutableStateOf(checkPerm(context, Manifest.permission.RECORD_AUDIO)) }
    var hasCamera by remember { mutableStateOf(checkPerm(context, Manifest.permission.CAMERA)) }
    var hasContacts by remember { mutableStateOf(checkPerm(context, Manifest.permission.READ_CONTACTS)) }
    var hasPhone by remember { mutableStateOf(checkPerm(context, Manifest.permission.READ_PHONE_STATE)) }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    var isBatteryOptIgnored by remember {
        mutableStateOf(pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMic = checkPerm(context, Manifest.permission.RECORD_AUDIO)
                hasCamera = checkPerm(context, Manifest.permission.CAMERA)
                hasContacts = checkPerm(context, Manifest.permission.READ_CONTACTS)
                hasPhone = checkPerm(context, Manifest.permission.READ_PHONE_STATE)
                hasOverlay = Settings.canDrawOverlays(context)
                isBatteryOptIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
                onPermissionsUpdated()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ── Multiple Permissions Request Launcher ─────────────────────────────────
    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasMic = results[Manifest.permission.RECORD_AUDIO] ?: hasMic
        hasCamera = results[Manifest.permission.CAMERA] ?: hasCamera
        hasContacts = results[Manifest.permission.READ_CONTACTS] ?: hasContacts
        hasPhone = results[Manifest.permission.READ_PHONE_STATE] ?: hasPhone
        onPermissionsUpdated()
    }

    // ── CSV File Picker Launcher ──────────────────────────────────────────────
    val csvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val result = spamRepository.importFromCsv(stream)
                        importStatusMessage = "Importati: ${result.importedCount} numeri (${result.skippedCount} saltati)"
                    }
                } catch (e: Exception) {
                    importStatusMessage = "Errore durante l'importazione: ${e.message}"
                }
            }
        }
    }

    Scaffold(
        containerColor = DeepBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DeepBlack,
                    titleContentColor = AmadeusGreen,
                ),
                title = {
                    Text(
                        text = "◈ IMPOSTAZIONI & LABORATORIO",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = AmadeusGreen,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Torna indietro",
                            tint = AmadeusGreen
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .crtScanlines(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (mainViewModel != null) {
                // ── Section 1: Gemini API BYOK & Modelli ──────────────────────
                item {
                    Spacer(Modifier.height(6.dp))
                    GeminiSettingsSection(viewModel = mainViewModel)
                }

                // ── Section 2: Voce ONNX & Android TTS ────────────────────────
                item {
                    VoiceSettingsSection(viewModel = mainViewModel)
                }

                // ── Section 3: Personalità Kurisu & Profilo Utente ────────────
                item {
                    PersonaAndProfileSection(
                        viewModel = mainViewModel,
                        reactionDelayMs = reactionDelayMs,
                        onReactionDelayChange = onReactionDelayChange
                    )
                }

                // ── Section 4: Modalità Assistente & Sandbox ──────────────────
                item {
                    AssistantSandboxSection(viewModel = mainViewModel)
                }
            } else {
                // Standalone fallback for timing card
                item {
                    Spacer(Modifier.height(6.dp))
                    ReactionDelayCard(
                        reactionDelayMs = reactionDelayMs,
                        onReactionDelayChange = onReactionDelayChange
                    )
                }
            }

            // ── Section 5: Laboratory Permissions ─────────────────────────────
            item {
                Text(
                    text = "STATO PERMESSI SISTEMA",
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(8.dp))

                AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PermissionRow("Microfono (KWS / STT)", hasMic)
                        PermissionRow("Fotocamera (Visione / Guardiana)", hasCamera)
                        PermissionRow("Rubrica (Dossier RAG)", hasContacts)
                        PermissionRow("Stato Telefono (TelephonyCallback)", hasPhone)
                        PermissionRow("Finestra Flottante (PiP Overlay)", hasOverlay)
                        PermissionRow("Risparmio Energetico Realme UI Escluso", isBatteryOptIgnored)

                        Spacer(Modifier.height(8.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    permissionsLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.RECORD_AUDIO,
                                            Manifest.permission.CAMERA,
                                            Manifest.permission.READ_CONTACTS,
                                            Manifest.permission.READ_PHONE_STATE,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        )
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.2f)),
                                modifier = Modifier.weight(1f).border(1.dp, AmadeusGreen, RoundedCornerShape(4.dp)),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text("Richiedi Permessi", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            }

                            if (!hasOverlay) {
                                Button(
                                    onClick = {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        context.startActivity(intent)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = WarningAmber.copy(alpha = 0.2f)),
                                    modifier = Modifier.weight(1f).border(1.dp, WarningAmber, RoundedCornerShape(4.dp)),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text("Finestra PiP", color = WarningAmber, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                }
                            }
                        }

                        if (!isBatteryOptIgnored) {
                            Button(
                                onClick = {
                                    try {
                                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        context.startActivity(intent)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = WarningAmber.copy(alpha = 0.15f)),
                                modifier = Modifier.fillMaxWidth().border(1.dp, WarningAmber, RoundedCornerShape(4.dp)),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text("Guida Esclusione Realme UI Background", color = WarningAmber, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // ── Section 6: Blacklist Anti-Spam Locale ─────────────────────────
            item {
                Text(
                    text = "BLACKLIST ANTI-SPAM (100% LOCALE / OFFLINE)",
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(8.dp))

                AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Aggiungi numero spam manualmente o importa file CSV/TXT scaricato sul dispositivo.",
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )

                        OutlinedTextField(
                            value = inputPhone,
                            onValueChange = { inputPhone = it },
                            label = { Text("Numero di telefono (+39...)", color = AmadeusGreen) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = AmadeusGreen,
                                unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = inputReason,
                            onValueChange = { inputReason = it },
                            label = { Text("Motivo (es. Call Center Truffa)", color = AmadeusGreen) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = AmadeusGreen,
                                unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (inputPhone.isNotBlank()) {
                                        coroutineScope.launch {
                                            spamRepository.addNumber(
                                                phone = inputPhone,
                                                reason = inputReason.ifBlank { "Aggiunto manualmente" },
                                                source = SpamSource.MANUAL
                                            )
                                            inputPhone = ""
                                            inputReason = ""
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.25f)),
                                modifier = Modifier.weight(1f).border(1.dp, AmadeusGreen, RoundedCornerShape(4.dp)),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text("Aggiungi", color = AmadeusGreen, fontFamily = FontFamily.Monospace)
                            }

                            Button(
                                onClick = { csvPickerLauncher.launch("*/*") },
                                colors = ButtonDefaults.buttonColors(containerColor = TerminalGreen.copy(alpha = 0.25f)),
                                modifier = Modifier.weight(1f).border(1.dp, TerminalGreen, RoundedCornerShape(4.dp)),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, tint = TerminalGreen, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Importa CSV", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }

                        importStatusMessage?.let { msg ->
                            Text(text = msg, color = MoodSmug, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }

            // ── Section 7: Blacklisted Numbers List ───────────────────────────
            item {
                Text(
                    text = "NUMERI BLOCCATI (${blacklistEntries.size})",
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }

            if (blacklistEntries.isEmpty()) {
                item {
                    Text(
                        text = "Nessun numero in blacklist. Importa un file CSV o aggiungi numeri per proteggerti dai call center.",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            } else {
                items(blacklistEntries, key = { it.id }) { entry ->
                    BlacklistEntryRow(
                        entry = entry,
                        onDelete = {
                            coroutineScope.launch {
                                spamRepository.removeById(entry.id)
                            }
                        }
                    )
                }
            }

            item {
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun GeminiSettingsSection(viewModel: MainViewModel) {
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()
    val apiKeyMasked by viewModel.apiKeyMasked.collectAsStateWithLifecycle()
    val hasApiKey by viewModel.hasApiKeyState.collectAsStateWithLifecycle()
    val apiStatus by viewModel.apiConnectionStatus.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingApiConnection.collectAsStateWithLifecycle()

    var draftKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var primaryModel by remember(audioSettings.geminiPrimaryModel) {
        mutableStateOf(audioSettings.geminiPrimaryModel)
    }
    var fallbackModel by remember(audioSettings.geminiFallbackModel) {
        mutableStateOf(audioSettings.geminiFallbackModel)
    }
    var customModel by remember(audioSettings.geminiCustomModel) {
        mutableStateOf(audioSettings.geminiCustomModel)
    }

    Text(
        text = "1. MOTORE GEMINI API (BYOK & MODELLI)",
        color = TerminalGreen,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp
    )
    Spacer(Modifier.height(8.dp))

    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (hasApiKey && !apiKeyMasked.isNullOrBlank()) {
                    "Chiave cifrata in Keystore2: $apiKeyMasked"
                } else {
                    "Nessuna chiave API configurata"
                },
                color = if (hasApiKey) TerminalGreen else WarningAmber,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )

            OutlinedTextField(
                value = draftKey,
                onValueChange = { draftKey = it },
                label = { Text("Chiave API Gemini", color = AmadeusGreen, fontSize = 11.sp) },
                placeholder = { Text("Incolla nuova chiave Google AI Studio...", fontSize = 11.sp) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Mostra chiave",
                            tint = AmadeusGreen
                        )
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = AmadeusGreen,
                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (draftKey.isNotBlank()) {
                            viewModel.saveApiKey(draftKey)
                            draftKey = ""
                        }
                        viewModel.updateGeminiModels(primaryModel, fallbackModel, customModel)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Salva", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }

                if (hasApiKey) {
                    OutlinedButton(
                        onClick = { viewModel.clearApiKey() },
                        modifier = Modifier.weight(0.9f)
                    ) {
                        Text("Rimuovi", color = ErrorRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }

                Button(
                    enabled = !isTesting,
                    onClick = {
                        val effectiveModel = customModel.trim().ifBlank { primaryModel }
                        if (draftKey.isNotBlank()) {
                            viewModel.saveApiKey(draftKey)
                        }
                        viewModel.updateGeminiModels(primaryModel, fallbackModel, customModel)
                        viewModel.testGeminiConnection(
                            draftKey = draftKey.takeIf { it.isNotBlank() },
                            draftModel = effectiveModel
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen, contentColor = DeepBlack),
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = if (isTesting) "Test..." else "Test API",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }

            if (!apiStatus.isNullOrBlank()) {
                Text(
                    text = apiStatus.orEmpty(),
                    color = if (apiStatus!!.startsWith("Connesso") || apiStatus!!.startsWith("Chiave salvata")) {
                        TerminalGreen
                    } else {
                        WarningAmber
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }

            Text(
                text = "Modello primario (default: ${AudioSettingsRepository.DEFAULT_GEMINI_PRIMARY_MODEL}):",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AudioSettingsRepository.PRESET_GEMINI_MODELS.forEach { preset ->
                    val selected = primaryModel == preset && customModel.isBlank()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) AmadeusGreen.copy(alpha = 0.16f) else CardSurface,
                                RoundedCornerShape(4.dp)
                            )
                            .border(
                                1.dp,
                                if (selected) AmadeusGreen else AmadeusGreen.copy(alpha = 0.25f),
                                RoundedCornerShape(4.dp)
                            )
                            .clickable {
                                primaryModel = preset
                                customModel = ""
                                viewModel.updateGeminiModels(preset, fallbackModel, "")
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = preset,
                            color = if (selected) AmadeusGreen else Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                        if (selected) {
                            Text("ATTIVO", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                    }
                }
            }

            Text(
                text = "Modello di riserva per HTTP 429/503. Se coincide con il principale, il secondo tentativo è disattivato.",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioSettingsRepository.PRESET_GEMINI_MODELS.forEach { fb ->
                    FilterChip(
                        selected = fallbackModel == fb,
                        onClick = {
                            fallbackModel = fb
                            viewModel.updateGeminiModels(primaryModel, fb, customModel)
                        },
                        label = { Text(fb, fontFamily = FontFamily.Monospace, fontSize = 10.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedTextField(
                value = customModel,
                onValueChange = { customModel = it },
                label = { Text("Modello personalizzato (opzionale)", color = AmadeusGreen, fontSize = 11.sp) },
                placeholder = { Text("ID del modello Gemini", fontSize = 11.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = AmadeusGreen,
                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun VoiceSettingsSection(viewModel: MainViewModel) {
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()
    val onnxVoices by viewModel.onnxVoices.collectAsStateWithLifecycle()
    val hasSharedEspeak by viewModel.hasSharedEspeakData.collectAsStateWithLifecycle()
    val androidVoices by viewModel.androidVoices.collectAsStateWithLifecycle()
    val voiceStatus by viewModel.voiceStatusMessage.collectAsStateWithLifecycle()

    var pendingTokensVoiceId by remember { mutableStateOf<String?>(null) }
    var voiceToRename by remember { mutableStateOf<OnnxVoiceEntry?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    val zipBundlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importOnnxZipUri(uri)
    }
    val onnxFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importOnnxFileUri(uri, null)
    }
    val tokensOrJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetId = pendingTokensVoiceId
        if (uri != null && targetId != null) {
            viewModel.importTokensOrJsonUri(uri, targetId)
        }
        pendingTokensVoiceId = null
    }
    val espeakZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSharedEspeakZipUri(uri)
    }

    Text(
        text = "2. VOCE DI KURISU (ONNX PIPER/VITS & ANDROID TTS)",
        color = TerminalGreen,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp
    )
    Spacer(Modifier.height(8.dp))

    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isAndroid = audioSettings.voiceEngineChoice == VoiceEngineChoice.ANDROID_TTS
                FilterChip(
                    selected = isAndroid,
                    onClick = { viewModel.selectVoiceEngine(VoiceEngineChoice.ANDROID_TTS) },
                    label = { Text("Android TTS (Sistema)", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = !isAndroid,
                    onClick = { viewModel.selectVoiceEngine(VoiceEngineChoice.ONNX_LOCAL) },
                    label = { Text("ONNX Locale (.onnx)", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
            }

            // ── ONNX Library & SAF Importers ──────────────────────────────────
            Text(
                text = "Libreria Voci ONNX Locale (filesDir/voices/)",
                color = AmadeusGreen,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )

            Text(
                text = "espeak-ng-data condiviso: ${if (hasSharedEspeak) "Presente ✓" else "Non importato (necessario per voci Piper)"}",
                color = if (hasSharedEspeak) TerminalGreen else WarningAmber,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { zipBundlePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Importa .zip", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = { onnxFilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Importa .onnx", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = { espeakZipPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("espeak .zip", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
            }

            if (onnxVoices.isEmpty()) {
                Text(
                    text = "Nessuna voce .onnx locale caricata. Importa un archivio .zip (o file .onnx + tokens.txt / .onnx.json).",
                    color = Color.Gray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            } else {
                onnxVoices.forEach { entry ->
                    val active = audioSettings.voiceEngineChoice == VoiceEngineChoice.ONNX_LOCAL &&
                        audioSettings.activeOnnxVoiceId == entry.id
                    val statusColor = when (entry.status) {
                        OnnxVoiceStatus.READY -> TerminalGreen
                        else -> WarningAmber
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (active) AmadeusGreen.copy(alpha = 0.14f) else Color(0xFF081008),
                                RoundedCornerShape(6.dp)
                            )
                            .border(
                                1.dp,
                                if (active) AmadeusGreen else AmadeusGreen.copy(alpha = 0.25f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    color = if (active) AmadeusGreen else Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "${entry.statusLabel()} · ${(entry.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)} MB",
                                    color = statusColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = {
                                        voiceToRename = entry
                                        renameDraft = entry.name
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Rinomina", tint = AmadeusGreen, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { viewModel.deleteOnnxVoice(entry.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Elimina", tint = ErrorRed, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pendingTokensVoiceId = entry.id
                                    tokensOrJsonPicker.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = if (entry.tokensPath == null) "+ tokens/.onnx.json" else "Aggiorna tokens",
                                    color = TerminalGreen,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            }
                            Button(
                                onClick = { viewModel.selectVoiceEngine(VoiceEngineChoice.ONNX_LOCAL, entry.id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (active) AmadeusGreen else AmadeusGreen.copy(alpha = 0.25f),
                                    contentColor = if (active) DeepBlack else AmadeusGreen
                                ),
                                modifier = Modifier.weight(0.8f)
                            ) {
                                Text(
                                    text = if (active) "Attiva ✓" else "Usa voce",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = AmadeusGreen.copy(alpha = 0.2f))

            // ── Android System Voices ─────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Voci Android di Sistema (${androidVoices.size})",
                    color = AmadeusGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                IconButton(onClick = { viewModel.refreshVoicesList() }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Aggiorna voci Android", tint = TerminalGreen, modifier = Modifier.size(16.dp))
                }
            }

            if (androidVoices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidVoices.take(8).forEach { voice ->
                        val selected = audioSettings.voiceEngineChoice == VoiceEngineChoice.ANDROID_TTS &&
                            audioSettings.androidTtsVoiceName == voice.name
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (selected) AmadeusGreen.copy(alpha = 0.16f) else Color(0xFF081008),
                                    RoundedCornerShape(4.dp)
                                )
                                .border(
                                    1.dp,
                                    if (selected) AmadeusGreen else AmadeusGreen.copy(alpha = 0.2f),
                                    RoundedCornerShape(4.dp)
                                )
                                .clickable { viewModel.selectAndroidVoice(voice.name) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = voice.name.take(32),
                                color = if (selected) AmadeusGreen else Color.White,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Text(
                                text = if (voice.isNetworkConnectionRequired) "${voice.localeTag} (Net)" else voice.localeTag,
                                color = Color.Gray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }

            // ── Common Pitch & Speech Rate Sliders ────────────────────────────
            var pitchSlider by remember(audioSettings.ttsPitch) { mutableFloatStateOf(audioSettings.ttsPitch) }
            var rateSlider by remember(audioSettings.ttsSpeechRate) { mutableFloatStateOf(audioSettings.ttsSpeechRate) }

            Text(
                text = "Tono (Pitch): ${"%.2f".format(pitchSlider)}x (Android TTS)",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            Slider(
                value = pitchSlider,
                onValueChange = { pitchSlider = it },
                onValueChangeFinished = { viewModel.setTtsPitchAndRate(pitchSlider, rateSlider) },
                valueRange = AudioSettingsRepository.MIN_TTS_PITCH..AudioSettingsRepository.MAX_TTS_PITCH,
                colors = SliderDefaults.colors(thumbColor = AmadeusGreen, activeTrackColor = AmadeusGreen)
            )

            Text(
                text = "Velocità (Speech Rate): ${"%.2f".format(rateSlider)}x",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            Slider(
                value = rateSlider,
                onValueChange = { rateSlider = it },
                onValueChangeFinished = { viewModel.setTtsPitchAndRate(pitchSlider, rateSlider) },
                valueRange = AudioSettingsRepository.MIN_TTS_SPEECH_RATE..AudioSettingsRepository.MAX_TTS_SPEECH_RATE,
                colors = SliderDefaults.colors(thumbColor = AmadeusGreen, activeTrackColor = AmadeusGreen)
            )

            Button(
                onClick = { viewModel.testVoicePlayback() },
                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.22f)),
                modifier = Modifier.fillMaxWidth().border(1.dp, AmadeusGreen, RoundedCornerShape(4.dp)),
                shape = RoundedCornerShape(4.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = AmadeusGreen, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Testa Voce Attiva", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            if (!voiceStatus.isNullOrBlank()) {
                Text(
                    text = voiceStatus.orEmpty(),
                    color = WarningAmber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
        }
    }

    voiceToRename?.let { target ->
        AlertDialog(
            onDismissRequest = { voiceToRename = null },
            containerColor = DeepBlack,
            title = { Text("Rinomina voce ONNX", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 15.sp) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = AmadeusGreen,
                        unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameOnnxVoice(target.id, renameDraft)
                        voiceToRename = null
                    }
                ) {
                    Text("Salva", color = AmadeusGreen, fontFamily = FontFamily.Monospace)
                }
            },
            dismissButton = {
                TextButton(onClick = { voiceToRename = null }) {
                    Text("Annulla", color = Color.Gray, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }
}

@Composable
private fun PersonaAndProfileSection(
    viewModel: MainViewModel,
    reactionDelayMs: Long,
    onReactionDelayChange: (Long) -> Unit
) {
    val profile by viewModel.userProfile.collectAsStateWithLifecycle()
    var userName by remember(profile.userName) { mutableStateOf(profile.userName) }
    var userBio by remember(profile.userBio) { mutableStateOf(profile.userBio) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    Text(
        text = "3. PERSONALITÀ KURISU & PROFILO UTENTE",
        color = TerminalGreen,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp
    )
    Spacer(Modifier.height(8.dp))

    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Persona canonica attiva: Amadeus Makise Kurisu (Viktor Chondria / Lab Member 004, Steins;Gate 0). Il profilo locale è inserito in [PROFILO UTENTE] solo se compilato.",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )

            OutlinedTextField(
                value = userName,
                onValueChange = {
                    if (it.length <= UserProfileRepository.MAX_USER_NAME_CHARS) {
                        userName = it
                        savedMsg = null
                    }
                },
                label = { Text("Nome o nickname per Kurisu", color = AmadeusGreen, fontSize = 11.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = AmadeusGreen,
                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = userBio,
                onValueChange = {
                    if (it.length <= UserProfileRepository.MAX_USER_BIO_CHARS) {
                        userBio = it
                        savedMsg = null
                    }
                },
                label = { Text("Chi sei / passioni / progetti / stile preferito", color = AmadeusGreen, fontSize = 11.sp) },
                minLines = 4,
                maxLines = 8,
                supportingText = {
                    Text(
                        text = "${userBio.length} / ${UserProfileRepository.MAX_USER_BIO_CHARS} caratteri",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = AmadeusGreen,
                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = {
                    viewModel.saveUserProfile(userName, userBio)
                    savedMsg = "Profilo salvato localmente ✓"
                },
                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.22f)),
                modifier = Modifier.fillMaxWidth().border(1.dp, AmadeusGreen, RoundedCornerShape(4.dp)),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text("Salva Profilo Utente", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            if (!savedMsg.isNullOrBlank()) {
                Text(text = savedMsg.orEmpty(), color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }

    Spacer(Modifier.height(10.dp))

    ReactionDelayCard(
        reactionDelayMs = reactionDelayMs,
        onReactionDelayChange = onReactionDelayChange
    )
}

@Composable
private fun ReactionDelayCard(
    reactionDelayMs: Long,
    onReactionDelayChange: (Long) -> Unit
) {
    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        var sliderMs by remember(reactionDelayMs) {
            mutableFloatStateOf(reactionDelayMs.toFloat())
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Finestra reazione pre-voce (REACTION_DELAY_MS)",
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${sliderMs.toLong()} ms",
                    color = AmadeusGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "Mostra la posa/espressione statica prima della voce mentre il TTS sintetizza la prima frase in parallelo (0–3000 ms).",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )

            Slider(
                value = sliderMs,
                onValueChange = { raw ->
                    val snapped = (Math.round(raw / 100f) * 100f).coerceIn(
                        AudioSettingsRepository.MIN_REACTION_DELAY_MS.toFloat(),
                        AudioSettingsRepository.MAX_REACTION_DELAY_MS.toFloat()
                    )
                    sliderMs = snapped
                },
                onValueChangeFinished = {
                    onReactionDelayChange(sliderMs.toLong())
                },
                valueRange = AudioSettingsRepository.MIN_REACTION_DELAY_MS.toFloat()..
                    AudioSettingsRepository.MAX_REACTION_DELAY_MS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = AmadeusGreen,
                    activeTrackColor = AmadeusGreen,
                    inactiveTrackColor = AmadeusGreen.copy(alpha = 0.25f)
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = {
                        val def = AudioSettingsRepository.DEFAULT_REACTION_DELAY_MS
                        sliderMs = def.toFloat()
                        onReactionDelayChange(def)
                    }
                ) {
                    Text(
                        text = "Ripristina 2200 ms",
                        color = TerminalGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantSandboxSection(viewModel: MainViewModel) {
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()

    Text(
        text = "4. MODALITÀ ASSISTENTE & SANDBOX",
        color = TerminalGreen,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp
    )
    Spacer(Modifier.height(8.dp))

    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Disabilita tutti gli intenti/azioni automatiche sul telefono (sveglie, timer, app, torcia) lasciando solo dialogo e calcoli.",
                        color = Color.LightGray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
                Switch(
                    checked = audioSettings.zeroActionSandboxEnabled,
                    onCheckedChange = { viewModel.setZeroActionSandbox(it) }
                )
            }

            HorizontalDivider(color = AmadeusGreen.copy(alpha = 0.2f))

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
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Esegue in locale senza consumare quota Gemini: che ore sono, che giorno è, calcoli aritmetici e accendi/spegni torcia.",
                        color = Color.LightGray,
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

@Composable
private fun PermissionRow(title: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        Text(
            text = if (granted) "ATTIVO" else "ASSENTE",
            color = if (granted) TerminalGreen else ErrorRed,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun BlacklistEntryRow(entry: SpamBlacklist, onDelete: () -> Unit) {
    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.phoneNumber,
                    color = AmadeusGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = "${entry.reason} (Bloccata ${entry.blockCount} volte)",
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
            IconButton(onClick = onDelete) {
                Icon(imageVector = Icons.Default.Delete, contentDescription = "Elimina", tint = ErrorRed)
            }
        }
    }
}

private fun checkPerm(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) == PermissionChecker.PERMISSION_GRANTED
}
