package space.mtlglabs.pocketops.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface RelayApi {

    @GET("api/health")
    suspend fun getHealth(): Response<HealthDto>

    @GET("api/approvals")
    suspend fun getApprovals(
        @Query("category") category: String? = null,
        @Query("status") status: String? = null
    ): Response<ApprovalsResponseDto>

    @POST("api/approvals/{id}/decide")
    suspend fun decideApproval(
        @Path("id") approvalId: String,
        @Body request: DecisionRequestDto
    ): Response<DecisionResponseDto>

    @GET("api/history")
    suspend fun getHistory(): Response<HistoryResponseDto>

    @POST("api/events/inject")
    suspend fun injectSampleEvent(
        @Body request: InjectEventRequestDto = InjectEventRequestDto("random")
    ): Response<ApprovalDto>
}
