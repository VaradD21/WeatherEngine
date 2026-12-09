package com.weatherengine.backend.ai

import com.weatherengine.backend.alert.*
import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.common.ApiException
import com.weatherengine.backend.location.GeocodeResult
import com.weatherengine.backend.location.GeocodedLocation
import com.weatherengine.backend.location.GeocodingService
import com.weatherengine.backend.persona.PersonaService
import com.weatherengine.backend.user.UserRepository
import com.weatherengine.backend.weather.WeatherCacheService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class AssistantIntent {
    GET_WEATHER,
    GET_FORECAST,
    CHECK_RAIN,
    RUNNING_ADVICE,
    GET_ACTIVITY_ADVICE,
    CHECK_AQI,
    GET_AQI,
    SWITCH_PERSONA,
    CREATE_WEATHER_ALERT,
    LIST_WEATHER_ALERTS,
    CANCEL_WEATHER_ALERT,
    CONTEXT_ONLY,
    CLARIFY
}

data class AssistantChatRequest(
    @field:NotBlank(message = "query is required")
    val query: String,
    val latitude: Double = 19.0760,
    val longitude: Double = 72.8777,
    val locationLabel: String = "Current Location"
)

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

data class ConversationContext(
    val pendingIntent: AssistantIntent? = null,
    val locationName: String? = null,
    val geocodedLocation: GeocodedLocation? = null,
    val dateExpression: String? = null,
    val condition: String? = null,
    val threshold: Double? = null,
    val contextReason: String? = null,
    val awaitingConfirmation: Boolean = false
)

@RestController
@RequestMapping("/api/assistant")
class AssistantController(
    private val weatherCacheService: WeatherCacheService,
    private val personaService: PersonaService,
    private val conditionalAlertRepository: ConditionalAlertRepository,
    private val userRepository: UserRepository,
    private val geocodingService: GeocodingService,
    private val llmIntentExtractor: LlmIntentExtractor,
    private val clock: Clock = Clock.systemUTC()
) {
    // Bounded per-user conversation state; strictly keyed by authenticated userId
    private val sessions = ConcurrentHashMap<UUID, ConversationContext>()

    @PostMapping("/chat")
    fun chat(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @Valid @RequestBody request: AssistantChatRequest
    ): AssistantChatResponse {
        val raw = request.query.trim()
        val lower = raw.lowercase()
        val prev = sessions[principal.userId]

        // Handle affirmative follow-up ("Yes", "Yes, and only if the rain is heavy")
        if (prev != null && prev.awaitingConfirmation && (lower.startsWith("yes") || lower.startsWith("sure") || lower.startsWith("ok"))) {
            val heavyOverride = if (lower.contains("heavy")) "HEAVY_RAIN" else prev.condition
            val merged = ExtractedNluResult(
                intent = AssistantIntent.CREATE_WEATHER_ALERT.name,
                condition = heavyOverride ?: "HEAVY_RAIN",
                locationName = prev.locationName,
                dateExpression = prev.dateExpression ?: "tomorrow",
                threshold = prev.threshold,
                contextReason = prev.contextReason
            )
            return executeCreateAlert(principal, request, merged, raw)
        }

        // Handle follow-up date answer when assistant asked "For which dates?"
        if (prev != null && prev.pendingIntent == AssistantIntent.CREATE_WEATHER_ALERT && prev.dateExpression == null) {
            val dateAttempt = DateRangeResolver.resolve(lower, ZoneId.of(prev.geocodedLocation?.timezone ?: "UTC"), clock)
            if (dateAttempt is DateResolutionResult.Resolved) {
                val merged = ExtractedNluResult(
                    intent = AssistantIntent.CREATE_WEATHER_ALERT.name,
                    condition = prev.condition ?: "HEAVY_RAIN",
                    locationName = prev.locationName,
                    dateExpression = raw,
                    threshold = prev.threshold,
                    contextReason = prev.contextReason
                )
                return executeCreateAlert(principal, request, merged, raw)
            }
        }

        val contextSummary = prev?.let { "location=${it.locationName}, date=${it.dateExpression}, condition=${it.condition}" }
        val nlu = llmIntentExtractor.extract(raw, contextSummary) ?: extractDeterministically(raw, lower)

        if (nlu.needsClarification && !nlu.clarificationQuestion.isNullOrBlank()) {
            return AssistantChatResponse(intent = AssistantIntent.CLARIFY.name, reply = nlu.clarificationQuestion)
        }

        val intent = runCatching { AssistantIntent.valueOf(nlu.intent.uppercase()) }
            .getOrDefault(AssistantIntent.CLARIFY)

        return when (intent) {
            AssistantIntent.CONTEXT_ONLY -> {
                sessions[principal.userId] = ConversationContext(
                    locationName = nlu.locationName,
                    dateExpression = nlu.dateExpression,
                    contextReason = nlu.contextReason
                )
                AssistantChatResponse(
                    intent = AssistantIntent.CONTEXT_ONLY.name,
                    reply = "Got it — noted your ${nlu.contextReason ?: "plans"}${nlu.locationName?.let { " in $it" } ?: ""}. Let me know if you'd like a weather forecast or reminder for it."
                )
            }
            AssistantIntent.CREATE_WEATHER_ALERT -> executeCreateAlert(principal, request, nlu, raw)
            AssistantIntent.LIST_WEATHER_ALERTS -> {
                val active = conditionalAlertRepository.findByUserIdOrderByCreatedAtDesc(principal.userId).filter { it.active }
                val reply = if (active.isEmpty()) "You have no active weather reminders."
                else "Active reminders: " + active.joinToString("; ") { "${it.conditionType} in ${it.locationLabel} (${it.status})" }
                AssistantChatResponse(intent = intent.name, reply = reply)
            }
            AssistantIntent.CANCEL_WEATHER_ALERT -> handleCancelAlert(principal)
            AssistantIntent.SWITCH_PERSONA -> handleSwitchPersona(principal, lower, nlu.personaTarget)
            AssistantIntent.CHECK_AQI, AssistantIntent.GET_AQI -> handleAqiQuery(request, nlu)
            AssistantIntent.RUNNING_ADVICE, AssistantIntent.GET_ACTIVITY_ADVICE -> handleRunningAdvice(request, nlu)
            AssistantIntent.CHECK_RAIN, AssistantIntent.GET_FORECAST -> handleRainForecastQuery(principal, request, nlu)
            AssistantIntent.GET_WEATHER -> handleCurrentWeatherQuery(principal, request, nlu)
            AssistantIntent.CLARIFY -> AssistantChatResponse(
                intent = AssistantIntent.CLARIFY.name,
                reply = "I can check weather or AQI for any city, give running advice, switch personas, or create/cancel weather reminders for specific dates. What would you like?"
            )
        }
    }

    private fun extractDeterministically(raw: String, lower: String): ExtractedNluResult {
        val location = extractLocationName(raw)
        val dateExpr = extractDatePhrase(lower)
        val reason = extractContextReason(raw)
        val threshold = Regex("""\b(\d{2,4})\b""").find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val condition = when {
            lower.contains("aqi") || lower.contains("air quality") -> "HIGH_AQI"
            lower.contains("heat") || lower.contains("temperature") || lower.contains("hot") || lower.contains("degrees") -> "EXTREME_HEAT"
            lower.contains("thunder") || lower.contains("storm") -> "THUNDERSTORM"
            lower.contains("wind") -> "HIGH_WIND"
            lower.contains("fog") || lower.contains("visibility") -> "FOG_LOW_VISIBILITY"
            lower.contains("heavy rain") || lower.contains("heavy rainfall") -> "HEAVY_RAIN"
            lower.contains("rain") -> "HEAVY_RAIN"
            else -> null
        }

        val isAlertVerb = lower.contains("notify") || lower.contains("remind") || lower.contains("alert") ||
            (lower.contains("tell me") && lower.contains("if"))

        val intent = when {
            lower.contains("cancel") && (lower.contains("alert") || lower.contains("remind")) -> AssistantIntent.CANCEL_WEATHER_ALERT
            (lower.contains("list") || lower.contains("show") || lower.contains("my")) && (lower.contains("alert") || lower.contains("remind")) -> AssistantIntent.LIST_WEATHER_ALERTS
            isAlertVerb && condition != null -> AssistantIntent.CREATE_WEATHER_ALERT
            lower.contains("switch") || lower.contains("persona") || lower.contains("dashboard") -> AssistantIntent.SWITCH_PERSONA
            lower.contains("aqi") || lower.contains("air quality") -> AssistantIntent.GET_AQI
            lower.contains("run") || lower.contains("fitness") || lower.contains("exercise") -> AssistantIntent.GET_ACTIVITY_ADVICE
            lower.contains("will it rain") || lower.contains("rain") || lower.contains("forecast") -> AssistantIntent.GET_FORECAST
            lower.contains("weather") || lower.contains("temperature") -> AssistantIntent.GET_WEATHER
            reason != null -> AssistantIntent.CONTEXT_ONLY
            else -> AssistantIntent.CLARIFY
        }

        return ExtractedNluResult(
            intent = intent.name,
            condition = condition,
            locationName = location,
            dateExpression = dateExpr,
            threshold = threshold,
            contextReason = reason
        )
    }

    private fun extractLocationName(raw: String): String? {
        val pattern = Regex("""\b(?:in|at|for)\s+([A-Z][a-zA-Z]+(?:\s+[A-Z][a-zA-Z]+)?)\b""")
        val stopWords = setOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
            "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
            "Today", "Tomorrow", "Next", "This")
        val matches = pattern.findAll(raw).map { it.groupValues[1].trim() }.filter { it !in stopWords }.toList()
        return matches.firstOrNull()
    }

    private fun extractDatePhrase(lower: String): String? {
        val patterns = listOf(
            Regex("""between\s+[a-z]+\s+\d{1,2}(?:st|nd|rd|th)?\s+and\s+(?:[a-z]+\s+)?\d{1,2}(?:st|nd|rd|th)?"""),
            Regex("""[a-z]+\s+\d{1,2}(?:st|nd|rd|th)?\s+to\s+(?:[a-z]+\s+)?\d{1,2}(?:st|nd|rd|th)?"""),
            Regex("""\b(?:january|february|march|april|may|june|july|august|september|october|november|december)\s+\d{1,2}(?:st|nd|rd|th)?\b"""),
            Regex("""\b(?:day after tomorrow|tomorrow|today|tonight|this weekend|next weekend|next week|next month)\b"""),
            Regex("""\b(?:next\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)(?:\s+to\s+(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday))?\b""")
        )
        for (p in patterns) {
            p.find(lower)?.let { return it.value }
        }
        return null
    }

    private fun extractContextReason(raw: String): String? {
        val m = Regex("""\b(?:because|for my|attending|have a)\s+([^,.!?]+)""", RegexOption.IGNORE_CASE).find(raw)
        return m?.groupValues?.getOrNull(1)?.trim()?.take(200)
    }

    private fun executeCreateAlert(
        principal: AuthenticatedUser,
        request: AssistantChatRequest,
        nlu: ExtractedNluResult,
        rawText: String
    ): AssistantChatResponse {
        val targetCity = nlu.locationName
        var lat = request.latitude
        var lon = request.longitude
        var label = request.locationLabel
        var timezone = "UTC"
        var geocoded: GeocodedLocation? = null

        if (!targetCity.isNullOrBlank()) {
            when (val geo = geocodingService.resolveCity(targetCity)) {
                is GeocodeResult.Resolved -> {
                    geocoded = geo.location
                    lat = geo.location.latitude
                    lon = geo.location.longitude
                    label = geo.location.displayName
                    timezone = geo.location.timezone
                }
                is GeocodeResult.Ambiguous -> {
                    val options = geo.candidates.joinToString(" or ") { it.displayName }
                    return AssistantChatResponse(
                        intent = AssistantIntent.CLARIFY.name,
                        reply = "I found multiple places named $targetCity ($options). Which one did you mean?"
                    )
                }
                is GeocodeResult.NotFound -> {
                    return AssistantChatResponse(
                        intent = AssistantIntent.CLARIFY.name,
                        reply = "I couldn't find coordinates for '$targetCity'. Please specify a valid city name."
                    )
                }
            }
        }

        val condition = runCatching { AlertConditionType.valueOf((nlu.condition ?: "").uppercase()) }
            .getOrElse {
                return AssistantChatResponse(
                    intent = AssistantIntent.CLARIFY.name,
                    reply = "Which weather condition should I monitor? Supported: heavy rain, high AQI, extreme heat, thunderstorm, high wind, or fog."
                )
            }

        val dateExpr = nlu.dateExpression ?: rawText
        val zoneId = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.of("UTC"))
        val dateRes = DateRangeResolver.resolve(dateExpr, zoneId, clock)
        if (dateRes is DateResolutionResult.Ambiguous) {
            sessions[principal.userId] = ConversationContext(
                pendingIntent = AssistantIntent.CREATE_WEATHER_ALERT,
                locationName = targetCity,
                geocodedLocation = geocoded,
                condition = condition.name,
                threshold = nlu.threshold,
                contextReason = nlu.contextReason
            )
            return AssistantChatResponse(intent = AssistantIntent.CLARIFY.name, reply = dateRes.message)
        }

        val range = (dateRes as DateResolutionResult.Resolved).range
        val status = if (range.beyondHorizon) AlertStatus.WAITING_FOR_FORECAST else AlertStatus.ACTIVE
        val user = userRepository.findById(principal.userId).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "User not found")
        }

        val saved = conditionalAlertRepository.save(
            ConditionalAlert(
                user = user,
                locationLabel = label,
                latitude = lat,
                longitude = lon,
                timezone = timezone,
                conditionType = condition.name,
                thresholdValue = nlu.threshold,
                timeWindow = range.timeWindow.name,
                startAt = range.startAt,
                endAt = range.endAt,
                contextReason = nlu.contextReason,
                status = status.name,
                expiresAt = range.endAt
            )
        )
        sessions.remove(principal.userId)

        val reasonNote = nlu.contextReason?.let { " Note for your $it: I'll keep an eye on conditions." } ?: ""
        val reply = if (range.beyondHorizon) {
            "Your $label reminder (${condition.name.lowercase().replace('_', ' ')}) is saved for ${range.label}. Forecast data for those dates isn't available yet, so monitoring will begin when the forecast enters the 16-day window.$reasonNote"
        } else {
            "Your ${condition.name.lowercase().replace('_', ' ')} alert for $label is set for ${range.label}. I'll monitor available forecasts and notify you when matching conditions are detected.$reasonNote"
        }

        return AssistantChatResponse(
            intent = AssistantIntent.CREATE_WEATHER_ALERT.name,
            reply = reply,
            groundedSource = if (llmIntentExtractor.isConfigured()) "LLM_AND_LIVE_GEOCODING" else "HYBRID_RULES_AND_GEOCODING",
            createdReminderId = saved.id.toString(),
            resolvedLocation = label,
            resolvedDateRange = range.label,
            reminderStatus = status.name
        )
    }

    private fun handleSwitchPersona(principal: AuthenticatedUser, lower: String, llmTarget: String?): AssistantChatResponse {
        val targetCode = llmTarget ?: when {
            lower.contains("fitness") || lower.contains("outdoor") || lower.contains("run") -> "outdoor_fitness"
            lower.contains("health") -> "health_conscious"
            lower.contains("commut") -> "commuter"
            lower.contains("parent") || lower.contains("family") -> "parent"
            lower.contains("travel") -> "traveler"
            lower.contains("beach") || lower.contains("surf") -> "beachgoer"
            lower.contains("garden") || lower.contains("agri") -> "gardener"
            lower.contains("event") -> "event_planner"
            else -> null
        } ?: return AssistantChatResponse(
            intent = AssistantIntent.CLARIFY.name,
            reply = "Which persona would you like to switch to? (e.g., Health, Fitness, or Commuter)"
        )

        val updated = personaService.setUserPersonas(principal.userId, listOf(targetCode))
        val display = updated.firstOrNull()?.displayName ?: targetCode
        return AssistantChatResponse(
            intent = AssistantIntent.SWITCH_PERSONA.name,
            reply = "Switched your active persona to $display. Refreshing your homepage.",
            suggestedAction = "REFRESH_HOMEPAGE"
        )
    }

    private fun handleAqiQuery(request: AssistantChatRequest, nlu: ExtractedNluResult): AssistantChatResponse {
        val (lat, lon, label) = resolveCoordsOrFallback(request, nlu.locationName)
        val bundle = weatherCacheService.getCachedWeatherBundle(lat, lon)
        val aqi = bundle.airQuality?.current?.usAqi
        val reply = if (aqi != null) {
            if (aqi > 100) "Air quality in $label is poor ($aqi US AQI). Consider limiting prolonged outdoor activity."
            else "Air quality in $label is good ($aqi US AQI)."
        } else "Live AQI data is currently unavailable for $label."
        return AssistantChatResponse(intent = AssistantIntent.GET_AQI.name, reply = reply, resolvedLocation = label)
    }

    private fun handleRunningAdvice(request: AssistantChatRequest, nlu: ExtractedNluResult): AssistantChatResponse {
        val (lat, lon, label) = resolveCoordsOrFallback(request, nlu.locationName)
        val bundle = weatherCacheService.getCachedWeatherBundle(lat, lon)
        val temp = bundle.forecast.current?.temperature2m
        val precip = bundle.forecast.current?.precipitation ?: 0.0
        val reply = when {
            precip > 0.5 -> "Rain is currently detected in $label. Consider an indoor workout or wait for a dry window."
            temp != null && temp > 33.0 -> "It is ${temp}°C in $label. Early morning or evening is safer for outdoor running."
            temp != null -> "Current temperature in $label is ${temp}°C with no rain. Good conditions for an outdoor run."
            else -> "Weather data is currently unavailable for $label."
        }
        return AssistantChatResponse(intent = AssistantIntent.GET_ACTIVITY_ADVICE.name, reply = reply, resolvedLocation = label)
    }

    private fun handleRainForecastQuery(
        principal: AuthenticatedUser,
        request: AssistantChatRequest,
        nlu: ExtractedNluResult
    ): AssistantChatResponse {
        val (lat, lon, label) = resolveCoordsOrFallback(request, nlu.locationName)
        val bundle = weatherCacheService.getCachedWeatherBundle(lat, lon)
        val maxProb = bundle.forecast.daily?.precipitationProbabilityMax?.firstOrNull()
        sessions[principal.userId] = ConversationContext(
            pendingIntent = AssistantIntent.CREATE_WEATHER_ALERT,
            locationName = nlu.locationName ?: label,
            dateExpression = nlu.dateExpression ?: "tomorrow",
            condition = "HEAVY_RAIN",
            awaitingConfirmation = true
        )
        val reply = if (maxProb != null) {
            "Peak rain probability in $label is $maxProb%. Would you like me to create an alert for that period?"
        } else {
            "Rain forecast is currently unavailable for $label. Would you like me to set a rain alert anyway?"
        }
        return AssistantChatResponse(intent = AssistantIntent.GET_FORECAST.name, reply = reply, resolvedLocation = label)
    }

    private fun handleCurrentWeatherQuery(
        principal: AuthenticatedUser,
        request: AssistantChatRequest,
        nlu: ExtractedNluResult
    ): AssistantChatResponse {
        val (lat, lon, label) = resolveCoordsOrFallback(request, nlu.locationName)
        val bundle = weatherCacheService.getCachedWeatherBundle(lat, lon)
        val temp = bundle.forecast.current?.temperature2m
        val humidity = bundle.forecast.current?.relativeHumidity2m
        val personas = personaService.getUserPersonas(principal.userId).joinToString(", ") { it.displayName }
        val reply = if (temp != null) {
            "In $label, it is ${temp}°C (humidity ${humidity ?: "--"}%). Active personas: $personas."
        } else "Live weather is currently unavailable for $label."
        return AssistantChatResponse(intent = AssistantIntent.GET_WEATHER.name, reply = reply, resolvedLocation = label)
    }

    private fun handleCancelAlert(principal: AuthenticatedUser): AssistantChatResponse {
        val active = conditionalAlertRepository.findByUserIdOrderByCreatedAtDesc(principal.userId).filter { it.active }
        active.forEach {
            it.active = false
            it.status = AlertStatus.CANCELLED.name
            conditionalAlertRepository.save(it)
        }
        return AssistantChatResponse(
            intent = AssistantIntent.CANCEL_WEATHER_ALERT.name,
            reply = if (active.isEmpty()) "You have no active weather reminders to cancel."
            else "Cancelled ${active.size} active weather reminder(s)."
        )
    }

    private fun resolveCoordsOrFallback(request: AssistantChatRequest, city: String?): Triple<Double, Double, String> {
        if (!city.isNullOrBlank()) {
            val geo = geocodingService.resolveCity(city)
            if (geo is GeocodeResult.Resolved) {
                return Triple(geo.location.latitude, geo.location.longitude, geo.location.displayName)
            }
        }
        return Triple(request.latitude, request.longitude, request.locationLabel)
    }
}
