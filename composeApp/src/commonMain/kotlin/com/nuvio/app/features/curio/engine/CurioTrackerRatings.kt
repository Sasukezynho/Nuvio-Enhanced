package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.tracking.TrackingMediaKind
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRatingProvider
import com.nuvio.app.features.tracking.TrackingRatingScope
import com.nuvio.app.features.tracking.TrackingRatingTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

object CurioTrackerRatings {
    private const val RETRY_DELAY_MS = 20_000L

    fun targets(): List<TrackingRatingProvider> =
        TrackingProviderRegistry.connectedRatingProviders()
            .filter { it.providerId != TrackingProviderId.TRAKT }
            .sortedBy { it.providerId.ordinal }

    val connectedNames: Flow<List<String>> =
        TrackingProviderRegistry.connectedProviderIds
            .map { connected ->
                connected
                    .filter { it != TrackingProviderId.TRAKT && TrackingProviderRegistry.ratingProvider(it) != null }
                    .sortedBy { it.ordinal }
                    .mapNotNull { id -> TrackingProviderRegistry.authProvider(id)?.descriptor?.displayName }
            }
            .distinctUntilChanged()

    suspend fun send(key: String, rating: CurioRating) {
        if (!CurioStore.trackersExport.value) return
        val target = curioRatingTarget(key) ?: return
        val stars = if (rating == CurioRating.Cleared) null else TraktRatingMap.toTrakt(rating)
        val profileId = ProfileRepository.activeProfileId
        for (provider in targets()) {
            if (target.scope !in provider.supportedScopes || !provider.canRate(target)) continue
            if (!trySend(provider, profileId, target, stars)) {
                delay(RETRY_DELAY_MS)
                trySend(provider, profileId, target, stars)
            }
        }
    }

    private suspend fun trySend(
        provider: TrackingRatingProvider,
        profileId: Int,
        target: TrackingRatingTarget,
        stars: Int?,
    ): Boolean = try {
        val normalized = provider.normalize(target)
        if (stars == null) provider.removeRating(profileId, normalized)
        else provider.setRating(profileId, normalized, stars)
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}

fun curioRatingTarget(key: String): TrackingRatingTarget? {
    val (kind, scope) = when (TitleKeys.kindOf(key) ?: return null) {
        TitleKind.Movie -> TrackingMediaKind.MOVIE to TrackingRatingScope.MOVIE
        TitleKind.Series -> TrackingMediaKind.SHOW to TrackingRatingScope.SHOW
    }
    val id = TitleKeys.idOf(key)
    val ids = when {
        TitleKeys.isImdb(id) -> TrackingExternalIds(imdb = id)
        id.startsWith("tmdb:") -> TrackingExternalIds(tmdb = id.removePrefix("tmdb:").toLongOrNull() ?: return null)
        else -> return null
    }
    return TrackingRatingTarget(scope = scope, kind = kind, ids = ids)
}
