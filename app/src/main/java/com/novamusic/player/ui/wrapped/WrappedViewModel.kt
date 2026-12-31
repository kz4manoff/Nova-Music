package com.novamusic.player.ui.wrapped

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import com.novamusic.player.wrapped.CloudStatsModels
import com.novamusic.player.wrapped.WrappedPeriod
import com.novamusic.player.wrapped.WrappedRepository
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WrappedScreenUiState(
    val selectedPeriod: WrappedPeriod = WrappedPeriod.THIS_YEAR,
    val stats: WrappedSummaryStats? = null,
    val isLoading: Boolean = true,
    val isGeneratingImage: Boolean = false,
    val isSyncingCloud: Boolean = false,
    val isSignedInForCloud: Boolean = false,
    val lastSyncLabel: String? = null,
    val historicalSnapshots: List<WrappedSnapshotEntity> = emptyList(),
    val selectedSnapshotKey: String? = null
)

sealed interface WrappedFeedbackEvent {
    data class Message(val text: String) : WrappedFeedbackEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class WrappedViewModel(
    private val wrappedRepository: WrappedRepository,
    private val musicRepository: MusicRepository,
    private val playerManager: AudioPlayerManager
) : ViewModel() {

    private val _selectedPeriod = MutableStateFlow(WrappedPeriod.THIS_YEAR)
    val selectedPeriod: StateFlow<WrappedPeriod> = _selectedPeriod.asStateFlow()

    private val _selectedSnapshotKey = MutableStateFlow<String?>(null)
    private val _isGeneratingImage = MutableStateFlow(false)

    private val _feedbackEvents = MutableSharedFlow<WrappedFeedbackEvent>()
    val feedbackEvents: SharedFlow<WrappedFeedbackEvent> = _feedbackEvents.asSharedFlow()

    private val liveStatsFlow = _selectedPeriod.flatMapLatest { period ->
        wrappedRepository.observeWrappedSummary(period)
    }

    private val snapshotsFlow = wrappedRepository.observeHistoricalSnapshots()

    val uiState: StateFlow<WrappedScreenUiState> = combine(
        liveStatsFlow,
        snapshotsFlow,
        _selectedPeriod,
        _selectedSnapshotKey,
        combine(
            _isGeneratingImage,
            wrappedRepository.isSyncing,
            wrappedRepository.activeUid,
            wrappedRepository.lastSyncResult
        ) { generating, syncing, uid, lastResult ->
            SyncMeta(generating, syncing, uid.isNotBlank(), lastResult?.errorMessage, lastResult?.success == true, lastResult?.restoredEventsCount ?: 0)
        }
    ) { liveSummary, snapshots, period, snapshotKey, syncMeta ->
        val selectedSnapshot = snapshotKey?.let { key -> snapshots.firstOrNull { it.snapshotKey == key } }
        val resolvedStats = if (selectedSnapshot != null) {
            CloudStatsModels.deserializeWrappedSummary(selectedSnapshot) ?: liveSummary
        } else {
            liveSummary
        }
        val statusLabel = when {
            !syncMeta.signedIn -> "On-device only"
            syncMeta.syncing -> "Syncing cloud..."
            syncMeta.lastSuccess -> if (syncMeta.restoredCount > 0) "Cloud synced (${syncMeta.restoredCount} sessions)" else "Cloud synced"
            !syncMeta.lastError.isNullOrBlank() -> "Offline cache"
            else -> "Cloud ready"
        }
        WrappedScreenUiState(
            selectedPeriod = period,
            stats = resolvedStats,
            isLoading = false,
            isGeneratingImage = syncMeta.generating,
            isSyncingCloud = syncMeta.syncing,
            isSignedInForCloud = syncMeta.signedIn,
            lastSyncLabel = statusLabel,
            historicalSnapshots = snapshots,
            selectedSnapshotKey = selectedSnapshot?.snapshotKey
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = WrappedScreenUiState()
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

    fun refreshFromCloud() {
        val uid = wrappedRepository.activeUid.value
        if (uid.isBlank()) {
            viewModelScope.launch {
                _feedbackEvents.emit(WrappedFeedbackEvent.Message("Sign in to sync and restore Wrapped from cloud."))
            }
            return
        }
        if (wrappedRepository.isSyncing.value) return
        viewModelScope.launch {
            val result = wrappedRepository.syncAndRestoreForUid(uid)
            if (result.success) {
                _feedbackEvents.emit(
                    WrappedFeedbackEvent.Message(
                        "Synced ${result.syncedEventsCount} & restored ${result.restoredEventsCount} listening sessions."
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

    fun shareWrappedImage(context: Context) {
        val currentStats = uiState.value.stats ?: return
        if (!currentStats.hasData || _isGeneratingImage.value) return
        viewModelScope.launch {
            _isGeneratingImage.value = true
            try {
                val result = WrappedShareImageGenerator.createShareUri(context, currentStats)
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

    fun saveWrappedImage(context: Context) {
        val currentStats = uiState.value.stats ?: return
        if (!currentStats.hasData || _isGeneratingImage.value) return
        viewModelScope.launch {
            _isGeneratingImage.value = true
            try {
                val result = WrappedShareImageGenerator.savePosterToPictures(context, currentStats)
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
