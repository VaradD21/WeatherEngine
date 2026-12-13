# Mausam (WeatherEngine) — Project Context

## 1. Project Architecture
- **Android (`com.weatherengine.app`)**: Kotlin, Jetpack Compose (Material 3), MVVM with manual DI (`AppContainer`), Navigation Compose (`MainActivity.kt`), Retrofit + `kotlinx.serialization`, Jetpack DataStore Preferences (`SettingsStore`) for offline caching, WorkManager (`HomeRainAlertWorker`, `LocationTrackingWorker`), and home-screen widgets.
- **Backend (`com.weatherengine.backend`)**: Spring Boot 3.3.4, Kotlin 1.9.25, Java 21, Spring Security (stateless HS256 JWT via `jjwt 0.12.6`, BCrypt), Spring Data JPA + PostgreSQL (`schema.sql`, `data.sql`), Redis (`@Cacheable` with `GenericJackson2JsonRedisSerializer` and graceful fallback), Open-Meteo + WeatherAPI clients, 8-persona `WidgetBuilder` engine, `AlertSchedulerService`.

## 2. Important Source Files
- **Android**:
  - `app/src/main/java/com/weatherengine/app/MainActivity.kt` — App entry, `NavHost`, routes
  - `app/src/main/java/com/weatherengine/app/data/di/AppContainer.kt` — Manual DI container
  - `app/src/main/java/com/weatherengine/app/data/api/ApiService.kt` — Backend Retrofit interface & `AuthInterceptor`
  - `app/src/main/java/com/weatherengine/app/data/local/SettingsStore.kt` — DataStore preferences & offline cache
  - `app/src/main/java/com/weatherengine/app/data/repository/OpenMeteoForecastRepository.kt` — 3-tier weather flow
  - `app/src/main/java/com/weatherengine/app/data/repository/RemoteRepository.kt` — Auth, personas, homepage, preferences
  - `app/src/main/java/com/weatherengine/app/core/WidgetMapper.kt` — Backend widget JSON -> `WidgetUi`
- **Backend**:
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/backend/BackendApplication.kt` — Spring Boot main class
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/config/SecurityConfig.kt` — SecurityFilterChain, CORS, RedisCacheConfig
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/auth/AuthService.kt` — Signup, login, JWT, `JwtAuthenticationFilter`
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/weather/WeatherController.kt` — `/api/weather`, `/api/homepage`, `WeatherCacheService`
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/weather/WidgetBuilder.kt` — Persona widget builder
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/alert/AlertSchedulerService.kt` — Scheduled alert evaluation
  - `weatherengine-backend/src/main/kotlin/com/weatherengine/backend/testing/TestingApiController.kt` — Dev/test admin APIs

## 3. Existing Features & Status
- **Verified (Builds & Unit Tests Pass on JDK 21)**:
  - Registration, login, JWT auth, BCrypt, Spring Security, CORS
  - 8-persona seeding, multi-persona selection, widget deduplication & ordering
  - Open-Meteo + WeatherAPI AQI fallback, 3-tier Android data flow
  - Health profile, user preferences, location history & predictive alerts
- **Completed & Automated-Test Verified (JDK 21)**:
  - Backend: 142 tests passing (including `NewFeaturesIntegrationTest` for saved locations, `TODAY`/`TOMORROW` conditional reminders, `SWITCH_PERSONA` persistence + AQI threshold parsing, notification lifecycle, and `ROLE_ADMIN` + `simulationOptIn` simulation isolation).
  - Android: `testDebugUnitTest` & `assembleDebug` passing (`app/build/outputs/apk/debug/app-debug.apk`), including `AssistantScreen` (`SpeechRecognizer` + `RECORD_AUDIO`), `AlertsScreen` (`NotificationSyncWorker.syncNow`), `SavedLocationsScreen`, and logout isolation.
  - Admin Web Dashboard: `static/admin/index.html` & `admin.js` wired with in-memory JWT login + `/api/admin/overview`, `/api/admin/simulations`, `/api/admin/simulations/reset`.
- **Remaining Live Verification (Requires Docker & Emulator)**:
  - Live PostgreSQL + Redis + Android Emulator walkthrough (`docker` and `adb` not installed in current environment).

## 4. Environment Variables (Names Only)
- `JWT_SECRET` (required in non-dev, >= 32 bytes)
- `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`
- `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`
- `ALLOWED_ORIGINS`
- `WEATHERAPI_KEY` (optional AQI fallback)
- `FIREBASE_SERVICE_ACCOUNT_JSON` (optional for real FCM delivery)
- `AI_PROVIDER_API_KEY` (optional for LLM explanations; rule-based fallback works without it)

## 5. Build & Test Commands (JDK 21 Required)
- Backend: `.\gradlew.bat test --no-daemon "-Dorg.gradle.java.home=C:\Program Files\Java\jdk-21.0.10" "-Pkotlin.compiler.execution.strategy=in-process"`
- Android: `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon "-Dorg.gradle.java.home=C:\Program Files\Java\jdk-21.0.10" "-Pkotlin.compiler.execution.strategy=in-process"`

