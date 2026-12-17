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
import kotlin.math.max

/** Microfonul + ieșirea, citite / scrise în blocuri. Două variante: normal (Java) și rapid (AAudio). */
interface AudioIo {
    val engineName: String
    val sampleRate: Int
    val blockFrames: Int
    fun read(buf: ShortArray, n: Int): Int
    fun write(buf: ShortArray, n: Int)
    /** Cât de mare poate fi bufferul de ieșire, în blocuri. */
    val maxBursts: Int
    fun setBufferBursts(bursts: Int)
    /** Câte cadre stau în bufferul de ieșire (pentru întârziere). */
    fun outputBufferFrames(): Int
    fun underruns(): Int
    fun inputDevice(): AudioDeviceInfo?
    fun outputDevice(): AudioDeviceInfo?
    fun close()
}

private fun findDevice(ctx: Context, id: Int, flags: Int): AudioDeviceInfo? {
    if (id == 0) return null
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return am.getDevices(flags).firstOrNull { it.id == id }
}

/** Motorul normal: AudioRecord + AudioTrack (merge pe orice telefon). */
class JavaIo @SuppressLint("MissingPermission") constructor(private val ctx: Context) : AudioIo {
    private val rec: AudioRecord
    private val track: AudioTrack
    override val sampleRate: Int
    override val blockFrames: Int
    override val engineName = "Normal (AudioTrack)"

    init {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        sampleRate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        blockFrames = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256
        val inFmt = AudioFormat.Builder().setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val outFmt = AudioFormat.Builder().setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minIn = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val minOut = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // VOICE_PERFORMANCE: sursa de microfon făcută de Android exact pentru karaoke
        rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
            .setAudioFormat(inFmt)
            .setBufferSizeInBytes(max(minIn, blockFrames * 2 * 4))
            .build()
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setAudioFormat(outFmt)
            // loc pentru ~200 ms: pe Bluetooth Android are nevoie de un buffer mult mai mare decât pe difuzor
            .setBufferSizeInBytes(max(minOut * 2, sampleRate / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        findDevice(ctx, Karaoke.inputId, AudioManager.GET_DEVICES_INPUTS)?.let { rec.setPreferredDevice(it) }
        findDevice(ctx, Karaoke.outputId, AudioManager.GET_DEVICES_OUTPUTS)?.let { track.setPreferredDevice(it) }
        when (Karaoke.direction) {
            1 -> rec.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER)
            2 -> rec.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_AWAY_FROM_USER)
        }
        setBufferBursts(Karaoke.bufferBursts)
        rec.startRecording()
        track.play()
    }

    override val maxBursts get() = (track.bufferCapacityInFrames / blockFrames).coerceAtLeast(1)
    override fun read(buf: ShortArray, n: Int) = rec.read(buf, 0, n)
    override fun write(buf: ShortArray, n: Int) { track.write(buf, 0, n) }
    override fun setBufferBursts(bursts: Int) {
        try { track.setBufferSizeInFrames(blockFrames * bursts.coerceIn(1, maxBursts)) } catch (_: Exception) {}
    }
    override fun outputBufferFrames() = track.bufferSizeInFrames
    override fun underruns() = track.underrunCount
    override fun inputDevice(): AudioDeviceInfo? = rec.routedDevice
    override fun outputDevice(): AudioDeviceInfo? = track.routedDevice
    override fun close() {
        try { rec.stop() } catch (_: Exception) {}
        try { track.stop() } catch (_: Exception) {}
        rec.release()
        track.release()
    }
}

/** Motorul rapid: AAudio, cu acces exclusiv la placa de sunet dacă telefonul îl permite. */
class FastIo private constructor(private val ctx: Context, private val h: Long) : AudioIo {
    private val info get() = nativeInfo(h)
    override val sampleRate = info[0]
    override val blockFrames = info[1]
    override val engineName: String
        get() {
            val i = info
            return "Rapid (AAudio" + (if (i[5] == 1 && i[6] == 1) ", exclusiv" else ", partajat") + ")"
        }

    override fun read(buf: ShortArray, n: Int) = nativeRead(h, buf, n)
    override fun write(buf: ShortArray, n: Int) { nativeWrite(h, buf, n) }
    override val maxBursts get() = (info[8] / blockFrames.coerceAtLeast(1)).coerceAtLeast(1)
    override fun setBufferBursts(bursts: Int) = nativeSetBuffer(h, bursts.coerceIn(1, maxBursts))
    override fun outputBufferFrames() = info[2]
    override fun underruns() = info[7]
    override fun inputDevice() = findDevice(ctx, info[3], AudioManager.GET_DEVICES_INPUTS)
    override fun outputDevice() = findDevice(ctx, info[4], AudioManager.GET_DEVICES_OUTPUTS)
    override fun close() = nativeClose(h)

    companion object {
        private val loaded = try { System.loadLibrary("karaoke_native"); true } catch (_: Throwable) { false }

        /** null dacă AAudio nu pornește (atunci folosim motorul normal). */
        fun open(ctx: Context): FastIo? {
            if (!loaded) return null
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val rate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
            val h = try { nativeOpen(rate, Karaoke.inputId, Karaoke.outputId, Karaoke.bufferBursts) } catch (_: Throwable) { 0L }
            return if (h == 0L) null else FastIo(ctx, h)
        }

        @JvmStatic private external fun nativeOpen(rate: Int, inDev: Int, outDev: Int, bursts: Int): Long
        @JvmStatic private external fun nativeRead(h: Long, buf: ShortArray, n: Int): Int
        @JvmStatic private external fun nativeWrite(h: Long, buf: ShortArray, n: Int): Int
        @JvmStatic private external fun nativeInfo(h: Long): IntArray
        @JvmStatic private external fun nativeSetBuffer(h: Long, bursts: Int)
        @JvmStatic private external fun nativeClose(h: Long)
    }
}
