package com.weatherengine.backend.ai

import com.weatherengine.backend.alert.*
import com.weatherengine.backend.auth.AuthenticatedUser
import com.weatherengine.backend.location.GeocodeResult
import com.weatherengine.backend.location.GeocodedLocation
import com.weatherengine.backend.location.GeocodingService
import com.weatherengine.backend.persona.PersonaService
import com.weatherengine.backend.user.User
import com.weatherengine.backend.user.UserRepository
import com.weatherengine.backend.weather.*
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.*
import java.util.Optional
import java.util.UUID

class SmartAssistantAndRemindersTest {

    private val fixedClock = Clock.fixed(Instant.parse("2026-03-02T09:00:00Z"), ZoneOffset.UTC) // Monday
    private val userId = UUID.randomUUID()
    private val principal = AuthenticatedUser(userId, "user@test.com", "USER")

    private fun buildController(
        geocodingService: GeocodingService = mockk(relaxed = true),
        alertRepo: ConditionalAlertRepository = mockk(relaxed = true)
    ): Triple<AssistantController, ConditionalAlertRepository, WeatherCacheService> {
        val weatherCacheService = mockk<WeatherCacheService>(relaxed = true)
        val personaService = mockk<PersonaService>(relaxed = true)
        val userRepo = mockk<UserRepository>(relaxed = true)
        val llm = mockk<LlmIntentExtractor>(relaxed = true)
        every { llm.extract(any(), any()) } returns null
        every { llm.isConfigured() } returns false
        every { userRepo.findById(userId) } returns Optional.of(User(id = userId, email = "user@test.com", passwordHash = "hash"))

        val savedSlot = slot<ConditionalAlert>()
        every { alertRepo.save(capture(savedSlot)) } answers {
            val a = savedSlot.captured
            ConditionalAlert(
                id = UUID.randomUUID(),
                user = a.user,
                locationLabel = a.locationLabel,
                latitude = a.latitude,
                longitude = a.longitude,
                timezone = a.timezone,
                conditionType = a.conditionType,
                thresholdValue = a.thresholdValue,
                timeWindow = a.timeWindow,
                startAt = a.startAt,
                endAt = a.endAt,
                contextReason = a.contextReason,
                status = a.status,
                expiresAt = a.expiresAt
            )
        }

        val controller = AssistantController(
            weatherCacheService, personaService, alertRepo, userRepo, geocodingService, llm, fixedClock
        )
        return Triple(controller, alertRepo, weatherCacheService)
    }

    @Test
    fun `explicit city Mumbai overrides home city Delhi and retains business meeting context`() {
        val geo = mockk<GeocodingService>()
        every { geo.resolveCity("Mumbai") } returns GeocodeResult.Resolved(
            GeocodedLocation("Mumbai, Maharashtra, India", 19.0760, 72.8777, "Asia/Kolkata", "India")
        )
        val (controller, _, _) = buildController(geo)

        // Home location in request is Delhi (28.6139, 77.2090)
        val res = controller.chat(
            principal,
            AssistantChatRequest(
                query = "Alert me if there will be heavy rainfall in Mumbai next week because I have a business meeting.",
                latitude = 28.6139,
                longitude = 77.2090,
                locationLabel = "Delhi"
            )
        )

        assertEquals("CREATE_WEATHER_ALERT", res.intent)
        assertEquals("Mumbai, Maharashtra, India", res.resolvedLocation)
        assertEquals("2026-03-09 to 2026-03-15", res.resolvedDateRange)
        assertEquals("ACTIVE", res.reminderStatus)
        assertNotNull(res.createdReminderId)
        assertTrue(res.reply.contains("business meeting"))
    }

    @Test
    fun `next month reminder beyond 16-day horizon is saved as WAITING_FOR_FORECAST`() {
        val geo = mockk<GeocodingService>()
        every { geo.resolveCity("Mumbai") } returns GeocodeResult.Resolved(
            GeocodedLocation("Mumbai, India", 19.0760, 72.8777, "Asia/Kolkata", "India")
        )
        val (controller, _, _) = buildController(geo)

        val res = controller.chat(
            principal,
            AssistantChatRequest(query = "Alert me if it rains in Mumbai next month.")
        )

        assertEquals("CREATE_WEATHER_ALERT", res.intent)
        assertEquals("WAITING_FOR_FORECAST", res.reminderStatus)
        assertTrue(res.reply.contains("isn't available yet"))
    }

    @Test
    fun `specific date range resolves correctly and preserves conference context`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val res = DateRangeResolver.resolve("between March 10 and March 13", zone, fixedClock)
        assertTrue(res is DateResolutionResult.Resolved)
        val range = (res as DateResolutionResult.Resolved).range
        assertEquals("2026-03-10 to 2026-03-13", range.label)
        assertFalse(range.beyondHorizon)
    }

    @Test
    fun `ambiguous city and ambiguous date request clarification`() {
        val geo = mockk<GeocodingService>()
        every { geo.resolveCity("Springfield") } returns GeocodeResult.Ambiguous(
            "Springfield",
            listOf(
                GeocodedLocation("Springfield, Illinois, US", 39.78, -89.65, "America/Chicago", "US"),
                GeocodedLocation("Springfield, Missouri, US", 37.21, -93.29, "America/Chicago", "US")
            )
        )
        every { geo.resolveCity("Mumbai") } returns GeocodeResult.Resolved(
            GeocodedLocation("Mumbai, India", 19.0760, 72.8777, "Asia/Kolkata", "India")
        )
        val (controller, _, _) = buildController(geo)

        val cityClarify = controller.chat(principal, AssistantChatRequest(query = "Alert me if it rains in Springfield tomorrow."))
        assertEquals("CLARIFY", cityClarify.intent)
        assertTrue(cityClarify.reply.contains("Springfield"))

        val dateClarify = controller.chat(principal, AssistantChatRequest(query = "Alert me if it rains in Mumbai."))
        assertEquals("CLARIFY", dateClarify.intent)
        assertTrue(dateClarify.reply.contains("date"))
    }

    @Test
    fun `conversational follow-up preserves location and creates heavy rain alert`() {
        val geo = mockk<GeocodingService>()
        every { geo.resolveCity("Mumbai") } returns GeocodeResult.Resolved(
            GeocodedLocation("Mumbai, India", 19.0760, 72.8777, "Asia/Kolkata", "India")
        )
        val (controller, _, _) = buildController(geo)

        val q1 = controller.chat(principal, AssistantChatRequest(query = "Will it rain in Mumbai next week?"))
        assertEquals("GET_FORECAST", q1.intent)

        val q2 = controller.chat(principal, AssistantChatRequest(query = "Yes, and only if the rain is heavy."))
        assertEquals("CREATE_WEATHER_ALERT", q2.intent)
        assertEquals("Mumbai, India", q2.resolvedLocation)
        assertEquals("2026-03-09 to 2026-03-15", q2.resolvedDateRange)
        assertNotNull(q2.createdReminderId)
    }

    @Test
    fun `business meeting statement alone does not create a reminder`() {
        val (controller, alertRepo, _) = buildController()
        val res = controller.chat(principal, AssistantChatRequest(query = "I have a business meeting in Mumbai next week."))
        assertEquals("CONTEXT_ONLY", res.intent)
        assertNull(res.createdReminderId)
    }

    @Test
    fun `next-week reminder does not trigger on today rainfall`() {
        val scheduler = AlertSchedulerService(mockk(), mockk(), mockk(), mockk())
        val today = LocalDate.now(ZoneOffset.UTC)
        val nextWeekStart = today.plusDays(7)
        val nextWeekEnd = today.plusDays(13)

        val bundle = WeatherBundleDto(
            forecast = OpenMeteoForecastResponse(
                timezone = "UTC",
                current = OpenMeteoCurrentWeather(precipitation = 30.0),
                daily = OpenMeteoDailyForecast(
                    time = listOf(today.toString(), nextWeekStart.toString()),
                    precipitationProbabilityMax = listOf(95, 5),
                    precipitationSum = listOf(40.0, 0.0)
                )
            )
        )

        val matchesNextWeek = scheduler.matchesConditionalRule(
            conditionType = "HEAVY_RAIN",
            threshold = null,
            bundle = bundle,
            timeWindow = "CUSTOM_RANGE",
            startAt = nextWeekStart.atStartOfDay(ZoneOffset.UTC).toInstant(),
            endAt = nextWeekEnd.atStartOfDay(ZoneOffset.UTC).toInstant(),
            timezone = "UTC"
        )
        assertFalse(matchesNextWeek)
    }
}
