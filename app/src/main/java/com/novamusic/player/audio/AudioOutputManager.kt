package com.novamusic.player.audio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.novamusic.player.data.model.AudioDeviceEventBanner
import com.novamusic.player.data.model.AudioOutputDevice
import com.novamusic.player.data.model.AudioOutputType
import com.novamusic.player.data.model.AudioRoutingUiState
import com.novamusic.player.data.model.OutputSwitchOutcome
import com.novamusic.player.permissions.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Pure classification and state helpers shared between runtime detection and unit tests.
 */
internal fun classifyBluetoothDeviceType(
    deviceClassInt: Int?,
    deviceName: String?
): AudioOutputType {
    if (deviceClassInt != null) {
        when (deviceClassInt) {
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER -> {
                return AudioOutputType.BLUETOOTH_SPEAKER
            }
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> {
                return AudioOutputType.BLUETOOTH_HEADPHONES
            }
        }
    }
    val lower = deviceName.orEmpty().lowercase()
    val speakerHints = listOf(
        "speaker", "soundbar", "boombox", "jbl flip", "jbl charge", "jbl pulse",
        "jbl go", "jbl xtreme", "marshall", "bose soundlink", "homepod", "echo",
        "nest audio", "sonos", "car", "uconnect", "sync", "b&o beosound"
    )
    if (speakerHints.any { lower.contains(it) }) {
        return AudioOutputType.BLUETOOTH_SPEAKER
    }
    return AudioOutputType.BLUETOOTH_HEADPHONES
}

internal fun mapAndroidDeviceType(
    audioDeviceInfoType: Int,
    productName: String?,
    btClassInt: Int? = null
): AudioOutputType? {
    return when (audioDeviceInfoType) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOutputType.PHONE_SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioOutputType.EARPIECE
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE -> AudioOutputType.WIRED_HEADPHONES
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioOutputType.USB_AUDIO
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_HEARING_AID -> classifyBluetoothDeviceType(btClassInt, productName)
        else -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                audioDeviceInfoType == AudioDeviceInfo.TYPE_BLE_BROADCAST
            ) {
                AudioOutputType.BLUETOOTH_SPEAKER
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (audioDeviceInfoType) {
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioOutputType.BLUETOOTH_HEADPHONES
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> AudioOutputType.BLUETOOTH_SPEAKER
                    else -> null
                }
            } else {
                null
            }
        }
    }
}

internal fun resolvePreferredSystemRouteActiveId(
    devices: List<AudioOutputDevice>,
    userPreferredDeviceId: String?,
    systemRouteTypeHint: AudioOutputType?,
    systemActiveAudioDeviceIds: Set<Int> = emptySet(),
    systemActiveAddresses: Set<String> = emptySet(),
    activeBluetoothAddress: String? = null
): String? {
    if (devices.isEmpty()) return null
    if (userPreferredDeviceId != null) {
        val exact = devices.firstOrNull {
            it.id == userPreferredDeviceId && it.isConnected && it.isDirectSwitchSupported
        }
        if (exact != null) return exact.id
    }
    if (systemActiveAudioDeviceIds.isNotEmpty()) {
        val byExactSinkId = devices.firstOrNull { dev ->
            dev.isConnected && dev.audioDeviceId != null && dev.audioDeviceId in systemActiveAudioDeviceIds
        }
        if (byExactSinkId != null) return byExactSinkId.id
    }
    if (systemActiveAddresses.isNotEmpty()) {
        val normalized = systemActiveAddresses.map { it.lowercase() }.toSet()
        val byAddress = devices.firstOrNull { dev ->
            dev.isConnected && !dev.address.isNullOrBlank() && dev.address.lowercase() in normalized
        }
        if (byAddress != null) return byAddress.id
    }
    if (!activeBluetoothAddress.isNullOrBlank()) {
        val btHintMatches = systemRouteTypeHint == null ||
            systemRouteTypeHint == AudioOutputType.BLUETOOTH_HEADPHONES ||
            systemRouteTypeHint == AudioOutputType.BLUETOOTH_SPEAKER
        if (btHintMatches) {
            val byActiveBt = devices.firstOrNull { dev ->
                dev.isConnected &&
                    (dev.type == AudioOutputType.BLUETOOTH_HEADPHONES ||
                        dev.type == AudioOutputType.BLUETOOTH_SPEAKER) &&
                    dev.address.equals(activeBluetoothAddress, ignoreCase = true)
            }
            if (byActiveBt != null) return byActiveBt.id
        }
    }
    if (systemRouteTypeHint != null) {
        val byHint = devices.firstOrNull {
            it.isConnected && it.type == systemRouteTypeHint && it.isDirectSwitchSupported
        } ?: devices.firstOrNull {
            it.isConnected && it.type == systemRouteTypeHint
        }
        if (byHint != null) return byHint.id
    }
    // Standard Android system media route priority when auto-routing is active
    val priorityOrder = listOf(
        AudioOutputType.USB_AUDIO,
        AudioOutputType.WIRED_HEADPHONES,
        AudioOutputType.BLUETOOTH_HEADPHONES,
        AudioOutputType.BLUETOOTH_SPEAKER,
        AudioOutputType.PHONE_SPEAKER,
        AudioOutputType.EARPIECE
    )
    for (type in priorityOrder) {
        val match = devices.firstOrNull { it.type == type && it.isConnected }
        if (match != null) return match.id
    }
    return devices.firstOrNull { it.isConnected }?.id
}

internal fun shouldReleaseManualOverrideOnExternalRouteChange(
    userPreferredDeviceId: String?,
    previousSystemRouteKey: String?,
    newSystemRouteKey: String?,
    msSinceUserSelection: Long,
    gracePeriodMs: Long = 800L
): Boolean {
    if (userPreferredDeviceId == null) return false
    if (newSystemRouteKey.isNullOrBlank() || previousSystemRouteKey.isNullOrBlank()) return false
    if (newSystemRouteKey == previousSystemRouteKey) return false
    return msSinceUserSelection >= gracePeriodMs
}

internal fun shouldEmitDeviceBanner(
    eventKey: String,
    isConnected: Boolean,
    lastKey: String?,
    lastIsConnected: Boolean?,
    lastTimestampMs: Long,
    nowMs: Long,
    cooldownMs: Long = 1_800L
): Boolean {
    if (eventKey == lastKey && isConnected == lastIsConnected && (nowMs - lastTimestampMs) < cooldownMs) {
        return false
    }
    return true
}

/**
 * Manages real-time audio device detection, authoritative system media route tracking,
 * optional routing via Media3 ExoPlayer.setPreferredAudioDevice, Bluetooth metadata/battery
 * observation (when officially permitted), and connection banners.
 */
class AudioOutputManager(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val _routingState = MutableStateFlow(AudioRoutingUiState())
    val routingState: StateFlow<AudioRoutingUiState> = _routingState.asStateFlow()

    // Observed directly by MusicService to call exoPlayer.setPreferredAudioDevice(deviceInfo)
    // Null means automatic system routing managed directly by Android.
    private val _preferredAudioDeviceInfo = MutableStateFlow<AudioDeviceInfo?>(null)
    val preferredAudioDeviceInfo: StateFlow<AudioDeviceInfo?> = _preferredAudioDeviceInfo.asStateFlow()

    // Debounced external audio sink connection events for optional playback auto-resume
    private val _externalDeviceConnectedEvents = MutableSharedFlow<AudioOutputDevice>(extraBufferCapacity = 4)
    val externalDeviceConnectedEvents: SharedFlow<AudioOutputDevice> = _externalDeviceConnectedEvents.asSharedFlow()

    private var userPreferredDeviceId: String? = null
    private var lastUserSelectionTimeMs = 0L
    private var lastObservedSystemRouteKey: String? = null
    private var activeBluetoothAddress: String? = null

    private var a2dpProxy: BluetoothA2dp? = null
    private val batteryByAddress = mutableMapOf<String, Int>()
    private var knownExternalDevices = mapOf<String, AudioOutputDevice>()
    private var hasCompletedInitialSnapshot = false

    private var bannerDismissJob: Job? = null
    private var settleRefreshJob: Job? = null
    private var bannerSequence = 0L
    private var lastBannerKey: String? = null
    private var lastBannerConnected: Boolean? = null
    private var lastBannerTimeMs = 0L

    private var mediaRouter2ControllerCallback: Any? = null
    private var isStarted = false

    private data class SystemActiveRouteSnapshot(
        val audioDeviceIds: Set<Int> = emptySet(),
        val addresses: Set<String> = emptySet(),
        val typeHint: AudioOutputType? = null,
        val routeKey: String? = null
    )

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val hasRelevantOutput = addedDevices.any { it.isSink }
            if (!hasRelevantOutput) return
            refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
            scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val hasRelevantOutput = removedDevices.any { it.isSink }
            if (!hasRelevantOutput) return
            if (removedDevices.any { dev ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val addr = runCatching { dev.address }.getOrNull()
                        !addr.isNullOrBlank() && addr.equals(activeBluetoothAddress, ignoreCase = true)
                    } else {
                        false
                    }
                }
            ) {
                activeBluetoothAddress = null
            }
            refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
            scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val device = extractBluetoothDevice(intent)
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (device != null && level in 0..100 && PermissionHelper.hasBluetoothConnectPermission(appContext)) {
                        val address = safeBluetoothAddress(device)
                        if (!address.isNullOrBlank()) {
                            batteryByAddress[address] = level
                            refreshDevicesOnMain(emitEvents = false)
                        }
                    }
                }
                ACTION_A2DP_ACTIVE_DEVICE_CHANGED -> {
                    val device = extractBluetoothDevice(intent)
                    val nextAddress = if (device != null && PermissionHelper.hasBluetoothConnectPermission(appContext)) {
                        safeBluetoothAddress(device)
                    } else {
                        null
                    }
                    activeBluetoothAddress = nextAddress
                    if (userPreferredDeviceId != null && !nextAddress.isNullOrBlank()) {
                        // User switched active Bluetooth device via system UI/settings.
                        releaseManualOverride()
                    }
                    refreshDevicesOnMain(emitEvents = false)
                    scheduleSettledRefresh(emitEvents = false)
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    when (state) {
                        BluetoothAdapter.STATE_ON -> {
                            attachBluetoothProfileProxyIfPermitted()
                            refreshDevicesOnMain(emitEvents = false)
                            scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
                        }
                        BluetoothAdapter.STATE_TURNING_OFF,
                        BluetoothAdapter.STATE_OFF -> {
                            closeBluetoothProfileProxy()
                            activeBluetoothAddress = null
                            batteryByAddress.clear()
                            refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
                            scheduleSettledRefresh(emitEvents = false)
                        }
                    }
                }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                    val device = extractBluetoothDevice(intent)
                    if (btState == BluetoothProfile.STATE_CONNECTED && device != null) {
                        safeBluetoothAddress(device)?.let { activeBluetoothAddress = it }
                    } else if (btState == BluetoothProfile.STATE_DISCONNECTED && device != null) {
                        val addr = safeBluetoothAddress(device)
                        if (!addr.isNullOrBlank() && addr.equals(activeBluetoothAddress, ignoreCase = true)) {
                            activeBluetoothAddress = null
                        }
                    }
                    refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
                    scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothDevice.ACTION_NAME_CHANGED -> {
                    refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
                    scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                AudioManager.ACTION_HEADSET_PLUG -> {
                    refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
                    scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
                }
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    onAudioBecomingNoisy()
                }
            }
        }
    }

    private val a2dpServiceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
                a2dpProxy = proxy
                refreshDevicesOnMain(emitEvents = false)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = null
                activeBluetoothAddress = null
                refreshDevicesOnMain(emitEvents = false)
            }
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)

        val filter = IntentFilter().apply {
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(ACTION_A2DP_ACTIVE_DEVICE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        ContextCompat.registerReceiver(
            appContext,
            systemReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )

        attachBluetoothProfileProxyIfPermitted()
        registerMediaRouter2CallbackIfSupported()

        refreshDevicesOnMain(emitEvents = false)
        hasCompletedInitialSnapshot = true
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        bannerDismissJob?.cancel()
        bannerDismissJob = null
        settleRefreshJob?.cancel()
        settleRefreshJob = null
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        runCatching { appContext.unregisterReceiver(systemReceiver) }
        unregisterMediaRouter2CallbackIfSupported()
        closeBluetoothProfileProxy()
    }

    fun refreshPermissionsAndDevices() {
        attachBluetoothProfileProxyIfPermitted()
        refreshDevicesOnMain(emitEvents = false)
        scheduleSettledRefresh(emitEvents = false)
    }

    /**
     * Called when playback starts/resumes or Android emits ACTION_AUDIO_BECOMING_NOISY so the
     * active route updates immediately and again after AudioPolicyManager finishes settling.
     */
    fun onAudioBecomingNoisy() {
        refreshDevicesOnMain(emitEvents = hasCompletedInitialSnapshot)
        scheduleSettledRefresh(emitEvents = hasCompletedInitialSnapshot)
    }

    fun onPlaybackRouteCheck() {
        refreshDevicesOnMain(emitEvents = false)
    }

    fun dismissBanner() {
        bannerDismissJob?.cancel()
        _routingState.value = _routingState.value.copy(activeBanner = null)
    }

    fun clearStatusNotice() {
        _routingState.value = _routingState.value.copy(statusNotice = null)
    }

    /**
     * Routes audio output using legitimate Android AudioDeviceInfo / ExoPlayer.setPreferredAudioDevice.
     * Pass null to return to automatic system audio routing.
     */
    fun selectOutputDevice(deviceId: String?): OutputSwitchOutcome {
        if (deviceId == null) {
            releaseManualOverride()
            refreshDevicesOnMain(emitEvents = false, customNotice = "Automatic system audio routing active")
            return OutputSwitchOutcome.DIRECT_SWITCHED
        }

        val currentDevices = _routingState.value.devices
        val target = currentDevices.firstOrNull { it.id == deviceId && it.isConnected }
            ?: return OutputSwitchOutcome.DEVICE_UNAVAILABLE

        if (target.isActive && (userPreferredDeviceId == target.id || !target.isDirectSwitchSupported)) {
            return OutputSwitchOutcome.ALREADY_ACTIVE
        }

        if (!target.isDirectSwitchSupported || target.audioDeviceId == null) {
            refreshDevicesOnMain(
                emitEvents = false,
                customNotice = "Android requires changing secondary Bluetooth devices via System Audio Output"
            )
            return OutputSwitchOutcome.SYSTEM_SELECTOR_RECOMMENDED
        }

        val sink = audioManager
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.id == target.audioDeviceId }

        if (sink == null) {
            refreshDevicesOnMain(
                emitEvents = false,
                customNotice = "${target.name} is no longer connected"
            )
            return OutputSwitchOutcome.DEVICE_UNAVAILABLE
        }

        if (target.type == AudioOutputType.EARPIECE) {
            userPreferredDeviceId = target.id
            lastUserSelectionTimeMs = System.currentTimeMillis()
            _preferredAudioDeviceInfo.value = sink
            refreshDevicesOnMain(
                emitEvents = false,
                customNotice = "Earpiece preference applied; some devices restrict media playback to speaker"
            )
            return OutputSwitchOutcome.DIRECT_SWITCHED
        }

        userPreferredDeviceId = target.id
        lastUserSelectionTimeMs = System.currentTimeMillis()
        _preferredAudioDeviceInfo.value = sink
        refreshDevicesOnMain(
            emitEvents = false,
            customNotice = "Switched output to ${target.name}"
        )
        return OutputSwitchOutcome.DIRECT_SWITCHED
    }

    private fun releaseManualOverride() {
        userPreferredDeviceId = null
        _preferredAudioDeviceInfo.value = null
    }

    private fun scheduleSettledRefresh(emitEvents: Boolean) {
        if (!isStarted) return
        settleRefreshJob?.cancel()
        settleRefreshJob = scope.launch {
            delay(250L)
            if (!isStarted) return@launch
            refreshDevices(emitEvents = emitEvents)
            delay(500L)
            if (!isStarted) return@launch
            refreshDevices(emitEvents = false)
        }
    }

    private fun refreshDevicesOnMain(emitEvents: Boolean, customNotice: String? = null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshDevices(emitEvents = emitEvents, customNotice = customNotice)
        } else {
            mainHandler.post {
                refreshDevices(emitEvents = emitEvents, customNotice = customNotice)
            }
        }
    }

    private fun closeBluetoothProfileProxy() {
        val adapter = bluetoothManager?.adapter
        val proxy = a2dpProxy
        if (adapter != null && proxy != null) {
            runCatching { adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
        }
        a2dpProxy = null
    }

    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeBluetoothAddress(device: BluetoothDevice): String? {
        if (!PermissionHelper.hasBluetoothConnectPermission(appContext)) return null
        return runCatching { device.address?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    private fun attachBluetoothProfileProxyIfPermitted() {
        if (a2dpProxy != null) return
        if (!PermissionHelper.hasBluetoothConnectPermission(appContext)) return
        val adapter: BluetoothAdapter = bluetoothManager?.adapter ?: return
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return
        runCatching {
            adapter.getProfileProxy(appContext, a2dpServiceListener, BluetoothProfile.A2DP)
        }
    }

    private fun registerMediaRouter2CallbackIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (mediaRouter2ControllerCallback != null) return
        registerMediaRouter2Api30()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun registerMediaRouter2Api30() {
        val router = MediaRouter2.getInstance(appContext)
        val callback = object : MediaRouter2.ControllerCallback() {
            override fun onControllerUpdated(controller: MediaRouter2.RoutingController) {
                refreshDevicesOnMain(emitEvents = false)
                scheduleSettledRefresh(emitEvents = false)
            }
        }
        mediaRouter2ControllerCallback = callback
        router.registerControllerCallback(ContextCompat.getMainExecutor(appContext), callback)
    }

    private fun unregisterMediaRouter2CallbackIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        unregisterMediaRouter2Api30()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun unregisterMediaRouter2Api30() {
        val cb = mediaRouter2ControllerCallback as? MediaRouter2.ControllerCallback ?: return
        runCatching {
            MediaRouter2.getInstance(appContext).unregisterControllerCallback(cb)
        }
        mediaRouter2ControllerCallback = null
    }

    @SuppressLint("MissingPermission")
    private fun readConnectedBluetoothDevices(): List<BluetoothDevice> {
        if (!PermissionHelper.hasBluetoothConnectPermission(appContext)) return emptyList()
        val adapter = bluetoothManager?.adapter ?: return emptyList()
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return emptyList()
        val proxy = a2dpProxy ?: return emptyList()
        return runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    private fun safeBluetoothDeviceName(device: BluetoothDevice): String {
        if (!PermissionHelper.hasBluetoothConnectPermission(appContext)) return "Bluetooth Audio"
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                device.alias?.takeIf { it.isNotBlank() } ?: device.name?.takeIf { it.isNotBlank() }
            } else {
                device.name?.takeIf { it.isNotBlank() }
            }
        }.getOrNull() ?: "Bluetooth Audio"
    }

    @SuppressLint("MissingPermission")
    private fun safeBluetoothClassInt(device: BluetoothDevice): Int? {
        if (!PermissionHelper.hasBluetoothConnectPermission(appContext)) return null
        return runCatching { device.bluetoothClass?.deviceClass }.getOrNull()
    }

    private fun readSystemActiveRouteSnapshot(btByAddress: Map<String, BluetoothDevice>): SystemActiveRouteSnapshot {
        // Android 13+ (API 33): authoritative active media output devices from AudioPolicyManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activeSinks = runCatching {
                audioManager.getAudioDevicesForAttributes(mediaAudioAttributes)
            }.getOrDefault(emptyList())
            if (activeSinks.isNotEmpty()) {
                val ids = activeSinks.map { it.id }.toSet()
                val addresses = activeSinks.mapNotNull { sink ->
                    runCatching { sink.address.takeIf { it.isNotBlank() } }.getOrNull()
                }.toSet()
                val firstSink = activeSinks.first()
                val firstAddr = runCatching { firstSink.address.takeIf { it.isNotBlank() } }.getOrNull()
                val matchedBt = firstAddr?.let { btByAddress[it] }
                val firstType = mapAndroidDeviceType(
                    audioDeviceInfoType = firstSink.type,
                    productName = matchedBt?.let { safeBluetoothDeviceName(it) }
                        ?: firstSink.productName?.toString()?.trim()?.takeIf { it.isNotBlank() },
                    btClassInt = matchedBt?.let { safeBluetoothClassInt(it) }
                )
                val routeKey = "api33_${ids.sorted().joinToString(",")}"
                return SystemActiveRouteSnapshot(
                    audioDeviceIds = ids,
                    addresses = addresses,
                    typeHint = firstType,
                    routeKey = routeKey
                )
            }
        }

        // Android 14+ (API 34) fallback via MediaRouter2 system controller
        val routerHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveSystemRouteTypeHintApi34()
        } else {
            null
        }
        if (routerHint != null) {
            return SystemActiveRouteSnapshot(
                typeHint = routerHint,
                routeKey = "mr2_${routerHint.name}_${activeBluetoothAddress.orEmpty()}"
            )
        }

        // Android 8-12 (API 26-32) legacy active route hint fallback
        @Suppress("DEPRECATION")
        val legacyHint = when {
            runCatching { audioManager.isBluetoothA2dpOn }.getOrDefault(false) -> {
                val btDev = activeBluetoothAddress?.let { btByAddress[it] }
                if (btDev != null) {
                    classifyBluetoothDeviceType(safeBluetoothClassInt(btDev), safeBluetoothDeviceName(btDev))
                } else {
                    AudioOutputType.BLUETOOTH_HEADPHONES
                }
            }
            runCatching { audioManager.isWiredHeadsetOn }.getOrDefault(false) -> AudioOutputType.WIRED_HEADPHONES
            else -> null
        }
        return SystemActiveRouteSnapshot(
            typeHint = legacyHint,
            routeKey = legacyHint?.let { "legacy_${it.name}_${activeBluetoothAddress.orEmpty()}" }
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveSystemRouteTypeHintApi34(): AudioOutputType? {
        val routeType = runCatching {
            MediaRouter2.getInstance(appContext).systemController.selectedRoutes.firstOrNull()?.type
        }.getOrNull() ?: return null
        return when (routeType) {
            MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> AudioOutputType.PHONE_SPEAKER
            MediaRoute2Info.TYPE_WIRED_HEADSET,
            MediaRoute2Info.TYPE_WIRED_HEADPHONES -> AudioOutputType.WIRED_HEADPHONES
            MediaRoute2Info.TYPE_USB_DEVICE,
            MediaRoute2Info.TYPE_USB_HEADSET,
            MediaRoute2Info.TYPE_USB_ACCESSORY -> AudioOutputType.USB_AUDIO
            MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
            MediaRoute2Info.TYPE_HEARING_AID,
            MediaRoute2Info.TYPE_BLE_HEADSET -> AudioOutputType.BLUETOOTH_HEADPHONES
            else -> null
        }
    }

    private fun refreshDevices(emitEvents: Boolean, customNotice: String? = null) {
        val hasBtPerm = PermissionHelper.hasBluetoothConnectPermission(appContext)
        val rawSinks = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btConnectedDevices = readConnectedBluetoothDevices()
        val btByAddress = btConnectedDevices.mapNotNull { dev ->
            safeBluetoothAddress(dev)?.let { addr -> addr to dev }
        }.toMap()

        // Drop stale activeBluetoothAddress if that device is no longer connected
        if (!activeBluetoothAddress.isNullOrBlank() && btConnectedDevices.isNotEmpty() &&
            btByAddress.keys.none { it.equals(activeBluetoothAddress, ignoreCase = true) }
        ) {
            activeBluetoothAddress = null
        }

        val mappedDevices = mutableListOf<AudioOutputDevice>()
        val seenKeys = mutableSetOf<String>()
        val matchedBtAddresses = mutableSetOf<String>()

        for (sink in rawSinks) {
            val sinkAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { sink.address.takeIf { it.isNotBlank() } }.getOrNull()
            } else {
                null
            }
            val isBluetoothSink = sink.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                sink.type == AudioDeviceInfo.TYPE_HEARING_AID ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (sink.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        sink.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    sink.type == AudioDeviceInfo.TYPE_BLE_BROADCAST)

            val matchedBtDevice = sinkAddress?.let { addr ->
                btByAddress.entries.firstOrNull { it.key.equals(addr, ignoreCase = true) }?.value
            } ?: if (isBluetoothSink && btConnectedDevices.size == 1) {
                btConnectedDevices.firstOrNull()
            } else {
                null
            }

            val btClassInt = matchedBtDevice?.let { safeBluetoothClassInt(it) }
            val rawProductName = sink.productName?.toString()?.trim()?.takeIf { it.isNotBlank() }
            val btFriendlyName = matchedBtDevice?.let { safeBluetoothDeviceName(it) }
            val resolvedName = btFriendlyName ?: rawProductName

            val outputType = mapAndroidDeviceType(
                audioDeviceInfoType = sink.type,
                productName = resolvedName,
                btClassInt = btClassInt
            ) ?: continue

            val matchedBtAddress = matchedBtDevice?.let { safeBluetoothAddress(it) }
            if (matchedBtAddress != null) {
                matchedBtAddresses.add(matchedBtAddress)
            }

            val displayName = when (outputType) {
                AudioOutputType.PHONE_SPEAKER -> "Phone Speaker"
                AudioOutputType.EARPIECE -> "Built-in Earpiece"
                AudioOutputType.WIRED_HEADPHONES -> {
                    if (!resolvedName.isNullOrBlank() && !resolvedName.equals(Build.MODEL, ignoreCase = true)) {
                        resolvedName
                    } else {
                        "Wired Headphones"
                    }
                }
                AudioOutputType.USB_AUDIO -> {
                    if (!resolvedName.isNullOrBlank() && !resolvedName.equals(Build.MODEL, ignoreCase = true)) {
                        resolvedName
                    } else {
                        "USB Audio Device"
                    }
                }
                AudioOutputType.BLUETOOTH_HEADPHONES,
                AudioOutputType.BLUETOOTH_SPEAKER -> resolvedName ?: outputType.label
            }

            // Avoid duplicate rows when Android exposes both headset + headphone or speaker variants
            val dedupeKey = when (outputType) {
                AudioOutputType.PHONE_SPEAKER -> "builtin_speaker"
                AudioOutputType.EARPIECE -> "builtin_earpiece"
                AudioOutputType.WIRED_HEADPHONES -> "wired_${sinkAddress ?: displayName}"
                AudioOutputType.USB_AUDIO -> "usb_${sinkAddress ?: displayName}"
                AudioOutputType.BLUETOOTH_HEADPHONES,
                AudioOutputType.BLUETOOTH_SPEAKER -> "bt_${matchedBtAddress ?: sinkAddress ?: displayName}"
            }
            if (!seenKeys.add(dedupeKey)) continue

            val effectiveAddress = matchedBtAddress ?: sinkAddress
            val battery = effectiveAddress?.let { addr ->
                batteryByAddress.entries.firstOrNull { it.key.equals(addr, ignoreCase = true) }?.value
            }
            val stableId = "sink_${sink.id}"

            mappedDevices.add(
                AudioOutputDevice(
                    id = stableId,
                    audioDeviceId = sink.id,
                    name = displayName,
                    type = outputType,
                    address = effectiveAddress,
                    batteryPercent = battery,
                    isActive = false,
                    isConnected = true,
                    isDirectSwitchSupported = true
                )
            )
        }

        // Include any additional connected A2DP Bluetooth devices not separately addressable by AudioTrack.setPreferredDevice
        for (btDevice in btConnectedDevices) {
            val btAddress = safeBluetoothAddress(btDevice) ?: continue
            if (matchedBtAddresses.any { it.equals(btAddress, ignoreCase = true) }) continue
            val btName = safeBluetoothDeviceName(btDevice)
            val btType = classifyBluetoothDeviceType(safeBluetoothClassInt(btDevice), btName)
            val dedupeKey = "bt_$btAddress"
            if (!seenKeys.add(dedupeKey)) continue
            mappedDevices.add(
                AudioOutputDevice(
                    id = "bt_$btAddress",
                    audioDeviceId = null,
                    name = btName,
                    type = btType,
                    address = btAddress,
                    batteryPercent = batteryByAddress.entries
                        .firstOrNull { it.key.equals(btAddress, ignoreCase = true) }?.value,
                    isActive = false,
                    isConnected = true,
                    isDirectSwitchSupported = false
                )
            )
        }

        val currentExternalMap = mappedDevices
            .filter { it.type.isExternal }
            .associateBy { externalEventKey(it) }
        val newlyConnected = if (hasCompletedInitialSnapshot) {
            currentExternalMap.entries.firstOrNull { (k, _) -> k !in knownExternalDevices }?.value
        } else {
            null
        }
        val newlyDisconnected = if (hasCompletedInitialSnapshot) {
            knownExternalDevices.entries.firstOrNull { (k, _) -> k !in currentExternalMap }?.value
        } else {
            null
        }

        val systemSnapshot = readSystemActiveRouteSnapshot(btByAddress)
        val previousActiveId = _routingState.value.activeDevice?.id

        // Release stale manual override when:
        // (1) the manually selected device disconnected,
        // (2) a new external audio device just connected, or
        // (3) the user switched output from Android's system media output switcher.
        val preferredStillConnected = userPreferredDeviceId?.let { prefId ->
            mappedDevices.any { it.id == prefId && it.isConnected }
        } ?: false
        var fallbackNotice: String? = null
        val externalRouteSwitched = shouldReleaseManualOverrideOnExternalRouteChange(
            userPreferredDeviceId = userPreferredDeviceId,
            previousSystemRouteKey = lastObservedSystemRouteKey,
            newSystemRouteKey = systemSnapshot.routeKey,
            msSinceUserSelection = System.currentTimeMillis() - lastUserSelectionTimeMs
        )
        when {
            userPreferredDeviceId != null && !preferredStillConnected -> {
                releaseManualOverride()
                fallbackNotice = "Selected output disconnected — restored automatic audio routing"
            }
            userPreferredDeviceId != null && newlyConnected != null -> {
                releaseManualOverride()
                fallbackNotice = "Switched to automatic routing for ${newlyConnected.name}"
            }
            externalRouteSwitched -> {
                releaseManualOverride()
            }
        }
        lastObservedSystemRouteKey = systemSnapshot.routeKey

        val activeId = resolvePreferredSystemRouteActiveId(
            devices = mappedDevices,
            userPreferredDeviceId = userPreferredDeviceId,
            systemRouteTypeHint = systemSnapshot.typeHint,
            systemActiveAudioDeviceIds = systemSnapshot.audioDeviceIds,
            systemActiveAddresses = systemSnapshot.addresses,
            activeBluetoothAddress = activeBluetoothAddress
        )

        val sortedDevices = mappedDevices
            .map { dev -> dev.copy(isActive = dev.id == activeId) }
            .sortedWith(
                compareByDescending<AudioOutputDevice> { it.isActive }
                    .thenByDescending { it.type.isExternal }
                    .thenBy { it.type.ordinal }
                    .thenBy { it.name.lowercase() }
            )

        if (emitEvents) {
            when {
                newlyConnected != null -> {
                    emitBannerIfNeeded(
                        key = externalEventKey(newlyConnected),
                        device = newlyConnected,
                        connected = true
                    )
                }
                newlyDisconnected != null -> {
                    emitBannerIfNeeded(
                        key = externalEventKey(newlyDisconnected),
                        device = newlyDisconnected,
                        connected = false
                    )
                }
            }
        }
        knownExternalDevices = sortedDevices
            .filter { it.type.isExternal }
            .associateBy { externalEventKey(it) }

        val activeChangedAutomatically = customNotice == null && fallbackNotice == null &&
            previousActiveId != null && previousActiveId != activeId
        val nextNotice = when {
            customNotice != null -> customNotice
            fallbackNotice != null -> fallbackNotice
            activeChangedAutomatically -> null
            else -> _routingState.value.statusNotice
        }

        _routingState.value = _routingState.value.copy(
            devices = sortedDevices,
            activeDevice = sortedDevices.firstOrNull { it.isActive },
            isAutoRouteSelected = userPreferredDeviceId == null,
            hasBluetoothConnectPermission = hasBtPerm,
            statusNotice = nextNotice
        )
    }

    private fun externalEventKey(device: AudioOutputDevice): String {
        return "${device.type.name}_${device.address ?: device.name.lowercase()}"
    }

    private fun emitBannerIfNeeded(
        key: String,
        device: AudioOutputDevice,
        connected: Boolean
    ) {
        val now = System.currentTimeMillis()
        if (!shouldEmitDeviceBanner(
                eventKey = key,
                isConnected = connected,
                lastKey = lastBannerKey,
                lastIsConnected = lastBannerConnected,
                lastTimestampMs = lastBannerTimeMs,
                nowMs = now
            )
        ) {
            return
        }
        lastBannerKey = key
        lastBannerConnected = connected
        lastBannerTimeMs = now
        bannerSequence++

        val banner = AudioDeviceEventBanner(
            eventId = bannerSequence,
            deviceName = device.name,
            deviceType = device.type,
            isConnectedEvent = connected,
            batteryPercent = if (connected) device.batteryPercent else null
        )
        _routingState.value = _routingState.value.copy(activeBanner = banner)
        if (connected) {
            _externalDeviceConnectedEvents.tryEmit(device)
        }

        bannerDismissJob?.cancel()
        bannerDismissJob = scope.launch {
            delay(3_400L)
            if (_routingState.value.activeBanner?.eventId == banner.eventId) {
                _routingState.value = _routingState.value.copy(activeBanner = null)
            }
        }
    }

    companion object {
        private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val ACTION_A2DP_ACTIVE_DEVICE_CHANGED = "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED"
    }
}

