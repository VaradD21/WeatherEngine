package com.weatherengine.backend.alert

import com.weatherengine.backend.user.UserHealthProfile
import com.weatherengine.backend.user.UserHealthProfileRepository
import com.weatherengine.backend.weather.WeatherBundleDto
import com.weatherengine.backend.weather.WeatherCacheService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.Locale

@Service
class AlertSchedulerService(
    private val subscriptionRepository: AlertSubscriptionRepository,
    private val alertLogRepository: AlertLogRepository,
    private val weatherCacheService: WeatherCacheService,
    private val userHealthProfileRepository: UserHealthProfileRepository,
    private val conditionalAlertRepository: ConditionalAlertRepository? = null,
    private val notificationDeliveryService: NotificationDeliveryService? = null
) {
    private val logger = LoggerFactory.getLogger(AlertSchedulerService::class.java)

    companion object {
        private val DEDUP_WINDOW: Duration = Duration.ofHours(6)
    }

    @Scheduled(fixedDelayString = "\${app.alerts.poll-interval-ms:900000}", initialDelay = 60000)
    @Transactional
    fun evaluateAndSendAlerts() {
        evaluateSubscriptions()
        evaluateConditionalAlerts()
    }

    private fun evaluateSubscriptions() {
        val activeSubscriptions = subscriptionRepository.findByActiveTrue()
        if (activeSubscriptions.isEmpty()) return

        val cutoff = Instant.now().minus(DEDUP_WINDOW)

        for (sub in activeSubscriptions) {
            val location = sub.location
            val locationId = location.id ?: continue
            val lat = location.latitude.toDouble()
            val lon = location.longitude.toDouble()

            val latKey = String.format(Locale.US, "%.2f", lat)
            val lonKey = String.format(Locale.US, "%.2f", lon)

            val bundle = try {
                weatherCacheService.getCachedWeatherBundle(lat, lon)
            } catch (ex: Exception) {
                logger.warn("Skipping alert check for location {}: {}", locationId, ex.message)
                continue
            }

            val healthProfile = sub.user.id?.let { userHealthProfileRepository.findById(it).orElse(null) }
            val triggeredType = detectAlertCondition(bundle, healthProfile) ?: continue
            val recentLogs = alertLogRepository.findByLocationIdAndAlertTypeAndSentAtAfter(
                locationId = locationId,
                alertType = triggeredType,
                after = cutoff
            )

            if (recentLogs.isEmpty()) {
                logger.info(
                    "Dispatching {} alert for location ({}, {}) to subscription {}",
                    triggeredType,
                    latKey,
                    lonKey,
                    sub.id
                )
                alertLogRepository.save(
                    AlertLog(
                        location = location,
                        alertType = triggeredType,
                        sentAt = Instant.now()
                    )
                )
            }
        }
    }

    internal fun detectAlertCondition(
        bundle: WeatherBundleDto,
        profile: UserHealthProfile? = null
    ): String? {
        val current = bundle.forecast.current
        val hourly = bundle.forecast.hourly
        val daily = bundle.forecast.daily

        val weatherCode = current?.weatherCode ?: 0
        if (weatherCode in setOf(95, 96, 99)) {
            return "STORM_ALERT"
        }

        val apparentTemp = current?.apparentTemperature ?: current?.temperature2m ?: 25.0
        if (apparentTemp >= 38.0) {
            return "EXTREME_HEAT"
        }

        val aqi = bundle.airQuality?.current?.usAqi ?: 0
        val uv = hourly?.uvIndex?.firstOrNull { it != null } ?: daily?.uvIndexMax?.firstOrNull() ?: 0.0
        val humidity = current?.relativeHumidity2m ?: 50

        if (profile != null && profile.alertsEnabled) {
            if (aqi >= profile.aqiThreshold) {
                return if (profile.hasAsthma) "ASTHMA_AQI_ALERT" else "HIGH_AQI"
            }
            if (uv >= profile.uvThreshold) {
                return if (profile.hasSkinSensitivity) "SKIN_UV_ALERT" else "HIGH_UV_ALERT"
            }
            if (humidity >= profile.humidityThreshold) {
                return "HIGH_HUMIDITY_ALERT"
            }
            if (profile.hasAllergies) {
                val pollen = listOfNotNull(
                    bundle.airQuality?.current?.grassPollen,
                    bundle.airQuality?.current?.birchPollen,
                    bundle.airQuality?.current?.ragweedPollen
                ).maxOrNull() ?: 0.0
                if (pollen >= 50.0) {
                    return "POLLEN_ALLERGY_ALERT"
                }
            }
        }

        if (aqi >= 151) {
            return "HIGH_AQI"
        }

        return null
    }

    @Transactional
    fun evaluateConditionalAlerts() {
        val repo = conditionalAlertRepository ?: return
        val now = Instant.now()
        val horizonEnd = now.plus(Duration.ofDays(16))
        val activeReminders = repo.findByActiveTrue().filter { reminder ->
            val expired = reminder.expiresAt?.isBefore(now) == true || reminder.endAt?.isBefore(now) == true
            if (expired) {
                reminder.active = false
                reminder.status = AlertStatus.EXPIRED.name
                repo.save(reminder)
                return@filter false
            }
            val start = reminder.startAt
            if (start != null && start.isAfter(horizonEnd)) {
                if (reminder.status != AlertStatus.WAITING_FOR_FORECAST.name) {
                    reminder.status = AlertStatus.WAITING_FOR_FORECAST.name
                    repo.save(reminder)
                }
                return@filter false
            }
            if (reminder.status == AlertStatus.WAITING_FOR_FORECAST.name) {
                reminder.status = AlertStatus.ACTIVE.name
            }
            true
        }
        if (activeReminders.isEmpty()) return

        // Group by normalized (lat, lon) so weather is fetched once per unique location
        val grouped = activeReminders.groupBy {
            String.format(Locale.US, "%.2f,%.2f", it.latitude, it.longitude)
        }

        for ((_, remindersAtLocation) in grouped) {
            val sample = remindersAtLocation.first()
            val bundle = try {
                weatherCacheService.getCachedWeatherBundle(sample.latitude, sample.longitude)
            } catch (ex: Exception) {
                logger.warn("Skipping conditional alert check for ({}, {}): {}", sample.latitude, sample.longitude, ex.message)
                continue
            }

            for (reminder in remindersAtLocation) {
                reminder.lastEvaluatedAt = now
                val cooldownCutoff = now.minus(Duration.ofHours(reminder.cooldownHours.toLong()))
                if (reminder.lastTriggeredAt?.isAfter(cooldownCutoff) == true) {
                    repo.save(reminder)
                    continue
                }

                if (matchesConditionalRule(
                        reminder.conditionType,
                        reminder.thresholdValue,
                        bundle,
                        reminder.timeWindow,
                        reminder.startAt,
                        reminder.endAt,
                        reminder.timezone
                    )
                ) {
                    val uid = reminder.user.id ?: continue
                    val reasonSuffix = reminder.contextReason?.let { " ($it)" } ?: ""
                    notificationDeliveryService?.recordNotification(
                        userId = uid,
                        alertType = reminder.conditionType,
                        title = "Weather Alert: ${reminder.conditionType.replace('_', ' ')}",
                        message = "Condition ${reminder.conditionType.replace('_', ' ')} detected for ${reminder.locationLabel}$reasonSuffix.",
                        locationLabel = reminder.locationLabel,
                        isSimulated = false,
                        reminderId = reminder.id
                    )
                    reminder.lastTriggeredAt = now
                }
                repo.save(reminder)
            }
        }
    }

    fun matchesConditionalRule(
        conditionType: String,
        threshold: Double?,
        bundle: WeatherBundleDto,
        timeWindow: String = AlertTimeWindow.TODAY.name,
        startAt: Instant? = null,
        endAt: Instant? = null,
        timezone: String = "UTC"
    ): Boolean {
        val current = bundle.forecast.current
        val hourly = bundle.forecast.hourly
        val daily = bundle.forecast.daily

        // If explicit [startAt, endAt] range or TOMORROW is specified, evaluate matching dates in destination timezone
        if (startAt != null && endAt != null) {
            val zone = runCatching { java.time.ZoneId.of(timezone) }.getOrDefault(java.time.ZoneOffset.UTC)
            val startDate = java.time.LocalDate.ofInstant(startAt, zone)
            val endDate = java.time.LocalDate.ofInstant(endAt, zone)
            val targetDates = generateSequence(startDate) { d -> if (d.isBefore(endDate)) d.plusDays(1) else null }.map { it.toString() }.toSet()

            val dailyIndices = daily?.time?.mapIndexedNotNull { idx, d -> if (d in targetDates) idx else null }.orEmpty()
            val hourlyIndices = hourly?.time?.mapIndexedNotNull { idx, ts ->
                val datePart = ts.substringBefore('T')
                if (datePart in targetDates) idx else null
            }.orEmpty()

            if (dailyIndices.isEmpty() && hourlyIndices.isEmpty()) return false

            return when (conditionType.uppercase()) {
                "HEAVY_RAIN" -> {
                    val maxProb = dailyIndices.mapNotNull { daily?.precipitationProbabilityMax?.getOrNull(it) }.maxOrNull() ?: 0
                    val maxSum = dailyIndices.mapNotNull { daily?.precipitationSum?.getOrNull(it) }.maxOrNull() ?: 0.0
                    maxProb >= (threshold?.toInt() ?: 70) || maxSum >= (threshold ?: 10.0)
                }
                "HIGH_AQI" -> (bundle.airQuality?.current?.usAqi ?: 0) >= (threshold?.toInt() ?: 150)
                "EXTREME_HEAT" -> {
                    val maxT = dailyIndices.mapNotNull { daily?.temperature2mMax?.getOrNull(it) }.maxOrNull()
                        ?: hourlyIndices.mapNotNull { hourly?.temperature2m?.getOrNull(it) }.maxOrNull() ?: 25.0
                    maxT >= (threshold ?: 38.0)
                }
                "THUNDERSTORM" -> {
                    dailyIndices.any { (daily?.weatherCode?.getOrNull(it) ?: 0) in setOf(95, 96, 99) } ||
                        hourlyIndices.any { (hourly?.weatherCode?.getOrNull(it) ?: 0) in setOf(95, 96, 99) }
                }
                "HIGH_WIND" -> {
                    val maxW = dailyIndices.mapNotNull { daily?.windSpeed10mMax?.getOrNull(it) }.maxOrNull()
                        ?: hourlyIndices.mapNotNull { hourly?.windSpeed10m?.getOrNull(it) }.maxOrNull() ?: 0.0
                    maxW >= (threshold ?: 45.0)
                }
                "FOG_LOW_VISIBILITY" -> {
                    val minV = hourlyIndices.mapNotNull { hourly?.visibility?.getOrNull(it) }.minOrNull() ?: 10000.0
                    minV <= (threshold ?: 1000.0) || hourlyIndices.any { (hourly?.weatherCode?.getOrNull(it) ?: 0) in setOf(45, 48) }
                }
                else -> false
            }
        }

        if (timeWindow.equals(AlertTimeWindow.TOMORROW.name, ignoreCase = true)) {
            val zone = runCatching { java.time.ZoneId.of(bundle.forecast.timezone ?: "UTC") }
                .getOrDefault(java.time.ZoneOffset.UTC)
            val tomorrowDate = java.time.LocalDate.now(zone).plusDays(1).toString()
            val dailyIdx = daily?.time?.indexOfFirst { it == tomorrowDate }?.takeIf { it >= 0 }
            val hourlyIndices = hourly?.time?.mapIndexedNotNull { idx, ts ->
                if (ts.startsWith(tomorrowDate)) idx else null
            }.orEmpty()

            return when (conditionType.uppercase()) {
                "HEAVY_RAIN" -> {
                    val maxProb = dailyIdx?.let { daily?.precipitationProbabilityMax?.getOrNull(it) } ?: 0
                    val precipSum = dailyIdx?.let { daily?.precipitationSum?.getOrNull(it) } ?: 0.0
                    maxProb >= (threshold?.toInt() ?: 70) || precipSum >= (threshold ?: 10.0)
                }
                "HIGH_AQI" -> {
                    val aqi = bundle.airQuality?.current?.usAqi ?: 0
                    aqi >= (threshold?.toInt() ?: 150)
                }
                "EXTREME_HEAT" -> {
                    val maxTemp = dailyIdx?.let { daily?.temperature2mMax?.getOrNull(it) }
                        ?: hourlyIndices.mapNotNull { hourly?.temperature2m?.getOrNull(it) }.maxOrNull()
                        ?: 25.0
                    maxTemp >= (threshold ?: 38.0)
                }
                "THUNDERSTORM" -> {
                    val dailyCode = dailyIdx?.let { daily?.weatherCode?.getOrNull(it) }
                    val hourlyStorm = hourlyIndices.any { (hourly?.weatherCode?.getOrNull(it) ?: 0) in setOf(95, 96, 99) }
                    dailyCode in setOf(95, 96, 99) || hourlyStorm
                }
                "HIGH_WIND" -> {
                    val maxWind = dailyIdx?.let { daily?.windSpeed10mMax?.getOrNull(it) }
                        ?: hourlyIndices.mapNotNull { hourly?.windSpeed10m?.getOrNull(it) }.maxOrNull()
                        ?: 0.0
                    maxWind >= (threshold ?: 45.0)
                }
                "FOG_LOW_VISIBILITY" -> {
                    val minVis = hourlyIndices.mapNotNull { hourly?.visibility?.getOrNull(it) }.minOrNull() ?: 10000.0
                    val hourlyFog = hourlyIndices.any { (hourly?.weatherCode?.getOrNull(it) ?: 0) in setOf(45, 48) }
                    minVis <= (threshold ?: 1000.0) || hourlyFog
                }
                else -> false
            }
        }

        return when (conditionType.uppercase()) {
            "HEAVY_RAIN" -> {
                val precip = current?.precipitation ?: 0.0
                val maxProb = daily?.precipitationProbabilityMax?.firstOrNull() ?: 0
                precip >= (threshold ?: 5.0) || maxProb >= (threshold?.toInt() ?: 70)
            }
            "HIGH_AQI" -> {
                val aqi = bundle.airQuality?.current?.usAqi ?: 0
                aqi >= (threshold?.toInt() ?: 150)
            }
            "EXTREME_HEAT" -> {
                val temp = current?.apparentTemperature ?: current?.temperature2m ?: 25.0
                temp >= (threshold ?: 38.0)
            }
            "THUNDERSTORM" -> (current?.weatherCode ?: 0) in setOf(95, 96, 99)
            "HIGH_WIND" -> (current?.windSpeed10m ?: 0.0) >= (threshold ?: 45.0)
            "FOG_LOW_VISIBILITY" -> {
                val vis = hourly?.visibility?.firstOrNull { it != null } ?: 10000.0
                vis <= (threshold ?: 1000.0) || (current?.weatherCode ?: 0) in setOf(45, 48)
            }
            else -> false
        }
    }

    internal fun detectAlertCondition(bundle: WeatherBundleDto): String? =
        detectAlertCondition(bundle, null)
}
