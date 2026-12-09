package com.weatherengine.backend.integration

import com.fasterxml.jackson.databind.ObjectMapper
import com.weatherengine.backend.alert.AlertSchedulerService
import com.weatherengine.backend.alert.NotificationDeliveryService
import com.weatherengine.backend.persona.Persona
import com.weatherengine.backend.persona.PersonaRepository
import com.weatherengine.backend.user.User
import com.weatherengine.backend.user.UserPreferences
import com.weatherengine.backend.user.UserPreferencesRepository
import com.weatherengine.backend.user.UserRepository
import com.weatherengine.backend.weather.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NewFeaturesIntegrationTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var userRepository: UserRepository
    @Autowired private lateinit var passwordEncoder: PasswordEncoder
    @Autowired private lateinit var alertSchedulerService: AlertSchedulerService
    @Autowired private lateinit var notificationDeliveryService: NotificationDeliveryService
    @Autowired private lateinit var userPreferencesRepository: UserPreferencesRepository
    @Autowired private lateinit var personaRepository: PersonaRepository

    private fun signupAndGetToken(email: String): String {
        val body = mapOf("email" to email, "password" to "StrongPass123!")
        val result = mockMvc.perform(
            post("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))
        ).andExpect(status().is2xxSuccessful).andReturn()
        return objectMapper.readTree(result.response.contentAsString).get("token").asText()
    }

    @Test
    fun `saved locations CRUD and ownership isolation`() {
        val suffix = UUID.randomUUID().toString().take(8)
        val tokenA = signupAndGetToken("locA-$suffix@test.com")
        val tokenB = signupAndGetToken("locB-$suffix@test.com")

        val createRes = mockMvc.perform(
            post("/api/locations")
                .header("Authorization", "Bearer $tokenA")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"label":"Home","latitude":19.076,"longitude":72.8777,"isPrimary":true}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.label").value("Home"))
            .andExpect(jsonPath("$.isPrimary").value(true))
            .andReturn()

        val locId = objectMapper.readTree(createRes.response.contentAsString).get("id").asText()

        // User B cannot delete User A's location
        mockMvc.perform(
            delete("/api/locations/$locId")
                .header("Authorization", "Bearer $tokenB")
        ).andExpect(status().isForbidden)

        // User A can list and delete
        mockMvc.perform(
            get("/api/locations")
                .header("Authorization", "Bearer $tokenA")
        ).andExpect(status().isOk).andExpect(jsonPath("$[0].id").value(locId))

        mockMvc.perform(
            delete("/api/locations/$locId")
                .header("Authorization", "Bearer $tokenA")
        ).andExpect(status().isNoContent)
    }

    @Test
    fun `conditional alert rules evaluate all 6 weather conditions`() {
        val rainBundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                current = OpenMeteoCurrentWeather(temperature2m = 25.0, precipitation = 12.0, windSpeed10m = 50.0, weatherCode = 95, apparentTemperature = 40.0),
                hourly = OpenMeteoHourlyForecast(visibility = listOf(500.0)),
                daily = OpenMeteoDailyForecast(precipitationProbabilityMax = listOf(90))
            ),
            airQuality = OpenMeteoAirQualityResponse(current = OpenMeteoCurrentAirQuality(usAqi = 180))
        )

        assertTrue(alertSchedulerService.matchesConditionalRule("HEAVY_RAIN", null, rainBundle))
        assertTrue(alertSchedulerService.matchesConditionalRule("HIGH_AQI", null, rainBundle))
        assertTrue(alertSchedulerService.matchesConditionalRule("EXTREME_HEAT", null, rainBundle))
        assertTrue(alertSchedulerService.matchesConditionalRule("THUNDERSTORM", null, rainBundle))
        assertTrue(alertSchedulerService.matchesConditionalRule("HIGH_WIND", null, rainBundle))
        assertTrue(alertSchedulerService.matchesConditionalRule("FOG_LOW_VISIBILITY", null, rainBundle))

        val clearBundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                current = OpenMeteoCurrentWeather(temperature2m = 22.0, precipitation = 0.0, windSpeed10m = 5.0, weatherCode = 0, apparentTemperature = 22.0),
                hourly = OpenMeteoHourlyForecast(visibility = listOf(10000.0)),
                daily = OpenMeteoDailyForecast(precipitationProbabilityMax = listOf(0))
            ),
            airQuality = OpenMeteoAirQualityResponse(current = OpenMeteoCurrentAirQuality(usAqi = 25))
        )

        assertFalse(alertSchedulerService.matchesConditionalRule("HEAVY_RAIN", null, clearBundle))
        assertFalse(alertSchedulerService.matchesConditionalRule("HIGH_AQI", null, clearBundle))
        assertFalse(alertSchedulerService.matchesConditionalRule("EXTREME_HEAT", null, clearBundle))
        assertFalse(alertSchedulerService.matchesConditionalRule("THUNDERSTORM", null, clearBundle))
        assertFalse(alertSchedulerService.matchesConditionalRule("HIGH_WIND", null, clearBundle))
        assertFalse(alertSchedulerService.matchesConditionalRule("FOG_LOW_VISIBILITY", null, clearBundle))
    }

    @Test
    fun `notification events pending acknowledge and read lifecycle`() {
        val suffix = UUID.randomUUID().toString().take(8)
        val email = "notif-$suffix@test.com"
        val token = signupAndGetToken(email)
        val user = userRepository.findByEmail(email)!!

        val event = notificationDeliveryService.recordNotification(
            userId = user.id!!,
            alertType = "HEAVY_RAIN",
            title = "DEMO / SIMULATED WEATHER ALERT: HEAVY RAIN",
            message = "Simulated heavy rain",
            locationLabel = "Mumbai",
            isSimulated = true
        )

        mockMvc.perform(
            get("/api/notifications/pending")
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].id").value(event.id.toString()))
            .andExpect(jsonPath("$[0].isSimulated").value(true))

        mockMvc.perform(
            post("/api/notifications/${event.id}/acknowledge")
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.acknowledged").value(true))

        mockMvc.perform(
            get("/api/notifications/pending")
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(0))
    }

    @Test
    fun `admin simulation requires ADMIN role and exercises conditional alerts`() {
        val suffix = UUID.randomUUID().toString().take(8)
        val userToken = signupAndGetToken("user-$suffix@test.com")

        // Ordinary user is forbidden from /api/admin/**
        mockMvc.perform(
            get("/api/admin/overview")
                .header("Authorization", "Bearer $userToken")
        ).andExpect(status().isForbidden)

        // Create ADMIN user and login
        val adminEmail = "admin-$suffix@test.com"
        userRepository.save(
            User(
                email = adminEmail,
                passwordHash = passwordEncoder.encode("AdminPass123!"),
                role = "ADMIN"
            )
        )
        val loginRes = mockMvc.perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"$adminEmail","password":"AdminPass123!"}""")
        ).andExpect(status().is2xxSuccessful).andReturn()
        val adminToken = objectMapper.readTree(loginRes.response.contentAsString).get("token").asText()

        mockMvc.perform(
            post("/api/admin/simulations")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"eventType":"HEAVY_RAIN","severity":"WARNING","latitude":19.076,"longitude":72.8777,"locationLabel":"Mumbai"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.banner").value("DEMO / SIMULATED WEATHER ALERT"))
            .andExpect(jsonPath("$.active").value(true))

        mockMvc.perform(
            post("/api/admin/simulations/reset")
                .header("Authorization", "Bearer $adminToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.stoppedCount").value(1))
    }

    @Test
    fun `tomorrow forecast does not trigger today reminder and vice versa`() {
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
        val tomorrow = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1).toString()

        val rainTomorrowOnlyBundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                timezone = "UTC",
                current = OpenMeteoCurrentWeather(temperature2m = 24.0, precipitation = 0.0),
                daily = OpenMeteoDailyForecast(
                    time = listOf(today, tomorrow),
                    precipitationProbabilityMax = listOf(5, 90),
                    precipitationSum = listOf(0.0, 25.0)
                )
            )
        )

        assertFalse(alertSchedulerService.matchesConditionalRule("HEAVY_RAIN", null, rainTomorrowOnlyBundle, "TODAY"))
        assertTrue(alertSchedulerService.matchesConditionalRule("HEAVY_RAIN", null, rainTomorrowOnlyBundle, "TOMORROW"))
    }

    @Test
    fun `assistant switches persona in database and parses custom AQI threshold`() {
        if (personaRepository.findByCode("outdoor_fitness") == null) {
            personaRepository.save(Persona(code = "outdoor_fitness", displayName = "Outdoor Fitness Enthusiast"))
        }
        val suffix = UUID.randomUUID().toString().take(8)
        val token = signupAndGetToken("assist-$suffix@test.com")

        mockMvc.perform(
            post("/api/assistant/chat")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"query":"Switch to fitness persona"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.intent").value("SWITCH_PERSONA"))
            .andExpect(jsonPath("$.suggestedAction").value("REFRESH_HOMEPAGE"))

        mockMvc.perform(
            get("/api/users/me/personas")
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].code").value("outdoor_fitness"))

        mockMvc.perform(
            post("/api/assistant/chat")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"query":"Alert me when AQI exceeds 150 tomorrow"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.intent").value("CREATE_WEATHER_ALERT"))
            .andExpect(jsonPath("$.createdReminderId").isNotEmpty)

        mockMvc.perform(
            get("/api/alerts/reminders")
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].conditionType").value("HIGH_AQI"))
            .andExpect(jsonPath("$[0].thresholdValue").value(150.0))
    }

    @Test
    fun `admin simulation only notifies opted-in test users`() {
        val suffix = UUID.randomUUID().toString().take(8)
        val optedInEmail = "optin-$suffix@test.com"
        val optedInToken = signupAndGetToken(optedInEmail)
        val optedInUser = userRepository.findByEmail(optedInEmail)!!
        userPreferencesRepository.save(UserPreferences(userId = optedInUser.id!!, simulationOptIn = true))

        mockMvc.perform(
            post("/api/alerts/reminders")
                .header("Authorization", "Bearer $optedInToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"locationLabel":"Mumbai","latitude":19.076,"longitude":72.8777,"conditionType":"HEAVY_RAIN","timeWindow":"TOMORROW"}""")
        ).andExpect(status().isCreated)

        val adminEmail = "simadmin-$suffix@test.com"
        userRepository.save(User(email = adminEmail, passwordHash = passwordEncoder.encode("AdminPass123!"), role = "ADMIN"))
        val loginRes = mockMvc.perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"$adminEmail","password":"AdminPass123!"}""")
        ).andExpect(status().isOk).andReturn()
        val adminToken = objectMapper.readTree(loginRes.response.contentAsString).get("token").asText()

        mockMvc.perform(
            post("/api/admin/simulations")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"eventType":"HEAVY_RAIN","severity":"WARNING","latitude":19.076,"longitude":72.8777,"locationLabel":"Mumbai","timeWindow":"TOMORROW"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.matchedReminders").value(1))
            .andExpect(jsonPath("$.notificationsDispatched").value(1))

        mockMvc.perform(
            get("/api/notifications/pending")
                .header("Authorization", "Bearer $optedInToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].isSimulated").value(true))
    }
}

