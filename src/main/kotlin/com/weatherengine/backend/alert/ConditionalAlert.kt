package com.weatherengine.backend.alert

import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.common.ApiException
import com.weatherengine.backend.user.User
import com.weatherengine.backend.user.UserRepository
import jakarta.persistence.*
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotBlank
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.time.Instant
import java.util.UUID

enum class AlertConditionType {
    HEAVY_RAIN,
    HIGH_AQI,
    EXTREME_HEAT,
    THUNDERSTORM,
    HIGH_WIND,
    FOG_LOW_VISIBILITY
}

enum class AlertTimeWindow {
    TODAY,
    TOMORROW,
    NEXT_24H,
    CUSTOM_RANGE
}

enum class AlertStatus {
    ACTIVE,
    WAITING_FOR_FORECAST,
    CANCELLED,
    EXPIRED
}

@Entity
@Table(name = "conditional_alerts")
class ConditionalAlert(
    @Id
    @GeneratedValue
    val id: UUID? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    var user: User,

    @Column(name = "location_label", nullable = false)
    var locationLabel: String = "Current Location",

    @Column(nullable = false)
    var latitude: Double,

    @Column(nullable = false)
    var longitude: Double,

    @Column(name = "condition_type", nullable = false)
    var conditionType: String,

    @Column(name = "threshold_value")
    var thresholdValue: Double? = null,

    @Column(name = "time_window", nullable = false)
    var timeWindow: String = AlertTimeWindow.TOMORROW.name,

    @Column(nullable = false)
    var active: Boolean = true,

    @Column(name = "cooldown_hours", nullable = false)
    var cooldownHours: Int = 6,

    @Column(name = "last_triggered_at")
    var lastTriggeredAt: Instant? = null,

    @Column(name = "expires_at")
    var expiresAt: Instant? = null,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(nullable = false, length = 64)
    var timezone: String = "UTC",

    @Column(name = "start_at")
    var startAt: Instant? = null,

    @Column(name = "end_at")
    var endAt: Instant? = null,

    @Column(name = "context_reason", length = 500)
    var contextReason: String? = null,

    @Column(nullable = false, length = 30)
    var status: String = AlertStatus.ACTIVE.name,

    @Column(name = "last_evaluated_at")
    var lastEvaluatedAt: Instant? = null
)

interface ConditionalAlertRepository : JpaRepository<ConditionalAlert, UUID> {
    fun findByUserIdOrderByCreatedAtDesc(userId: UUID): List<ConditionalAlert>
    fun findByActiveTrue(): List<ConditionalAlert>
}

data class ConditionalAlertDto(
    val id: UUID,
    val locationLabel: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String = "UTC",
    val conditionType: String,
    val thresholdValue: Double?,
    val timeWindow: String,
    val startAt: String? = null,
    val endAt: String? = null,
    val contextReason: String? = null,
    val status: String = AlertStatus.ACTIVE.name,
    val active: Boolean,
    val lastTriggeredAt: String?,
    val createdAt: String
)

data class CreateConditionalAlertRequest(
    val locationLabel: String = "Current Location",
    @field:DecimalMin("-90.0") @field:DecimalMax("90.0")
    val latitude: Double,
    @field:DecimalMin("-180.0") @field:DecimalMax("180.0")
    val longitude: Double,
    val timezone: String = "UTC",
    @field:NotBlank(message = "conditionType is required")
    val conditionType: String,
    val thresholdValue: Double? = null,
    val timeWindow: String = AlertTimeWindow.TOMORROW.name,
    val startAt: String? = null,
    val endAt: String? = null,
    val contextReason: String? = null
)

@RestController
@RequestMapping("/api/alerts/reminders")
class ConditionalAlertController(
    private val conditionalAlertRepository: ConditionalAlertRepository,
    private val userRepository: UserRepository
) {

    @GetMapping
    fun listReminders(@AuthenticationPrincipal principal: AuthenticatedUser): List<ConditionalAlertDto> {
        return conditionalAlertRepository.findByUserIdOrderByCreatedAtDesc(principal.userId).map { it.toDto() }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun createReminder(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @Valid @RequestBody request: CreateConditionalAlertRequest
    ): ConditionalAlertDto {
        val condition = runCatching { AlertConditionType.valueOf(request.conditionType.uppercase()) }
            .getOrElse {
                throw ApiException(HttpStatus.BAD_REQUEST, "Unsupported condition: ${request.conditionType}")
            }
        val window = runCatching { AlertTimeWindow.valueOf(request.timeWindow.uppercase()) }
            .getOrElse { AlertTimeWindow.TOMORROW }

        val user = userRepository.findById(principal.userId).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "User not found")
        }

        val parsedStart = request.startAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val parsedEnd = request.endAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val saved = conditionalAlertRepository.save(
            ConditionalAlert(
                user = user,
                locationLabel = request.locationLabel.ifBlank { "Current Location" },
                latitude = request.latitude,
                longitude = request.longitude,
                timezone = request.timezone.ifBlank { "UTC" },
                conditionType = condition.name,
                thresholdValue = request.thresholdValue,
                timeWindow = window.name,
                startAt = parsedStart,
                endAt = parsedEnd,
                contextReason = request.contextReason,
                expiresAt = parsedEnd ?: Instant.now().plusSeconds(48 * 3600L)
            )
        )
        return saved.toDto()
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    fun deleteReminder(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @PathVariable id: UUID
    ) {
        val alert = conditionalAlertRepository.findById(id).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "Reminder not found")
        }
        if (alert.user.id != principal.userId) {
            throw ApiException(HttpStatus.FORBIDDEN, "Cannot delete another user's reminder")
        }
        conditionalAlertRepository.delete(alert)
    }

    private fun ConditionalAlert.toDto() = ConditionalAlertDto(
        id = id!!,
        locationLabel = locationLabel,
        latitude = latitude,
        longitude = longitude,
        timezone = timezone,
        conditionType = conditionType,
        thresholdValue = thresholdValue,
        timeWindow = timeWindow,
        startAt = startAt?.toString(),
        endAt = endAt?.toString(),
        contextReason = contextReason,
        status = status,
        active = active,
        lastTriggeredAt = lastTriggeredAt?.toString(),
        createdAt = createdAt.toString()
    )
}

