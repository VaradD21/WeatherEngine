package com.weatherengine.backend.testing

import com.weatherengine.backend.alert.WeatherAlertService
import com.weatherengine.backend.user.UserHealthProfile
import com.weatherengine.backend.weather.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class WeatherAlertServiceTest {

    private val alertService = WeatherAlertService()

    @Test
    fun `evaluateAlerts triggers CRITICAL AQI_HAZARDOUS alert when AQI is 1000`() {
        val bundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                latitude = 28.61,
                longitude = 77.20
            ),
            airQuality = OpenMeteoAirQualityResponse(
                current = OpenMeteoCurrentAirQuality(usAqi = 1000)
            )
        )

        val alerts = alertService.evaluateAlerts(bundle, null)
        assertTrue(alerts.isNotEmpty())
        val aqiAlert = alerts.firstOrNull { it.alertType == "AQI_HAZARDOUS" }
        assertNotNull(aqiAlert)
        assertEquals("CRITICAL", aqiAlert?.severity)
        assertTrue(aqiAlert!!.headline.contains("1000"))
    }

    @Test
    fun `evaluateAlerts triggers personalized alert when AQI exceeds user health threshold`() {
        val userProfile = UserHealthProfile(
            userId = UUID.randomUUID(),
            hasAsthma = true,
            aqiThreshold = 80
        )

        val bundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(latitude = 28.61, longitude = 77.20),
            airQuality = OpenMeteoAirQualityResponse(
                current = OpenMeteoCurrentAirQuality(usAqi = 120)
            )
        )

        val alerts = alertService.evaluateAlerts(bundle, userProfile)
        val alert = alerts.firstOrNull { it.alertType == "AQI_ALERT" }
        assertNotNull(alert)
        assertTrue(alert!!.message.contains("threshold of 80"))
    }

    @Test
    fun `evaluateAlerts triggers severe thunderstorm and extreme heat alerts`() {
        val bundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                latitude = 19.07,
                longitude = 72.87,
                current = OpenMeteoCurrentWeather(
                    weatherCode = 95,
                    apparentTemperature = 46.0,
                    windSpeed10m = 65.0
                )
            )
        )

        val alerts = alertService.evaluateAlerts(bundle)
        assertTrue(alerts.any { it.alertType == "SEVERE_THUNDERSTORM" })
        assertTrue(alerts.any { it.alertType == "HEAT_WAVE" })
        assertTrue(alerts.any { it.alertType == "WIND_GALE" })
    }
}
