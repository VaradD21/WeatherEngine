package com.weatherengine.app.data.model

import com.weatherengine.app.data.openmeteo.OpenMeteoAirQualityResponse
import com.weatherengine.app.data.openmeteo.OpenMeteoForecastResponse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class SignupRequest(
    val email: String,
    val password: String,
    val username: String? = null,
    val phoneNumber: String? = null
)

@Serializable
data class HealthProfileDto(
    val hasAsthma: Boolean = false,
    val hasAllergies: Boolean = false,
    val hasSkinSensitivity: Boolean = false,
    val hasMigraines: Boolean = false,
    val hasJointPain: Boolean = false,
    val hasHeatSensitivity: Boolean = false,
    val aqiThreshold: Int = 100,
    val uvThreshold: Int = 6,
    val humidityThreshold: Int = 70,
    val pollenThreshold: String = "MODERATE",
    val alertsEnabled: Boolean = true
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String
)

@Serializable
data class AuthResponse(
    val userId: Long? = null,
    val email: String,
    val token: String
)

@Serializable
data class UserPreferencesDto(
    val widgetOrder: List<String> = emptyList(),
    val disabledWidgets: Set<String> = emptySet(),
    val defaultScreen: String = "home",
    val temperatureUnit: String = "CELSIUS",
    val schoolStart: String = "08:00",
    val schoolEnd: String = "15:00",
    val simulationOptIn: Boolean = false,
    val updatedAt: String? = null
)

@Serializable
data class HomepageResponse(
    val widgets: List<WidgetDto> = emptyList(),
    val message: String? = null,
    val preferences: UserPreferencesDto? = null
)

@Serializable
data class WidgetDto(
    val type: String,
    val data: JsonElement
)

@Serializable
data class WeatherBundleDto(
    val forecast: OpenMeteoForecastResponse,
    val airQuality: OpenMeteoAirQualityResponse? = null,
    val fetchedAtMs: Long = 0L
)

@Serializable
data class PersonaDto(
    val code: String,
    val displayName: String
)

@Serializable
data class SetPersonasRequest(
    val personaCodes: List<String>
)

@Serializable
data class RecordLocationRequest(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val timestampMs: Long? = null
)

@Serializable
data class PredictiveWeatherAlertDto(
    val targetHour: Int,
    val targetTimeFormatted: String,
    val predictedLatitude: Double,
    val predictedLongitude: Double,
    val alertType: String,
    val headline: String,
    val message: String,
    val severity: String = "WARNING"
)

@Serializable
data class LocationRecordResponse(
    val status: String,
    val isNewSlice: Boolean,
    val latitude: Double,
    val longitude: Double,
    val recordedAt: String,
    val predictedAlert: PredictiveWeatherAlertDto? = null
)

@Serializable
data class SavedLocationDto(
    val id: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val isPrimary: Boolean = false
)

@Serializable
data class CreateSavedLocationRequest(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val isPrimary: Boolean = false
)

@Serializable
data class ConditionalAlertDto(
    val id: String,
    val locationLabel: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String = "UTC",
    val conditionType: String,
    val thresholdValue: Double? = null,
    val timeWindow: String,
    val startAt: String? = null,
    val endAt: String? = null,
    val contextReason: String? = null,
    val status: String = "ACTIVE",
    val active: Boolean,
    val lastTriggeredAt: String? = null,
    val createdAt: String
)

@Serializable
data class CreateConditionalAlertRequest(
    val locationLabel: String = "Current Location",
    val latitude: Double,
    val longitude: Double,
    val conditionType: String,
    val thresholdValue: Double? = null,
    val timeWindow: String = "TOMORROW"
)

@Serializable
data class NotificationEventDto(
    val id: String,
    val reminderId: String? = null,
    val alertType: String,
    val title: String,
    val message: String,
    val locationLabel: String,
    val isSimulated: Boolean = false,
    val acknowledged: Boolean = false,
    val isRead: Boolean = false,
    val createdAt: String
)

@Serializable
data class AssistantChatRequest(
    val query: String,
    val latitude: Double = 19.0760,
    val longitude: Double = 72.8777,
    val locationLabel: String = "Current Location"
)

@Serializable
data class AssistantChatResponse(
    val intent: String,
    val reply: String,
    val groundedSource: String = "HYBRID_RULES_AND_LIVE_WEATHER",
    val createdReminderId: String? = null,
    val resolvedLocation: String? = null,
    val resolvedDateRange: String? = null,
    val reminderStatus: String? = null,
    val suggestedAction: String? = null
)

