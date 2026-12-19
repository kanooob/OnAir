package com.example.radio

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.example.model.InputDeviceItem
import com.example.model.OutputDeviceItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Discovers and monitors BOTH input microphones and output devices
 * (Bluetooth, wired, USB, built-in mic & speaker).
 */
class AudioRoutingManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _inputDevices = MutableStateFlow<List<InputDeviceItem>>(emptyList())
    val inputDevices: StateFlow<List<InputDeviceItem>> = _inputDevices.asStateFlow()

    private val _selectedInputId = MutableStateFlow<Int?>(null)
    val selectedInputId: StateFlow<Int?> = _selectedInputId.asStateFlow()

    private val _devices = MutableStateFlow<List<OutputDeviceItem>>(emptyList())
    val devices: StateFlow<List<OutputDeviceItem>> = _devices.asStateFlow()

    private val _selectedDeviceId = MutableStateFlow<Int?>(null)
    val selectedDeviceId: StateFlow<Int?> = _selectedDeviceId.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }
    }

    fun start() {
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        refreshDevices()
    }

    fun stop() {
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }

    fun refreshDevices() {
        refreshInputs()
        refreshOutputs()
    }

    private fun refreshInputs() {
        val rawInputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val filtered = rawInputs.filter { info ->
            when (info.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_LINE_DIGITAL -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    info.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }

        val currentSelected = _selectedInputId.value
        val mapped = filtered.distinctBy { "${it.type}_${it.productName}" }.map { info ->
            val isBt = info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            val isWired = info.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                info.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                info.type == AudioDeviceInfo.TYPE_LINE_DIGITAL
            val isUsb = info.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                info.type == AudioDeviceInfo.TYPE_USB_HEADSET
            val isBuiltIn = info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC

            val category = when {
                isBt -> "Bluetooth"
                isUsb -> "USB"
                isWired -> "Filaire"
                isBuiltIn -> "Téléphone"
                else -> "Micro"
            }

            val rawName = info.productName?.toString()?.trim().orEmpty()
            val friendlyName = if (rawName.isNotBlank() && !rawName.equals(Build.MODEL, ignoreCase = true)) {
                rawName
            } else {
                when (info.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Micro du téléphone"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Micro Bluetooth"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Micro casque filaire"
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "Micro / Interface USB"
                    AudioDeviceInfo.TYPE_LINE_ANALOG -> "Entrée ligne"
                    else -> "Entrée micro (${info.id})"
                }
            }

            InputDeviceItem(
                id = info.id,
                name = friendlyName,
                categoryLabel = category,
                deviceType = info.type,
                isBuiltIn = isBuiltIn,
                isBluetooth = isBt,
                isWired = isWired,
                isUsb = isUsb,
                isActive = info.id == currentSelected
            )
        }.sortedWith(
            compareByDescending<InputDeviceItem> { it.isUsb }
                .thenByDescending { it.isWired }
                .thenByDescending { it.isBluetooth }
                .thenByDescending { it.isBuiltIn }
        )

        val fallbackSelected = when {
            currentSelected != null && mapped.any { it.id == currentSelected } -> currentSelected
            mapped.isNotEmpty() -> mapped.first().id
            else -> null
        }

        _selectedInputId.value = fallbackSelected
        _inputDevices.value = mapped.map { it.copy(isActive = it.id == fallbackSelected) }
    }

    private fun refreshOutputs() {
        val rawDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val filtered = rawDevices.filter { info ->
            when (info.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_LINE_DIGITAL,
                AudioDeviceInfo.TYPE_AUX_LINE -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    info.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }

        val currentSelected = _selectedDeviceId.value
        val mapped = filtered.distinctBy { "${it.type}_${it.productName}" }.map { info ->
            val isBt = info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            val isWired = info.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                info.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                info.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                info.type == AudioDeviceInfo.TYPE_LINE_DIGITAL ||
                info.type == AudioDeviceInfo.TYPE_AUX_LINE
            val isUsb = info.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                info.type == AudioDeviceInfo.TYPE_USB_HEADSET
            val isSpeaker = info.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER

            val category = when {
                isBt -> "Bluetooth"
                isUsb -> "USB"
                isWired -> "Filaire"
                isSpeaker -> "Haut-parleur"
                else -> "Sortie"
            }

            val rawName = info.productName?.toString()?.trim().orEmpty()
            val friendlyName = if (rawName.isNotBlank() && !rawName.equals(Build.MODEL, ignoreCase = true)) {
                rawName
            } else {
                when (info.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Casque / Enceinte Bluetooth"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth vocal"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Casque filaire"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Prise jack / filaire"
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "Interface audio USB"
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Haut-parleur du téléphone"
                    AudioDeviceInfo.TYPE_LINE_ANALOG -> "Sortie ligne analogique"
                    else -> "Sortie audio (${info.id})"
                }
            }

            OutputDeviceItem(
                id = info.id,
                name = friendlyName,
                categoryLabel = category,
                deviceType = info.type,
                isBluetooth = isBt,
                isWired = isWired,
                isUsb = isUsb,
                isSpeaker = isSpeaker,
                isActive = info.id == currentSelected
            )
        }.sortedWith(
            compareByDescending<OutputDeviceItem> { it.isBluetooth }
                .thenByDescending { it.isUsb }
                .thenByDescending { it.isWired }
                .thenByDescending { it.isSpeaker }
        )

        val fallbackSelected = when {
            currentSelected != null && mapped.any { it.id == currentSelected } -> currentSelected
            mapped.isNotEmpty() -> mapped.first().id
            else -> null
        }

        _selectedDeviceId.value = fallbackSelected
        _devices.value = mapped.map { it.copy(isActive = it.id == fallbackSelected) }
    }

    fun selectInputDevice(deviceId: Int): AudioDeviceInfo? {
        _selectedInputId.value = deviceId
        _inputDevices.value = _inputDevices.value.map { it.copy(isActive = it.id == deviceId) }
        return getInputDeviceInfo(deviceId)
    }

    fun selectDevice(deviceId: Int): AudioDeviceInfo? {
        _selectedDeviceId.value = deviceId
        val targetInfo = getAudioDeviceInfo(deviceId)
        _devices.value = _devices.value.map { it.copy(isActive = it.id == deviceId) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && targetInfo != null) {
            runCatching {
                if (targetInfo.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    targetInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    targetInfo.type == AudioDeviceInfo.TYPE_USB_HEADSET
                ) {
                    audioManager.setCommunicationDevice(targetInfo)
                } else {
                    audioManager.clearCommunicationDevice()
                }
            }
        }
        return targetInfo
    }

    fun getInputDeviceInfo(deviceId: Int?): AudioDeviceInfo? {
        if (deviceId == null) return null
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.id == deviceId }
    }

    fun getAudioDeviceInfo(deviceId: Int?): AudioDeviceInfo? {
        if (deviceId == null) return null
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.id == deviceId }
    }

    fun openBluetoothSettings() {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openSoundSettings() {
        val intent = Intent(Settings.ACTION_SOUND_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
