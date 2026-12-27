package com.amadeus.kurisu.ui.screens.main

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.R
import com.amadeus.kurisu.assets.KurisuFrameCache
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import com.amadeus.kurisu.ui.components.KurisuHdAvatarStage
import com.amadeus.kurisu.ui.components.MoodIndicator
import com.amadeus.kurisu.ui.components.NovelSubtitles
import com.amadeus.kurisu.ui.components.TelemetryBar
import com.amadeus.kurisu.ui.components.WaveformVisualizer
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.theme.AmadeusGreen
import com.amadeus.kurisu.ui.theme.CardSurface
import com.amadeus.kurisu.ui.theme.DeepBlack
import com.amadeus.kurisu.ui.theme.ErrorRed
import com.amadeus.kurisu.ui.theme.TerminalGreen
import com.amadeus.kurisu.ui.theme.WarningAmber
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainScreen(
    viewModel: MainViewModel = hiltViewModel(),
    frameCache: KurisuFrameCache? = null,
    onNavigateToPermissions: () -> Unit,
    onNavigateToCall: () -> Unit = {},
    backup: com.amadeus.kurisu.core.export.PortableBackup,
    onNavigateToMyNotes: (tabIndex: Int, calendarView: Boolean) -> Unit = { _, _ -> },
    onDisconnectSession: () -> Unit = {},
) {
    val uiState       by viewModel.uiState.collectAsStateWithLifecycle()
    val visualState   by viewModel.visualState.collectAsStateWithLifecycle()
    val visualTarget  by viewModel.visualTarget.collectAsStateWithLifecycle()
    val pose          by viewModel.currentPose.collectAsStateWithLifecycle()
    val mood          by viewModel.currentMood.collectAsStateWithLifecycle()
    val subtitle      by viewModel.currentSubtitle.collectAsStateWithLifecycle()
    val memStats      by viewModel.memoryStats.collectAsStateWithLifecycle()
    val waveform      by viewModel.waveformData.collectAsStateWithLifecycle()
    val avatarBitmap  by viewModel.avatarBitmap.collectAsStateWithLifecycle()
    val realCallIn    by viewModel.isRealCallIncoming.collectAsStateWithLifecycle()
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()
    val patience      by viewModel.patience.collectAsStateWithLifecycle()
    val activeVoice   by viewModel.activeVoiceName.collectAsStateWithLifecycle()
    val speakerName   by viewModel.lastSpeakerName.collectAsStateWithLifecycle()
    var search by remember { mutableStateOf("") }
    val sessions = remember(search) { viewModel.searchChats(search) }
    val chatSessions by sessions.collectAsStateWithLifecycle(initialValue = emptyList())
    var readChat by remember { mutableStateOf(false) }
    if (readChat) ChatReader(viewModel) { readChat = false }
    val activeSession by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val voiceStatus   by viewModel.voiceStatusMessage.collectAsStateWithLifecycle()

    var showRoutine by remember { mutableStateOf(false) }
    RoutineDialogs(viewModel, showRoutine) { showRoutine = false }
    var showClock by remember { mutableStateOf(false) }
    if (showClock) ClockDialog(viewModel) { showClock = false }
    var showBackup by remember { mutableStateOf(false) }
    if (showBackup) BackupDialog(backup) { showBackup = false }
    var inputText by remember(activeSession) { mutableStateOf("") }
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(draft) {
        draft?.let {
            inputText = listOf(inputText, it).filter(String::isNotBlank).joinToString("\n")
            viewModel.consumeDraft()
        }
    }
    var sessionToDelete by remember { mutableStateOf<ChatSessionEntity?>(null) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    BackHandler {
        if (drawerState.isOpen) {
            coroutineScope.launch { drawerState.close() }
        } else {
            onDisconnectSession()
        }
    }

    val micColor = when (uiState) {
        is UiState.Idle       -> AmadeusGreen
        is UiState.Listening  -> ErrorRed
        is UiState.Processing -> WarningAmber
        is UiState.Speaking   -> AmadeusGreen
        is UiState.Error      -> ErrorRed
    }

    val infiniteTransition = rememberInfiniteTransition(label = "mic-pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue  = 1.16f,
        animationSpec = InfiniteRepeatableSpec(
            animation  = tween(600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse-scale",
    )
    val micScale = if (uiState is UiState.Listening) pulseScale else 1f

    val dotColor = when (visualState) {
        KurisuVisualState.IDLE            -> TerminalGreen
        KurisuVisualState.LISTENING       -> ErrorRed
        KurisuVisualState.THINKING        -> WarningAmber
        KurisuVisualState.REACTING        -> WarningAmber
        KurisuVisualState.SPEAKING        -> AmadeusGreen
        KurisuVisualState.POST_SPEAK_HOLD -> TerminalGreen
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = DeepBlack,
                modifier = Modifier
                    .width(304.dp)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.dp, AmadeusGreen.copy(alpha = 0.25f))
                        .padding(14.dp)
                ) {
                    Text(
                        text = "◈ CRONOLOGIA CHAT",
                        color = AmadeusGreen,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    androidx.compose.material3.TextButton(onClick = { showBackup = true }) {
                        Text("Backup e ripristino", color = TerminalGreen)
                    }
                    Text(
                        text = "Sessioni cifrate su SQLCipher",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )

                    Spacer(Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = {
                            viewModel.startNewConversation()
                            coroutineScope.launch { drawerState.close() }
                        },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = AmadeusGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Nuova conversazione",
                            color = AmadeusGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    OutlinedButton(
                        onClick = {
                            coroutineScope.launch { drawerState.close() }
                            onNavigateToMyNotes(0, false)
                        },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Le mie note & impegni",
                            color = TerminalGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = AmadeusGreen.copy(alpha = 0.25f)
                    )

                    OutlinedTextField(search, { search = it }, singleLine = true,
                        label = { Text("Cerca nelle chat") }, modifier = Modifier.fillMaxWidth())
                    if (chatSessions.isEmpty()) {
                        Text(
                            text = if (search.isNotBlank()) "Nessun risultato" else "Nessuna conversazione salvata. Invia un messaggio a Kurisu per iniziare.",
                            color = Color.Gray,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        val dateFormatter = remember { SimpleDateFormat("dd/MM HH:mm", Locale.ITALIAN) }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(chatSessions, key = { it.id }) { session ->
                                val selected = session.id == activeSession
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (selected) AmadeusGreen.copy(alpha = 0.16f) else CardSurface,
                                            RoundedCornerShape(6.dp)
                                        )
                                        .border(
                                            1.dp,
                                            if (selected) AmadeusGreen else AmadeusGreen.copy(alpha = 0.2f),
                                            RoundedCornerShape(6.dp)
                                        )
                                        .clickable {
                                            viewModel.selectChatSession(session.id)
                                            readChat = true
                                            coroutineScope.launch { drawerState.close() }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.title,
                                            color = if (selected) AmadeusGreen else Color.White,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (session.preview.isNotBlank()) {
                                            Text(
                                                text = session.preview,
                                                color = Color.LightGray,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = dateFormatter.format(Date(session.updatedAt)),
                                            color = Color.Gray,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 9.sp
                                        )
                                    }

                                    IconButton(
                                        onClick = { sessionToDelete = session },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Elimina chat",
                                            tint = ErrorRed.copy(alpha = 0.85f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DeepBlack)
                .crtScanlines(alpha = 0.08f),
        ) {
        // ── Layer 0: Shared Amadeus HD Background ─────────────────────────────
        Image(
            painter = painterResource(id = R.drawable.bg_amadeus),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
        )

        // ── Layer 1: Centered HD Kurisu anchored toward bottom behind HUD ─────
        KurisuHdAvatarStage(
            visualTarget = visualTarget,
            frameCache = frameCache,
            fallbackBitmap = avatarBitmap,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .align(Alignment.BottomCenter)
                .padding(bottom = 112.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { viewModel.onAvatarTap() }
                ),
        )

        // ── Layer 2: Top Header & Discrete Telemetry Badges ───────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xCC050A05),
                            Color(0x66050A05),
                            Color.Transparent
                        )
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = { coroutineScope.launch { drawerState.open() } },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Apri cronologia chat",
                            tint = AmadeusGreen,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(color = dotColor, shape = CircleShape),
                    )
                    Text(
                        text = "◈ AMADEUS",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = AmadeusGreen,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onNavigateToCall) {
                        Text(
                            "☎ CALL",
                            color = TerminalGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                    IconButton(onClick = onNavigateToPermissions) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Pannello Laboratorio",
                            tint = AmadeusGreen,
                        )
                    }
                    IconButton(onClick = onDisconnectSession) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Disconnetti sessione",
                            tint = WarningAmber,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                MoodIndicator(mood = mood, pose = pose)
                Text(
                    text = "PAZ:$patience%",
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
                if (!speakerName.isNullOrBlank()) {
                    Text(
                        text = "ID:$speakerName",
                        color = AmadeusGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    )
                }
            }

            if (realCallIn) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "⚠ CHIAMATA REALE IN ARRIVO — AUDIO IN PAUSA",
                    color = ErrorRed,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .background(Color(0xCC1E0505), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        // ── Layer 3: Bottom Semi-transparent Subtitles, Waveform & Controls ───
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            if (!voiceStatus.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xDD1A1204))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = voiceStatus.orEmpty(),
                        color = WarningAmber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { viewModel.clearVoiceStatusMessage() },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Chiudi avviso voce",
                            tint = WarningAmber,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            // Semi-transparent Visual Novel Subtitles
            NovelSubtitles(text = subtitle)

            // Discrete live waveform fed by TTS / Mic RMS amplitude
            WaveformVisualizer(
                amplitudes = waveform,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(Color(0xCC0A150A)),
            )

            // Quick Audio Controls Strip (scrollable horizontally; Cloud-clean when CLOUD_API is active)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xD8050A05))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuickAudioChip(label = "CHAT", active = true, onClick = { readChat = true })
                QuickAudioChip(label = if (audioSettings.reviewSpeech) "RIVEDI E INVIA" else "SOLO AUDIO",
                    active = !audioSettings.reviewSpeech, onClick = viewModel::toggleReview)
                if (audioSettings.aiEngineMode == AiEngineMode.CLOUD_API) {
                    QuickAudioChip(
                        label = "CLOUD API",
                        active = true,
                        activeColor = AmadeusGreen,
                        onClick = { viewModel.announceCloudAndPrivacyStatus() },
                    )
                    QuickAudioChip(
                        label = if (audioSettings.silentModeEnabled) "SIL" else "PUB",
                        active = audioSettings.silentModeEnabled,
                        activeColor = WarningAmber,
                        onClick = { viewModel.toggleSilentMode() },
                    )
                    QuickAudioChip(
                        label = "VOCE:${if (activeVoice.startsWith("ONNX")) "ONNX" else "IT"}",
                        active = !audioSettings.silentModeEnabled,
                        onClick = { viewModel.cycleVoiceProfile() },
                    )
                    if (uiState is UiState.Speaking || uiState is UiState.Processing) {
                        QuickAudioChip(
                            label = "STOP",
                            active = true,
                            activeColor = ErrorRed,
                            onClick = { viewModel.onStopTts() },
                        )
                    }
                } else {
                    QuickAudioChip(
                        label = if (audioSettings.wakeWordEnabled) "KWS:ON" else "KWS:OFF",
                        active = audioSettings.wakeWordEnabled,
                        onClick = { viewModel.toggleWakeWord() },
                    )
                    QuickAudioChip(
                        label = if (audioSettings.openEarsEnabled) "OPEN EARS:ON" else "OPEN EARS:OFF",
                        active = audioSettings.openEarsEnabled,
                        onClick = { viewModel.toggleOpenEars() },
                    )
                    QuickAudioChip(
                        label = "ECO 90s",
                        active = false,
                        onClick = { viewModel.triggerSaveEchoBuffer() },
                    )
                    QuickAudioChip(
                        label = if (audioSettings.silentModeEnabled) "SIL" else "PUB",
                        active = audioSettings.silentModeEnabled,
                        activeColor = WarningAmber,
                        onClick = { viewModel.toggleSilentMode() },
                    )
                    QuickAudioChip(
                        label = "VOCE:${activeVoice.take(14)}",
                        active = true,
                        onClick = { viewModel.cycleVoiceProfile() },
                    )
                }
                DocumentAction(viewModel)
                ContactsAction()
                QuickAudioChip(label = "ROUTINE", active = true, onClick = { showRoutine = true })
                QuickAudioChip(label = "SVEGLIE E TIMER", active = true, onClick = { showClock = true })
            }

            // Telemetry bar
            TelemetryBar(
                ramMB = memStats.currentRamUsageMB,
                peakRamMB = memStats.peakRamUsageMB,
                thermalOk = memStats.thermalOk,
                status = visualState.name,
            )

            // Text Input + Mic FAB
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE8050A05))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            "Scrivi a Kurisu...",
                            color = AmadeusGreen.copy(alpha = 0.5f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                    },
                    textStyle = TextStyle(
                        color = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AmadeusGreen,
                        unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f),
                        cursorColor = AmadeusGreen,
                        focusedContainerColor = CardSurface,
                        unfocusedContainerColor = CardSurface,
                    ),
                    modifier = Modifier.weight(1f),
                )

                if (inputText.isNotBlank()) {
                    IconButton(
                        onClick = {
                            viewModel.submitUserMessage(inputText)
                            inputText = ""
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .background(AmadeusGreen.copy(alpha = 0.2f), CircleShape)
                            .border(1.5.dp, AmadeusGreen, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Invia messaggio",
                            tint = AmadeusGreen,
                        )
                    }
                }

                IconButton(
                    onClick = { viewModel.onMicButtonClick() },
                    modifier = Modifier
                        .scale(micScale)
                        .size(52.dp)
                        .background(color = micColor.copy(alpha = 0.15f), shape = CircleShape)
                        .border(width = 2.dp, color = micColor, shape = CircleShape),
                ) {
                    Icon(
                        imageVector = if (uiState is UiState.Speaking) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = "Microfono / Interrompi",
                        tint = micColor,
                        modifier = Modifier.size(25.dp),
                    )
                }
            }
        }
    }
    }

    sessionToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            containerColor = DeepBlack,
            title = {
                Text(
                    text = "Elimina conversazione",
                    color = AmadeusGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Text(
                    text = "Vuoi eliminare definitivamente '${target.title}' dal database cifrato?",
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteChatSession(target.id)
                        sessionToDelete = null
                    }
                ) {
                    Text("Elimina", color = ErrorRed, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) {
                    Text("Annulla", color = AmadeusGreen, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }
}

@Composable
private fun QuickAudioChip(
    label: String,
    active: Boolean,
    activeColor: Color = TerminalGreen,
    onClick: () -> Unit,
) {
    val borderColor = if (active) activeColor else AmadeusGreen.copy(alpha = 0.35f)
    val bgColor = if (active) activeColor.copy(alpha = 0.18f) else CardSurface
    val textColor = if (active) activeColor else Color.LightGray

    Box(
        modifier = Modifier
            .background(bgColor, RoundedCornerShape(4.dp))
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = textColor,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            fontSize = 10.sp,
        )
    }
}
