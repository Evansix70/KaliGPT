package com.kaligpt.fullpro.data.api

import com.kaligpt.fullpro.data.model.AiAnalyzeResponseDto
import com.kaligpt.fullpro.data.model.AnalyzeRequestDto
import com.kaligpt.fullpro.data.model.AnalyzeResponseDto
import com.kaligpt.fullpro.data.model.ChatRequestDto
import com.kaligpt.fullpro.data.model.ChatResponseDto
import com.kaligpt.fullpro.data.model.ConfigResponseDto
import com.kaligpt.fullpro.data.model.DeleteAllResponseDto
import com.kaligpt.fullpro.data.model.HealthResponseDto
import com.kaligpt.fullpro.data.model.ModelsResponseDto
import com.kaligpt.fullpro.data.model.ReportListResponseDto
import com.kaligpt.fullpro.data.model.ScanRequestDto
import com.kaligpt.fullpro.data.model.ScanResponseDto
import com.kaligpt.fullpro.data.model.ToolAnalyzeRequestDto
import com.kaligpt.fullpro.data.model.ToolAnalyzeResponseDto
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface KaliGptApi {
    @GET("health")
    suspend fun health(): HealthResponseDto

    @GET("api/v1/config")
    suspend fun config(): ConfigResponseDto

    @GET("api/v1/models")
    suspend fun models(
        @Query("provider") provider: String,
        @Query("refresh") refresh: Boolean = false
    ): ModelsResponseDto

    @POST("api/v1/chat")
    suspend fun chat(@Body body: ChatRequestDto): ChatResponseDto

    @Streaming
    @POST("api/v1/chat/stream")
    suspend fun chatStream(@Body body: ChatRequestDto): Response<ResponseBody>

    @POST("api/v1/analyze")
    suspend fun analyze(@Body body: AnalyzeRequestDto): AnalyzeResponseDto

    @POST("api/v1/analyze/ai")
    suspend fun analyzeAi(@Body body: AnalyzeRequestDto): AiAnalyzeResponseDto

    @POST("api/v1/tools/analyze")
    suspend fun analyzeToolRun(@Body body: ToolAnalyzeRequestDto): ToolAnalyzeResponseDto

    @POST("api/v1/scan")
    suspend fun scan(@Body body: ScanRequestDto): ScanResponseDto

    @GET("api/v1/reports")
    suspend fun reports(): ReportListResponseDto

    @DELETE("api/v1/reports/{id}")
    suspend fun deleteReport(@Path("id") id: String)

    @DELETE("api/v1/reports")
    suspend fun deleteAllReports(): DeleteAllResponseDto
}
