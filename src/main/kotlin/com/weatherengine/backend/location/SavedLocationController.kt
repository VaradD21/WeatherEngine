package com.weatherengine.backend.location

import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.common.ApiException
import com.weatherengine.backend.user.UserRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.math.BigDecimal
import java.util.UUID

data class SavedLocationDto(
    val id: UUID,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val isPrimary: Boolean
)

data class CreateSavedLocationRequest(
    @field:NotBlank(message = "Label is required")
    val label: String,
    @field:DecimalMin("-90.0") @field:DecimalMax("90.0")
    val latitude: Double,
    @field:DecimalMin("-180.0") @field:DecimalMax("180.0")
    val longitude: Double,
    val isPrimary: Boolean = false
)

@RestController
@RequestMapping("/api/locations")
class SavedLocationController(
    private val locationRepository: LocationRepository,
    private val userRepository: UserRepository
) {

    @GetMapping
    fun listLocations(@AuthenticationPrincipal principal: AuthenticatedUser): List<SavedLocationDto> {
        return locationRepository.findByUserId(principal.userId).map { it.toDto() }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun addLocation(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @Valid @RequestBody request: CreateSavedLocationRequest
    ): SavedLocationDto {
        val user = userRepository.findById(principal.userId).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "User not found")
        }
        if (request.isPrimary) {
            locationRepository.findByUserId(principal.userId).forEach { existing ->
                if (existing.isPrimary) {
                    existing.isPrimary = false
                    locationRepository.save(existing)
                }
            }
        }
        val saved = locationRepository.save(
            Location(
                user = user,
                label = request.label.trim(),
                latitude = BigDecimal.valueOf(request.latitude),
                longitude = BigDecimal.valueOf(request.longitude),
                isPrimary = request.isPrimary
            )
        )
        return saved.toDto()
    }

    @PutMapping("/{id}/primary")
    @Transactional
    fun setPrimary(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @PathVariable id: UUID
    ): SavedLocationDto {
        val target = locationRepository.findById(id).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "Location not found")
        }
        if (target.user.id != principal.userId) {
            throw ApiException(HttpStatus.FORBIDDEN, "Cannot modify another user's location")
        }
        locationRepository.findByUserId(principal.userId).forEach { loc ->
            val shouldBePrimary = loc.id == id
            if (loc.isPrimary != shouldBePrimary) {
                loc.isPrimary = shouldBePrimary
                locationRepository.save(loc)
            }
        }
        return target.apply { isPrimary = true }.toDto()
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    fun deleteLocation(
        @AuthenticationPrincipal principal: AuthenticatedUser,
        @PathVariable id: UUID
    ) {
        val target = locationRepository.findById(id).orElseThrow {
            ApiException(HttpStatus.NOT_FOUND, "Location not found")
        }
        if (target.user.id != principal.userId) {
            throw ApiException(HttpStatus.FORBIDDEN, "Cannot delete another user's location")
        }
        locationRepository.delete(target)
    }

    private fun Location.toDto() = SavedLocationDto(
        id = id!!,
        label = label ?: "Saved Location",
        latitude = latitude.toDouble(),
        longitude = longitude.toDouble(),
        isPrimary = isPrimary
    )
}

