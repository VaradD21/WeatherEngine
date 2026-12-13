package com.weatherengine.app.data.repository

import com.weatherengine.app.core.ErrorUtils
import com.weatherengine.app.data.api.ApiService
import com.weatherengine.app.data.api.FailureKind
import com.weatherengine.app.data.api.NetworkResult
import com.weatherengine.app.data.local.SettingsStore
import com.weatherengine.app.data.model.AuthResponse
import com.weatherengine.app.data.model.HealthProfileDto
import com.weatherengine.app.data.model.HomepageResponse
import com.weatherengine.app.data.model.LoginRequest
import com.weatherengine.app.data.model.PersonaDto
import com.weatherengine.app.data.model.SetPersonasRequest
import com.weatherengine.app.data.model.SignupRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException

interface WeatherEngineRepository {
    suspend fun signup(email: String, password: String): NetworkResult<AuthResponse> =
        signup(email, password, null, null)
    suspend fun signup(
        email: String,
        password: String,
        username: String?,
        phoneNumber: String?
    ): NetworkResult<AuthResponse> =
        signup(email, password)
    suspend fun login(email: String, password: String): NetworkResult<AuthResponse>
    suspend fun getPersonas(): NetworkResult<List<PersonaDto>>
    suspend fun setPersonas(codes: List<String>): NetworkResult<List<PersonaDto>>
    suspend fun getHealthProfile(): NetworkResult<HealthProfileDto> =
        NetworkResult.Success(HealthProfileDto())
    suspend fun updateHealthProfile(profile: HealthProfileDto): NetworkResult<HealthProfileDto> =
        NetworkResult.Success(profile)
    suspend fun getPreferences(): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> =
        NetworkResult.Success(com.weatherengine.app.data.model.UserPreferencesDto())
    suspend fun updatePreferences(preferences: com.weatherengine.app.data.model.UserPreferencesDto): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> =
        NetworkResult.Success(preferences)
    suspend fun syncCloudPreferences(): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> =
        NetworkResult.Success(com.weatherengine.app.data.model.UserPreferencesDto())
    suspend fun getHomepage(lat: Double, lon: Double): NetworkResult<HomepageResponse> =
        getHomepage(lat, lon, null, null)
    suspend fun getHomepage(
        lat: Double,
        lon: Double,
        schoolStart: String?,
        schoolEnd: String?
    ): NetworkResult<HomepageResponse> =
        getHomepage(lat, lon)
    suspend fun recordLocationHistory(
        lat: Double,
        lon: Double,
        accuracyMeters: Float? = null
    ): NetworkResult<com.weatherengine.app.data.model.LocationRecordResponse> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun getPredictiveAlerts(): NetworkResult<List<com.weatherengine.app.data.model.PredictiveWeatherAlertDto>> =
        NetworkResult.Success(emptyList())
    suspend fun getSavedLocations(): NetworkResult<List<com.weatherengine.app.data.model.SavedLocationDto>> =
        NetworkResult.Success(emptyList())
    suspend fun addSavedLocation(request: com.weatherengine.app.data.model.CreateSavedLocationRequest): NetworkResult<com.weatherengine.app.data.model.SavedLocationDto> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun setPrimaryLocation(id: String): NetworkResult<com.weatherengine.app.data.model.SavedLocationDto> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun deleteSavedLocation(id: String): NetworkResult<Unit> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun getReminders(): NetworkResult<List<com.weatherengine.app.data.model.ConditionalAlertDto>> =
        NetworkResult.Success(emptyList())
    suspend fun createReminder(request: com.weatherengine.app.data.model.CreateConditionalAlertRequest): NetworkResult<com.weatherengine.app.data.model.ConditionalAlertDto> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun deleteReminder(id: String): NetworkResult<Unit> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
    suspend fun getNotificationHistory(): NetworkResult<List<com.weatherengine.app.data.model.NotificationEventDto>> =
        NetworkResult.Success(emptyList())
    suspend fun chatWithAssistant(request: com.weatherengine.app.data.model.AssistantChatRequest): NetworkResult<com.weatherengine.app.data.model.AssistantChatResponse> =
        NetworkResult.Failure(FailureKind.Client, "Not implemented")
}

class RemoteRepository(
    private val apiServiceProvider: () -> ApiService,
    private val settingsStore: SettingsStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : WeatherEngineRepository {

    private val _sessionExpiredEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpiredEvents: SharedFlow<Unit> = _sessionExpiredEvents.asSharedFlow()

    override suspend fun signup(
        email: String,
        password: String,
        username: String?,
        phoneNumber: String?
    ): NetworkResult<AuthResponse> {
        return safeApiCall(isProtected = false) {
            apiServiceProvider().signup(
                SignupRequest(
                    email = email,
                    password = password,
                    username = username,
                    phoneNumber = phoneNumber
                )
            )
        }
    }

    override suspend fun signup(email: String, password: String): NetworkResult<AuthResponse> {
        return signup(email, password, null, null)
    }

    override suspend fun getHealthProfile(): NetworkResult<HealthProfileDto> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().getHealthProfile()
        }
    }

    override suspend fun updateHealthProfile(profile: HealthProfileDto): NetworkResult<HealthProfileDto> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().updateHealthProfile(profile)
        }
    }

    override suspend fun login(email: String, password: String): NetworkResult<AuthResponse> {
        return safeApiCall(isProtected = false) {
            apiServiceProvider().login(LoginRequest(email, password))
        }
    }

    override suspend fun getPersonas(): NetworkResult<List<PersonaDto>> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().getPersonas()
        }
    }

    override suspend fun setPersonas(codes: List<String>): NetworkResult<List<PersonaDto>> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().setPersonas(SetPersonasRequest(codes))
        }
    }

    override suspend fun getHomepage(
        lat: Double,
        lon: Double,
        schoolStart: String?,
        schoolEnd: String?
    ): NetworkResult<HomepageResponse> {
        val result = safeApiCall(isProtected = true) {
            apiServiceProvider().getHomepage(lat, lon, schoolStart, schoolEnd)
        }
        if (result is NetworkResult.Success && result.data.preferences != null) {
            settingsStore.saveCloudPreferences(result.data.preferences)
        }
        return result
    }

    override suspend fun getPreferences(): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().getPreferences()
        }
    }

    override suspend fun updatePreferences(preferences: com.weatherengine.app.data.model.UserPreferencesDto): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> {
        val result = safeApiCall(isProtected = true) {
            apiServiceProvider().updatePreferences(preferences)
        }
        if (result is NetworkResult.Success) {
            settingsStore.saveCloudPreferences(result.data)
        }
        return result
    }

    override suspend fun syncCloudPreferences(): NetworkResult<com.weatherengine.app.data.model.UserPreferencesDto> {
        val result = getPreferences()
        if (result is NetworkResult.Success) {
            settingsStore.saveCloudPreferences(result.data)
        }
        return result
    }

    override suspend fun recordLocationHistory(
        lat: Double,
        lon: Double,
        accuracyMeters: Float?
    ): NetworkResult<com.weatherengine.app.data.model.LocationRecordResponse> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().recordLocationHistory(
                com.weatherengine.app.data.model.RecordLocationRequest(
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = accuracyMeters,
                    timestampMs = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun getPredictiveAlerts(): NetworkResult<List<com.weatherengine.app.data.model.PredictiveWeatherAlertDto>> {
        return safeApiCall(isProtected = true) {
            apiServiceProvider().getPredictiveAlerts()
        }
    }

    override suspend fun getSavedLocations(): NetworkResult<List<com.weatherengine.app.data.model.SavedLocationDto>> =
        safeApiCall(isProtected = true) { apiServiceProvider().getSavedLocations() }

    override suspend fun addSavedLocation(
        request: com.weatherengine.app.data.model.CreateSavedLocationRequest
    ): NetworkResult<com.weatherengine.app.data.model.SavedLocationDto> =
        safeApiCall(isProtected = true) { apiServiceProvider().addSavedLocation(request) }

    override suspend fun setPrimaryLocation(id: String): NetworkResult<com.weatherengine.app.data.model.SavedLocationDto> =
        safeApiCall(isProtected = true) { apiServiceProvider().setPrimaryLocation(id) }

    override suspend fun deleteSavedLocation(id: String): NetworkResult<Unit> =
        safeUnitCall { apiServiceProvider().deleteSavedLocation(id) }

    override suspend fun getReminders(): NetworkResult<List<com.weatherengine.app.data.model.ConditionalAlertDto>> =
        safeApiCall(isProtected = true) { apiServiceProvider().getReminders() }

    override suspend fun createReminder(
        request: com.weatherengine.app.data.model.CreateConditionalAlertRequest
    ): NetworkResult<com.weatherengine.app.data.model.ConditionalAlertDto> =
        safeApiCall(isProtected = true) { apiServiceProvider().createReminder(request) }

    override suspend fun deleteReminder(id: String): NetworkResult<Unit> =
        safeUnitCall { apiServiceProvider().deleteReminder(id) }

    override suspend fun getNotificationHistory(): NetworkResult<List<com.weatherengine.app.data.model.NotificationEventDto>> =
        safeApiCall(isProtected = true) { apiServiceProvider().getNotificationHistory() }

    override suspend fun chatWithAssistant(
        request: com.weatherengine.app.data.model.AssistantChatRequest
    ): NetworkResult<com.weatherengine.app.data.model.AssistantChatResponse> =
        safeApiCall(isProtected = true) { apiServiceProvider().chatWithAssistant(request) }

    private suspend fun safeUnitCall(apiCall: suspend () -> Response<Unit>): NetworkResult<Unit> =
        withContext(ioDispatcher) {
            try {
                val response = apiCall()
                if (response.isSuccessful) NetworkResult.Success(Unit)
                else safeApiCall(isProtected = true) { response }
            } catch (ex: Exception) {
                NetworkResult.Failure(FailureKind.Network, ex.message ?: "Network error")
            }
        }

    private suspend fun <T> safeApiCall(
        isProtected: Boolean,
        apiCall: suspend () -> Response<T>
    ): NetworkResult<T> = withContext(ioDispatcher) {
        try {
            val response = apiCall()
            val code = response.code()
            if (response.isSuccessful) {
                val body = response.body()
                if (body != null) {
                    NetworkResult.Success(body)
                } else {
                    NetworkResult.Failure(FailureKind.Parse, "Empty response body from server")
                }
            } else {
                val errorBodyString = try {
                    response.errorBody()?.string()
                } catch (_: Exception) {
                    null
                }

                if (code == 401 && isProtected) {
                    settingsStore.clearToken()
                    _sessionExpiredEvents.tryEmit(Unit)
                    NetworkResult.Failure(
                        FailureKind.Unauthorized,
                        "Session expired, please log in again"
                    )
                } else {
                    val errorMessage = ErrorUtils.describeApiError(code, errorBodyString)
                    val kind = when (code) {
                        401 -> FailureKind.Unauthorized
                        in 400..499 -> FailureKind.Client
                        in 500..599 -> FailureKind.Server
                        else -> FailureKind.Client
                    }
                    NetworkResult.Failure(kind, errorMessage)
                }
            }
        } catch (_: SocketTimeoutException) {
            NetworkResult.Failure(FailureKind.Timeout, "Server took too long to respond")
        } catch (_: IOException) {
            NetworkResult.Failure(FailureKind.Network, "Cannot reach server. Is it running?")
        } catch (_: SerializationException) {
            NetworkResult.Failure(FailureKind.Parse, "Failed to parse server response")
        } catch (e: Exception) {
            NetworkResult.Failure(FailureKind.Client, e.message ?: "An unexpected error occurred")
        }
    }
}
