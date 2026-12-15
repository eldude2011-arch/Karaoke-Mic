package ro.karaoke.mic

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** Starea comună dintre ecran, serviciu și motorul audio. */
object Karaoke {
    @Volatile var gain = 1.5f            // volumul vocii (0..4)
    @Volatile var echoMix = 0.25f        // cât ecou (0..0.8)
    @Volatile var echoDelayMs = 160      // după cât timp vine ecoul
    @Volatile var inputId = 0            // 0 = automat, altfel id-ul microfonului ales
    @Volatile var direction = 0          // 0 automat, 1 față, 2 spate

    @Volatile var running = false
    @Volatile var status = "Oprit"
    @Volatile var outputName = "-"
    @Volatile var latencyMs = 0
    @Volatile var level = 0f             // nivelul vocii, pentru indicator

    @Volatile var listener: (() -> Unit)? = null
    fun changed() { listener?.invoke() }

    fun loadPrefs(ctx: Context) {
        val p = ctx.getSharedPreferences("setari", Context.MODE_PRIVATE)
        gain = p.getFloat("gain", gain)
        echoMix = p.getFloat("echo", echoMix)
        echoDelayMs = p.getInt("delay", echoDelayMs)
        inputId = p.getInt("input", 0)
        direction = p.getInt("dir", 0)
    }

    fun savePrefs(ctx: Context) {
        ctx.getSharedPreferences("setari", Context.MODE_PRIVATE).edit()
            .putFloat("gain", gain).putFloat("echo", echoMix).putInt("delay", echoDelayMs)
            .putInt("input", inputId).putInt("dir", direction).apply()
    }

    /** Microfoanele pe care le vede Android (telefon, căști, USB). */
    fun inputs(ctx: Context): List<AudioDeviceInfo> {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter {
            it.type in setOf(
                AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            )
        }
    }

    fun inputLabel(d: AudioDeviceInfo): String {
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Microfonul telefonului"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Căști cu fir"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "Microfon USB"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Căști Bluetooth (calitate de apel)"
            else -> "Intrare"
        }
        val addr = d.address?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return kind + addr
    }

    /** Câte microfoane fizice declară telefonul și unde sunt. */
    fun physicalMics(ctx: Context): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return try {
            val mics = am.microphones.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            if (mics.isEmpty()) "Telefonul nu spune câte microfoane are."
            else "Telefonul are ${mics.size} microfoane: " + mics.joinToString(", ") {
                when (it.location) {
                    android.media.MicrophoneInfo.LOCATION_MAINBODY -> "pe carcasă"
                    android.media.MicrophoneInfo.LOCATION_MAINBODY_MOVABLE -> "pe partea mobilă"
                    android.media.MicrophoneInfo.LOCATION_PERIPHERAL -> "extern"
                    else -> "necunoscut"
                } + (it.description.takeIf { d -> d.isNotBlank() }?.let { d -> " ($d)" } ?: "")
            }
        } catch (e: Exception) { "Telefonul nu spune câte microfoane are." }
    }
}
