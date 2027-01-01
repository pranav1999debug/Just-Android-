package com.example.justfan.data.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.justfan.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class BufferChannel(
    val id: String,
    val name: String,
    val displayName: String,
    val service: String,
    val avatar: String? = null,
    val characterLimit: Int = 2000
)

data class GeneratedCaption(
    val description: String,
    val hashtags: List<String>
)

data class MediaGroupResult(
    val uploadRequestId: String,
    val host: String,
    val mediaType: String,
    val fileCount: Int,
    val urls: List<String>,
    val status: String,
    val bufferPostId: String? = null,
    val error: String? = null
)

data class MediaUploadResponse(
    val success: Boolean,
    val groups: List<MediaGroupResult>,
    val error: String? = null
)

object MediaUploadClient {
    private const val TAG = "MediaUploadClient"
    private const val DEBUG_TAG = "UploadDebug"
    private val SUPABASE_URL = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val SUPABASE_KEY = BuildConfig.SUPABASE_KEY
    private val BASE_FUNCTIONS_URL = "$SUPABASE_URL/functions/v1"
    private const val MAX_VIDEO_BYTES = 50L * 1024 * 1024 // 50MB

    /**
     * Lists connected Buffer channels using the list-buffer-channels Edge Function.
     */
    suspend fun listBufferChannels(): Result<List<BufferChannel>> = withContext(Dispatchers.IO) {
        try {
            val url = URL("$BASE_FUNCTIONS_URL/list-buffer-channels")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
                setRequestProperty(
                    AppVersionConfig.HEADER_APP_VERSION,
                    AppVersionConfig.APP_VERSION.toString()
                )
                connectTimeout = 20000
                readTimeout = 25000
                doOutput = true
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write("{}") }

            val code = conn.responseCode
            val responseText = if (code in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else {
                val err = conn.errorStream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                } ?: "HTTP $code"
                conn.disconnect()
                VersionGateManager.onPermissionOrRlsRejected(code, err)
                return@withContext Result.failure(Exception("Failed to fetch Buffer channels ($code): $err"))
            }
            conn.disconnect()

            val json = JSONObject(responseText)
            val channelsArray = json.optJSONArray("channels") ?: JSONArray()
            val list = mutableListOf<BufferChannel>()

            for (i in 0 until channelsArray.length()) {
                val ch = channelsArray.getJSONObject(i)
                list.add(
                    BufferChannel(
                        id = ch.optString("id", ""),
                        name = ch.optString("name", "Buffer Channel"),
                        displayName = ch.optString("displayName", ch.optString("name", "Channel")),
                        service = ch.optString("service", "social"),
                        avatar = if (ch.has("avatar") && !ch.isNull("avatar")) ch.optString("avatar") else null,
                        characterLimit = ch.optInt("characterLimit", 2000)
                    )
                )
            }

            Result.success(list)
        } catch (e: Exception) {
            Log.e(TAG, "listBufferChannels error", e)
            Result.failure(e)
        }
    }

    /**
     * Generates a short, spicy professional description and hashtags given a title
     * using Groq AI via the generate-caption Edge Function and GeminiAiHelper.
     */
    suspend fun generateCaption(title: String, variationHint: Int = -1): Result<GeneratedCaption> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim().ifBlank { "Midnight Exclusive Drop" }
        // 1. Try Groq-powered generate-caption edge function first
        try {
            val url = URL("$BASE_FUNCTIONS_URL/generate-caption")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
                setRequestProperty(
                    AppVersionConfig.HEADER_APP_VERSION,
                    AppVersionConfig.APP_VERSION.toString()
                )
                connectTimeout = 12000
                readTimeout = 15000
                doOutput = true
            }

            val payload = JSONObject().apply {
                put("title", cleanTitle)
                put("style", "spicy-caption-generator")
                put("requirements", "Use only supplied title facts; do not invent identity, platform, nationality, counts, character, body traits, or acts. Return a specific concise description and 6-12 hashtags, with name/handle variants first and comma-space formatting.")
                put("variation", if (variationHint >= 0) variationHint else System.currentTimeMillis() % 1000)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            if (code in 200..299) {
                val responseText = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                conn.disconnect()
                val json = JSONObject(responseText)
                val desc = json.optString("description", "").trim()
                val tagsArr = json.optJSONArray("hashtags")
                val tagsList = mutableListOf<String>()
                if (tagsArr != null) {
                    for (i in 0 until tagsArr.length()) {
                        val t = tagsArr.optString(i, "").trim()
                        if (t.isNotEmpty()) tagsList.add(if (t.startsWith("#")) t else "#$t")
                    }
                } else {
                    json.optString("hashtags", "").split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                        tagsList.add(if (it.startsWith("#")) it else "#$it")
                    }
                }
                // Only use edge function response if it isn't a generic fallback
                if (desc.isNotBlank() && !desc.startsWith("Check out ", ignoreCase = true) && !desc.startsWith("Explore exclusive", ignoreCase = true)) {
                    Log.i(TAG, "Groq generated spicy caption for \"$cleanTitle\"")
                    val normalizedTags = tagsList.distinctBy { it.lowercase() }.take(12)
                    if (normalizedTags.size >= 6) {
                        return@withContext Result.success(GeneratedCaption(description = desc, hashtags = normalizedTags))
                    }
                }
            } else {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Groq edge function generate-caption notice, using GeminiAiHelper: ${e.message}")
        }

        // 2. Use Gemini AI / rotating professional spicy copywriter
        return@withContext try {
            val genResult = GeminiAiHelper.generateDescriptionAndHashtags(cleanTitle, variationHint).getOrThrow()
            Result.success(GeneratedCaption(description = genResult.description, hashtags = genResult.hashtags))
        } catch (e: Exception) {
            Log.e(TAG, "generateCaption fallback error", e)
            Result.failure(e)
        }
    }

    /**
     * Convenience method to upload a single media file and return its URL directly.
     */
    suspend fun uploadSingleMedia(
        context: Context,
        uri: Uri,
        title: String? = null
    ): Result<String> {
        val result = uploadMedia(
            context = context,
            uris = listOf(uri),
            title = title
        )
        return if (result.isSuccess) {
            val response = result.getOrNull()
            val url = response?.groups?.flatMap { it.urls }?.firstOrNull()
            if (!url.isNullOrBlank()) {
                Result.success(url)
            } else {
                val err = response?.error ?: response?.groups?.mapNotNull { it.error }?.firstOrNull() ?: "No URL returned from upload"
                Result.failure(Exception(err))
            }
        } else {
            Result.failure(result.exceptionOrNull() ?: Exception("Upload failed"))
        }
    }

    /**
     * Direct media upload with automatic host routing:
     * - Images -> Imgchest
     * - Videos -> Catbox
     * Holds URLs in memory, saves to `upload_requests` via Supabase REST API,
     * and optionally triggers `post-to-buffer` Edge Function if requested.
     */
    suspend fun uploadMedia(
        context: Context,
        uris: List<Uri>,
        title: String? = null,
        description: String? = null,
        hashtags: String? = null,
        channelId: String? = null,
        mode: String = "addToQueue",
        shareToSocial: Boolean = false,
        userId: String? = null
    ): Result<MediaUploadResponse> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No media selected for upload"))
        }

        // Check video size limit: max 50MB
        for (uri in uris) {
            val mime = getMimeType(context, uri)
            if (mime.startsWith("video/")) {
                val size = getFileSize(context, uri)
                if (size > MAX_VIDEO_BYTES) {
                    Log.e(DEBUG_TAG, "Video exceeds 50MB ($size bytes)")
                    return@withContext Result.failure(Exception("Video too large, max 50MB"))
                }
            }
        }

        val groups = mutableListOf<MediaGroupResult>()
        val allUploadedUrls = mutableListOf<String>()
        val effectiveTitle = title?.ifBlank { "JUSTFAN Media" } ?: "JUSTFAN Media"

        // Separate images and videos
        val imageUris = mutableListOf<Uri>()
        val videoUris = mutableListOf<Uri>()

        for (uri in uris) {
            val mime = getMimeType(context, uri)
            if (mime.startsWith("video/")) {
                videoUris.add(uri)
            } else {
                imageUris.add(uri)
            }
        }

        var primaryRequestId = ""

        // 1. Process Images via Imgchest
        if (imageUris.isNotEmpty()) {
            val host = "imgchest"
            val mediaType = "image"
            val reqId = createUploadRequestRecord(
                host = host,
                mediaType = mediaType,
                fileCount = imageUris.size,
                title = effectiveTitle,
                userId = userId
            )
            if (reqId.isNotBlank() && primaryRequestId.isBlank()) {
                primaryRequestId = reqId
            }

            val imgResult = ImgchestUploader.uploadImagesDirect(
                context = context,
                uris = imageUris,
                title = effectiveTitle
            )

            var effectiveHost = host
            var finalUrls: List<String> = emptyList()
            var finalError: String? = null

            if (imgResult.isSuccess && !imgResult.getOrNull().isNullOrEmpty()) {
                finalUrls = imgResult.getOrNull()!!
            } else {
                Log.w(TAG, "Imgchest image upload failed (${imgResult.exceptionOrNull()?.message}), falling back to Catbox...")
                val catboxUrls = mutableListOf<String>()
                for (u in imageUris) {
                    val cbRes = uploadVideoToCatbox(context, u)
                    if (cbRes.isSuccess) {
                        catboxUrls.add(cbRes.getOrThrow())
                    }
                }
                if (catboxUrls.isNotEmpty()) {
                    effectiveHost = "catbox"
                    finalUrls = catboxUrls
                } else {
                    finalError = imgResult.exceptionOrNull()?.message ?: "Image upload failed"
                }
            }

            if (finalUrls.isNotEmpty()) {
                allUploadedUrls.addAll(finalUrls)
                updateUploadRequestRecord(
                    id = reqId,
                    status = "done",
                    imageUrls = finalUrls,
                    error = null
                )
                groups.add(
                    MediaGroupResult(
                        uploadRequestId = reqId,
                        host = effectiveHost,
                        mediaType = mediaType,
                        fileCount = imageUris.size,
                        urls = finalUrls,
                        status = "done"
                    )
                )
            } else {
                val err = finalError ?: "Imgchest upload failed"
                updateUploadRequestRecord(
                    id = reqId,
                    status = "failed",
                    imageUrls = null,
                    error = err
                )
                groups.add(
                    MediaGroupResult(
                        uploadRequestId = reqId,
                        host = effectiveHost,
                        mediaType = mediaType,
                        fileCount = imageUris.size,
                        urls = emptyList(),
                        status = "failed",
                        error = err
                    )
                )
            }
        }

        // 2. Process Videos (.mp4 etc.): Try Imgchest API first; if it fails, fall back to Catbox.moe
        if (videoUris.isNotEmpty()) {
            var effectiveVideoHost = "imgchest"
            val mediaType = "video"
            val reqId = createUploadRequestRecord(
                host = effectiveVideoHost,
                mediaType = mediaType,
                fileCount = videoUris.size,
                title = effectiveTitle,
                userId = userId
            )
            if (reqId.isNotBlank() && primaryRequestId.isBlank()) {
                primaryRequestId = reqId
            }

            val videoUrls = mutableListOf<String>()
            var videoError: String? = null
            var usedCatboxFallback = false

            for (vUri in videoUris) {
                Log.i(TAG, "Attempting MP4/video upload to Imgchest API first: $vUri")
                val imgchestVideoRes = ImgchestUploader.uploadImagesDirect(
                    context = context,
                    uris = listOf(vUri),
                    title = effectiveTitle
                )
                val imgchestUrl = imgchestVideoRes.getOrNull()?.firstOrNull()?.takeIf { it.isNotBlank() }

                if (imgchestVideoRes.isSuccess && !imgchestUrl.isNullOrBlank()) {
                    Log.i(TAG, "MP4/video uploaded to Imgchest API successfully: $imgchestUrl")
                    videoUrls.add(imgchestUrl)
                } else {
                    Log.w(
                        TAG,
                        "Imgchest MP4 upload failed (${imgchestVideoRes.exceptionOrNull()?.message}); falling back to Catbox.moe..."
                    )
                    usedCatboxFallback = true
                    val vRes = uploadVideoToCatbox(context, vUri)
                    if (vRes.isSuccess) {
                        val url = vRes.getOrNull().orEmpty()
                        if (url.isNotBlank()) {
                            Log.i(TAG, "MP4/video uploaded to Catbox.moe fallback: $url")
                            videoUrls.add(url)
                        }
                    } else {
                        videoError = vRes.exceptionOrNull()?.message
                            ?: imgchestVideoRes.exceptionOrNull()?.message
                            ?: "Video upload failed on both Imgchest and Catbox.moe"
                        break
                    }
                }
            }

            if (usedCatboxFallback) {
                effectiveVideoHost = "catbox"
            }

            if (videoError == null && videoUrls.isNotEmpty()) {
                allUploadedUrls.addAll(videoUrls)
                updateUploadRequestRecord(
                    id = reqId,
                    status = "done",
                    imageUrls = videoUrls,
                    error = null
                )
                groups.add(
                    MediaGroupResult(
                        uploadRequestId = reqId,
                        host = effectiveVideoHost,
                        mediaType = mediaType,
                        fileCount = videoUris.size,
                        urls = videoUrls,
                        status = "done"
                    )
                )
            } else {
                val err = videoError ?: "Video upload failed"
                updateUploadRequestRecord(
                    id = reqId,
                    status = "failed",
                    imageUrls = null,
                    error = err
                )
                groups.add(
                    MediaGroupResult(
                        uploadRequestId = reqId,
                        host = effectiveVideoHost,
                        mediaType = mediaType,
                        fileCount = videoUris.size,
                        urls = emptyList(),
                        status = "failed",
                        error = err
                    )
                )
            }
        }

        // If no URLs were successfully uploaded, return failure with the real error
        if (allUploadedUrls.isEmpty()) {
            val firstErr = groups.mapNotNull { it.error }.firstOrNull() ?: "Upload failed"
            return@withContext Result.failure(Exception(firstErr))
        }

        // 3. Social posting via Buffer Edge Function if requested
        var bufferPostId: String? = null
        if (shareToSocial && !channelId.isNullOrBlank()) {
            try {
                val isAnyVideo = videoUris.isNotEmpty()
                val postResult = callPostToBufferFunction(
                    channelId = channelId,
                    title = effectiveTitle,
                    description = description.orEmpty(),
                    hashtags = hashtags.orEmpty(),
                    mediaUrls = allUploadedUrls,
                    mediaType = if (isAnyVideo) "video" else "image",
                    mode = mode,
                    uploadRequestId = primaryRequestId.ifBlank { null }
                )
                bufferPostId = postResult.optString("id", null)
            } catch (e: Exception) {
                Log.e(TAG, "Buffer post failed: ${e.message}")
            }
        }

        Result.success(
            MediaUploadResponse(
                success = true,
                groups = groups.map { if (bufferPostId != null) it.copy(bufferPostId = bufferPostId) else it }
            )
        )
    }

    /**
     * Uploads a video file directly to Catbox.
     * Retries once on 401 or 403 by refreshing catbox_userhash from SecretsStore.
     */
    private suspend fun uploadVideoToCatbox(
        context: Context,
        uri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val candidateHashes = ApiKeyPoolManager.getOrderedCandidateKeys(ApiServiceType.CATBOX)
                .ifEmpty {
                    listOfNotNull(SecretsStore.getOrNull("catbox_userhash")).ifEmpty { listOf("") }
                }

            var lastResult: Result<String>? = null
            for (userhash in candidateHashes) {
                val res = runCatching {
                    uploadVideoToCatboxInternal(context, uri, userhash)
                }

                if (res.isSuccess) {
                    if (userhash.isNotBlank()) {
                        ApiKeyPoolManager.recordSuccess(ApiServiceType.CATBOX, userhash)
                    }
                    return@withContext res
                }

                lastResult = res
                val ex = res.exceptionOrNull()
                if (userhash.isNotBlank()) {
                    val code = if (ex is HostAuthException) 401 else 500
                    ApiKeyPoolManager.reportFailureAndRotate(
                        service = ApiServiceType.CATBOX,
                        failedKey = userhash,
                        httpCode = code,
                        errorReason = ex?.message ?: "Catbox upload error"
                    )
                }
            }

            // Anonymous Catbox upload fallback if all userhashes failed
            if (candidateHashes.none { it.isBlank() }) {
                val anonRes = runCatching {
                    uploadVideoToCatboxInternal(context, uri, "")
                }
                if (anonRes.isSuccess) return@withContext anonRes
            }

            lastResult ?: Result.failure(Exception("Catbox upload failed across all configured keys"))
        } catch (e: Exception) {
            Log.e(TAG, "uploadVideoToCatbox failed", e)
            Result.failure(e)
        }
    }

    /**
     * Internal streaming upload to Catbox using 8KB chunked streaming mode.
     * Never loads the whole video into memory.
     */
    private fun uploadVideoToCatboxInternal(
        context: Context,
        uri: Uri,
        userhash: String
    ): String {
        val boundary = "==CatboxBoundary_${System.currentTimeMillis()}=="
        val url = URL("https://catbox.moe/user/api.php")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            useCaches = false
            connectTimeout = 60000
            readTimeout = 180000
            setChunkedStreamingMode(8192)
            setRequestProperty("User-Agent", "Mozilla/5.0")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        val lineEnd = "\r\n"
        val twoHyphens = "--"
        val outputStream = DataOutputStream(conn.outputStream)

        // reqtype field
        outputStream.writeBytes(twoHyphens + boundary + lineEnd)
        outputStream.writeBytes("Content-Disposition: form-data; name=\"reqtype\"$lineEnd$lineEnd")
        outputStream.writeBytes("fileupload")
        outputStream.writeBytes(lineEnd)

        // userhash field
        if (userhash.isNotBlank()) {
            outputStream.writeBytes(twoHyphens + boundary + lineEnd)
            outputStream.writeBytes("Content-Disposition: form-data; name=\"userhash\"$lineEnd$lineEnd")
            outputStream.write(userhash.toByteArray(Charsets.UTF_8))
            outputStream.writeBytes(lineEnd)
        }

        // fileToUpload field
        val fileName = getFileName(context, uri) ?: "video_${System.currentTimeMillis()}.mp4"
        val mimeType = getMimeType(context, uri)

        outputStream.writeBytes(twoHyphens + boundary + lineEnd)
        outputStream.writeBytes("Content-Disposition: form-data; name=\"fileToUpload\"; filename=\"$fileName\"$lineEnd")
        outputStream.writeBytes("Content-Type: $mimeType$lineEnd$lineEnd")

        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                outputStream.write(buffer, 0, bytesRead)
            }
        }
        outputStream.writeBytes(lineEnd)

        outputStream.writeBytes(twoHyphens + boundary + twoHyphens + lineEnd)
        outputStream.flush()
        outputStream.close()

        val responseCode = conn.responseCode
        val responseBody = if (responseCode in 200..299) {
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } else {
            conn.errorStream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: "HTTP $responseCode"
        }
        conn.disconnect()

        Log.d(DEBUG_TAG, "HTTP $responseCode $responseBody")

        if (responseCode == 401 || responseCode == 403) {
            throw HostAuthException("Catbox auth failed (HTTP $responseCode): $responseBody")
        }

        val cleanUrl = responseBody.trim()
        if (responseCode in 200..299 && cleanUrl.startsWith("http")) {
            return cleanUrl
        } else {
            throw Exception("Catbox upload failed (HTTP $responseCode): $cleanUrl")
        }
    }

    /**
     * Creates an upload_requests row in Supabase via REST API.
     */
    private fun createUploadRequestRecord(
        host: String,
        mediaType: String,
        fileCount: Int,
        title: String?,
        userId: String?
    ): String {
        return try {
            val endpoint = "$SUPABASE_URL/rest/v1/upload_requests"
            val url = URL(endpoint)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
                setRequestProperty(
                    AppVersionConfig.HEADER_APP_VERSION,
                    AppVersionConfig.APP_VERSION.toString()
                )
                setRequestProperty("Prefer", "return=representation")
            }

            val json = JSONObject().apply {
                put("status", "uploading")
                put("host", host)
                put("media_type", mediaType)
                put("file_count", fileCount)
                if (!title.isNullOrBlank()) put("title", title)
                if (!userId.isNullOrBlank()) put("user_id", userId)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json.toString()) }

            val code = conn.responseCode
            val responseBody = if (code in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else {
                conn.errorStream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                } ?: "HTTP $code"
            }
            conn.disconnect()
            if (code !in 200..299) {
                VersionGateManager.onPermissionOrRlsRejected(code, responseBody)
            }

            Log.d(DEBUG_TAG, "HTTP $code $responseBody")

            if (code in 200..299) {
                val arr = JSONArray(responseBody)
                if (arr.length() > 0) {
                    arr.getJSONObject(0).optString("id", "")
                } else ""
            } else {
                ""
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create upload_requests record: ${e.message}")
            ""
        }
    }

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header(
                    AppVersionConfig.HEADER_APP_VERSION,
                    AppVersionConfig.APP_VERSION.toString()
                )
                .build()
            val response = chain.proceed(req)
            if (response.code == 401 || response.code == 403) {
                val peek = runCatching { response.peekBody(2048).string() }.getOrDefault("")
                VersionGateManager.onPermissionOrRlsRejected(response.code, peek)
            }
            response
        }
        .build()

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    /**
     * Updates an upload_requests row in Supabase via REST API.
     */
    private fun updateUploadRequestRecord(
        id: String,
        status: String,
        imageUrls: List<String>?,
        error: String?
    ) {
        if (id.isBlank()) return
        try {
            val endpoint = "$SUPABASE_URL/rest/v1/upload_requests?id=eq.$id"
            val json = JSONObject().apply {
                put("status", status)
                if (imageUrls != null) {
                    val arr = JSONArray()
                    for (u in imageUrls) arr.put(u)
                    put("image_urls", arr)
                }
                if (!error.isNullOrBlank()) {
                    put("error", error)
                }
            }

            val body = json.toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(endpoint)
                .patch(body)
                .header("Content-Type", "application/json")
                .header("apikey", SUPABASE_KEY)
                .header("Authorization", "Bearer $SUPABASE_KEY")
                .header("Prefer", "return=representation")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val code = response.code
                val responseBody = response.body?.string().orEmpty()
                Log.d(DEBUG_TAG, "updateUploadRequestRecord HTTP $code $responseBody")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update upload_requests record: ${e.message}")
        }
    }

    /**
     * Calls post-to-buffer Edge Function. Does NOT read buffer_api_key in the app.
     */
    private fun callPostToBufferFunction(
        channelId: String,
        title: String,
        description: String,
        hashtags: String,
        mediaUrls: List<String>,
        mediaType: String,
        mode: String,
        uploadRequestId: String?
    ): JSONObject {
        val endpoint = "$BASE_FUNCTIONS_URL/post-to-buffer"
        val url = URL(endpoint)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 25000
            readTimeout = 30000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", SUPABASE_KEY)
            setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
            setRequestProperty(
                AppVersionConfig.HEADER_APP_VERSION,
                AppVersionConfig.APP_VERSION.toString()
            )
        }

        val json = JSONObject().apply {
            put("channel_id", channelId)
            put("title", title)
            put("description", description)
            put("hashtags", hashtags)
            val urlsArr = JSONArray()
            for (u in mediaUrls) urlsArr.put(u)
            put("media_urls", urlsArr)
            put("media_type", mediaType)
            put("mode", mode)
            if (!uploadRequestId.isNullOrBlank()) {
                put("upload_request_id", uploadRequestId)
            }
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json.toString()) }

        val code = conn.responseCode
        val responseBody = if (code in 200..299) {
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } else {
            conn.errorStream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: "HTTP $code"
        }
        conn.disconnect()
        if (code !in 200..299) {
            VersionGateManager.onPermissionOrRlsRejected(code, responseBody)
        }

        Log.d(DEBUG_TAG, "HTTP $code $responseBody")

        return if (code in 200..299) {
            JSONObject(responseBody)
        } else {
            throw Exception("Buffer post failed ($code): $responseBody")
        }
    }

    private fun getFileName(context: Context, uri: Uri): String? {
        var name: String? = null
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
        }
        if (name == null) {
            name = uri.lastPathSegment
        }
        return name
    }

    private fun getFileSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex != -1 && cursor.moveToFirst()) {
                    return cursor.getLong(sizeIndex)
                }
            }
        }
        return 0L
    }

    /**
     * Determines MIME type, falling back to image/jpeg for images and video/mp4 for videos.
     * Never returns application/octet-stream.
     */
    fun getMimeType(context: Context, uri: Uri): String {
        val type = context.contentResolver.getType(uri)?.lowercase()?.trim()
        if (!type.isNullOrBlank() && type != "application/octet-stream") {
            return type
        }

        val name = getFileName(context, uri)?.lowercase() ?: uri.toString().lowercase()
        val ext = android.webkit.MimeTypeMap.getFileExtensionFromUrl(name).lowercase().ifBlank {
            name.substringAfterLast('.', "")
        }

        if (ext in listOf("mp4", "mov", "webm", "mkv", "m4v", "avi", "ts")) {
            return "video/mp4"
        }
        if (ext in listOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp", "avif")) {
            return "image/jpeg"
        }

        if (name.contains("video") || ext.contains("mp4") || ext.contains("mov") || ext.contains("webm")) {
            return "video/mp4"
        }

        return "image/jpeg"
    }
}
