package com.nitin.jarvis

import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

// Seamless Bluetooth Headset <-> Wired Earphone <-> Built-in Phone Mic Router.
// Ensures:
// 1) When Bluetooth earphones are connected & enabled -> mic & speech cleanly route through BT SCO/BLE.
// 2) When Bluetooth earphones turn OFF or disconnect -> IMMEDIATELY releases SCO / communication device,
//    resets MODE_NORMAL, and fires onRouteChanged so SpeechRecognizer seamlessly restarts on the phone's mic!
class BluetoothMicRouter(
    private val context: Context,
    private val onRouteChanged: (label: String, isBluetooth: Boolean) -> Unit
) {
    companion object {
        @Volatile var currentRouteLabel: String = "Phone Mic"
        @Volatile var isBluetoothActive: Boolean = false

        fun isEnabled(c: Context): Boolean =
            c.getSharedPreferences("j", Context.MODE_PRIVATE).getBoolean("bt_mic_enabled", true)

        fun detectAvailableBtName(c: Context): String? {
            return try {
                val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (Build.VERSION.SDK_INT >= 31) {
                    val dev = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    dev?.productName?.toString()?.takeIf { it.isNotBlank() } ?: dev?.let { "Bluetooth Headset" }
                } else {
                    val dev = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    }
                    dev?.productName?.toString()?.takeIf { it.isNotBlank() } ?: dev?.let { "Bluetooth Headset" }
                }
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            }
        }
    }

    private val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val h = Handler(Looper.getMainLooper())
    private var started = false
    private var scoStarted = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (addedDevices?.any { isHeadsetType(it.type) } == true) {
                h.postDelayed({ syncRoute(notify = true) }, 180L)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (removedDevices?.any { isHeadsetType(it.type) } == true) {
                h.postDelayed({ syncRoute(notify = true) }, 60L)
            }
        }
    }

    private val btRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = i.getIntExtra(BluetoothHeadset.EXTRA_STATE, BluetoothHeadset.STATE_DISCONNECTED)
                    if (state == BluetoothHeadset.STATE_DISCONNECTED || state == BluetoothHeadset.STATE_DISCONNECTING) {
                        releaseBtAudio()
                        updateLabel("Phone Mic", false, notify = true)
                    } else if (state == BluetoothHeadset.STATE_CONNECTED) {
                        h.postDelayed({ syncRoute(notify = true) }, 220L)
                    }
                }
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    @Suppress("DEPRECATION")
                    val st = i.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
                    if (st == AudioManager.SCO_AUDIO_STATE_DISCONNECTED && isBluetoothActive) {
                        releaseBtAudio()
                        updateLabel("Phone Mic", false, notify = true)
                    }
                }
                Intent.ACTION_HEADSET_PLUG -> {
                    h.postDelayed({ syncRoute(notify = true) }, 100L)
                }
            }
        }
    }

    private fun isHeadsetType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET
        ) return true
        return Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    private fun updateLabel(label: String, bt: Boolean, notify: Boolean) {
        val changed = label != currentRouteLabel || bt != isBluetoothActive
        currentRouteLabel = label
        isBluetoothActive = bt
        if (notify && changed) h.post { onRouteChanged(label, bt) }
    }

    fun start() {
        if (started) return
        started = true
        try {
            am.registerAudioDeviceCallback(deviceCallback, h)
        } catch (_: Exception) {}
        val f = IntentFilter().apply {
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            addAction(Intent.ACTION_HEADSET_PLUG)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(btRx, f, Context.RECEIVER_EXPORTED)
            else context.registerReceiver(btRx, f)
        } catch (_: Exception) {}
        syncRoute(notify = false)
    }

    // Called right before SpeechRecognizer starts listening; auto-uses BT if connected, else cleanly uses Phone Mic!
    fun syncRoute(notify: Boolean = false) {
        if (!isEnabled(context)) {
            releaseBtAudio()
            updateLabel("Phone Mic (BT off)", false, notify)
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val btDev = am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (btDev != null) {
                    val nm = btDev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Headset"
                    // Fast path: skip HAL re-negotiation when this exact BT headset is already routed!
                    if (isBluetoothActive && am.communicationDevice?.id == btDev.id) {
                        updateLabel("BT: $nm", true, notify)
                        return
                    }
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    val ok = am.setCommunicationDevice(btDev)
                    if (ok) {
                        updateLabel("BT: $nm", true, notify)
                        return
                    }
                }
                val wired = am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                releaseBtAudio()
                if (wired != null) updateLabel("Wired Headset", false, notify)
                else updateLabel("Phone Mic", false, notify)
            } else {
                val btName = detectAvailableBtName(context)
                if (btName != null) {
                    @Suppress("DEPRECATION")
                    if (!scoStarted) {
                        am.mode = AudioManager.MODE_IN_COMMUNICATION
                        am.startBluetoothSco()
                        am.isBluetoothScoOn = true
                        scoStarted = true
                    }
                    updateLabel("BT: $btName", true, notify)
                } else {
                    releaseBtAudio()
                    val wired = am.getDevices(AudioManager.GET_DEVICES_INPUTS).any {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    updateLabel(if (wired) "Wired Headset" else "Phone Mic", false, notify)
                }
            }
        } catch (_: SecurityException) {
            releaseBtAudio()
            updateLabel("Phone Mic (allow BT perm)", false, notify)
        } catch (_: Exception) {
            releaseBtAudio()
            updateLabel("Phone Mic", false, notify)
        }
    }

    fun releaseBtAudio() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                am.clearCommunicationDevice()
            }
            @Suppress("DEPRECATION")
            if (scoStarted || am.isBluetoothScoOn) {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                scoStarted = false
            }
            if (am.mode == AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_NORMAL
            }
        } catch (_: Exception) {}
    }

    fun stop() {
        if (!started) return
        started = false
        try { am.unregisterAudioDeviceCallback(deviceCallback) } catch (_: Exception) {}
        try { context.unregisterReceiver(btRx) } catch (_: Exception) {}
        releaseBtAudio()
        currentRouteLabel = "Phone Mic"
        isBluetoothActive = false
    }
}
