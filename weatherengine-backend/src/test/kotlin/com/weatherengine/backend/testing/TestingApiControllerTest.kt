package com.weatherengine.backend.testing

import com.weatherengine.backend.alert.AlertLogRepository
import com.weatherengine.backend.alert.WeatherAlertService
import com.weatherengine.backend.persona.PersonaService
import com.weatherengine.backend.user.UserHealthProfileRepository
import com.weatherengine.backend.user.UserRepository
import com.weatherengine.backend.weather.OpenMeteoAirQualityResponse
import com.weatherengine.backend.weather.OpenMeteoCurrentAirQuality
import com.weatherengine.backend.weather.WeatherBundleDto
import com.weatherengine.backend.weather.WeatherCacheService
import com.weatherengine.backend.weather.WidgetBuilder
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.cache.CacheManager

class TestingApiControllerTest {

    private val cacheManager = mockk<CacheManager>(relaxed = true)
    private val overrideService = WeatherOverrideService(cacheManager)
    private val weatherCacheService = mockk<WeatherCacheService>()
    private val weatherAlertService = WeatherAlertService()
    private val alertLogRepository = mockk<AlertLogRepository>(relaxed = true)
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val userHealthProfileRepository = mockk<UserHealthProfileRepository>(relaxed = true)
    private val personaService = mockk<PersonaService>(relaxed = true)
    private val widgetBuilder = WidgetBuilder()

    private val controller = TestingApiController(
        weatherOverrideService = overrideService,
        weatherCacheService = weatherCacheService,
        weatherAlertService = weatherAlertService,
        alertLogRepository = alertLogRepository,
        userRepository = userRepository,
        userHealthProfileRepository = userHealthProfileRepository,
        personaService = personaService,
        widgetBuilder = widgetBuilder
    )

    @Test
    fun `applyPreset creates preset override with AQI 1000`() {
        val req = PresetApplyRequest(
            presetKey = "HAZARDOUS_AQI_1000",
            latitude = 28.6139,
            longitude = 77.2090
        )

        val response = controller.applyPreset(req)
        assertNotNull(response.body)
        assertEquals(1000, response.body?.usAqi)
        assertEquals(480.0, response.body?.pm25)
    }

    @Test
    fun `evaluateNotifications returns hazardous alert for AQI 1000`() {
        val bundle = WeatherBundleDto(
            airQuality = OpenMeteoAirQualityResponse(
                current = OpenMeteoCurrentAirQuality(usAqi = 1000)
            )
        )
        every { weatherCacheService.getCachedWeatherBundle(28.6139, 77.2090) } returns bundle

        val req = NotificationEvaluateRequest(latitude = 28.6139, longitude = 77.2090)
        val response = controller.evaluateNotifications(req)

        val alerts = response.body ?: emptyList()
        assertEquals(1, alerts.size)
        assertEquals("AQI_HAZARDOUS", alerts[0].alertType)
    }
}
