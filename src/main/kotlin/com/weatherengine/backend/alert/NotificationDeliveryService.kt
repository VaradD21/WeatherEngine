package com.weatherengine.backend.alert

import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.common.ApiException
import com.weatherengine.backend.user.User
import com.weatherengine.backend.user.UserRepository
import jakarta.persistence.*
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "notification_events")
class NotificationEvent(
    @Id
    @GeneratedValue
    val id: UUID? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    var user: User,

    @Column(name = "reminder_id")
    var reminderId: UUID? = null,

    @Column(name = "alert_type", nullable = false, length = 50)
    var alertType: String,

    @Column(nullable = false)
    var title: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    var message: String,

    @Column(name = "location_label", nullable = false)
    var locationLabel: String = "Current Location",

    @Column(name = "is_simulated", nullable = false)
    var isSimulated: Boolean = false,

    @Column(nullable = false)
    var acknowledged: Boolean = false,

    @Column(name = "is_read", nullable = false)
    var isRead: Boolean = false,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "acknowledged_at")
    var acknowledgedAt: Instant? = null
)

interface NotificationEventRepository : JpaRepository<NotificationEvent, UUID> {
    fun findByUserIdAndAcknowledgedFalseOrderByCreatedAtDesc(userId: UUID): List<NotificationEvent>
    fun findTop50ByUserIdOrderByCreatedAtDesc(userId: UUID): List<NotificationEvent>
}

data class NotificationEventDto(
    val id: UUID,
    val reminderId: UUID?,
    val alertType: String,
    val title: String,
    val message: String,
    val locationLabel: String,
    val isSimulated: Boolean,
    val acknowledged: Boolean,
    val isRead: Boolean,
    val createdAt: String
)

@Service
class NotificationDeliveryService(
    private val notificationEventRepository: NotificationEventRepository,
    private val userRepository: UserRepository
) {
    @Transactional
    fun recordNotification(
        userId: UUID,
        alertType: String,
        title: String,
        message: String,
        locationLabel: String,
        isSimulated: Boolean = false,
        reminderId: UUID? = null
    ): NotificationEvent {
        val user = userRepository.findById(userId).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "User not found")
        }
        return notificationEventRepository.save(
            NotificationEvent(
                user = user,
                reminderId = reminderId,
                alertType = alertType,
                title = title,
                message = message,
                locationLabel = locationLabel,
                isSimulated = isSimulated
            )
        )
    }
}

@RestController
@RequestMapping("/api/notifications")
class NotificationController(
    private val notificationEventRepository: NotificationEventRepository
) {
    @GetMapping("/pending")
    fun getPending(@AuthenticationPrincipal principal: AuthenticatedUser): List<NotificationEventDto> {
        return notificationEventRepository
            .findByUserIdAndAcknowledgedFalseOrderByCreatedAtDesc(principal.userId)
            .map { it.toDto() }
    }

    @GetMapping("/history")
    fun getHistory(@AuthenticationPrincipal principal: AuthenticatedUser): List<NotificationEventDto> {
        return notificationEventRepository
            .findTop50ByUserIdOrderByCreatedAtDesc(principal.userId)
            .map { it.toDto() }
    }

    @PostMapping("/{id}/acknowledge")
    @Transactional
    fun acknowledge(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @PathVariable id: UUID
    ): NotificationEventDto {
        val event = notificationEventRepository.findById(id).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "Notification event not found")
        }
        if (event.user.id != principal.userId) {
            throw ApiException(HttpStatus.FORBIDDEN, "Cannot acknowledge another user's notification")
        }
        if (!event.acknowledged) {
            event.acknowledged = true
            event.acknowledgedAt = Instant.now()
            notificationEventRepository.save(event)
        }
        return event.toDto()
    }

    @PatchMapping("/{id}/read")
    @Transactional
    fun markRead(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @PathVariable id: UUID
    ): NotificationEventDto {
        val event = notificationEventRepository.findById(id).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "Notification event not found")
        }
        if (event.user.id != principal.userId) {
            throw ApiException(HttpStatus.FORBIDDEN, "Cannot modify another user's notification")
        }
        if (!event.isRead) {
            event.isRead = true
            notificationEventRepository.save(event)
        }
        return event.toDto()
    }

    private fun NotificationEvent.toDto() = NotificationEventDto(
        id = id!!,
        reminderId = reminderId,
        alertType = alertType,
        title = title,
        message = message,
        locationLabel = locationLabel,
        isSimulated = isSimulated,
        acknowledged = acknowledged,
        isRead = isRead,
        createdAt = createdAt.toString()
    )
}
