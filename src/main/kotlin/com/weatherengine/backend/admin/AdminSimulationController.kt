package com.weatherengine.backend.admin

import com.weatherengine.backend.alert.*
import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.common.ApiException
import com.weatherengine.backend.user.UserPreferencesRepository
import com.weatherengine.backend.weather.*
import jakarta.persistence.*
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotBlank
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@Entity
@Table(name = "simulation_sessions")
class SimulationSession(
    @Id
    @GeneratedValue
    val id: UUID? = null,

    @Column(name = "created_by_admin_id")
    var createdByAdminId: UUID? = null,

    @Column(name = "event_type", nullable = false)
    var eventType: String,

    @Column(nullable = false)
    var severity: String = "WARNING",

    @Column(nullable = false)
    var latitude: Double,

    @Column(nullable = false)
    var longitude: Double,

    @Column(name = "location_label", nullable = false)
    var locationLabel: String = "Test Location",

    @Column(nullable = false)
    var active: Boolean = true,

    @Column(name = "starts_at", nullable = false)
    var startsAt: Instant = Instant.now(),

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant = Instant.now().plusSeconds(3600)
)

@Entity
@Table(name = "admin_audit_log")
class AdminAuditLog(
    @Id
    @GeneratedValue
    val id: UUID? = null,

    @Column(name = "admin_user_id")
    var adminUserId: UUID? = null,

    @Column(nullable = false)
    var action: String,

    @Column(columnDefinition = "TEXT")
    var details: String? = null,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now()
)

interface SimulationSessionRepository : JpaRepository<SimulationSession, UUID> {
    fun findByActiveTrue(): List<SimulationSession>
}

interface AdminAuditLogRepository : JpaRepository<AdminAuditLog, UUID> {
    fun findTop50ByOrderByCreatedAtDesc(): List<AdminAuditLog>
}

data class StartSimulationRequest(
    @field:NotBlank(message = "eventType is required")
    val eventType: String,
    val severity: String = "WARNING",
    @field:DecimalMin("-90.0") @field:DecimalMax("90.0")
    val latitude: Double,
    @field:DecimalMin("-180.0") @field:DecimalMax("180.0")
    val longitude: Double,
    val locationLabel: String = "Test Location",
    val timeWindow: String = AlertTimeWindow.TOMORROW.name,
    val durationMinutes: Long = 60
)

data class SimulationResultDto(
    val simulationId: UUID,
    val eventType: String,
    val severity: String,
    val active: Boolean,
    val matchedReminders: Int,
    val notificationsDispatched: Int,
    val banner: String = "DEMO / SIMULATED WEATHER ALERT"
)

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
class AdminSimulationController(
    private val simulationRepository: SimulationSessionRepository,
    private val auditLogRepository: AdminAuditLogRepository,
    private val conditionalAlertRepository: ConditionalAlertRepository,
    private val notificationDeliveryService: NotificationDeliveryService,
    private val alertSchedulerService: AlertSchedulerService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val notificationEventRepository: NotificationEventRepository
) {

    @GetMapping("/overview")
    fun getOverview(): Map<String, Any> {
        val activeSims = simulationRepository.findByActiveTrue()
        val activeReminders = conditionalAlertRepository.findByActiveTrue()
        val recentAudit = auditLogRepository.findTop50ByOrderByCreatedAtDesc()
        val recentEvents = notificationEventRepository.findAll().sortedByDescending { it.createdAt }.take(20).map {
            mapOf(
                "id" to it.id,
                "alertType" to it.alertType,
                "title" to it.title,
                "locationLabel" to it.locationLabel,
                "isSimulated" to it.isSimulated,
                "acknowledged" to it.acknowledged,
                "createdAt" to it.createdAt.toString()
            )
        }
        return mapOf(
            "status" to "UP",
            "activeSimulationsCount" to activeSims.size,
            "activeRemindersCount" to activeReminders.size,
            "activeSimulations" to activeSims,
            "recentAuditLogs" to recentAudit,
            "recentNotifications" to recentEvents
        )
    }

    @PostMapping("/simulations")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun startSimulation(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @Valid @RequestBody request: StartSimulationRequest
    ): SimulationResultDto {
        val condition = runCatching { AlertConditionType.valueOf(request.eventType.uppercase()) }
            .getOrElse {
                throw ApiException(HttpStatus.BAD_REQUEST, "Unsupported eventType: ${request.eventType}")
            }

        val now = Instant.now()
        val sim = simulationRepository.save(
            SimulationSession(
                createdByAdminId = principal.userId,
                eventType = condition.name,
                severity = request.severity.uppercase(),
                latitude = request.latitude,
                longitude = request.longitude,
                locationLabel = request.locationLabel,
                active = true,
                startsAt = now,
                expiresAt = now.plusSeconds(request.durationMinutes.coerceIn(1, 1440) * 60)
            )
        )

        val candidates = conditionalAlertRepository.findByActiveTrue().filter { reminder ->
            val notExpired = reminder.expiresAt?.isAfter(now) != false
            val cooldownCutoff = now.minus(Duration.ofHours(reminder.cooldownHours.toLong()))
            val notInCooldown = reminder.lastTriggeredAt?.isAfter(cooldownCutoff) != true
            val nearLocation = kotlin.math.abs(reminder.latitude - request.latitude) < 0.5 &&
                kotlin.math.abs(reminder.longitude - request.longitude) < 0.5
            val uid = reminder.user.id
            val optedIn = uid != null && userPreferencesRepository.findById(uid).orElse(null)?.simulationOptIn == true
            notExpired && notInCooldown && nearLocation && optedIn
        }
        val simulatedBundle = buildIsolatedSimulatedBundle(condition, request.timeWindow, candidates)

        var matched = 0
        var dispatched = 0
        for (reminder in candidates) {
            if (alertSchedulerService.matchesConditionalRule(
                    reminder.conditionType,
                    reminder.thresholdValue,
                    simulatedBundle,
                    reminder.timeWindow,
                    reminder.startAt,
                    reminder.endAt,
                    reminder.timezone
                )
            ) {
                matched++
                val uid = reminder.user.id ?: continue
                notificationDeliveryService.recordNotification(
                    userId = uid,
                    alertType = condition.name,
                    title = "DEMO / SIMULATED WEATHER ALERT: ${condition.name.replace('_', ' ')}",
                    message = "Simulated ${request.severity} event at ${request.locationLabel} (${reminder.timeWindow})",
                    locationLabel = request.locationLabel,
                    isSimulated = true,
                    reminderId = reminder.id
                )
                dispatched++
                reminder.lastTriggeredAt = now
                conditionalAlertRepository.save(reminder)
            }
        }

        auditLogRepository.save(
            AdminAuditLog(
                adminUserId = principal.userId,
                action = "START_SIMULATION",
                details = "event=${condition.name}, window=${request.timeWindow}, loc=${request.locationLabel}, matched=$matched, dispatched=$dispatched"
            )
        )

        return SimulationResultDto(
            simulationId = sim.id!!,
            eventType = sim.eventType,
            severity = sim.severity,
            active = sim.active,
            matchedReminders = matched,
            notificationsDispatched = dispatched
        )
    }

    @PostMapping("/simulations/reset")
    @Transactional
    fun resetSimulations(@AuthenticationPrincipal principal: AuthenticatedUser): Map<String, Any> {
        val activeSims = simulationRepository.findByActiveTrue()
        activeSims.forEach {
            it.active = false
            simulationRepository.save(it)
        }
        auditLogRepository.save(
            AdminAuditLog(
                adminUserId = principal.userId,
                action = "RESET_SIMULATIONS",
                details = "Stopped ${activeSims.size} active simulation(s)"
            )
        )
        return mapOf("stoppedCount" to activeSims.size)
    }

    private fun buildIsolatedSimulatedBundle(
        condition: AlertConditionType,
        timeWindow: String,
        candidates: List<ConditionalAlert> = emptyList()
    ): WeatherBundleDto {
        val today = LocalDate.now(ZoneOffset.UTC)
        val tomorrow = today.plusDays(1)
        val targetIsTomorrow = timeWindow.equals(AlertTimeWindow.TOMORROW.name, ignoreCase = true)

        val rainProb = if (condition == AlertConditionType.HEAVY_RAIN) 95 else 0
        val precipSum = if (condition == AlertConditionType.HEAVY_RAIN) 35.0 else 0.0
        val maxTemp = if (condition == AlertConditionType.EXTREME_HEAT) 43.0 else 25.0
        val maxWind = if (condition == AlertConditionType.HIGH_WIND) 65.0 else 10.0
        val weatherCode = when (condition) {
            AlertConditionType.THUNDERSTORM -> 95
            AlertConditionType.FOG_LOW_VISIBILITY -> 45
            else -> 0
        }
        val vis = if (condition == AlertConditionType.FOG_LOW_VISIBILITY) 300.0 else 10000.0
        val aqi = if (condition == AlertConditionType.HIGH_AQI) 220 else 30

        val extraDates = candidates.mapNotNull { rem ->
            rem.startAt?.let {
                val z = runCatching { java.time.ZoneId.of(rem.timezone) }.getOrDefault(ZoneOffset.UTC)
                LocalDate.ofInstant(it, z).toString()
            }
        }.distinct()

        val allDates = (listOf(today.toString(), tomorrow.toString()) + extraDates).distinct()
        val targetDateStr = if (targetIsTomorrow) tomorrow.toString() else today.toString()
        val targetSet = (listOf(targetDateStr) + extraDates).toSet()

        return WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                timezone = "UTC",
                current = if (!targetIsTomorrow) OpenMeteoCurrentWeather(
                    temperature2m = maxTemp,
                    apparentTemperature = maxTemp,
                    precipitation = if (condition == AlertConditionType.HEAVY_RAIN) 15.0 else 0.0,
                    weatherCode = weatherCode,
                    windSpeed10m = maxWind
                ) else OpenMeteoCurrentWeather(temperature2m = 24.0, apparentTemperature = 24.0),
                hourly = OpenMeteoHourlyForecast(
                    time = allDates.map { "${it}T12:00" },
                    temperature2m = allDates.map { if (it in targetSet) maxTemp else 24.0 },
                    weatherCode = allDates.map { if (it in targetSet) weatherCode else 0 },
                    windSpeed10m = allDates.map { if (it in targetSet) maxWind else 8.0 },
                    visibility = allDates.map { if (it in targetSet) vis else 10000.0 }
                ),
                daily = OpenMeteoDailyForecast(
                    time = allDates,
                    weatherCode = allDates.map { if (it in targetSet) weatherCode else 0 },
                    temperature2mMax = allDates.map { if (it in targetSet) maxTemp else 25.0 },
                    precipitationProbabilityMax = allDates.map { if (it in targetSet) rainProb else 0 },
                    precipitationSum = allDates.map { if (it in targetSet) precipSum else 0.0 },
                    windSpeed10mMax = allDates.map { if (it in targetSet) maxWind else 10.0 }
                )
            ),
            airQuality = OpenMeteoAirQualityResponse(
                current = OpenMeteoCurrentAirQuality(usAqi = aqi)
            )
        )
    }
}
