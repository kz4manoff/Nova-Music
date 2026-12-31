package com.novamusic.player.audio

import android.bluetooth.BluetoothClass
import com.novamusic.player.data.model.AudioOutputDevice
import com.novamusic.player.data.model.AudioOutputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOutputManagerTest {

    @Test
    fun `classifyBluetoothDeviceType separates speakers from headphones cleanly`() {
        assertEquals(
            AudioOutputType.BLUETOOTH_SPEAKER,
            classifyBluetoothDeviceType(BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, "My Audio")
        )
        assertEquals(
            AudioOutputType.BLUETOOTH_HEADPHONES,
            classifyBluetoothDeviceType(BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET, "AirPods Pro")
        )
        assertEquals(
            AudioOutputType.BLUETOOTH_SPEAKER,
            classifyBluetoothDeviceType(null, "JBL Flip 6")
        )
        assertEquals(
            AudioOutputType.BLUETOOTH_HEADPHONES,
            classifyBluetoothDeviceType(null, "Sony WH-1000XM5")
        )
    }

    @Test
    fun `resolvePreferredSystemRouteActiveId honors manual user override while connected`() {
        val speaker = AudioOutputDevice(
            id = "sink_1",
            audioDeviceId = 1,
            name = "Phone Speaker",
            type = AudioOutputType.PHONE_SPEAKER
        )
        val airpods = AudioOutputDevice(
            id = "sink_9",
            audioDeviceId = 9,
            name = "AirPods Pro",
            type = AudioOutputType.BLUETOOTH_HEADPHONES
        )

        // Manual switch to Phone Speaker stays active even while Bluetooth is connected
        assertEquals(
            "sink_1",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, airpods),
                userPreferredDeviceId = "sink_1",
                systemRouteTypeHint = AudioOutputType.BLUETOOTH_HEADPHONES
            )
        )

        // When user reverts to auto (null), Bluetooth headphones take priority or match system hint
        assertEquals(
            "sink_9",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, airpods),
                userPreferredDeviceId = null,
                systemRouteTypeHint = null
            )
        )

        // If selected Bluetooth device disconnects, falls back to Phone Speaker
        assertEquals(
            "sink_1",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker),
                userPreferredDeviceId = "sink_9",
                systemRouteTypeHint = null
            )
        )
    }

    @Test
    fun `shouldEmitDeviceBanner deduplicates rapid repeated events for same device`() {
        assertTrue(
            shouldEmitDeviceBanner(
                eventKey = "BLUETOOTH_HEADPHONES_aa:bb",
                isConnected = true,
                lastKey = null,
                lastIsConnected = null,
                lastTimestampMs = 0L,
                nowMs = 10_000L
            )
        )
        assertFalse(
            shouldEmitDeviceBanner(
                eventKey = "BLUETOOTH_HEADPHONES_aa:bb",
                isConnected = true,
                lastKey = "BLUETOOTH_HEADPHONES_aa:bb",
                lastIsConnected = true,
                lastTimestampMs = 10_000L,
                nowMs = 10_500L
            )
        )
        assertTrue(
            shouldEmitDeviceBanner(
                eventKey = "BLUETOOTH_HEADPHONES_aa:bb",
                isConnected = false,
                lastKey = "BLUETOOTH_HEADPHONES_aa:bb",
                lastIsConnected = true,
                lastTimestampMs = 10_000L,
                nowMs = 10_500L
            )
        )
    }

    @Test
    fun `resolvePreferredSystemRouteActiveId honors authoritative system route ids and addresses`() {
        val speaker = AudioOutputDevice(
            id = "sink_1",
            audioDeviceId = 1,
            name = "Phone Speaker",
            type = AudioOutputType.PHONE_SPEAKER
        )
        val wired = AudioOutputDevice(
            id = "sink_4",
            audioDeviceId = 4,
            name = "Wired Headphones",
            type = AudioOutputType.WIRED_HEADPHONES
        )
        val btOne = AudioOutputDevice(
            id = "sink_9",
            audioDeviceId = 9,
            name = "AirPods Pro",
            type = AudioOutputType.BLUETOOTH_HEADPHONES,
            address = "AA:BB:CC:11:22:33"
        )
        val btTwo = AudioOutputDevice(
            id = "bt_DD:EE:FF:44:55:66",
            audioDeviceId = null,
            name = "Sony WH-1000XM5",
            type = AudioOutputType.BLUETOOTH_HEADPHONES,
            address = "DD:EE:FF:44:55:66",
            isDirectSwitchSupported = false
        )

        // Authoritative Android route pointing at Phone Speaker wins over connected wired/BT
        assertEquals(
            "sink_1",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, wired, btOne),
                userPreferredDeviceId = null,
                systemRouteTypeHint = AudioOutputType.WIRED_HEADPHONES,
                systemActiveAudioDeviceIds = setOf(1)
            )
        )

        // Switching between two connected Bluetooth devices via activeBluetoothAddress
        assertEquals(
            "bt_DD:EE:FF:44:55:66",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, btOne, btTwo),
                userPreferredDeviceId = null,
                systemRouteTypeHint = AudioOutputType.BLUETOOTH_HEADPHONES,
                activeBluetoothAddress = "dd:ee:ff:44:55:66"
            )
        )

        // System active address matches case-insensitively
        assertEquals(
            "bt_DD:EE:FF:44:55:66",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, btOne, btTwo),
                userPreferredDeviceId = null,
                systemRouteTypeHint = null,
                systemActiveAddresses = setOf("DD:EE:FF:44:55:66")
            )
        )

        // Disconnected device is never chosen as active even if referenced by preference or sink ID
        val disconnectedBt = btOne.copy(isConnected = false)
        assertEquals(
            "sink_1",
            resolvePreferredSystemRouteActiveId(
                devices = listOf(speaker, disconnectedBt),
                userPreferredDeviceId = "sink_9",
                systemRouteTypeHint = AudioOutputType.BLUETOOTH_HEADPHONES,
                systemActiveAudioDeviceIds = setOf(9)
            )
        )
    }

    @Test
    fun `shouldReleaseManualOverrideOnExternalRouteChange respects grace period`() {
        // Immediate callback echo right after user tap is ignored
        assertFalse(
            shouldReleaseManualOverrideOnExternalRouteChange(
                userPreferredDeviceId = "sink_1",
                previousSystemRouteKey = "api33_9",
                newSystemRouteKey = "api33_1",
                msSinceUserSelection = 200L
            )
        )
        // Later external switch from system media output switcher clears override
        assertTrue(
            shouldReleaseManualOverrideOnExternalRouteChange(
                userPreferredDeviceId = "sink_1",
                previousSystemRouteKey = "api33_1",
                newSystemRouteKey = "api33_9",
                msSinceUserSelection = 2_000L
            )
        )
        // Unchanged route key does not clear override
        assertFalse(
            shouldReleaseManualOverrideOnExternalRouteChange(
                userPreferredDeviceId = "sink_1",
                previousSystemRouteKey = "api33_1",
                newSystemRouteKey = "api33_1",
                msSinceUserSelection = 5_000L
            )
        )
    }
}
