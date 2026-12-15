package ro.karaoke.mic

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.os.Process
import kotlin.math.abs
import kotlin.math.max

/** Ia sunetul din microfon și îl dă imediat pe ieșirea curentă (difuzor, boxă Bluetooth, USB). */
class MicEngine(private val ctx: Context) {

    @Volatile private var stop = false
    private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        stop = false
        thread = Thread({ run() }, "karaoke-audio").also { it.start() }
    }

    fun stop() {
        stop = true
        thread?.join(1000)
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val rate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val burst = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256

        val inFmt = AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val outFmt = AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minIn = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val minOut = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)

        val rec: AudioRecord
        val track: AudioTrack
        try {
            // VOICE_PERFORMANCE: sursa de microfon făcută de Android exact pentru karaoke
            rec = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
                .setAudioFormat(inFmt)
                .setBufferSizeInBytes(max(minIn, burst * 2 * 4))
                .build()
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                .setAudioFormat(outFmt)
                .setBufferSizeInBytes(max(minOut, burst * 2 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (e: Exception) {
            Karaoke.status = "Nu pot porni microfonul: ${e.message}"
            Karaoke.running = false
            Karaoke.changed()
            return
        }

        // microfonul ales și direcția
        if (Karaoke.inputId != 0) {
            Karaoke.inputs(ctx).firstOrNull { it.id == Karaoke.inputId }?.let { rec.setPreferredDevice(it) }
        }
        when (Karaoke.direction) {
            1 -> rec.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER)
            2 -> rec.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_AWAY_FROM_USER)
        }

        val buf = ShortArray(burst)
        val echo = ShortArray(rate)            // ecou de până la 1 secundă
        var echoPos = 0
        try {
            rec.startRecording()
            track.play()
            Karaoke.running = true
            Karaoke.status = "Pornit"
            Karaoke.outputName = outputLabel(track.routedDevice)
            val trackMs = track.bufferSizeInFrames * 1000 / rate
            Karaoke.latencyMs = trackMs + burst * 2 * 1000 / rate
            Karaoke.changed()

            var lastUi = 0L
            while (!stop) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val g = Karaoke.gain
                val mix = Karaoke.echoMix
                val delay = (Karaoke.echoDelayMs * rate / 1000).coerceIn(1, echo.size - 1)
                var peak = 0
                for (i in 0 until n) {
                    var x = buf[i] * g
                    if (mix > 0.01f) {
                        val di = (echoPos - delay + echo.size) % echo.size
                        val d = echo[di].toFloat()
                        echo[echoPos] = clip(x + d * mix * 0.6f)   // ecoul se repetă, tot mai încet
                        x += d * mix
                    } else {
                        echo[echoPos] = 0
                    }
                    echoPos = (echoPos + 1) % echo.size
                    val s = clip(x)
                    buf[i] = s
                    val a = abs(s.toInt()); if (a > peak) peak = a
                }
                track.write(buf, 0, n)
                Karaoke.level = peak / 32767f
                val now = System.currentTimeMillis()
                if (now - lastUi > 100) {
                    lastUi = now
                    Karaoke.outputName = outputLabel(track.routedDevice)
                    Karaoke.changed()
                }
            }
        } catch (e: Exception) {
            Karaoke.status = "Eroare: ${e.message}"
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
            rec.release()
            track.release()
            Karaoke.running = false
            Karaoke.level = 0f
            if (Karaoke.status == "Pornit") Karaoke.status = "Oprit"
            Karaoke.changed()
        }
    }

    private fun clip(v: Float): Short = v.coerceIn(-32768f, 32767f).toInt().toShort()

    private fun outputLabel(d: AudioDeviceInfo?): String {
        if (d == null) return "-"
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Difuzorul telefonului"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Casca telefonului"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Căști cu fir"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            else -> "Ieșire audio"
        }
        val name = d.productName?.toString()?.takeIf { it.isNotBlank() && d.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        return if (name != null) "$kind: $name" else kind
    }
}
