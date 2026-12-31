package com.novamusic.player.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.push.NovaBroadcastNotificationHelper
import com.novamusic.player.update.AndroidUpdateNotifier

@Composable
fun NovaNotificationsSettingsPage(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenMediaNotifications: () -> Unit,
    onOpenFcmDiagnostics: () -> Unit,
    bottomContentPadding: Dp
) {
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()
    val fcmDiag by viewModel.fcmDiagnostics.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var appNotificationsAllowed by remember { mutableStateOf(viewModel.areAppNotificationsEnabled(context)) }
    var updatesChannelAllowed by remember {
        mutableStateOf(viewModel.isNotificationChannelEnabled(AndroidUpdateNotifier.CHANNEL_ID, context))
    }
    var broadcastChannelAllowed by remember {
        mutableStateOf(viewModel.isNotificationChannelEnabled(NovaBroadcastNotificationHelper.CHANNEL_ID, context))
    }

    val refreshStatuses: () -> Unit = {
        AndroidUpdateNotifier.ensureNotificationChannel(context)
        NovaBroadcastNotificationHelper.ensureNotificationChannel(context)
        appNotificationsAllowed = viewModel.areAppNotificationsEnabled(context)
        updatesChannelAllowed = viewModel.isNotificationChannelEnabled(AndroidUpdateNotifier.CHANNEL_ID, context)
        broadcastChannelAllowed = viewModel.isNotificationChannelEnabled(NovaBroadcastNotificationHelper.CHANNEL_ID, context)
        viewModel.refreshFcmDiagnostics()
    }

    DisposableEffect(lifecycleOwner) {
        refreshStatuses()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatuses()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshStatuses()
        if (granted) {
            viewModel.syncFcmDeviceRegistration(force = true)
        } else {
            viewModel.openAppNotificationSettings(context)
        }
    }

    NovaSettingsSubpageScaffold(
        title = "Nova Notification",
        subtitle = "App update alerts, broadcasts, playback controls & Android permissions",
        onBack = onBack,
        bottomContentPadding = bottomContentPadding
    ) {
        if (!appNotificationsAllowed || !fcmDiag.notificationPermissionGranted) {
            item(key = "nova_notif_permission_banner") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NovaSectionHeader(
                        title = "Permission Required",
                        icon = Icons.Rounded.NotificationsOff,
                        trailingBadge = "Blocked"
                    )
                    NovaSettingsCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Android notifications are currently turned off for NOVA MUSIC",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Update alerts, broadcast announcements, and media controls cannot appear until notifications are enabled. Tap below to grant permission or open Android App Info > Notifications.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        NovaSettingsDivider()
                        NovaActionSettingRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !fcmDiag.postNotificationsGranted) {
                                "Allow Notifications"
                            } else {
                                "Open Android Notification Settings"
                            },
                            subtitle = "Enable NOVA MUSIC notifications in system settings",
                            trailingText = "Enable",
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !fcmDiag.postNotificationsGranted) {
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.openAppNotificationSettings(context)
                                }
                            }
                        )
                    }
                }
            }
        }

        item(key = "nova_notif_channels") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NovaSectionHeader(
                    title = "Alert Channels",
                    icon = Icons.Rounded.Notifications
                )
                NovaSettingsCard {
                    NovaSwitchSettingRow(
                        icon = Icons.Rounded.SystemUpdate,
                        title = "App Update Alerts",
                        subtitle = if (updatesChannelAllowed) {
                            "Notify when a new NOVA MUSIC release is ready to install"
                        } else {
                            "Channel disabled in Android settings — tap system link below to re-enable"
                        },
                        checked = settings.updateNotificationsEnabled,
                        enabled = appNotificationsAllowed,
                        onCheckedChange = viewModel::setUpdateNotificationsEnabled
                    )
                    NovaSettingsDivider()
                    NovaActionSettingRow(
                        icon = Icons.Rounded.OpenInNew,
                        title = "Updates Channel in Android",
                        subtitle = if (updatesChannelAllowed) {
                            "Channel \"nova_updates\" is allowed • Sound, vibration & badge"
                        } else {
                            "Channel \"nova_updates\" is blocked by Android"
                        },
                        trailingText = if (updatesChannelAllowed) "Allowed" else "Blocked",
                        onClick = {
                            viewModel.openNotificationChannelSettings(context, AndroidUpdateNotifier.CHANNEL_ID)
                        }
                    )
                    NovaSettingsDivider()
                    NovaSwitchSettingRow(
                        icon = Icons.Rounded.Campaign,
                        title = "Broadcast & Announcements",
                        subtitle = if (broadcastChannelAllowed) {
                            "Important announcements and service updates from NOVA MUSIC"
                        } else {
                            "Channel disabled in Android settings — tap system link below to re-enable"
                        },
                        checked = settings.broadcastNotificationsEnabled,
                        enabled = appNotificationsAllowed,
                        onCheckedChange = viewModel::setBroadcastNotificationsEnabled
                    )
                    NovaSettingsDivider()
                    NovaActionSettingRow(
                        icon = Icons.Rounded.OpenInNew,
                        title = "Broadcast Channel in Android",
                        subtitle = if (broadcastChannelAllowed) {
                            "Channel \"nova_broadcast\" is allowed • Sound, banner & lock screen"
                        } else {
                            "Channel \"nova_broadcast\" is blocked by Android"
                        },
                        trailingText = if (broadcastChannelAllowed) "Allowed" else "Blocked",
                        onClick = {
                            viewModel.openNotificationChannelSettings(context, NovaBroadcastNotificationHelper.CHANNEL_ID)
                        }
                    )
                }
            }
        }

        item(key = "nova_notif_media") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NovaSectionHeader(
                    title = "Playback Notification",
                    icon = Icons.Rounded.MusicNote
                )
                NovaSettingsCard {
                    NovaSwitchSettingRow(
                        icon = Icons.Rounded.MusicNote,
                        title = "Media Transport Controls",
                        subtitle = "Display play, pause & skip controls in the notification shade",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = viewModel::setNotificationsEnabled
                    )
                    NovaSettingsDivider()
                    NovaActionSettingRow(
                        icon = Icons.Rounded.Notifications,
                        title = "Media Shade & Lock Screen Style",
                        subtitle = "Customize artwork, lock screen visibility & notification appearance",
                        trailingText = "Configure",
                        onClick = onOpenMediaNotifications
                    )
                }
            }
        }

        item(key = "nova_notif_system_diagnostics") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NovaSectionHeader(
                    title = "System & Push Diagnostics",
                    icon = Icons.Rounded.BugReport,
                    trailingBadge = if (fcmDiag.isRegisteredConfirmed) "Registered" else fcmDiag.registrationStatus
                )
                NovaSettingsCard {
                    NovaInfoRow(
                        label = "Android Permission",
                        value = if (appNotificationsAllowed && fcmDiag.notificationPermissionGranted) "Allowed" else "Blocked"
                    )
                    NovaSettingsDivider()
                    NovaInfoRow(
                        label = "Updates Channel",
                        value = when {
                            !updatesChannelAllowed -> "Blocked in Android"
                            !settings.updateNotificationsEnabled -> "Muted in App"
                            else -> "Active"
                        }
                    )
                    NovaSettingsDivider()
                    NovaInfoRow(
                        label = "Broadcast Channel",
                        value = when {
                            !broadcastChannelAllowed -> "Blocked in Android"
                            !settings.broadcastNotificationsEnabled -> "Muted in App"
                            else -> "Active"
                        }
                    )
                    NovaSettingsDivider()
                    NovaInfoRow(
                        label = "Push Registration",
                        value = fcmDiag.registrationStatus
                    )
                    NovaSettingsDivider()
                    NovaActionSettingRow(
                        icon = Icons.Rounded.OpenInNew,
                        title = "Android App Notification Settings",
                        subtitle = "Manage all NOVA MUSIC channels directly in system settings",
                        trailingText = "Open",
                        onClick = { viewModel.openAppNotificationSettings(context) }
                    )
                    NovaSettingsDivider()
                    NovaActionSettingRow(
                        icon = Icons.Rounded.BugReport,
                        title = "FCM & Broadcast Diagnostics",
                        subtitle = "Inspect Firebase status, push token, backend sync & retry registration",
                        trailingText = if (fcmDiag.lastBackendHttpCode > 0) "HTTP ${fcmDiag.lastBackendHttpCode}" else "Open",
                        onClick = onOpenFcmDiagnostics
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}
