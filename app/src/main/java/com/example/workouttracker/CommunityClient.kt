package com.example.workouttracker

import android.content.Context
import android.util.Base64
import com.example.workouttracker.db.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit

data class CommunityCompetition(
    val id: String,
    val title: String,
    val metric: WorkoutMetric,
    val target: Long,
    val starts: Instant,
    val ends: Instant,
    val status: String
)

data class PublicProfileSettings(
    val endpoint: String = "",
    val name: String = "",
    val metrics: Set<WorkoutMetric> = emptySet(),
    val competitions: Set<String> = emptySet(),
    val enabled: Boolean = false,
    val removalPending: Boolean = false,
    val profileId: String = ""
) {
    val publicLink: String? get() = profileId.takeIf { enabled && it.isNotEmpty() }?.let { "$endpoint/?profile=$it" }
}

class CommunityClient(context: Context, private val repository: SessionRepository) {
    companion object {
        fun endpoint(input: String): String? {
            val url = input.trim().toHttpUrlOrNull() ?: return null
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null || url.encodedPath.trimEnd('/') !in setOf("", "/api/v1")
            ) return null
            return url.toString().trimEnd('/').removeSuffix("/api/v1").trimEnd('/')
        }
    }

    private val prefs = context.applicationContext.getSharedPreferences("public_community", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = "application/json".toMediaType()
    private val _settings = MutableStateFlow(load())
    val settings = _settings.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()

    private fun load() = PublicProfileSettings(
        endpoint = prefs.getString("endpoint", "").orEmpty(),
        name = prefs.getString("name", "").orEmpty(),
        metrics = prefs.getStringSet("metrics", emptySet()).orEmpty().mapNotNull { key ->
            WorkoutMetric.entries.firstOrNull { it.key == key && it.public }
        }.toSet(),
        competitions = prefs.getStringSet("competitions", emptySet()).orEmpty().toSet(),
        enabled = prefs.getBoolean("enabled", false),
        removalPending = prefs.getBoolean("removalPending", false),
        profileId = prefs.getString("profileId", "").orEmpty()
    )

    private fun store(settings: PublicProfileSettings, token: String) {
        check(prefs.edit()
            .putString("endpoint", settings.endpoint)
            .putString("name", settings.name)
            .putStringSet("metrics", settings.metrics.mapTo(mutableSetOf()) { it.key })
            .putStringSet("competitions", settings.competitions.toMutableSet())
            .putBoolean("enabled", settings.enabled)
            .putBoolean("removalPending", settings.removalPending)
            .putString("profileId", settings.profileId)
            .putString("token", token)
            .commit()) { "Your community settings couldn’t be saved." }
        _settings.value = settings
    }

    suspend fun discover(endpoint: String): List<CommunityCompetition> = withContext(Dispatchers.IO) {
        val base = endpoint(endpoint) ?: throw IllegalArgumentException("Enter an HTTPS server URL.")
        fetchCompetitions(base)
    }

    private fun request(endpoint: String, path: String) = Request.Builder().url("$endpoint/api/v1/$path")

    private fun execute(request: Request): JSONObject {
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(response.body?.string().orEmpty()).optString("error") }.getOrNull()
                throw IOException(message?.takeIf { it.isNotBlank() } ?: "Server returned HTTP ${response.code}.")
            }
            JSONObject(response.body?.string() ?: throw IOException("The server returned an empty response."))
        }
    }

    private fun fetchCompetitions(base: String): List<CommunityCompetition> {
        val rows = execute(request(base, "competitions").get().build()).getJSONArray("competitions")
        return (0 until rows.length()).mapNotNull { index ->
            val item = rows.getJSONObject(index)
            val metric = WorkoutMetric.entries.firstOrNull { it.public && it.key == item.getString("metric") }
                ?: return@mapNotNull null
            CommunityCompetition(
                item.getString("id"), item.getString("title"), metric, item.getLong("target"),
                Instant.parse(item.getString("starts_at")), Instant.parse(item.getString("ends_at")), item.getString("status")
            )
        }
    }

    suspend fun consent(endpoint: String, name: String, metrics: Set<WorkoutMetric>, joined: Set<String>) {
        val base = endpoint(endpoint) ?: throw IllegalArgumentException("Enter an HTTPS server URL.")
        require(name.trim().length in 1..30 && name.none { it.isISOControl() }) { "Enter a public name of 1–30 characters." }
        require(metrics.isNotEmpty() && metrics.all { it.public }) { "Select at least one public metric." }
        require(joined.size <= 150) { "Select at most 150 competitions." }
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val previous = settings.value
                check(!previous.removalPending && (!previous.enabled || previous.endpoint == base)) {
                    "Remove the existing public profile before changing servers."
                }
                val token = prefs.getString("token", "").orEmpty().ifEmpty {
                    Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) },
                        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                }
                store(PublicProfileSettings(base, name.trim(), metrics.toSet(), joined.toSet(), enabled = true,
                    profileId = previous.profileId), token)
                syncLocked()
            }
        }
    }

    suspend fun revoke() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = settings.value
            if (current.enabled) {
                store(current.copy(enabled = false, removalPending = true), prefs.getString("token", "").orEmpty())
            }
            syncLocked()
        }
    }

    suspend fun sync() = withContext(Dispatchers.IO) {
        mutex.withLock { syncLocked() }
    }

    private suspend fun syncLocked() {
        val current = settings.value
        if (!current.enabled && !current.removalPending) return
        val token = prefs.getString("token", "").orEmpty()
        try {
            val builder = request(current.endpoint, "profile").header("Authorization", "Bearer $token")
            if (current.removalPending) {
                execute(builder.delete().build())
                store(PublicProfileSettings(endpoint = current.endpoint), "")
                _status.value = "Public profile and competition entries removed."
                return
            }

            val relevant = fetchCompetitions(current.endpoint).filter { it.id in current.competitions && it.metric in current.metrics }
            val sessions = repository.getAllSessions()
            val scores = JSONObject()
            for (event in relevant.filter { it.status == "open" }) {
                val eligible = challengeSessions(sessions, event.starts, event.ends)
                scores.put(event.id, event.metric.total(eligible).coerceAtMost(1_000_000_000))
            }
            val metrics = JSONObject().apply {
                current.metrics.forEach { metric -> put(metric.key, metric.total(sessions).coerceAtMost(1_000_000_000)) }
            }
            val payload = JSONObject()
                .put("name", current.name)
                .put("metrics", metrics)
                .put("competitions", JSONArray(current.competitions.toList()))
                .put("scores", scores)
            val result = execute(builder.put(payload.toString().toRequestBody(json)).build())
            val id = result.getString("id")
            if (id != current.profileId) store(current.copy(profileId = id), token)
            _status.value = "Public profile updated."
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _status.value = if (current.removalPending) {
                "Removal pending. The profile may remain public until the server confirms."
            } else {
                "Sync pending. ${error.message ?: "The server is unavailable."}"
            }
        }
    }
}
