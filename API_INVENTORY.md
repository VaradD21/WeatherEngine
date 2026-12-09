# WeatherEngine API Inventory & Specification

> **Inventory Status:** Complete audit verified against source code in `com.weatherengine.backend.*`  
> **OpenAPI/Swagger Spec:** None present in codebase.  
> **Base URLs:**
> - Local: `http://localhost:8080`
> - Production (Cloud Render): `https://weatherengine-backend.onrender.com`

---

## 1. Verified Active Endpoints

| # | Method | Path | Auth Required | Request Body / Params | Expected Response Shape | Status Codes |
|---|---|---|---|---|---|---|
| **H3** | `GET` | `/actuator/health` | No | None | `{"status":"UP","groups":["liveness","readiness"]}` | `200` |
| **A1** | `POST` | `/api/auth/signup` | No | JSON: `SignupRequest` (`email`, `password`, `username?`, `phoneNumber?`) | `{"email": string, "token": string}` | `201`, `400`, `409` |
| **A1-b**| `POST` | `/api/auth/register` | No | JSON: `SignupRequest` (Alias to `/signup`) | `{"email": string, "token": string}` | `201`, `400`, `409` |
| **B1** | `POST` | `/api/auth/login` | No | JSON: `LoginRequest` (`email`, `password`) | `{"email": string, "token": string}` | `200`, `400`, `401` |
| **D2** | `GET` | `/api/users/me/personas` | Yes (Bearer) | None | Array of `PersonaDto`: `[{"code": string, "displayName": string}]` | `200`, `401` |
| **D3** | `POST` | `/api/users/me/personas` | Yes (Bearer) | JSON: `SetPersonasRequest` (`personaCodes: string[]`) | Array of `PersonaDto` | `200`, `400`, `401` |
| **D13**| `GET` | `/api/users/me/health-profile` | Yes (Bearer) | None | `HealthProfileDto` (flags, thresholds, alertsEnabled) | `200`, `401` |
| **D13**| `PUT` | `/api/users/me/health-profile` | Yes (Bearer) | JSON: `HealthProfileDto` | `HealthProfileDto` updated | `200`, `400`, `401` |
| **D14**| `GET` | `/api/users/me/preferences` | Yes (Bearer) | None | `UserPreferencesDto` (widgetOrder, disabledWidgets, units) | `200`, `401` |
| **D14**| `PUT` | `/api/users/me/preferences` | Yes (Bearer) | JSON: `UserPreferencesDto` | `UserPreferencesDto` updated | `200`, `400`, `401` |
| **E-LH**| `POST`| `/api/users/me/location-history` | Yes (Bearer) | JSON: `RecordLocationRequest` (`latitude`, `longitude`, `accuracyMeters?`, `timestampMs?`) | `LocationRecordResponse` (`status`, `isNewSlice`, `latitude`, `longitude`, `recordedAt`, `predictedAlert?`) | `200`, `400`, `401` |
| **E-LHR**|`GET` | `/api/users/me/location-history/recent` | Yes (Bearer) | Query: `limit?` (Int, default 24) | `List<LocationHistoryItemDto>` | `200`, `401` |
| **E-LHA**|`GET` | `/api/users/me/location-history/predictive-alerts` | Yes (Bearer) | None | `List<PredictiveWeatherAlertDto>` | `200`, `401` |
| **F1** | `GET` | `/api/weather` | No (PermitAll) | Query: `lat: Double`, `lon: Double`, `forceRefresh?: Boolean` | `WeatherBundleDto` (`forecast`, `airQuality`, `marine`) | `200`, `400`, `429`, `502` |
| **F13**| `GET` | `/api/homepage` | Yes (Bearer) | Query: `lat: Double`, `lon: Double`, `schoolStart?: String`, `schoolEnd?: String`, `forceRefresh?: Boolean` | `HomepageResponse` (`widgets: List<WidgetDto>`, `preferences?`) | `200`, `400`, `401`, `429`, `502` |
| **H1** | `GET` | `/admin`, `/admin/` | Yes (`ROLE_ADMIN`) | None | Forward to static `/admin/index.html` | `200`, `401`, `403` |
| **H2** | `GET` | `/api/testing/**` | Yes (`ROLE_ADMIN` + dev/test profile) | Various test hooks | Various test DTOs | `200`, `401`, `403`, `404` (in prod) |

---

## 2. Checklist Gaps (Missing Features)

The following endpoints requested in the comprehensive QA specification are not implemented in the current backend codebase:

| Spec Code | Expected Endpoint | Codebase Status | Impact |
|---|---|---|---|
| **C1** | `POST /api/auth/refresh` | Missing | Stateless JWT only (24h validity). No refresh token rotation. |
| **C2** | `POST /api/auth/logout` | Missing | No server-side token blacklist/revocation. Client-side discard only. |
| **D1** | `GET /api/personas` | Missing | No public catalog endpoint. Only `/api/users/me/personas` (authed) exists. |
| **D15**| `DELETE /api/users/me` | Missing | No self-service user deletion endpoint implemented. |
| **E1-E10**| `GET/POST/PUT/DELETE /api/locations` | Missing | `Location` entity and repo exist, but no REST Controller is mapped. Only location tracking history exists. |
| **G1-G4**| `POST /api/alerts/subscribe`, `/api/alerts/fcm` | Missing | `AlertSubscription` entity exists, but no client REST Controller exists. |
