package ro.karaoke.mic

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import java.util.concurrent.CopyOnWriteArraySet

/** Starea comună dintre ecran, serviciu și motorul audio. Setările se salvează între porniri. */
object Karaoke {
    // ---- voce
    @Volatile var gain = 1.5f            // volumul vocii (0..4)
    @Volatile var muted = false

    // ---- efect: 0 oprit, 1 ecou, 2 reverb
    @Volatile var effect = 1
    @Volatile var echoMix = 0.25f        // cât ecou (0..0.8)
    @Volatile var echoDelayMs = 160      // după cât timp vine ecoul
    @Volatile var reverbMix = 0.3f       // cât reverb (0..1)
    @Volatile var reverbSize = 0.6f      // mărimea sălii (0..1)

    // ---- curățarea vocii
    @Volatile var hpfOn = true
    @Volatile var hpfHz = 100            // 60..250
    @Volatile var gateOn = true
    @Volatile var gateDb = -45           // -70..-20 dBFS
    @Volatile var eqOn = false
    @Volatile var eqLow = 0              // -12..+12 dB
    @Volatile var eqMid = 0
    @Volatile var eqHigh = 2
    @Volatile var feedbackOn = true
    @Volatile var feedbackSens = 5       // 1..10
    @Volatile var limiterOn = true
    @Volatile var limiterDb = -3         // -18..0 dBFS

    // ---- dispozitive și motor
    @Volatile var inputId = 0            // 0 = automat, altfel id-ul microfonului ales
    @Volatile var outputId = 0           // 0 = automat, altfel id-ul ieșirii alese
    @Volatile var direction = 0          // 0 automat, 1 față, 2 spate
    @Volatile var fastEngine = false     // AAudio (latență mică)
    @Volatile var bufferBursts = 2       // 1..8 blocuri în bufferul de ieșire
    @Volatile var mediaSession = true    // anunță „se redă” (pentru mașină)
    @Volatile var showDiag = true

    // ---- înregistrare
    @Volatile var recordWanted = false
    @Volatile var recordingName: String? = null

    // ---- starea motorului (doar pentru afișare)
    @Volatile var running = false
    @Volatile var status = "Oprit"
    @Volatile var outputName = "-"
    @Volatile var latencyMs = 0
    @Volatile var level = 0f             // nivelul vocii, pentru indicator
    @Volatile var diag = ""
    @Volatile var resetFeedback = false  // cerere de ștergere a filtrelor anti-microfonie

    /** Ecranul ascultă aici (des, inclusiv nivelul). */
    @Volatile var listener: (() -> Unit)? = null
    fun changed() { listener?.invoke() }

    /** Notificarea ascultă aici (doar la mut / înregistrare / pornire). */
    val controlListeners = CopyOnWriteArraySet<() -> Unit>()
    fun controlsChanged() { controlListeners.forEach { it() }; changed() }

    fun loadPrefs(ctx: Context) {
        val p = ctx.getSharedPreferences("setari", Context.MODE_PRIVATE)
        gain = p.getFloat("gain", gain)
        effect = p.getInt("effect", effect)
        echoMix = p.getFloat("echo", echoMix)
        echoDelayMs = p.getInt("delay", echoDelayMs)
        reverbMix = p.getFloat("revMix", reverbMix)
        reverbSize = p.getFloat("revSize", reverbSize)
        hpfOn = p.getBoolean("hpfOn", hpfOn)
        hpfHz = p.getInt("hpfHz", hpfHz)
        gateOn = p.getBoolean("gateOn", gateOn)
        gateDb = p.getInt("gateDb", gateDb)
        eqOn = p.getBoolean("eqOn", eqOn)
        eqLow = p.getInt("eqLow", eqLow)
        eqMid = p.getInt("eqMid", eqMid)
        eqHigh = p.getInt("eqHigh", eqHigh)
        feedbackOn = p.getBoolean("fbOn", feedbackOn)
        feedbackSens = p.getInt("fbSens", feedbackSens)
        limiterOn = p.getBoolean("limOn", limiterOn)
        limiterDb = p.getInt("limDb", limiterDb)
        inputId = p.getInt("input", 0)
        outputId = p.getInt("output", 0)
        direction = p.getInt("dir", 0)
        fastEngine = p.getBoolean("fast", fastEngine)
        bufferBursts = p.getInt("bursts", bufferBursts)
        mediaSession = p.getBoolean("session", mediaSession)
        showDiag = p.getBoolean("diag", showDiag)
    }

    fun savePrefs(ctx: Context) {
        ctx.getSharedPreferences("setari", Context.MODE_PRIVATE).edit()
            .putFloat("gain", gain).putInt("effect", effect)
            .putFloat("echo", echoMix).putInt("delay", echoDelayMs)
            .putFloat("revMix", reverbMix).putFloat("revSize", reverbSize)
            .putBoolean("hpfOn", hpfOn).putInt("hpfHz", hpfHz)
            .putBoolean("gateOn", gateOn).putInt("gateDb", gateDb)
            .putBoolean("eqOn", eqOn).putInt("eqLow", eqLow).putInt("eqMid", eqMid).putInt("eqHigh", eqHigh)
            .putBoolean("fbOn", feedbackOn).putInt("fbSens", feedbackSens)
            .putBoolean("limOn", limiterOn).putInt("limDb", limiterDb)
            .putInt("input", inputId).putInt("output", outputId).putInt("dir", direction)
            .putBoolean("fast", fastEngine).putInt("bursts", bufferBursts)
            .putBoolean("session", mediaSession).putBoolean("diag", showDiag)
            .apply()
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

    /** Ieșirile pe care se poate trimite vocea. */
    fun outputs(ctx: Context): List<AudioDeviceInfo> {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type in setOf(
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID
            ) || (android.os.Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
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

    fun outputLabel(d: AudioDeviceInfo?): String {
        if (d == null) return "-"
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Difuzorul de jos"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Casca de sus"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Căști cu fir"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_HEARING_AID -> "Proteză auditivă"
            else -> if (android.os.Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET) "Bluetooth LE" else "Ieșire audio"
        }
        val name = d.productName?.toString()?.takeIf {
            it.isNotBlank() && d.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && d.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
        return if (name != null) "$kind: $name" else kind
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
