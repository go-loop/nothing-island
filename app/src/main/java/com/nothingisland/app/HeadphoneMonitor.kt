package com.nothingisland.app

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Notices Bluetooth headphones (for example a Sony WH-CH720N) and, when the headset reports
 * it, their battery. It uses supported public APIs only, and does exactly what they allow:
 *
 *  - Connection and name: [AudioManager.registerAudioDeviceCallback]. Needs no permission. A
 *    Bluetooth A2DP (or LE Audio) output appearing or disappearing is the connection event.
 *  - Battery: the broadcast [BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT], which
 *    carries the headset's `+IPHONEACCEV` battery report if the headset sends one. Needs the
 *    BLUETOOTH_CONNECT permission (Android 12+). There is no public "read battery" call on
 *    Android, so if the headset never sends a report, no figure is shown. Nothing is guessed.
 *  - Companion app: if the maker's own app is installed (Sony's Sound Connect), a button opens it.
 *    Noise cancelling, ambient sound and EQ are controlled over a private Sony protocol that
 *    Android does not expose, so the island does not pretend to offer them.
 *
 * Everything is main-thread and in memory only.
 */
internal class HeadphoneMonitor(
    private val context: Context,
    /** [justConnected] is true only for the moment headphones appear, so the island can greet them. */
    private val onChange: (info: HeadphoneInfo?, justConnected: Boolean) -> Unit
) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var receiverRegistered = false

    private var deviceName: String? = null
    private var deviceAddress: String? = null
    private var battery = -1

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    private val vendorReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action != BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT) return
            val command = intent.getStringExtra(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_CMD)
            @Suppress("DEPRECATION")
            val raw = intent.extras?.get(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_ARGS)
            val args = (raw as? Array<*>)?.toList()
            val level = HeadphoneParsing.batteryFromIphoneAccev(command, args) ?: return
            @Suppress("DEPRECATION")
            val from = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            // Ignore a report from some other paired device that is not the one playing audio.
            val address = deviceAddress
            if (from != null && address != null && !from.address.equals(address, ignoreCase = true)) return
            if (deviceName == null) return
            if (level != battery) {
                battery = level
                publish(justConnected = false)
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        audio.registerAudioDeviceCallback(deviceCallback, handler)
        registerVendorReceiver()
        refresh()
    }

    /** Call after the user grants BLUETOOTH_CONNECT, so battery reports start arriving. */
    fun onPermissionChanged() {
        if (!started) return
        registerVendorReceiver()
    }

    fun stop() {
        if (!started) return
        started = false
        audio.unregisterAudioDeviceCallback(deviceCallback)
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(vendorReceiver)
            } catch (ignored: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
        deviceName = null
        deviceAddress = null
        battery = -1
    }

    private fun registerVendorReceiver() {
        if (receiverRegistered || !hasBluetoothPermission(context)) return
        val filter = IntentFilter(BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT).apply {
            // Android delivers a vendor event only to receivers that name the company it is for.
            addCategory(BluetoothHeadset.VENDOR_SPECIFIC_HEADSET_EVENT_COMPANY_ID_CATEGORY + "." + HeadphoneParsing.APPLE_COMPANY_ID)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                // The sender is the system's Bluetooth process, so the receiver must be exported.
                context.registerReceiver(vendorReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(vendorReceiver, filter)
            }
            receiverRegistered = true
        } catch (ignored: RuntimeException) {
            receiverRegistered = false
        }
    }

    private fun refresh() {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val headset = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val newName = headset?.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val newAddress = if (headset != null && Build.VERSION.SDK_INT >= 28) headset.address.takeIf { it.isNotBlank() } else null
        val wasConnected = deviceName != null
        val isConnected = headset != null
        if (!isConnected) {
            if (wasConnected) {
                deviceName = null
                deviceAddress = null
                battery = -1
                publish(justConnected = false)
            }
            return
        }
        val label = newName ?: "Headphones"
        if (!wasConnected || label != deviceName || newAddress != deviceAddress) {
            // A different device means any earlier battery reading is not about this one.
            if (!wasConnected || newAddress != deviceAddress) battery = -1
            deviceName = label
            deviceAddress = newAddress
            publish(justConnected = !wasConnected)
        }
    }

    private fun publish(justConnected: Boolean) {
        val name = deviceName
        if (name == null) {
            onChange(null, false)
            return
        }
        val app = companionIntent(name)
        onChange(HeadphoneInfo(name, battery, app, if (app != null) "SOUND CONNECT" else ""), justConnected)
    }

    /** The maker's own app, only if it is installed. Never a guess at a package that is not there. */
    private fun companionIntent(name: String): PendingIntent? {
        if (!HeadphoneParsing.looksLikeSony(name)) return null
        val launch = context.packageManager.getLaunchIntentForPackage(SONY_COMPANION_PACKAGE) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        /** Sony's companion app for its headphones ("Sony | Sound Connect", formerly Headphones Connect). */
        const val SONY_COMPANION_PACKAGE = "com.sony.songpal.mdr"

        fun hasBluetoothPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < 31 ||
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }
}
