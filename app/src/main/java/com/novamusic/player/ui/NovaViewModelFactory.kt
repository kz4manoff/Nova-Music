package com.novamusic.player.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.novamusic.player.AppContainer
import com.novamusic.player.ui.account.AccountViewModel
import com.novamusic.player.ui.discover.DiscoverViewModel
import com.novamusic.player.ui.effects.AudioEffectsViewModel
import com.novamusic.player.ui.equalizer.EqualizerViewModel
import com.novamusic.player.ui.home.HomeViewModel
import com.novamusic.player.ui.library.LibraryViewModel
import com.novamusic.player.ui.player.PlayerViewModel
import com.novamusic.player.ui.playlists.PlaylistsViewModel
import com.novamusic.player.ui.premium.StudioProViewModel
import com.novamusic.player.ui.settings.SettingsViewModel
import com.novamusic.player.ui.wrapped.WrappedViewModel
import com.novamusic.player.ui.youtube.YouTubeViewModel

class NovaViewModelFactory(
    private val container: AppContainer
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(AccountViewModel::class.java) -> {
                AccountViewModel(
                    authManager = container.authManager,
                    musicRepository = container.musicRepository,
                    wrappedRepository = container.wrappedRepository
                ) as T
            }
            modelClass.isAssignableFrom(StudioProViewModel::class.java) -> {
                StudioProViewModel(
                    authManager = container.authManager,
                    premiumFeatureManager = container.premiumFeatureManager,
                    billingManager = container.playBillingManager
                ) as T
            }
            modelClass.isAssignableFrom(HomeViewModel::class.java) -> {
                HomeViewModel(container.musicRepository, container.audioPlayerManager, container.preferencesRepository) as T
            }
            modelClass.isAssignableFrom(LibraryViewModel::class.java) -> {
                LibraryViewModel(container.musicRepository, container.audioPlayerManager, container.preferencesRepository) as T
            }
            modelClass.isAssignableFrom(PlayerViewModel::class.java) -> {
                PlayerViewModel(
                    container.musicRepository,
                    container.audioPlayerManager,
                    container.preferencesRepository,
                    container.equalizerManager,
                    container.audioOutputManager,
                    container.youTubeRepository
                ) as T
            }
            modelClass.isAssignableFrom(EqualizerViewModel::class.java) -> {
                EqualizerViewModel(
                    equalizerManager = container.equalizerManager,
                    repository = container.musicRepository,
                    premiumFeatureManager = container.premiumFeatureManager
                ) as T
            }
            modelClass.isAssignableFrom(AudioEffectsViewModel::class.java) -> {
                AudioEffectsViewModel(
                    container.audioEffectsManager,
                    container.audioPlayerManager,
                    container.preferencesRepository,
                    container.authManager,
                    container.premiumFeatureManager
                ) as T
            }
            modelClass.isAssignableFrom(PlaylistsViewModel::class.java) -> {
                PlaylistsViewModel(container.musicRepository, container.audioPlayerManager) as T
            }
            modelClass.isAssignableFrom(DiscoverViewModel::class.java) -> {
                DiscoverViewModel(
                    discoverRepository = container.discoverRepository,
                    musicRepository = container.musicRepository,
                    playerManager = container.audioPlayerManager,
                    preferencesRepository = container.preferencesRepository
                ) as T
            }
            modelClass.isAssignableFrom(YouTubeViewModel::class.java) -> {
                YouTubeViewModel(
                    youTubeRepository = container.youTubeRepository,
                    musicRepository = container.musicRepository,
                    playerManager = container.audioPlayerManager
                ) as T
            }
            modelClass.isAssignableFrom(WrappedViewModel::class.java) -> {
                WrappedViewModel(
                    wrappedRepository = container.wrappedRepository,
                    musicRepository = container.musicRepository,
                    playerManager = container.audioPlayerManager,
                    authManager = container.authManager
                ) as T
            }
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
                SettingsViewModel(
                    context = container.appContext,
                    preferences = container.preferencesRepository,
                    repository = container.musicRepository,
                    playerManager = container.audioPlayerManager,
                    equalizerManager = container.equalizerManager,
                    audioOutputManager = container.audioOutputManager,
                    updateManager = container.updateManager,
                    fcmUpdatePushManager = container.fcmUpdatePushManager,
                    premiumFeatureManager = container.premiumFeatureManager
                ) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
