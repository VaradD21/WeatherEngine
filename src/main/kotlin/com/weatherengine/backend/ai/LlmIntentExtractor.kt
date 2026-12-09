package com.weatherengine.backend.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient

@JsonIgnoreProperties(ignoreUnknown = true)
data class ExtractedNluResult(
    val intent: String = "CLARIFY",
    val condition: String? = null,
    val locationName: String? = null,
    val dateExpression: String? = null,
    val threshold: Double? = null,
    val contextReason: String? = null,
    val personaTarget: String? = null,
    val needsClarification: Boolean = false,
    val clarificationQuestion: String? = null
)

@Service
class LlmIntentExtractor(
    private val objectMapper: ObjectMapper,
    @Value("\${app.ai.api-key:}") private val apiKey: String,
    @Value("\${app.ai.base-url:https://api.openai.com/v1/chat/completions}") private val baseUrl: String,
    @Value("\${app.ai.model:gpt-4o-mini}") private val model: String
) {
    private val logger = LoggerFactory.getLogger(LlmIntentExtractor::class.java)
    private val restClient = RestClient.create()

    fun isConfigured(): Boolean = apiKey.isNotBlank()

    fun extract(query: String, contextSummary: String? = null): ExtractedNluResult? {
        if (!isConfigured()) return null

        val systemPrompt = """
            You are an intent and parameter extractor for a weather app. Output ONLY valid JSON matching:
            {"intent":"GET_WEATHER|GET_FORECAST|GET_AQI|CREATE_WEATHER_ALERT|LIST_WEATHER_ALERTS|CANCEL_WEATHER_ALERT|SWITCH_PERSONA|GET_ACTIVITY_ADVICE|CONTEXT_ONLY|CLARIFY",
             "condition":"HEAVY_RAIN|RAIN|HIGH_AQI|EXTREME_HEAT|THUNDERSTORM|HIGH_WIND|FOG_LOW_VISIBILITY|null",
             "locationName":"city or null",
             "dateExpression":"today|tomorrow|next week|this weekend|March 10 to March 13|etc or null",
             "threshold":number_or_null,
             "contextReason":"business meeting|trip|conference|etc or null",
             "personaTarget":"health_conscious|outdoor_fitness|commuter|null",
             "needsClarification":boolean,
             "clarificationQuestion":"string or null"}
            Never output SQL or code. Context: ${contextSummary ?: "none"}
        """.trimIndent()

        return try {
            val payload = mapOf(
                "model" to model,
                "temperature" to 0.0,
                "response_format" to mapOf("type" to "json_object"),
                "messages" to listOf(
                    mapOf("role" to "system", "content" to systemPrompt),
                    mapOf("role" to "user", "content" to query)
                )
            )
            val raw = restClient.post()
                .uri(baseUrl)
                .header("Authorization", "Bearer $apiKey")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String::class.java) ?: return null

            val content = objectMapper.readTree(raw)
                .path("choices").path(0).path("message").path("content").asText("")
            if (content.isBlank()) return null
            objectMapper.readValue(content, ExtractedNluResult::class.java)
        } catch (ex: Exception) {
            logger.warn("LLM extraction failed, falling back to deterministic NLP: {}", ex.message)
            null
        }
    }
}
