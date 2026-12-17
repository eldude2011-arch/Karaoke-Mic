package ro.karaoke.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Filtru biquad (formulele RBJ). Lucrează cu eșantioane float în -1..1. */
class Biquad {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = if (abs(y) < 1e-20f) 0f else y
        return y1
    }

    fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }

    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        this.b0 = (b0 / a0).toFloat(); this.b1 = (b1 / a0).toFloat(); this.b2 = (b2 / a0).toFloat()
        this.a1 = (a1 / a0).toFloat(); this.a2 = (a2 / a0).toFloat()
    }

    fun highPass(sr: Int, f: Double, q: Double = 0.7071) {
        val w = 2 * PI * f / sr; val al = sin(w) / (2 * q); val c = cos(w)
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun peaking(sr: Int, f: Double, q: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / sr; val al = sin(w) / (2 * q); val c = cos(w)
        set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    fun lowShelf(sr: Int, f: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / sr; val c = cos(w)
        val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
        set(a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
            (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa)
    }

    fun highShelf(sr: Int, f: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / sr; val c = cos(w)
        val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
        set(a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
            (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa)
    }
}

/** Prag de zgomot: când nu cânți, microfonul se închide încet, ca să nu amplifice camera. */
class NoiseGate(private val sr: Int) {
    private var env = 0f
    private var gain = 0f
    private var holdLeft = 0
    private val envRelease = exp(-1.0 / (0.05 * sr)).toFloat()
    private val attack = (1 - exp(-1.0 / (0.003 * sr))).toFloat()
    private val release = (1 - exp(-1.0 / (0.15 * sr))).toFloat()
    private val hold = (0.12 * sr).toInt()
    var open = false; private set

    fun process(x: Float, thresholdLin: Float): Float {
        val a = abs(x)
        env = if (a > env) a else env * envRelease
        if (env > thresholdLin) { open = true; holdLeft = hold }
        else if (holdLeft > 0) holdLeft-- else open = false
        val target = if (open) 1f else 0.01f      // închis = -40 dB, nu tăcere bruscă
        gain += (target - gain) * (if (target > gain) attack else release)
        return x * gain
    }
}

/** Limitator: nu lasă vocea să treacă de un nivel (fără distorsiuni când strigi). */
class Limiter(sr: Int) {
    private var g = 1f
    private val rel = (1 - exp(-1.0 / (0.08 * sr))).toFloat()
    var reducing = false; private set

    fun process(x: Float, ceiling: Float): Float {
        val a = abs(x)
        val target = if (a > ceiling) ceiling / a else 1f
        g = if (target < g) target else g + (target - g) * rel
        reducing = g < 0.98f
        val y = x * g
        return y.coerceIn(-ceiling, ceiling)
    }
}

/** Ecou simplu (repetiții tot mai încete). */
class Echo(private val sr: Int) {
    private val buf = FloatArray(sr)
    private var pos = 0
    fun process(x: Float, mix: Float, delayMs: Int): Float {
        val d = (delayMs * sr / 1000).coerceIn(1, buf.size - 1)
        val di = (pos - d + buf.size) % buf.size
        val e = buf[di]
        buf[pos] = x + e * 0.6f
        pos = (pos + 1) % buf.size
        return x + e * mix
    }
    fun reset() { buf.fill(0f) }
}

/** Reverb de sală (Freeverb, varianta mono). */
class Reverb(sr: Int) {
    private class Comb(n: Int) {
        val b = FloatArray(n); var i = 0; var store = 0f
        fun process(x: Float, fb: Float, damp: Float): Float {
            val o = b[i]
            store = o * (1 - damp) + store * damp
            b[i] = x + store * fb
            if (++i >= b.size) i = 0
            return o
        }
    }
    private class AllPass(n: Int) {
        val b = FloatArray(n); var i = 0
        fun process(x: Float): Float {
            val bo = b[i]
            val o = -x + bo
            b[i] = x + bo * 0.5f
            if (++i >= b.size) i = 0
            return o
        }
    }
    private val k = sr / 44100.0
    private val combs = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617).map { Comb(max(1, (it * k).toInt())) }
    private val aps = intArrayOf(556, 441, 341, 225).map { AllPass(max(1, (it * k).toInt())) }

    /** size 0..1 = mărimea sălii, wet 0..1 = cât reverb. */
    fun process(x: Float, size: Float, wet: Float): Float {
        val fb = 0.7f + size * 0.28f
        val inp = x * 0.015f
        var s = 0f
        for (c in combs) s += c.process(inp, fb, 0.4f)
        for (a in aps) s = a.process(s)
        return x + s * wet * 3f
    }
}

/**
 * Anti-microfonie: caută un ton care „fluieră” (un vârf îngust care se ține câteva zeci de ms)
 * și pune un filtru îngust exact pe frecvența lui.
 */
class FeedbackSuppressor(private val sr: Int) {
    private val n = 2048
    private val hop = 512
    private val ring = FloatArray(n)
    private var ringPos = 0
    private var sinceHop = 0
    private val re = DoubleArray(n)
    private val im = DoubleArray(n)
    private val window = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / (n - 1)) }
    private var counts = IntArray(n / 2)
    private var newCounts = IntArray(n / 2)
    private val power = DoubleArray(n / 2)
    private val peaks = IntArray(6)
    private val peakFreq = DoubleArray(6)

    class Notch(var freq: Double, var depthDb: Double) { val f = Biquad() }
    val notches = ArrayList<Notch>()
    private val maxNotches = 8

    @Volatile var version = 0; private set   // crește când apare un filtru nou (pentru afișare)

    fun reset() { notches.clear(); counts.fill(0); version++ }

    fun process(x: Float, sensitivity: Int): Float {
        ring[ringPos] = x
        ringPos = (ringPos + 1) % n
        if (++sinceHop >= hop) { sinceHop = 0; analyze(sensitivity) }
        var y = x
        for (nt in notches) y = nt.f.process(y)
        return y
    }

    private fun analyze(sensitivity: Int) {
        for (i in 0 until n) {
            re[i] = ring[(ringPos + i) % n] * window[i]
            im[i] = 0.0
        }
        fft(re, im)
        for (k in 0 until n / 2) power[k] = re[k] * re[k] + im[k] * im[k]
        val lo = (150.0 * n / sr).toInt().coerceAtLeast(2)
        val hi = (9000.0 * n / sr).toInt().coerceAtMost(n / 2 - 2)
        val from = (60.0 * n / sr).toInt().coerceAtLeast(2)

        // cele mai puternice 6 vârfuri (la cel puțin 4 binuri unul de altul)
        var np = 0
        while (np < peaks.size) {
            var best = -1
            var bv = 0.0
            for (k in from..hi) {
                val p = power[k]
                if (p > bv && p >= power[k - 1] && p >= power[k + 1]) {
                    var far = true
                    for (j in 0 until np) if (abs(k - peaks[j]) <= 3) { far = false; break }
                    if (far) { bv = p; best = k }
                }
            }
            if (best < 0) break
            peaks[np] = best
            peakFreq[np] = interpolate(best)
            np++
        }

        // nivelul de fond = mediana spectrului
        val band = power.copyOfRange(lo, hi + 1)
        band.sort()
        val floor = band[band.size / 2] + 1e-30

        // sensibilitate 1..10: cât trebuie să iasă vârful peste fond (40..20 dB) și cât timp (~200..100 ms)
        val sens = sensitivity.coerceIn(1, 10)
        val need = 40.0 - (sens - 1) * (20.0 / 9)
        val hops = 20 - sens

        newCounts.fill(0)
        for (i in 0 until np) {
            val k = peaks[i]
            if (k < lo) continue
            val pk = power[k]
            val papr = 10 * log10(pk / floor)
            val peakDb = 10 * log10(pk) - 20 * log10(n / 4.0)
            // fluieratul e un ton pur: fără armonici proprii (2f, 3f)
            val phpr = 10 * log10(pk / (max(bandPower(k * 2), bandPower(k * 3)) + 1e-30))
            // și nu e armonica altei note puternice (vocea are armonici la multipli exacți)
            var harmonic = false
            for (j in 0 until np) {
                if (j == i || power[peaks[j]] < pk * 1e-3) continue
                val h = Math.round(peakFreq[i] / peakFreq[j]).toInt()
                if (h >= 2 && abs(peakFreq[i] - h * peakFreq[j]) <= 0.6 + h * 0.12) { harmonic = true; break }
            }
            if (papr > need && phpr > 25 && peakDb > -45 && !harmonic) {
                var c = max(counts[k - 1], max(counts[k], counts[k + 1])) + 1
                if (c >= hops) {
                    addNotch(peakFreq[i] * sr / n)
                    c = 0
                }
                newCounts[k] = c
            }
        }
        val t = counts; counts = newCounts; newCounts = t
    }

    /** Puterea maximă în jurul binului [k] (±1); 0 dacă iese din spectru. */
    private fun bandPower(k: Int): Double {
        if (k < 2 || k >= n / 2 - 1) return 0.0
        return max(power[k - 1], max(power[k], power[k + 1]))
    }

    /** Poziția exactă a vârfului (în binuri), prin interpolare parabolică. */
    private fun interpolate(k: Int): Double {
        val a = ln(power[k - 1] + 1e-30)
        val b = ln(power[k] + 1e-30)
        val c = ln(power[k + 1] + 1e-30)
        val d = a - 2 * b + c
        val off = if (d != 0.0) 0.5 * (a - c) / d else 0.0
        return k + off.coerceIn(-0.5, 0.5)
    }

    private fun addNotch(freq: Double) {
        val near = notches.firstOrNull { abs(it.freq - freq) / freq < 0.03 }
        if (near != null) {
            near.depthDb = max(-30.0, near.depthDb - 6)
            near.freq = (near.freq + freq) / 2
            near.f.peaking(sr, near.freq, 25.0, near.depthDb)
        } else {
            if (notches.size >= maxNotches) notches.removeAt(0)
            val nt = Notch(freq, -15.0)
            nt.f.peaking(sr, freq, 25.0, nt.depthDb)
            notches.add(nt)
        }
        version++
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Tot lanțul de procesare a vocii, în ordinea:
 * filtru joase → prag zgomot → egalizator → anti-microfonie → volum → ecou/reverb → limitator.
 * Setările se citesc din [Karaoke] la fiecare bloc, deci se schimbă din mers.
 */
class VoiceChain(private val sr: Int) {
    private val hp1 = Biquad(); private val hp2 = Biquad()
    private val eqLow = Biquad(); private val eqMid = Biquad(); private val eqHigh = Biquad()
    private val gate = NoiseGate(sr)
    val feedback = FeedbackSuppressor(sr)
    private val limiter = Limiter(sr)
    private val echo = Echo(sr)
    private val reverb = Reverb(sr)

    private var hpFreq = -1; private var eqL = 999; private var eqM = 999; private var eqH = 999

    var gateOpen = false; private set
    var limiting = false; private set

    private fun updateCoefs() {
        if (Karaoke.hpfHz != hpFreq) {
            hpFreq = Karaoke.hpfHz
            hp1.highPass(sr, hpFreq.toDouble(), 0.54); hp2.highPass(sr, hpFreq.toDouble(), 1.31)  // Butterworth ord. 4
        }
        if (Karaoke.eqLow != eqL) { eqL = Karaoke.eqLow; eqLow.lowShelf(sr, 150.0, eqL.toDouble()) }
        if (Karaoke.eqMid != eqM) { eqM = Karaoke.eqMid; eqMid.peaking(sr, 1200.0, 0.8, eqM.toDouble()) }
        if (Karaoke.eqHigh != eqH) { eqH = Karaoke.eqHigh; eqHigh.highShelf(sr, 5000.0, eqH.toDouble()) }
    }

    /** Procesează [n] eșantioane din [buf] pe loc. Întoarce vârful (0..1) pentru indicator. */
    fun process(buf: ShortArray, n: Int): Float {
        updateCoefs()
        val hpOn = Karaoke.hpfOn
        val gateOn = Karaoke.gateOn
        val gateThr = 10f.pow(Karaoke.gateDb / 20f)
        val eqOn = Karaoke.eqOn
        val fbOn = Karaoke.feedbackOn
        val fbSens = Karaoke.feedbackSens
        val g = Karaoke.gain
        val fx = Karaoke.effect
        val echoMix = Karaoke.echoMix
        val echoDelay = Karaoke.echoDelayMs
        val revSize = Karaoke.reverbSize
        val revWet = Karaoke.reverbMix
        val limOn = Karaoke.limiterOn
        val ceil = 10f.pow(Karaoke.limiterDb / 20f)
        val muted = Karaoke.muted
        var peak = 0f
        var lim = false
        for (i in 0 until n) {
            var x = buf[i] / 32768f
            if (hpOn) x = hp2.process(hp1.process(x))
            if (gateOn) x = gate.process(x, gateThr)
            if (eqOn) x = eqHigh.process(eqMid.process(eqLow.process(x)))
            if (fbOn) x = feedback.process(x, fbSens)
            x *= g
            when (fx) {
                1 -> if (echoMix > 0.01f) x = echo.process(x, echoMix, echoDelay)
                2 -> if (revWet > 0.01f) x = reverb.process(x, revSize, revWet)
            }
            if (limOn) { x = limiter.process(x, ceil); if (limiter.reducing) lim = true }
            else x = x.coerceIn(-1f, 1f)
            if (muted) x = 0f
            val a = abs(x); if (a > peak) peak = a
            buf[i] = (x * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        gateOpen = !gateOn || gate.open
        limiting = lim
        return min(1f, peak)
    }
}
