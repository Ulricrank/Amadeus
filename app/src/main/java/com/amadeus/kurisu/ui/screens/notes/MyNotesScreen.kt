package com.amadeus.kurisu.ui.screens.notes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.PhoneCallback
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.data.database.entities.QuickNoteEntity
import com.amadeus.kurisu.data.database.entities.ShoppingItemEntity
import com.amadeus.kurisu.ui.components.AmadeusCard
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.theme.AmadeusGreen
import com.amadeus.kurisu.ui.theme.CardSurface
import com.amadeus.kurisu.ui.theme.DeepBlack
import com.amadeus.kurisu.ui.theme.ErrorRed
import com.amadeus.kurisu.ui.theme.TerminalGreen
import com.amadeus.kurisu.ui.theme.WarningAmber
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun MyNotesScreen(
    viewModel: MainViewModel,
    initialTab: Int = 0,
    initialCalendarView: Boolean = false,
    onNavigateBack: () -> Unit
) {
    val shoppingItems by viewModel.shoppingItems.collectAsStateWithLifecycle()
    val events by viewModel.amadeusEvents.collectAsStateWithLifecycle()
    val quickNotes by viewModel.quickNotes.collectAsStateWithLifecycle()
    val noteExportStatus by viewModel.noteExportStatusMessage.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var useCalendarView by rememberSaveable { mutableStateOf(initialCalendarView) }

    val tabTitles = listOf("Lista della spesa", "I miei impegni", "Note")

    Scaffold(
        containerColor = DeepBlack,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = DeepBlack,
                        titleContentColor = AmadeusGreen
                    ),
                    title = {
                        Text(
                            text = "◈ LE MIE NOTE",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = AmadeusGreen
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
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = DeepBlack,
                    contentColor = AmadeusGreen,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = AmadeusGreen
                        )
                    }
                ) {
                    tabTitles.forEachIndexed { idx, title ->
                        Tab(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            text = {
                                Text(
                                    text = title,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 11.sp,
                                    color = if (selectedTab == idx) AmadeusGreen else Color.LightGray,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .crtScanlines()
        ) {
            when (selectedTab) {
                0 -> ShoppingListTab(
                    items = shoppingItems,
                    onAdd = { viewModel.addShoppingItemManual(it) },
                    onToggle = { id, checked -> viewModel.toggleShoppingItem(id, checked) },
                    onClearChecked = { viewModel.clearCheckedShoppingItems() },
                    onDelete = { viewModel.deleteShoppingItem(it) }
                )

                1 -> EventsAndCalendarTab(
                    events = events,
                    useCalendarView = useCalendarView,
                    onToggleView = { useCalendarView = it },
                    onSaveEvent = { id, title, notes, eventMs, callEnabled, windowStartMs, minM, maxM ->
                        viewModel.saveAmadeusEvent(
                            existingId = id,
                            title = title,
                            notes = notes,
                            eventEpochMillis = eventMs,
                            callReminderEnabled = callEnabled,
                            callWindowStartEpochMillis = windowStartMs,
                            callRandomMinMinutes = minM,
                            callRandomMaxMinutes = maxM
                        )
                    },
                    onToggleCompleted = { id, completed -> viewModel.toggleAmadeusEventCompleted(id, completed) },
                    onDeleteEvent = { viewModel.deleteAmadeusEvent(it) }
                )

                else -> QuickNotesTab(
                    notes = quickNotes,
                    exportStatus = noteExportStatus,
                    onSaveNote = { id, title, content -> viewModel.saveQuickNote(id, title, content) },
                    onDeleteNote = { viewModel.deleteQuickNote(it) },
                    onExportNoteUri = { note, asMarkdown, uri ->
                        viewModel.exportQuickNoteToUri(note, asMarkdown, uri)
                    },
                    onClearExportStatus = { viewModel.clearNoteExportStatus() }
                )
            }
        }
    }
}

@Composable
private fun ShoppingListTab(
    items: List<ShoppingItemEntity>,
    onAdd: (String) -> Unit,
    onToggle: (Long, Boolean) -> Unit,
    onClearChecked: () -> Unit,
    onDelete: (Long) -> Unit
) {
    var newItemText by remember { mutableStateOf("") }
    val checkedCount = items.count { it.isChecked }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newItemText,
                onValueChange = { newItemText = it },
                placeholder = {
                    Text(
                        "Aggiungi alla spesa (es. Latte, Uova)...",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                },
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AmadeusGreen,
                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.5f),
                    cursorColor = AmadeusGreen,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                ),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    if (newItemText.isNotBlank()) {
                        onAdd(newItemText)
                        newItemText = ""
                    }
                },
                modifier = Modifier
                    .size(46.dp)
                    .background(AmadeusGreen.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
                    .border(1.dp, AmadeusGreen, RoundedCornerShape(6.dp))
            ) {
                Icon(Icons.Default.Add, contentDescription = "Aggiungi articolo", tint = AmadeusGreen)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Articoli: ${items.size} (${items.size - checkedCount} da prendere)",
                color = TerminalGreen,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            OutlinedButton(
                onClick = onClearChecked,
                enabled = checkedCount > 0,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = "Svuota presi ($checkedCount)",
                    color = if (checkedCount > 0) WarningAmber else Color.Gray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
        }

        if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Lista della spesa vuota.\nPuoi dire anche: \"Aggiungi latte e uova alla lista della spesa\".",
                    color = Color.Gray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = item.isChecked,
                                onCheckedChange = { onToggle(item.id, it) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AmadeusGreen,
                                    uncheckedColor = AmadeusGreen
                                )
                            )
                            Text(
                                text = item.name,
                                color = if (item.isChecked) Color.Gray else Color.White,
                                textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { onDelete(item.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Elimina", tint = ErrorRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventsAndCalendarTab(
    events: List<AmadeusEventEntity>,
    useCalendarView: Boolean,
    onToggleView: (Boolean) -> Unit,
    onSaveEvent: (Long, String, String, Long, Boolean, Long?, Int, Int) -> Unit,
    onToggleCompleted: (Long, Boolean) -> Unit,
    onDeleteEvent: (Long) -> Unit
) {
    val zoneId = remember { ZoneId.systemDefault() }
    var visibleMonth by remember { mutableStateOf(YearMonth.now(zoneId)) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(zoneId)) }

    var editingEvent by remember { mutableStateOf<AmadeusEventEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Segmented toggle: Elenco | Calendario + Add button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .border(1.dp, AmadeusGreen.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .background(CardSurface, RoundedCornerShape(6.dp))
            ) {
                ViewSegmentButton(
                    icon = Icons.Default.FormatListBulleted,
                    label = "Elenco",
                    selected = !useCalendarView,
                    onClick = { onToggleView(false) }
                )
                ViewSegmentButton(
                    icon = Icons.Default.CalendarMonth,
                    label = "Calendario",
                    selected = useCalendarView,
                    onClick = { onToggleView(true) }
                )
            }

            Button(
                onClick = {
                    editingEvent = null
                    showCreateDialog = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.24f)),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.border(1.dp, AmadeusGreen, RoundedCornerShape(6.dp)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = AmadeusGreen, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Nuovo", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        if (!useCalendarView) {
            if (events.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Nessun impegno salvato.\nUsa '+ Nuovo' o chiedi a Kurisu con 'Amadeus Calling'.",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(events, key = { it.id }) { ev ->
                        EventCardItem(
                            event = ev,
                            zoneId = zoneId,
                            onToggleComplete = { onToggleCompleted(ev.id, it) },
                            onEdit = {
                                editingEvent = ev
                                showCreateDialog = true
                            },
                            onDelete = { onDeleteEvent(ev.id) }
                        )
                    }
                }
            }
        } else {
            // Google Calendar monthly grid
            val eventsByDate = remember(events, zoneId) {
                events.groupBy { Instant.ofEpochMilli(it.eventEpochMillis).atZone(zoneId).toLocalDate() }
            }

            AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { visibleMonth = visibleMonth.minusMonths(1) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.ChevronLeft, contentDescription = "Mese precedente", tint = AmadeusGreen)
                        }
                        val monthLabel = visibleMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN))
                            .replaceFirstChar { it.uppercase() }
                        Text(
                            text = monthLabel,
                            color = AmadeusGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        IconButton(onClick = { visibleMonth = visibleMonth.plusMonths(1) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.ChevronRight, contentDescription = "Mese successivo", tint = AmadeusGreen)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom").forEach { dow ->
                            Text(
                                text = dow,
                                color = Color.Gray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    val firstOfMonth = visibleMonth.atDay(1)
                    val leadingEmpty = (firstOfMonth.dayOfWeek.value - 1) // 0 for Monday
                    val daysInMonth = visibleMonth.lengthOfMonth()
                    val totalCells = leadingEmpty + daysInMonth
                    val rows = (totalCells + 6) / 7
                    val today = LocalDate.now(zoneId)

                    for (r in 0 until rows) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            for (c in 0..6) {
                                val cellIdx = r * 7 + c
                                val dayNum = cellIdx - leadingEmpty + 1
                                if (dayNum in 1..daysInMonth) {
                                    val cellDate = visibleMonth.atDay(dayNum)
                                    val dayEvents = eventsByDate[cellDate].orEmpty()
                                    val isSelected = cellDate == selectedDate
                                    val isToday = cellDate == today
                                    val hasAmadeusCall = dayEvents.any { it.scheduledCallEpochMillis != null && !it.isCompleted && !it.callNotified }

                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(2.dp)
                                            .background(
                                                color = when {
                                                    isSelected -> AmadeusGreen.copy(alpha = 0.25f)
                                                    isToday -> TerminalGreen.copy(alpha = 0.1f)
                                                    else -> Color.Transparent
                                                },
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            .border(
                                                width = if (isSelected) 1.5.dp else if (isToday) 1.dp else 0.dp,
                                                color = if (isSelected) AmadeusGreen else if (isToday) TerminalGreen.copy(alpha = 0.6f) else Color.Transparent,
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            .clickable { selectedDate = cellDate }
                                            .padding(vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = dayNum.toString(),
                                            color = if (isSelected || isToday) Color.White else Color.LightGray,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 12.sp
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .background(
                                                    color = when {
                                                        hasAmadeusCall -> WarningAmber
                                                        dayEvents.isNotEmpty() -> TerminalGreen
                                                        else -> Color.Transparent
                                                    },
                                                    shape = CircleShape
                                                )
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            val dayTitle = selectedDate.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dayTitle.replaceFirstChar { it.uppercase() },
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                TextButton(
                    onClick = {
                        editingEvent = null
                        showCreateDialog = true
                    }
                ) {
                    Text("+ Aggiungi qui", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }

            val selectedDayEvents = eventsByDate[selectedDate].orEmpty()
            if (selectedDayEvents.isEmpty()) {
                Text(
                    text = "Nessun impegno per questa data.",
                    color = Color.Gray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(selectedDayEvents, key = { it.id }) { ev ->
                        EventCardItem(
                            event = ev,
                            zoneId = zoneId,
                            onToggleComplete = { onToggleCompleted(ev.id, it) },
                            onEdit = {
                                editingEvent = ev
                                showCreateDialog = true
                            },
                            onDelete = { onDeleteEvent(ev.id) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        EventEditorDialog(
            initialEvent = editingEvent,
            defaultDate = selectedDate,
            zoneId = zoneId,
            onDismiss = { showCreateDialog = false },
            onSave = { id, title, notes, eventMs, callEnabled, windowStartMs, minM, maxM ->
                onSaveEvent(id, title, notes, eventMs, callEnabled, windowStartMs, minM, maxM)
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun ViewSegmentButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(if (selected) AmadeusGreen.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) AmadeusGreen else Color.Gray, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = if (selected) AmadeusGreen else Color.LightGray,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun EventCardItem(
    event: AmadeusEventEntity,
    zoneId: ZoneId,
    onToggleComplete: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val dt = Instant.ofEpochMilli(event.eventEpochMillis).atZone(zoneId)
    val dateStr = dt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ITALIAN))
    val timeStr = dt.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ITALIAN))

    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = event.isCompleted,
                onCheckedChange = onToggleComplete,
                colors = CheckboxDefaults.colors(checkedColor = AmadeusGreen, uncheckedColor = AmadeusGreen)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "$dateStr · $timeStr",
                    color = TerminalGreen,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
                Text(
                    text = event.title,
                    color = if (event.isCompleted) Color.Gray else Color.White,
                    textDecoration = if (event.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                if (event.notes.isNotBlank()) {
                    Text(
                        text = event.notes,
                        color = Color.LightGray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
                if (event.callReminderEnabled && !event.isCompleted && !event.callNotified) {
                    val callTimeStr = event.scheduledCallEpochMillis?.let { ms ->
                        Instant.ofEpochMilli(ms).atZone(zoneId).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ITALIAN))
                    }.orEmpty()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .background(WarningAmber.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .border(0.8.dp, WarningAmber.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhoneCallback,
                            contentDescription = null,
                            tint = WarningAmber,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = buildString {
                                append(if (callTimeStr.isEmpty()) "Chiamata non programmata" else "AMADEUS CALLING")
                                if (callTimeStr.isNotEmpty()) append(" (~$callTimeStr)")
                                if (event.callNotified) append(" · Inviata")
                            },
                            color = WarningAmber,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp
                        )
                    }
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Modifica impegno", tint = AmadeusGreen, modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "Elimina impegno", tint = ErrorRed, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun EventEditorDialog(
    initialEvent: AmadeusEventEntity?,
    defaultDate: LocalDate,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onSave: (Long, String, String, Long, Boolean, Long?, Int, Int) -> Unit
) {
    val initZoned = initialEvent?.let { Instant.ofEpochMilli(it.eventEpochMillis).atZone(zoneId) }
    val initDate = initZoned?.toLocalDate() ?: defaultDate
    val initTime = initZoned?.toLocalTime() ?: LocalTime.of(19, 30)
    val initWindowTime = initialEvent?.callWindowStartEpochMillis?.let {
        Instant.ofEpochMilli(it).atZone(zoneId).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))
    }.orEmpty()

    var title by remember { mutableStateOf(initialEvent?.title.orEmpty()) }
    var notes by remember { mutableStateOf(initialEvent?.notes.orEmpty()) }
    var dateStr by remember { mutableStateOf(initDate.format(eventDateFormat)) }
    var timeStr by remember { mutableStateOf(initTime.format(DateTimeFormatter.ofPattern("HH:mm"))) }
    var callReminder by remember { mutableStateOf(initialEvent?.callReminderEnabled ?: false) }
    var windowStartTime by remember { mutableStateOf(initWindowTime) }
    var randomMinStr by remember { mutableStateOf((initialEvent?.callRandomMinMinutes ?: 1).toString()) }
    var randomMaxStr by remember { mutableStateOf((initialEvent?.callRandomMaxMinutes ?: 10).toString()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeepBlack,
        title = {
            Text(
                text = if (initialEvent == null) "Nuovo Impegno" else "Modifica Impegno",
                color = AmadeusGreen,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; validationError = null },
                    label = { Text("Titolo", color = AmadeusGreen, fontSize = 11.sp) },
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
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Note (opzionale)", color = AmadeusGreen, fontSize = 11.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = AmadeusGreen,
                        unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dateStr,
                        onValueChange = { dateStr = it; validationError = null },
                        label = { Text("Data (gg/mm/aaaa)", color = AmadeusGreen, fontSize = 10.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AmadeusGreen,
                            unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = timeStr,
                        onValueChange = { timeStr = it; validationError = null },
                        label = { Text("Ora (HH:mm)", color = AmadeusGreen, fontSize = 10.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AmadeusGreen,
                            unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.weight(0.9f)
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
                            text = "Amadeus Calling (Chiamata simulata)",
                            color = WarningAmber,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "Kurisu ti chiama per ricordarti l'impegno.",
                            color = Color.LightGray,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    }
                    Switch(checked = callReminder, onCheckedChange = { callReminder = it })
                }

                if (callReminder) {
                    OutlinedTextField(
                        value = windowStartTime,
                        onValueChange = { windowStartTime = it },
                        label = { Text("Ora base finestra (es. fine lavoro 18:00, opzionale)", color = AmadeusGreen, fontSize = 10.sp) },
                        placeholder = { Text("Vuoto = 15 min prima dell'evento", color = Color.Gray, fontSize = 10.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AmadeusGreen,
                            unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (windowStartTime.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = randomMinStr,
                                onValueChange = { randomMinStr = it.filter(Char::isDigit) },
                                label = { Text("Min (+min)", color = AmadeusGreen, fontSize = 10.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = randomMaxStr,
                                onValueChange = { randomMaxStr = it.filter(Char::isDigit) },
                                label = { Text("Max (+min)", color = AmadeusGreen, fontSize = 10.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = AmadeusGreen,
                                    unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                validationError?.let {
                    Text(text = it, color = ErrorRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleanTitle = title.trim()
                    if (cleanTitle.isEmpty()) {
                        validationError = "Inserisci un titolo."
                        return@TextButton
                    }
                    val parsedDate = runCatching {
                        LocalDate.parse(dateStr.trim(), eventDateFormat)
                    }.getOrElse {
                        validationError = "Formato data non valido (usa gg/mm/aaaa)."
                        return@TextButton
                    }
                    val parsedTime = runCatching {
                        LocalTime.parse(timeStr.trim(), eventTimeFormat)
                    }.getOrElse {
                        validationError = "Formato ora non valido (usa HH:mm)."
                        return@TextButton
                    }

                    val windowMs = if (callReminder && windowStartTime.isNotBlank()) {
                        val wt = runCatching {
                            LocalTime.parse(windowStartTime.trim(), eventTimeFormat)
                        }.getOrElse {
                            validationError = "Formato ora finestra non valido (usa HH:mm)."
                            return@TextButton
                        }
                        LocalDateTime.of(parsedDate, wt).atZone(zoneId).toInstant().toEpochMilli()
                    } else null

                    val minM = (randomMinStr.toIntOrNull() ?: 1).coerceIn(0, 120)
                    val maxM = (randomMaxStr.toIntOrNull() ?: 10).coerceIn(minM, 180)
                    val eventMs = LocalDateTime.of(parsedDate, parsedTime).atZone(zoneId).toInstant().toEpochMilli()

                    onSave(
                        initialEvent?.id ?: 0L,
                        cleanTitle,
                        notes.trim(),
                        eventMs,
                        callReminder,
                        windowMs,
                        minM,
                        maxM
                    )
                }
            ) {
                Text("Salva", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla", color = Color.Gray, fontFamily = FontFamily.Monospace)
            }
        }
    )
}

@Composable
private fun QuickNotesTab(
    notes: List<QuickNoteEntity>,
    exportStatus: String?,
    onSaveNote: (Long, String, String) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onExportNoteUri: (QuickNoteEntity, Boolean, android.net.Uri) -> Unit,
    onClearExportStatus: () -> Unit
) {
    var editingNote by remember { mutableStateOf<QuickNoteEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    var pendingExportNote by remember { mutableStateOf<QuickNoteEntity?>(null) }
    var pendingExportMd by remember { mutableStateOf(false) }
    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val note = pendingExportNote
        val asMd = pendingExportMd
        pendingExportNote = null
        if (uri != null && note != null) {
            onExportNoteUri(note, asMd, uri)
        }
    }
    val exportMdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        val note = pendingExportNote
        val asMd = pendingExportMd
        pendingExportNote = null
        if (uri != null && note != null) {
            onExportNoteUri(note, asMd, uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Note cifrate (${notes.size})",
                color = TerminalGreen,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            Button(
                onClick = {
                    editingNote = null
                    showEditor = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = AmadeusGreen.copy(alpha = 0.24f)),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.border(1.dp, AmadeusGreen, RoundedCornerShape(6.dp)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = AmadeusGreen, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Nuova nota", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        if (!exportStatus.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xDD0A1B0A), RoundedCornerShape(6.dp))
                    .border(0.8.dp, TerminalGreen.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(exportStatus, color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onClearExportStatus) {
                    Text("OK", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }

        if (notes.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Nessuna nota salvata.\nCreane una qui o chiedi a Kurisu di annotare qualcosa.",
                    color = Color.Gray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(notes, key = { it.id }) { note ->
                    val updated = Instant.ofEpochMilli(note.updatedAt)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.ITALIAN))
                    AmadeusCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = note.title,
                                    color = AmadeusGreen,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(updated, color = Color.Gray, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            }
                            if (note.content.isNotBlank()) {
                                Text(
                                    text = note.content,
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        pendingExportNote = note
                                        pendingExportMd = false
                                        exportTxtLauncher.launch(MyNotesRepository.singleNoteExportFileName(note.title, asMarkdown = false))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = TerminalGreen, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(".txt", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        pendingExportNote = note
                                        pendingExportMd = true
                                        exportMdLauncher.launch(MyNotesRepository.singleNoteExportFileName(note.title, asMarkdown = true))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = AmadeusGreen, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(".md", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = {
                                        editingNote = note
                                        showEditor = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Modifica nota", tint = AmadeusGreen, modifier = Modifier.size(17.dp))
                                }
                                IconButton(
                                    onClick = { onDeleteNote(note.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Elimina nota", tint = ErrorRed, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        var title by remember { mutableStateOf(editingNote?.title.orEmpty()) }
        var content by remember { mutableStateOf(editingNote?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            containerColor = DeepBlack,
            title = {
                Text(
                    text = if (editingNote == null) "Nuova Nota" else "Modifica Nota",
                    color = AmadeusGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Titolo", color = AmadeusGreen, fontSize = 11.sp) },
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
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Contenuto", color = AmadeusGreen, fontSize = 11.sp) },
                        minLines = 4,
                        maxLines = 8,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AmadeusGreen,
                            unfocusedBorderColor = AmadeusGreen.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() || content.isNotBlank(),
                    onClick = {
                        onSaveNote(editingNote?.id ?: 0L, title, content)
                        showEditor = false
                    }
                ) {
                    Text("Salva", color = AmadeusGreen, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditor = false }) {
                    Text("Annulla", color = Color.Gray, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }
}

internal val eventDateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)
internal val eventTimeFormat = DateTimeFormatter.ofPattern("H:mm")
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)
