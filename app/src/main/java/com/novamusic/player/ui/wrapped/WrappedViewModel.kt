package com.novamusic.player.ui.wrapped

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.auth.ListeningMinutesCalculator
import com.novamusic.player.auth.NovaAuthManager
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import com.novamusic.player.wrapped.CloudStatsModels
import com.novamusic.player.wrapped.WrappedPeriod
import com.novamusic.player.wrapped.WrappedRepository
import com.novamusic.player.wrapped.WrappedShareCardType
import com.novamusic.player.wrapped.WrappedShareImageGenerator
import com.novamusic.player.wrapped.WrappedSummaryStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WrappedScreenUiState(
    val selectedPeriod: WrappedPeriod = WrappedPeriod.THIS_YEAR,
    val stats: WrappedSummaryStats? = null,
    val displayName: String = "Listener",
    val accountTotalListeningMinutes: Long = 0L,
    val isLoading: Boolean = true,
    val isGeneratingImage: Boolean = false,
    val isSyncingCloud: Boolean = false,
    val isSignedInForCloud: Boolean = false,
    val lastSyncLabel: String? = null,
    val historicalSnapshots: List<WrappedSnapshotEntity> = emptyList(),
    val selectedSnapshotKey: String? = null,
    val selectedShareCard: WrappedShareCardType = WrappedShareCardType.SUMMARY
)

sealed interface WrappedFeedbackEvent {
    data class Message(val text: String) : WrappedFeedbackEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class WrappedViewModel(
    private val wrappedRepository: WrappedRepository,
    private val musicRepository: MusicRepository,
    private val playerManager: AudioPlayerManager,
    private val authManager: NovaAuthManager? = null
) : ViewModel() {

    private val _selectedPeriod = MutableStateFlow(WrappedPeriod.THIS_YEAR)
    val selectedPeriod: StateFlow<WrappedPeriod> = _selectedPeriod.asStateFlow()

    private val _selectedSnapshotKey = MutableStateFlow<String?>(null)
    private val _selectedShareCard = MutableStateFlow(WrappedShareCardType.SUMMARY)
    private val _isGeneratingImage = MutableStateFlow(false)

    private val _feedbackEvents = MutableSharedFlow<WrappedFeedbackEvent>()
    val feedbackEvents: SharedFlow<WrappedFeedbackEvent> = _feedbackEvents.asSharedFlow()

    private val liveStatsFlow = _selectedPeriod.flatMapLatest { period ->
        wrappedRepository.observeWrappedSummary(period)
    }

    private val allTimeMsFlow = wrappedRepository.observeWrappedSummary(WrappedPeriod.ALL_TIME)
        .map { it.totalListeningMs }

    private val snapshotsFlow = wrappedRepository.observeHistoricalSnapshots()

    private val authMetaFlow = if (authManager != null) {
        combine(
            authManager.uiState,
            authManager.listeningMinutesState
        ) { authUi, mins ->
            val uid = authUi.userProfile?.uid.orEmpty()
            AuthMeta(
                uid = uid,
                displayName = authUi.userProfile?.safeDisplayName ?: "Listener",
                cloudTotalMinutes = if (uid.isNotBlank() && mins.uid == uid) mins.minutes else 0L
            )
        }
    } else {
        MutableStateFlow(AuthMeta())
    }

    val uiState: StateFlow<WrappedScreenUiState> = combine(
        liveStatsFlow,
        snapshotsFlow,
        combine(_selectedPeriod, _selectedSnapshotKey, _selectedShareCard) { p, s, c ->
            SelectionMeta(p, s, c)
        },
        combine(authMetaFlow, allTimeMsFlow) { auth, allTimeMs ->
            auth to allTimeMs
        },
        combine(
            _isGeneratingImage,
            wrappedRepository.isSyncing,
            wrappedRepository.activeUid,
            wrappedRepository.lastSyncResult
        ) { generating, syncing, uid, lastResult ->
            SyncMeta(
                generating = generating,
                syncing = syncing,
                signedIn = uid.isNotBlank(),
                lastError = lastResult?.errorMessage,
                lastSuccess = lastResult?.success == true,
                restoredCount = lastResult?.restoredEventsCount ?: 0
            )
        }
    ) { liveSummary, snapshots, selection, (authMeta, allTimeMs), syncMeta ->
        val selectedSnapshot = selection.snapshotKey?.let { key ->
            snapshots.firstOrNull { it.snapshotKey == key }
        }
        val baseStats = if (selectedSnapshot != null) {
            CloudStatsModels.deserializeWrappedSummary(selectedSnapshot) ?: liveSummary
        } else {
            liveSummary
        }

        // Ensure ALL_TIME total listening reflects account-persisted totalListeningMinutes safely
        val localAllTimeMins = ListeningMinutesCalculator.msToWholeMinutes(allTimeMs)
        val mergedAccountMins = ListeningMinutesCalculator.mergeMonotonicMinutes(
            cloudMinutes = authMeta.cloudTotalMinutes,
            localMinutes = localAllTimeMins
        )
        val resolvedStats = if (
            selectedSnapshot == null &&
            selection.period == WrappedPeriod.ALL_TIME &&
            mergedAccountMins * ListeningMinutesCalculator.MS_PER_MINUTE > baseStats.totalListeningMs
        ) {
            baseStats.copy(
                hasData = baseStats.hasData || mergedAccountMins > 0L,
                totalListeningMs = mergedAccountMins * ListeningMinutesCalculator.MS_PER_MINUTE
            )
        } else {
            baseStats
        }

        val statusLabel = when {
            !syncMeta.signedIn -> "On-device history"
            syncMeta.syncing -> "Syncing…"
            syncMeta.lastSuccess -> if (syncMeta.restoredCount > 0) {
                "Synced • ${syncMeta.restoredCount} sessions"
            } else {
                "Synced"
            }
            !syncMeta.lastError.isNullOrBlank() -> "Offline mode"
            else -> "Cloud ready"
        }

        WrappedScreenUiState(
            selectedPeriod = selection.period,
            stats = resolvedStats,
            displayName = authMeta.displayName,
            accountTotalListeningMinutes = mergedAccountMins,
            isLoading = false,
            isGeneratingImage = syncMeta.generating,
            isSyncingCloud = syncMeta.syncing,
            isSignedInForCloud = syncMeta.signedIn,
            lastSyncLabel = statusLabel,
            historicalSnapshots = snapshots,
            selectedSnapshotKey = selectedSnapshot?.snapshotKey,
            selectedShareCard = selection.shareCard
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = WrappedScreenUiState()
    )

    private data class SelectionMeta(
        val period: WrappedPeriod,
        val snapshotKey: String?,
        val shareCard: WrappedShareCardType
    )

    private data class AuthMeta(
        val uid: String = "",
        val displayName: String = "Listener",
        val cloudTotalMinutes: Long = 0L
    )

    private data class SyncMeta(
        val generating: Boolean,
        val syncing: Boolean,
        val signedIn: Boolean,
        val lastError: String?,
        val lastSuccess: Boolean,
        val restoredCount: Int
    )

    fun selectPeriod(period: WrappedPeriod) {
        _selectedSnapshotKey.value = null
        _selectedPeriod.value = period
    }

    fun selectHistoricalSnapshot(snapshotKey: String?) {
        _selectedSnapshotKey.value = snapshotKey
    }

    fun selectShareCard(cardType: WrappedShareCardType) {
        _selectedShareCard.value = cardType
    }

    fun refreshFromCloud() {
        val uid = wrappedRepository.activeUid.value
        if (uid.isBlank()) {
            viewModelScope.launch {
                _feedbackEvents.emit(WrappedFeedbackEvent.Message("Sign in with Google to sync Wrapped across devices."))
            }
            return
        }
        if (wrappedRepository.isSyncing.value) return
        viewModelScope.launch {
            val result = wrappedRepository.syncAndRestoreForUid(uid)
            if (result.success) {
                _feedbackEvents.emit(
                    WrappedFeedbackEvent.Message(
                        "Synced ${result.syncedEventsCount} & restored ${result.restoredEventsCount} sessions."
                    )
                )
            } else {
                _feedbackEvents.emit(
                    WrappedFeedbackEvent.Message(result.errorMessage ?: "Cloud sync unavailable right now.")
                )
            }
        }
    }

    fun playSongFromWrapped(songId: Long) {
        if (songId <= 0L) return
        val library = musicRepository.allSongs.value
        val target = library.firstOrNull { it.id == songId } ?: return
        playerManager.playSong(target, library)
    }

    fun shareWrappedImage(
        context: Context,
        cardType: WrappedShareCardType = _selectedShareCard.value
    ) {
        val currentStats = uiState.value.stats ?: return
        if (!currentStats.hasData || _isGeneratingImage.value) return
        viewModelScope.launch {
            _isGeneratingImage.value = true
            try {
                val result = WrappedShareImageGenerator.createShareUri(
                    context = context,
                    stats = currentStats,
                    cardType = cardType
                )
                result.onSuccess { uri ->
                    WrappedShareImageGenerator.launchShareSheet(
                        context = context,
                        imageUri = uri,
                        periodTitle = currentStats.periodRange.displayTitle
                    )
                }.onFailure { err ->
                    _feedbackEvents.emit(
                        WrappedFeedbackEvent.Message(
                            err.localizedMessage ?: "Could not prepare share image"
                        )
                    )
                }
            } finally {
                _isGeneratingImage.value = false
            }
        }
    }

    fun saveWrappedImage(
        context: Context,
        cardType: WrappedShareCardType = _selectedShareCard.value
    ) {
        val currentStats = uiState.value.stats ?: return
        if (!currentStats.hasData || _isGeneratingImage.value) return
        viewModelScope.launch {
            _isGeneratingImage.value = true
            try {
                val result = WrappedShareImageGenerator.savePosterToPictures(
                    context = context,
                    stats = currentStats,
                    cardType = cardType
                )
                result.onSuccess { msg ->
                    _feedbackEvents.emit(WrappedFeedbackEvent.Message(msg))
                }.onFailure { err ->
                    _feedbackEvents.emit(
                        WrappedFeedbackEvent.Message(
                            err.localizedMessage ?: "Failed to save image"
                        )
                    )
                }
            } finally {
                _isGeneratingImage.value = false
            }
        }
    }
}
