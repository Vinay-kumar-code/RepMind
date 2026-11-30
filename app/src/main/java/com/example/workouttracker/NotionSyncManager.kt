package com.example.workouttracker

import com.example.workouttracker.db.SessionEntity
import com.example.workouttracker.db.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

class NotionSyncManager(private val repo: SessionRepository) {
    private val client = OkHttpClient()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private companion object {
        val syncMutex = Mutex()
    }

    suspend fun syncUnsyncedSessions(
        apiKey: String, 
        dbId: String,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            if (apiKey.isBlank() || dbId.isBlank()) {
                return@withLock Result.failure(IllegalArgumentException("API Key or Database ID is empty"))
            }
            var synced = 0
            try {
                val unsynced = repo.getUnsyncedSessions()
                for ((index, session) in unsynced.withIndex()) {
                    onProgress?.invoke(index + 1, unsynced.size)
                    val query = JSONObject().put("filter", JSONObject().apply {
                        put("property", "SessionID")
                        put("number", JSONObject().put("equals", session.id))
                    })
                    val queryRequest = notionRequest(apiKey, "databases/$dbId/query")
                        .post(query.toString().toRequestBody(jsonMediaType))
                        .build()
                    val results = JSONObject(execute(queryRequest)).getJSONArray("results")
                    val timestamp = Utils.parseTimestamp(session.timestampIso)?.toEpochMilli()
                    val pageId = (0 until results.length()).firstNotNullOfOrNull { i ->
                        val page = results.getJSONObject(i)
                        val date = page.optJSONObject("properties")?.let { getDateProp(it, "Timestamp") }
                        val dateMillis = date?.let(Utils::parseTimestamp)?.toEpochMilli()
                        page.getString("id").takeIf { timestamp != null && dateMillis == timestamp }
                    }

                    val payload = JSONObject().put("properties", JSONObject().apply {
                        put("Name", createTitleProp("Session ${session.id}"))
                        put("SessionID", createNumberProp(session.id))
                        put("Timestamp", createDateProp(session.timestampIso))
                        put("Exercise", createRichTextProp(session.exercise))
                        put("Reps", createNumberProp(session.reps))
                        put("Duration", createNumberProp(session.durationSeconds))
                        put("TotalXP", createNumberProp(session.totalXp))
                        put("Is Manual", createCheckboxProp(session.isManual))
                    })
                    val request = if (pageId == null) {
                        payload.put("parent", JSONObject().put("database_id", dbId))
                        notionRequest(apiKey, "pages").post(payload.toString().toRequestBody(jsonMediaType))
                    } else {
                        notionRequest(apiKey, "pages/$pageId").patch(payload.toString().toRequestBody(jsonMediaType))
                    }
                    execute(request.build())
                    repo.markSessionSynced(session)
                    synced++
                    if (index < unsynced.lastIndex) delay(350L)
                }
                Result.success(synced)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(IOException("Synced $synced sessions. ${error.message}", error))
            }
        }
    }

    private fun notionRequest(apiKey: String, path: String) = Request.Builder()
        .url("https://api.notion.com/v1/$path")
        .addHeader("Authorization", "Bearer $apiKey")
        .addHeader("Notion-Version", "2022-06-28")

    private suspend fun execute(request: Request): String {
        for (attempt in 0..1) {
            val retryAfter = client.newCall(request).execute().use { response ->
                if (response.isSuccessful) return response.body?.string().orEmpty()
                if (response.code != 429 || attempt > 0) {
                    throw IOException("Notion returned HTTP ${response.code}")
                }
                response.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 60L) ?: 2L
            }
            delay(retryAfter * 1000L)
        }
        error("Notion request retry exhausted")
    }

    suspend fun retrieveAllSessions(
        apiKey: String, 
        dbId: String,
        onProgress: ((fetchedCount: Int) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || dbId.isBlank()) return@withContext Result.failure(Exception("API Key or Database ID is empty"))

        try {
            var hasMore = true
            var nextCursor: String? = null
            val fetchedSessions = mutableListOf<SessionEntity>()

            while (hasMore) {
                val jsonBody = JSONObject()
                if (nextCursor != null) {
                    jsonBody.put("start_cursor", nextCursor)
                }
                
                val request = Request.Builder()
                    .url("https://api.notion.com/v1/databases/$dbId/query")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Notion-Version", "2022-06-28")
                    .post(jsonBody.toString().toRequestBody(jsonMediaType))
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext Result.failure(IOException("Failed to retrieve from Notion: ${response.code}"))

                    val responseBody = response.body?.string() ?: return@withContext Result.failure(Exception("Empty response"))
                    val json = JSONObject(responseBody)
                    val results = json.getJSONArray("results")
                    
                    hasMore = json.optBoolean("has_more", false)
                    val previousCursor = nextCursor
                    nextCursor = json.optString("next_cursor", "").takeIf { it.isNotBlank() && it != "null" }
                    if (hasMore && (nextCursor == null || nextCursor == previousCursor)) {
                        return@withContext Result.failure(IOException("Notion returned an invalid pagination cursor"))
                    }
                    
                    for (i in 0 until results.length()) {
                        val page = results.getJSONObject(i)
                        val properties = page.optJSONObject("properties") ?: continue
                        
                        val sessionId = getNumberProp(properties, "SessionID")?.toLong() ?: 0L
                        val timestamp = getDateProp(properties, "Timestamp") ?: ""
                        val exercise = getRichTextProp(properties, "Exercise") ?: "Unknown"
                        val reps = getNumberProp(properties, "Reps")?.toInt() ?: 0
                        val duration = getNumberProp(properties, "Duration")?.toFloat() ?: 0f
                        val xp = getNumberProp(properties, "TotalXP")?.toFloat() ?: 0f
                        val isManual = getCheckboxProp(properties, "Is Manual")
                        
                        if (sessionId > 0 && timestamp.isNotEmpty()) {
                            fetchedSessions.add(
                                SessionEntity(
                                    id = sessionId,
                                    timestampIso = timestamp,
                                    exercise = exercise,
                                    reps = reps,
                                    durationSeconds = duration,
                                    totalXp = xp,
                                    syncedToNotion = true,
                                    isManual = isManual
                                )
                            )
                        }
                    }
                    onProgress?.invoke(fetchedSessions.size)
                }
            }    
            if (fetchedSessions.isNotEmpty()) {
                repo.replaceSessions(fetchedSessions)
            }
            
            Result.success(fetchedSessions.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun createTitleProp(text: String): JSONObject {
        return JSONObject().apply {
            put("title", JSONArray().apply {
                put(JSONObject().apply {
                    put("text", JSONObject().apply { put("content", text) })
                })
            })
        }
    }

    private fun createRichTextProp(text: String): JSONObject {
        return JSONObject().apply {
            put("rich_text", JSONArray().apply {
                put(JSONObject().apply {
                    put("text", JSONObject().apply { put("content", text) })
                })
            })
        }
    }

    private fun createNumberProp(number: Number): JSONObject {
        return JSONObject().apply { put("number", number) }
    }

    private fun createDateProp(dateStr: String): JSONObject {
        return JSONObject().apply {
            put("date", JSONObject().apply { put("start", dateStr) })
        }
    }

    private fun getNumberProp(properties: JSONObject, name: String): Number? {
        return properties.optJSONObject(name)?.optDouble("number")?.let { if (it.isNaN()) null else it }
    }

    private fun getDateProp(properties: JSONObject, name: String): String? {
        return properties.optJSONObject(name)?.optJSONObject("date")?.optString("start")
    }

    private fun getRichTextProp(properties: JSONObject, name: String): String? {
        val array = properties.optJSONObject(name)?.optJSONArray("rich_text")
        if (array != null && array.length() > 0) {
            return array.optJSONObject(0)?.optJSONObject("text")?.optString("content")
        }
        return null
    }

    private fun createCheckboxProp(checked: Boolean): JSONObject {
        return JSONObject().apply { put("checkbox", checked) }
    }

    private fun getCheckboxProp(properties: JSONObject, name: String): Boolean {
        return properties.optJSONObject(name)?.optBoolean("checkbox", false) ?: false
    }
}
