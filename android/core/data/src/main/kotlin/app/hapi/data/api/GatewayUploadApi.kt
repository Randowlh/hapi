package app.hapi.data.api

import kotlinx.serialization.Serializable

/**
 * Hub side of the file-gateway attachment upload (user → agent machine),
 * mirroring the web `initGatewayUpload` / `completeGatewayUpload` /
 * `getGatewayUploadJob` / `abortGatewayUpload` (`shared/src/apiTypes.ts`).
 * All four need the hub JWT. The chunk PUTs themselves go straight to the
 * gateway's `putUrl` WITHOUT it — the upload id is the credential.
 */
interface GatewayUploadApi {
    /** `POST /api/sessions/:id/gateway-uploads` (session must be active). */
    suspend fun initGatewayUpload(sessionId: String, request: GatewayUploadInitRequest): GatewayUploadInitResponse

    /** `POST /api/sessions/:id/gateway-uploads/:uploadId/complete` — 409 `upload_incomplete` while chunks are missing. */
    suspend fun completeGatewayUpload(sessionId: String, uploadId: String): GatewayUploadCompleteResponse

    /** `GET /api/sessions/:id/gateway-uploads/jobs/:jobId` — the agent machine pulling the file. */
    suspend fun getGatewayUploadJob(sessionId: String, jobId: String): UploadFetchStatusResponse

    /** `POST /api/sessions/:id/gateway-uploads/:uploadIdOrJobId/abort` — best effort. */
    suspend fun abortGatewayUpload(sessionId: String, id: String)
}

@Serializable
data class GatewayUploadInitRequest(
    val filename: String,
    val size: Long,
    val mimeType: String,
)

@Serializable
data class GatewayUploadInitResponse(
    val success: Boolean,
    val uploadId: String? = null,
    /** Chunks go to `${putUrl}?offset=N`. */
    val putUrl: String? = null,
    val chunkSize: Long? = null,
    val parallel: Int? = null,
    val error: String? = null,
    val code: String? = null,
)

@Serializable
data class GatewayUploadCompleteResponse(
    val success: Boolean,
    val jobId: String? = null,
    val error: String? = null,
    val code: String? = null,
)

@Serializable
data class UploadFetchStatusResponse(
    val success: Boolean,
    /** `running` | `done` | `error` | `aborted`. */
    val state: String? = null,
    val receivedBytes: Long? = null,
    val totalBytes: Long? = null,
    /** Local path on the agent machine once `done` → `AttachmentMetadata.path`. */
    val path: String? = null,
    val via: String? = null,
    val error: String? = null,
    val code: String? = null,
)
