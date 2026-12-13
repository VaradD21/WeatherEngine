package com.weatherengine.app.ui.alerts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.weatherengine.app.core.worker.NotificationSyncWorker
import com.weatherengine.app.data.api.NetworkResult
import com.weatherengine.app.data.local.SettingsStore
import com.weatherengine.app.data.model.ConditionalAlertDto
import com.weatherengine.app.data.model.CreateConditionalAlertRequest
import com.weatherengine.app.data.model.NotificationEventDto
import com.weatherengine.app.data.repository.WeatherEngineRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlertsUiState(
    val reminders: List<ConditionalAlertDto> = emptyList(),
    val notifications: List<NotificationEventDto> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val error: String? = null
)

class AlertsViewModel(
    private val repository: WeatherEngineRepository,
    private val settingsStore: SettingsStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlertsUiState())
    val uiState: StateFlow<AlertsUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val remRes = repository.getReminders()
            val histRes = repository.getNotificationHistory()
            _uiState.update { state ->
                state.copy(
                    reminders = (remRes as? NetworkResult.Success)?.data ?: state.reminders,
                    notifications = (histRes as? NetworkResult.Success)?.data ?: state.notifications,
                    isLoading = false,
                    error = (remRes as? NetworkResult.Failure)?.message
                        ?: (histRes as? NetworkResult.Failure)?.message
                )
            }
        }
    }

    fun createReminder(conditionType: String, timeWindow: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val lat = settingsStore.manualLatFlow.first()
            val lon = settingsStore.manualLonFlow.first()
            val label = settingsStore.homeNameFlow.first()
            when (val res = repository.createReminder(
                CreateConditionalAlertRequest(
                    locationLabel = label,
                    latitude = lat,
                    longitude = lon,
                    conditionType = conditionType,
                    timeWindow = timeWindow
                )
            )) {
                is NetworkResult.Success -> {
                    _uiState.update { it.copy(statusMessage = "Reminder created: ${res.data.conditionType}") }
                    refreshAll()
                }
                is NetworkResult.Failure -> {
                    _uiState.update { it.copy(isLoading = false, error = res.message) }
                }
            }
        }
    }

    fun deleteReminder(id: String) {
        viewModelScope.launch {
            when (val res = repository.deleteReminder(id)) {
                is NetworkResult.Success -> {
                    _uiState.update { it.copy(statusMessage = "Reminder cancelled") }
                    refreshAll()
                }
                is NetworkResult.Failure -> {
                    _uiState.update { it.copy(error = res.message) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(
    viewModel: AlertsViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        NotificationSyncWorker.syncNow(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reminders & Alerts") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        NotificationSyncWorker.syncNow(context)
                        viewModel.refreshAll()
                    }) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync Alerts")
                    }
                    IconButton(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Reminder")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.isLoading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }
            if (state.statusMessage != null) {
                item { Text(state.statusMessage!!, color = MaterialTheme.colorScheme.primary) }
            }
            if (state.error != null) {
                item { Text(state.error!!, color = MaterialTheme.colorScheme.error) }
            }

            item {
                Text("Active Conditional Reminders", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (state.reminders.isEmpty()) {
                item { Text("No reminders yet. Tap + or ask the Voice Assistant.", style = MaterialTheme.typography.bodyMedium) }
            } else {
                items(state.reminders, key = { it.id }) { rem ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${rem.conditionType} • ${rem.locationLabel}", fontWeight = FontWeight.SemiBold)
                                val dateInfo = if (rem.startAt != null) "${rem.startAt.take(10)} → ${rem.endAt?.take(10) ?: ""}" else rem.timeWindow
                                Text("$dateInfo • Status: ${rem.status}", style = MaterialTheme.typography.bodySmall)
                                if (!rem.contextReason.isNullOrBlank()) {
                                    Text("Reason: ${rem.contextReason}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconButton(onClick = { viewModel.deleteReminder(rem.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Cancel Reminder")
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Text("Notification History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (state.notifications.isEmpty()) {
                item { Text("No triggered notifications yet.", style = MaterialTheme.typography.bodyMedium) }
            } else {
                items(state.notifications, key = { it.id }) { event ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (event.isSimulated) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        else CardDefaults.cardColors()
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.padding(end = 10.dp))
                            Column {
                                Text(event.title, fontWeight = FontWeight.Bold)
                                Text(event.message, style = MaterialTheme.typography.bodySmall)
                                Text("${event.locationLabel} • ${event.createdAt}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var selectedCondition by remember { mutableStateOf("HEAVY_RAIN") }
        var selectedWindow by remember { mutableStateOf("TOMORROW") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New Weather Reminder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Condition:")
                    listOf("HEAVY_RAIN", "HIGH_AQI", "EXTREME_HEAT", "THUNDERSTORM", "HIGH_WIND", "FOG_LOW_VISIBILITY").forEach { cond ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedCondition == cond, onClick = { selectedCondition = cond })
                            Text(cond)
                        }
                    }
                    Text("Time Window:")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = selectedWindow == "TODAY", onClick = { selectedWindow = "TODAY" }, label = { Text("TODAY") })
                        FilterChip(selected = selectedWindow == "TOMORROW", onClick = { selectedWindow = "TOMORROW" }, label = { Text("TOMORROW") })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createReminder(selectedCondition, selectedWindow)
                    showCreateDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }
}
