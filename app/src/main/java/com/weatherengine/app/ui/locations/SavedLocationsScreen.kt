package com.weatherengine.app.ui.locations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.weatherengine.app.data.api.NetworkResult
import com.weatherengine.app.data.local.SettingsStore
import com.weatherengine.app.data.model.CreateSavedLocationRequest
import com.weatherengine.app.data.model.SavedLocationDto
import com.weatherengine.app.data.repository.WeatherEngineRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SavedLocationsUiState(
    val locations: List<SavedLocationDto> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val error: String? = null
)

class SavedLocationsViewModel(
    private val repository: WeatherEngineRepository,
    private val settingsStore: SettingsStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(SavedLocationsUiState())
    val uiState: StateFlow<SavedLocationsUiState> = _uiState.asStateFlow()

    init {
        loadLocations()
    }

    fun loadLocations() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val res = repository.getSavedLocations()) {
                is NetworkResult.Success -> _uiState.update { it.copy(locations = res.data, isLoading = false) }
                is NetworkResult.Failure -> _uiState.update { it.copy(isLoading = false, error = res.message) }
            }
        }
    }

    fun addLocation(label: String, lat: Double, lon: Double, isPrimary: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val res = repository.addSavedLocation(CreateSavedLocationRequest(label, lat, lon, isPrimary))) {
                is NetworkResult.Success -> {
                    _uiState.update { it.copy(statusMessage = "Added ${res.data.label}") }
                    loadLocations()
                }
                is NetworkResult.Failure -> _uiState.update { it.copy(isLoading = false, error = res.message) }
            }
        }
    }

    fun setPrimary(id: String) {
        viewModelScope.launch {
            when (val res = repository.setPrimaryLocation(id)) {
                is NetworkResult.Success -> {
                    settingsStore.setManualLocation(res.data.latitude, res.data.longitude)
                    _uiState.update { it.copy(statusMessage = "Primary set to ${res.data.label}") }
                    loadLocations()
                }
                is NetworkResult.Failure -> _uiState.update { it.copy(error = res.message) }
            }
        }
    }

    fun deleteLocation(id: String) {
        viewModelScope.launch {
            when (val res = repository.deleteSavedLocation(id)) {
                is NetworkResult.Success -> {
                    _uiState.update { it.copy(statusMessage = "Location deleted") }
                    loadLocations()
                }
                is NetworkResult.Failure -> _uiState.update { it.copy(error = res.message) }
            }
        }
    }

    fun selectLocation(loc: SavedLocationDto, onSelected: () -> Unit) {
        viewModelScope.launch {
            settingsStore.setManualLocation(loc.latitude, loc.longitude)
            onSelected()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedLocationsScreen(
    viewModel: SavedLocationsViewModel,
    onNavigateBack: () -> Unit,
    onLocationSelected: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Saved Locations") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Location")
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
            if (state.locations.isEmpty() && !state.isLoading) {
                item { Text("No saved locations yet. Tap + to add one.", style = MaterialTheme.typography.bodyMedium) }
            } else {
                items(state.locations, key = { it.id }) { loc ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.selectLocation(loc, onLocationSelected) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(loc.label, fontWeight = FontWeight.Bold)
                                Text("${loc.latitude}, ${loc.longitude}", style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { viewModel.setPrimary(loc.id) }) {
                                Icon(
                                    imageVector = if (loc.isPrimary) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "Set Primary",
                                    tint = if (loc.isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.deleteLocation(loc.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Location")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var label by remember { mutableStateOf("Mumbai") }
        var latStr by remember { mutableStateOf("19.0760") }
        var lonStr by remember { mutableStateOf("72.8777") }
        var isPrimary by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Saved Location") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Label") })
                    OutlinedTextField(value = latStr, onValueChange = { latStr = it }, label = { Text("Latitude") })
                    OutlinedTextField(value = lonStr, onValueChange = { lonStr = it }, label = { Text("Longitude") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isPrimary, onCheckedChange = { isPrimary = it })
                        Text("Set as Primary")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val lat = latStr.toDoubleOrNull()
                    val lon = lonStr.toDoubleOrNull()
                    if (label.isNotBlank() && lat != null && lon != null) {
                        viewModel.addLocation(label.trim(), lat, lon, isPrimary)
                        showAddDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }
}
