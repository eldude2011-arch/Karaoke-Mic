package ro.karaoke.mic

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Process

/** Ia sunetul din microfon, îl curăță / îi pune efecte și îl dă imediat pe ieșirea aleasă. */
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
        thread?.join(1500)
        thread = null
    }

    private fun openIo(): AudioIo? {
        if (Karaoke.fastEngine) {
            FastIo.open(ctx)?.let { return it }
            Karaoke.status = "Motorul rapid n-a pornit pe acest telefon, folosesc motorul normal"
        }
        return try { JavaIo(ctx) } catch (e: Exception) {
            Karaoke.status = "Nu pot porni microfonul: ${e.message}"
            null
        }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val fallbackNote = Karaoke.fastEngine
        val io = openIo()
        if (io == null) {
            Karaoke.running = false
            Karaoke.controlsChanged()
            return
        }
        val usedFast = io is FastIo
        val chain = VoiceChain(io.sampleRate)
        val buf = ShortArray(io.blockFrames)
        var bursts = Karaoke.bufferBursts
        var userBursts = bursts
        var lastAdapt = 0L
        var lastUnderruns = io.underruns()
        var recorder: WavRecorder? = null
        try {
            Karaoke.running = true
            Karaoke.status = if (fallbackNote && !usedFast) "Pornit (motorul rapid n-a mers, folosesc normal)" else "Pornit"
            Karaoke.controlsChanged()

            // diagnosticul cere informații de la Android (durează); îl facem pe alt fir, nu pe cel audio
            val diagThread = Thread({
                while (!stop) {
                    try {
                        sysInfo = systemInfo(io)
                        val out = io.outputDevice()
                        Karaoke.outputName = Karaoke.outputLabel(out)
                        btOut = out != null && (out.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            out.type == AudioDeviceInfo.TYPE_HEARING_AID ||
                            (android.os.Build.VERSION.SDK_INT >= 31 && out.type == AudioDeviceInfo.TYPE_BLE_HEADSET))
                    } catch (_: Exception) {}
                    try { Thread.sleep(700) } catch (_: InterruptedException) { break }
                }
            }, "karaoke-diag").apply { isDaemon = true; start() }

            var lastUi = 0L
            var lastDiag = 0L
            var errors = 0
            while (!stop) {
                val n = io.read(buf, buf.size)
                if (n <= 0) {
                    if (++errors > 200) { Karaoke.status = "Microfonul sau ieșirea s-a deconectat"; break }
                    Thread.sleep(5)
                    continue
                }
                errors = 0

                if (Karaoke.resetFeedback) { Karaoke.resetFeedback = false; chain.feedback.reset() }
                // buffer: pornește de la setarea ta; pe Bluetooth are un minim sigur; crește singur la întreruperi
                if (Karaoke.bufferBursts != userBursts) {
                    userBursts = Karaoke.bufferBursts
                    bursts = userBursts
                    io.setBufferBursts(bursts)
                }
                val tNow = System.currentTimeMillis()
                if (tNow - lastAdapt > 500) {
                    lastAdapt = tNow
                    val btFloor = (io.sampleRate * 40 / 1000 + io.blockFrames - 1) / io.blockFrames   // ~40 ms
                    val u = io.underruns()
                    var want = bursts
                    if (btOut && want < btFloor) want = btFloor
                    if (u - lastUnderruns > 3) want = maxOf(want, bursts * 3 / 2 + 1)
                    want = want.coerceAtMost(io.maxBursts)
                    if (want != bursts) { bursts = want; io.setBufferBursts(bursts) }
                    lastUnderruns = u
                }

                val peak = chain.process(buf, n)
                io.write(buf, n)

                // înregistrare: pornește / se oprește din mers
                if (Karaoke.recordWanted && recorder == null) {
                    recorder = WavRecorder.start(ctx, io.sampleRate)
                    Karaoke.recordingName = recorder?.name
                    if (recorder == null) { Karaoke.recordWanted = false; Karaoke.status = "Nu pot crea fișierul de înregistrare" }
                    Karaoke.controlsChanged()
                } else if (!Karaoke.recordWanted && recorder != null) {
                    recorder.finish()
                    recorder = null
                    Karaoke.controlsChanged()
                }
                recorder?.push(buf, n)

                Karaoke.level = peak
                val now = System.currentTimeMillis()
                if (now - lastUi > 100) {
                    lastUi = now
                    Karaoke.latencyMs = (io.outputBufferFrames() + io.blockFrames) * 1000 / io.sampleRate
                    if (now - lastDiag > 500) { lastDiag = now; Karaoke.diag = diagnostics(io, chain) }
                    Karaoke.changed()
                }
            }
            diagThread.interrupt()
        } catch (e: Exception) {
            Karaoke.status = "Eroare: ${e.message}"
        } finally {
            recorder?.finish()
            Karaoke.recordWanted = false
            io.close()
            Karaoke.running = false
            Karaoke.level = 0f
            if (Karaoke.status.startsWith("Pornit")) Karaoke.status = "Oprit"
            stop = true
            Karaoke.controlsChanged()
        }
    }

    @Volatile private var sysInfo = ""
    @Volatile private var btOut = false

    /** Partea lentă (întrebări către Android), pe firul de diagnostic. */
    @Suppress("DEPRECATION")
    private fun systemInfo(io: AudioIo): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mode = when (am.mode) {
            AudioManager.MODE_NORMAL -> "normal"
            AudioManager.MODE_IN_CALL -> "APEL"
            AudioManager.MODE_IN_COMMUNICATION -> "CONVORBIRE (VoIP)"
            AudioManager.MODE_RINGTONE -> "sună"
            else -> am.mode.toString()
        }
        val inDev = io.inputDevice()
        val btMedia = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            .joinToString { it.productName?.toString() ?: "?" }
        val sco = try { am.isBluetoothScoOn } catch (_: Exception) { false }
        val btProfile = try {
            when (BluetoothAdapter.getDefaultAdapter()?.getProfileConnectionState(BluetoothProfile.A2DP)) {
                BluetoothProfile.STATE_CONNECTED -> "conectat"
                null -> "-"
                else -> "neconectat"
            }
        } catch (_: Exception) { "?" }
        return buildString {
            append("Microfon folosit: ${inDev?.let { Karaoke.inputLabel(it) } ?: "-"}\n")
            append("Ieșire folosită: ${Karaoke.outputLabel(io.outputDevice())}\n")
            append("Mod audio Android: $mode · Bluetooth apel (SCO): ${if (sco) "PORNIT" else "oprit"}\n")
            append("Bluetooth media (A2DP): $btProfile${if (btMedia.isNotEmpty()) " ($btMedia)" else ""}\n")
        }
    }

    /** Partea rapidă, pe firul audio (doar valori deja în memorie). */
    private fun diagnostics(io: AudioIo, chain: VoiceChain): String {
        val notches = chain.feedback.notches
        val fb = if (!Karaoke.feedbackOn) "oprit"
        else if (notches.isEmpty()) "niciun fluierat prins"
        else "${notches.size} filtre: " + notches.joinToString { "${it.freq.toInt()} Hz" }
        return buildString {
            append("Motor: ${io.engineName} · ${io.sampleRate} Hz · bloc ${io.blockFrames} · buffer ${io.outputBufferFrames()}\n")
            append(sysInfo)
            append("Întreruperi sunet: ${io.underruns()} · Prag zgomot: ${if (!Karaoke.gateOn) "oprit" else if (chain.gateOpen) "deschis" else "închis"}")
            append(" · Limitator: ${if (!Karaoke.limiterOn) "oprit" else if (chain.limiting) "lucrează" else "liniștit"}\n")
            append("Anti-microfonie: $fb")
        }
    }
}
