package com.novamusic.player.ui.account

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.NovaAuthManager
import com.novamusic.player.auth.NovaRewardsConfig
import com.novamusic.player.auth.ProfileArtistSummary
import com.novamusic.player.auth.ProfileListeningStats
import com.novamusic.player.auth.ProfilePlaylistSummary
import com.novamusic.player.auth.RewardsUiState
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.wrapped.WrappedPeriod
import com.novamusic.player.wrapped.WrappedRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AccountViewModel(
    private val authManager: NovaAuthManager,
    private val musicRepository: MusicRepository,
    private val wrappedRepository: WrappedRepository
) : ViewModel() {

    val uiState: StateFlow<AuthUiState> = authManager.uiState
    val rewardsState: StateFlow<RewardsUiState> = authManager.rewardsState

    val profileStats: StateFlow<ProfileListeningStats> = combine(
        wrappedRepository.observeWrappedSummary(WrappedPeriod.ALL_TIME),
        musicRepository.favoriteSongs,
        musicRepository.playlistsWithSongs
    ) { summary, favorites, playlists ->
        val topArtists = buildList {
            summary.topArtist?.let {
                add(
                    ProfileArtistSummary(
                        name = it.name,
                        artworkUri = it.artworkUri,
                        playCount = it.playCount,
                        totalListeningMs = it.totalListeningMs
                    )
                )
            }
            summary.topSongs
                .map { it.artist to it.artworkUri }
                .filter { (name, _) -> name.isNotBlank() && none { existing -> existing.name.equals(name, ignoreCase = true) } }
                .distinctBy { it.first.lowercase() }
                .take(5)
                .forEach { (artistName, art) ->
                    val artistPlays = summary.topSongs
                        .filter { it.artist.equals(artistName, ignoreCase = true) }
                        .sumOf { it.playCount }
                    val artistMs = summary.topSongs
                        .filter { it.artist.equals(artistName, ignoreCase = true) }
                        .sumOf { it.totalListeningMs }
                    add(
                        ProfileArtistSummary(
                            name = artistName,
                            artworkUri = art,
                            playCount = artistPlays,
                            totalListeningMs = artistMs
                        )
                    )
                }
        }.take(6)

        val playlistSummaries = playlists.take(8).map { playlist ->
            ProfilePlaylistSummary(
                id = playlist.id,
                name = playlist.name,
                songCount = playlist.songs.size,
                artworkUri = playlist.songs.firstOrNull()?.artworkUri?.toString()
            )
        }

        ProfileListeningStats(
            totalListeningMs = summary.totalListeningMs,
            totalPlays = summary.totalPlays,
            uniqueTracks = summary.uniqueTracks,
            uniqueArtists = summary.uniqueArtists,
            activeDaysCount = summary.activeDaysCount,
            favoriteCount = favorites.size,
            playlistCount = playlists.size,
            topArtists = topArtists,
            playlists = playlistSummaries
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ProfileListeningStats()
    )

    fun signInWithGoogle(activity: Activity) {
        viewModelScope.launch {
            authManager.signInWithGoogle(activity)
        }
    }

    fun switchGoogleAccount(activity: Activity) {
        viewModelScope.launch {
            authManager.signInWithGoogle(activity)
        }
    }

    fun signOut() {
        viewModelScope.launch {
            authManager.signOut()
        }
    }

    fun updateDisplayName(newDisplayName: String) {
        viewModelScope.launch {
            authManager.updateDisplayName(newDisplayName)
        }
    }

    fun updateProfilePhoto(uri: Uri?) {
        viewModelScope.launch {
            authManager.updateProfilePhoto(uri)
        }
    }

    fun removeCustomProfilePhoto() {
        viewModelScope.launch {
            authManager.removeCustomProfilePhoto()
        }
    }

    fun refreshGoogleProfile() {
        viewModelScope.launch {
            authManager.refreshGoogleProfile()
        }
    }

    fun restorePurchases() {
        viewModelScope.launch {
            authManager.restorePurchases()
        }
    }

    fun syncAccountDataNow() {
        viewModelScope.launch {
            authManager.syncAccountDataNow()
        }
    }

    fun clearMessages() {
        authManager.clearMessages()
        authManager.clearRewardMessages()
    }

    fun refreshRewards() {
        viewModelScope.launch {
            authManager.refreshRewards()
        }
    }

    fun redeemGiftCode(rawCode: String) {
        viewModelScope.launch {
            authManager.redeemGiftCode(rawCode)
        }
    }

    fun shareReferralLink(context: Context): Boolean {
        val link = rewardsState.value.referral.inviteLink ?: return false
        val code = rewardsState.value.referral.referralCode.orEmpty()
        val shareText = if (code.isNotBlank()) {
            "Join me on NOVA MUSIC and get 24 hours of Studio PRO free! Use code $code or open: $link"
        } else {
            "Join me on NOVA MUSIC and get 24 hours of Studio PRO free! $link"
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "NOVA MUSIC Invitation")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(shareIntent, "Invite Friends")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    fun openOfficialProPurchasePage(context: Context): Boolean {
        val url = rewardsState.value.officialProUrl.takeIf {
            it.startsWith("https://", ignoreCase = true)
        } ?: NovaRewardsConfig.OFFICIAL_PRO_PURCHASE_URL
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(browserIntent) }.isSuccess
    }

    fun openManageSubscriptions(context: Context): Boolean {
        val entitlement = uiState.value.entitlement
        if (entitlement.isPayPalPro) {
            return openOfficialProPurchasePage(context)
        }
        if (!entitlement.isPlayBillingPro || entitlement.isPermanentPro) {
            return false
        }
        val packageName = context.packageName.removeSuffix(".debug")
        val playIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/account/subscriptions?package=$packageName")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(playIntent)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/account/subscriptions")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        return true
    }
}
