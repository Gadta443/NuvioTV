package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.data.recap.RecapEntryPoint
import com.nuvio.tv.data.recap.RecapResult
import com.nuvio.tv.data.recap.SeriesRecap
import com.nuvio.tv.data.recap.isRecapVideo
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaTrailer
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

private data class RecapPoint(val season: Int, val episode: Int?)

/** Last finished episode, given the one the viewer is up to next; null if they haven't started. */
private fun Meta.recapPointBefore(nextSeason: Int?, nextEpisode: Int?): RecapPoint? {
    if (nextSeason == null || nextEpisode == null) return null
    val ordered = videos
        .filter { (it.season ?: 0) >= 1 && (it.episode ?: 0) >= 1 }
        .distinctBy { it.season to it.episode }
        .sortedWith(compareBy({ it.season }, { it.episode }))
    val index = ordered.indexOfFirst { it.season == nextSeason && it.episode == nextEpisode }
    if (index <= 0) return null
    return RecapPoint(ordered[index - 1].season!!, ordered[index - 1].episode!!)
}

/**
 * Recap tab: chips pick how far to recap (where you are, or a whole season); choosing one writes the recap
 * (AI, from TMDB episode summaries, on Ray's engine). Recap videos sit in a row under the text.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RecapSection(
    meta: Meta,
    nextSeason: Int?,
    nextEpisode: Int?,
    upFocusRequester: FocusRequester?,
    sectionFocusRequester: FocusRequester,
    onVideoClick: (MetaTrailer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repo = remember { EntryPointAccessors.fromApplication(context.applicationContext, RecapEntryPoint::class.java).recapRepository() }
    val seasons = remember(meta.videos) { meta.videos.mapNotNull { it.season }.filter { it >= 1 }.distinct().sorted() }
    if (seasons.isEmpty()) return
    val wherePoint = remember(meta.videos, nextSeason, nextEpisode) { meta.recapPointBefore(nextSeason, nextEpisode) }
    val points = remember(wherePoint, seasons) { listOfNotNull(wherePoint) + seasons.map { RecapPoint(it, null) } }

    val tmdbId by produceState<Int?>(null, meta.id) { value = repo.tmdbIdFor(meta) }
    var selected by remember(meta.id) { mutableStateOf<RecapPoint?>(null) }
    var recap by remember(meta.id) { mutableStateOf<SeriesRecap?>(null) }
    var loading by remember(meta.id) { mutableStateOf(false) }
    var message by remember(meta.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val videoSeason = (selected ?: wherePoint)?.season ?: seasons.first()
    val searched by produceState(emptyList<MetaTrailer>(), tmdbId, videoSeason) {
        val id = tmdbId ?: return@produceState
        value = repo.recapVideos(id, videoSeason)
    }
    val recapVideos = remember(meta.trailers, searched) {
        (meta.trailers.filter { it.isRecapVideo() } + searched).distinctBy { it.ytId }
    }

    fun pick(point: RecapPoint) {
        val id = tmdbId ?: return
        selected = point
        repo.cached(id, point.season, point.episode)?.let { recap = it; message = null; return }
        if (loading) return
        loading = true
        recap = null
        message = null
        scope.launch {
            when (val result = repo.recap(id, point.season, point.episode)) {
                is RecapResult.Ready -> if (selected == point) recap = result.recap
                RecapResult.NotEnoughInfo -> message = "There aren't enough episode summaries yet to write a recap."
                RecapResult.SignedOut -> message = "Sign in to your Nuvio account to get recaps."
                RecapResult.Busy -> message = "That's a lot of recaps today. Try again tomorrow."
                RecapResult.Failed -> message = "Couldn't write the recap just now. Try again in a minute."
            }
            loading = false
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LazyRow(
            state = rememberLazyListState(),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(points, key = { "${it.season}:${it.episode}" }) { point ->
                val first = point == points.first()
                FilterChip(
                    selected = selected == point,
                    onClick = { pick(point) },
                    modifier = Modifier
                        .then(if (first) Modifier.focusRequester(sectionFocusRequester) else Modifier)
                        .focusProperties { if (upFocusRequester != null) up = upFocusRequester },
                ) {
                    Text(
                        if (point.episode != null) "Catch me up to S${point.season} E${point.episode}"
                        else "Recap season ${point.season}",
                    )
                }
            }
        }

        val textModifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxxl).widthIn(max = 1100.dp)
        val current = recap
        when {
            current != null -> Column(modifier = textModifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                current.sections.forEach { section ->
                    Text(
                        section.heading,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = NuvioTheme.colors.TextPrimary,
                    )
                    Text(section.text, style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
                }
                Text(
                    "Written by AI from TMDB episode summaries. Nothing after this point is mentioned.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary,
                )
            }
            loading -> Text("Writing your recap…", modifier = textModifier,
                style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
            message != null -> Text(message!!, modifier = textModifier,
                style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
            else -> Text("Pick how far to recap. It only covers episodes up to that point.", modifier = textModifier,
                style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextTertiary)
        }

        if (recapVideos.isNotEmpty()) {
            TrailerSection(
                trailers = recapVideos,
                listState = rememberLazyListState(),
                onTrailerClick = onVideoClick,
                windowResetKey = meta.id,
            )
        }
    }
}
