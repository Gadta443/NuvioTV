package com.nuvio.tv.data.recap

import android.util.Log
import com.nuvio.tv.domain.model.ServerConfiguration
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaTrailer
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class RecapSection(val heading: String, val text: String)

@Serializable
data class SeriesRecap(
    val available: Boolean = false,
    val reason: String? = null,
    val sections: List<RecapSection> = emptyList(),
    val provider: String? = null,
)

@Serializable
private data class RecapRequest(val tmdb_id: Int, val season: Int, val episode: Int? = null, val language: String = "en")

@Serializable
private data class RecapVideo(val id: String, val title: String, val channel: String = "", val duration: String = "")

@Serializable
private data class RecapVideosResponse(val videos: List<RecapVideo> = emptyList())

sealed interface RecapResult {
    data class Ready(val recap: SeriesRecap) : RecapResult
    data object NotEnoughInfo : RecapResult
    data object SignedOut : RecapResult
    data object Busy : RecapResult
    data object Failed : RecapResult
}

/** Recaps from Ray's engine (/engine/recap on the Nuvio backend host); see the desktop app's RecapRepository. */
@Singleton
class RecapRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val serverConfiguration: ServerConfiguration,
    private val tmdbService: TmdbService,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()
    private val mutex = Mutex()
    private val recaps = mutableMapOf<String, SeriesRecap>()
    private val videos = mutableMapOf<String, List<MetaTrailer>>()

    private fun engineUrl(path: String) = serverConfiguration.backendUrl.trimEnd('/') + "/engine" + path

    private fun token(): String? =
        runCatching { supabase.auth.currentAccessTokenOrNull() }.getOrNull()?.takeIf { it.isNotBlank() }

    suspend fun tmdbIdFor(meta: Meta): Int? =
        runCatching { tmdbService.ensureTmdbId(meta.id, "tv", meta.imdbId)?.toIntOrNull() }.getOrNull()

    fun cached(tmdbId: Int, season: Int, episode: Int?): SeriesRecap? = recaps[key(tmdbId, season, episode)]

    private fun key(tmdbId: Int, season: Int, episode: Int?) = "$tmdbId:$season:${episode ?: "end"}"

    suspend fun recap(tmdbId: Int, season: Int, episode: Int?): RecapResult = withContext(Dispatchers.IO) {
        val k = key(tmdbId, season, episode)
        mutex.withLock { recaps[k] }?.let { return@withContext RecapResult.Ready(it) }
        val token = token() ?: return@withContext RecapResult.SignedOut
        val body = json.encodeToString(RecapRequest(tmdbId, season, episode))
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(engineUrl("/recap"))
            .header("Authorization", "Bearer $token").post(body).build()
        runCatching {
            http.newCall(request).execute().use { resp ->
                when (resp.code) {
                    200 -> {
                        val recap = json.decodeFromString<SeriesRecap>(resp.body?.string().orEmpty())
                        if (!recap.available || recap.sections.isEmpty()) {
                            RecapResult.NotEnoughInfo
                        } else {
                            mutex.withLock { recaps[k] = recap }
                            RecapResult.Ready(recap)
                        }
                    }
                    401 -> RecapResult.SignedOut
                    429 -> RecapResult.Busy
                    else -> RecapResult.Failed
                }
            }
        }.getOrElse {
            Log.w("Recap", "recap request failed: ${it.javaClass.simpleName}")
            RecapResult.Failed
        }
    }

    suspend fun recapVideos(tmdbId: Int, season: Int?): List<MetaTrailer> = withContext(Dispatchers.IO) {
        val k = "$tmdbId:${season ?: "all"}"
        mutex.withLock { videos[k] }?.let { return@withContext it }
        val token = token() ?: return@withContext emptyList()
        val query = "?tmdb_id=$tmdbId" + (season?.let { "&season=$it" } ?: "")
        val request = Request.Builder().url(engineUrl("/recap/videos$query"))
            .header("Authorization", "Bearer $token").get().build()
        val list = runCatching {
            http.newCall(request).execute().use { resp ->
                if (resp.code != 200) return@use emptyList()
                json.decodeFromString<RecapVideosResponse>(resp.body?.string().orEmpty()).videos.map {
                    MetaTrailer(source = it.id, type = RECAP_VIDEO_TYPE, name = it.title, ytId = it.id)
                }
            }
        }.getOrDefault(emptyList())
        if (list.isNotEmpty()) mutex.withLock { videos[k] = list }
        list
    }
}

const val RECAP_VIDEO_TYPE = "Recap"

fun MetaTrailer.isRecapVideo(): Boolean = type.equals(RECAP_VIDEO_TYPE, ignoreCase = true)

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RecapEntryPoint {
    fun recapRepository(): RecapRepository
}
