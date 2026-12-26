package com.kaligpt.fullpro.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatMessageDto(
    val role: String,
    val content: String
)

@Serializable
data class ChatRequestDto(
    val messages: List<ChatMessageDto>,
    val provider: String? = null,
    val model: String? = null,
    val language: String = "en",
    val temperature: Double = 0.2,
    @SerialName("max_tokens") val maxTokens: Int = 1024,
    val stream: Boolean = false
)

@Serializable
data class ChatResponseDto(
    val reply: String = "",
    val provider: String = "",
    val model: String = "",
    val language: String = "en"
)

@Serializable
data class ModelInfoDto(
    val id: String = "",
    val name: String = "",
    @SerialName("context_window") val contextWindow: Int? = null,
    @SerialName("is_free") val isFree: Boolean = false,
    @SerialName("supports_streaming") val supportsStreaming: Boolean = true,
    @SerialName("max_tokens") val maxTokens: Int = 4096
)

@Serializable
data class ProviderInfoDto(
    val id: String,
    val name: String,
    val configured: Boolean = false,
    @SerialName("default_model") val defaultModel: String = "",
    val models: List<String> = emptyList(),
    @SerialName("model_catalog") val modelCatalog: List<ModelInfoDto> = emptyList(),
    @SerialName("catalog_source") val catalogSource: String = "static"
)

@Serializable
data class ConfigResponseDto(
    val app: String = "",
    val env: String = "",
    @SerialName("default_provider") val defaultProvider: String = "openrouter",
    @SerialName("default_model") val defaultModel: String = "openrouter/free",
    val providers: List<ProviderInfoDto> = emptyList(),
    @SerialName("backend_auth_required") val backendAuthRequired: Boolean = false
)

@Serializable
data class ModelsResponseDto(
    val provider: String = "",
    val configured: Boolean = false,
    @SerialName("default_model") val defaultModel: String = "",
    val source: String = "static",
    val models: List<ModelInfoDto> = emptyList()
)

@Serializable
data class AnalyzeRequestDto(
    val code: String,
    val language: String,
    val filename: String? = null
)

@Serializable
data class FindingDto(
    @SerialName("rule_id") val ruleId: String = "",
    val severity: String = "info",
    val line: Int? = null,
    val message: String = "",
    val recommendation: String = "",
    val snippet: String? = null
)

@Serializable
data class AnalyzeResponseDto(
    val language: String = "",
    val summary: String = "",
    val findings: List<FindingDto> = emptyList(),
    @SerialName("report_id") val reportId: String? = null
)

@Serializable
data class AiAnalyzeResponseDto(
    val language: String = "",
    val summary: String = "",
    val findings: List<FindingDto> = emptyList(),
    @SerialName("ai_summary") val aiSummary: String = "",
    val provider: String = "",
    val model: String = "",
    @SerialName("report_id") val reportId: String? = null
)

@Serializable
data class ScanRequestDto(
    val url: String,
    val authorized: Boolean,
    val checks: List<String> = listOf("headers", "tls", "cookies", "info")
)

@Serializable
data class ScanResponseDto(
    val url: String = "",
    val authorized: Boolean = false,
    val score: Int = 0,
    val summary: String = "",
    val findings: List<FindingDto> = emptyList(),
    @SerialName("report_id") val reportId: String? = null
)

@Serializable
data class ReportDto(
    val id: String = "",
    val type: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val target: String = "",
    val summary: String = "",
    val payload: kotlinx.serialization.json.JsonObject? = null
)

@Serializable
data class ReportListResponseDto(
    val items: List<ReportDto> = emptyList()
)

@Serializable
data class DeleteAllResponseDto(
    val deleted: Int = 0
)

@Serializable
data class ToolAnalyzeRequestDto(
    val tool: String,
    val target: String,
    @SerialName("exit_code") val exitCode: Int = 0,
    val output: String,
    val language: String = "en"
)

@Serializable
data class ToolAnalyzeResponseDto(
    val tool: String = "",
    val target: String = "",
    @SerialName("exit_code") val exitCode: Int = 0,
    @SerialName("ai_summary") val aiSummary: String = "",
    val provider: String = "",
    val model: String = "",
    @SerialName("report_id") val reportId: String? = null
)

@Serializable
data class HealthResponseDto(
    val status: String = "",
    val app: String = "",
    val env: String = "",
    @SerialName("default_provider") val defaultProvider: String = "",
    @SerialName("default_model") val defaultModel: String = ""
)
