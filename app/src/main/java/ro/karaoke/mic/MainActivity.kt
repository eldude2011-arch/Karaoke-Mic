package ro.karaoke.mic

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var micBtn: Button
    private lateinit var muteBtn: Button
    private lateinit var recBtn: Button
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var recText: TextView
    private lateinit var diag: TextView
    private lateinit var meter: ProgressBar
    private lateinit var inputSpinner: Spinner
    private lateinit var outputSpinner: Spinner
    private lateinit var echoBox: View
    private lateinit var reverbBox: View
    private var inputIds = listOf(0)
    private var outputIds = listOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Karaoke.loadPrefs(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
        refresh()
    }

    override fun onResume() {
        super.onResume()
        Karaoke.listener = { runOnUiThread { refresh() } }
        fillDevices()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        Karaoke.listener = null
        Karaoke.savePrefs(this)
    }

    // ---------------------------------------------------------------- piese de interfață

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(Color.WHITE)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun hint(t: String) = label(t, 13f).apply { setTextColor(0xFF9E9E9E.toInt()); setPadding(0, dp(2), 0, 0) }

    private fun section(root: LinearLayout, title: String) {
        root.addView(label(title, 18f, true).apply {
            setTextColor(0xFFCE93D8.toInt())
            setPadding(0, dp(26), 0, dp(2))
        })
    }

    private fun box() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun slider(title: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val b = box().apply { setPadding(0, dp(10), 0, 0) }
        val t = label("$title: ${fmt(value)}")
        val s = SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    t.text = "$title: ${fmt(p + min)}"
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        b.addView(t)
        b.addView(s)
        return b
    }

    /** Comutator; [details] se estompează când e oprit. */
    private fun toggle(root: LinearLayout, title: String, value: Boolean, details: View?, onChange: (Boolean) -> Unit) {
        val sw = Switch(this).apply {
            text = title
            textSize = 15f
            setTextColor(Color.WHITE)
            isChecked = value
            setPadding(0, dp(12), 0, 0)
        }
        fun dim(on: Boolean) { details?.alpha = if (on) 1f else 0.4f }
        sw.setOnCheckedChangeListener { _, on -> onChange(on); dim(on) }
        root.addView(sw)
        if (details != null) { root.addView(details); dim(value) }
    }

    private fun db(v: Int) = if (v > 0) "+$v dB" else "$v dB"

    private fun smallButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f
        setOnClickListener { onClick() }
    }

    private fun spinner(items: List<String>, selected: Int, onSelect: (Int) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(selected)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onSelect(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    // ---------------------------------------------------------------- ecranul

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            setPadding(dp(20), dp(20), dp(20), dp(32))
        }
        root.addView(label("Karaoke Mic", 24f, true))
        status = label("Oprit", 15f).apply { setPadding(0, dp(6), 0, 0) }
        root.addView(status)
        output = label("Ieșire: -", 15f).apply { setTextColor(0xFFB0B0B0.toInt()) }
        root.addView(output)
        diag = label("", 12f).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF80CBC4.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply { setColor(0xFF1E2A2A.toInt()); cornerRadius = dp(8).toFloat() }
        }
        root.addView(diag, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // butonul mare de microfon
        micBtn = Button(this).apply {
            textSize = 22f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setOnClickListener { toggleMic() }
        }
        root.addView(micBtn, LinearLayout.LayoutParams(dp(180), dp(180)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(18)
            bottomMargin = dp(12)
        })
        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(meter, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        muteBtn = smallButton("Mut") { Karaoke.muted = !Karaoke.muted; Karaoke.controlsChanged() }
        recBtn = smallButton("● Înregistrează") {
            if (!Karaoke.running) Toast.makeText(this, "Pornește întâi microfonul", Toast.LENGTH_SHORT).show()
            else { Karaoke.recordWanted = !Karaoke.recordWanted; Karaoke.controlsChanged() }
        }
        row.addView(muteBtn, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(recBtn, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row)
        recText = hint("")
        root.addView(recText)

        root.addView(slider("Volum voce", 0, 400, (Karaoke.gain * 100).toInt(), { "$it%" }) { Karaoke.gain = it / 100f })

        // ---- ieșire și microfon
        section(root, "Ieșire și microfon")
        root.addView(label("Pe unde iese vocea", 15f, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        outputSpinner = Spinner(this)
        root.addView(outputSpinner)
        root.addView(hint("„Casca de sus” nu merge pe toate telefoanele pentru muzică; dacă nu se aude, alege altceva."))
        root.addView(label("Microfon", 15f, true).apply { setPadding(0, dp(14), 0, dp(4)) })
        inputSpinner = Spinner(this)
        root.addView(inputSpinner)
        root.addView(label("Direcție microfon", 15f, true).apply { setPadding(0, dp(12), 0, dp(4)) })
        root.addView(spinner(listOf("Automat", "Spre mine (față)", "În spate"), Karaoke.direction) { pos ->
            if (pos != Karaoke.direction) { Karaoke.direction = pos; restartIfRunning() }
        })
        root.addView(hint(Karaoke.physicalMics(this)))

        // ---- efect
        section(root, "Efect")
        root.addView(spinner(listOf("Fără efect", "Ecou", "Reverb (sală)"), Karaoke.effect) { pos ->
            Karaoke.effect = pos
            showEffect()
        })
        echoBox = box().apply {
            addView(slider("Ecou", 0, 80, (Karaoke.echoMix * 100).toInt(), { "$it%" }) { Karaoke.echoMix = it / 100f })
            addView(slider("Întârziere ecou", 50, 500, Karaoke.echoDelayMs, { "$it ms" }) { Karaoke.echoDelayMs = it })
        }
        reverbBox = box().apply {
            addView(slider("Reverb", 0, 100, (Karaoke.reverbMix * 100).toInt(), { "$it%" }) { Karaoke.reverbMix = it / 100f })
            addView(slider("Mărimea sălii", 0, 100, (Karaoke.reverbSize * 100).toInt(), { "$it%" }) { Karaoke.reverbSize = it / 100f })
        }
        root.addView(echoBox)
        root.addView(reverbBox)
        showEffect()

        // ---- curățarea vocii
        section(root, "Curățarea vocii")
        toggle(root, "Filtru frecvențe joase (taie bâzâitul)", Karaoke.hpfOn,
            slider("Taie sub", 60, 250, Karaoke.hpfHz, { "$it Hz" }) { Karaoke.hpfHz = it }) { Karaoke.hpfOn = it }
        toggle(root, "Prag de zgomot (tace când nu cânți)", Karaoke.gateOn,
            box().apply {
                addView(slider("Prag", -70, -20, Karaoke.gateDb, { "$it dB" }) { Karaoke.gateDb = it })
                addView(hint("Mai la dreapta = trebuie să cânți mai tare ca să se deschidă."))
            }) { Karaoke.gateOn = it }
        toggle(root, "Anti-microfonie automată", Karaoke.feedbackOn,
            box().apply {
                addView(slider("Sensibilitate", 1, 10, Karaoke.feedbackSens, { "$it" }) { Karaoke.feedbackSens = it })
                addView(hint("Prinde fluieratul când începe și taie exact frecvența lui. Mai sensibil = reacționează mai repede, dar poate tăia și note lungi."))
                addView(smallButton("Șterge filtrele prinse") { Karaoke.resetFeedback = true })
            }) { Karaoke.feedbackOn = it }
        toggle(root, "Limitator (fără distorsiuni)", Karaoke.limiterOn,
            slider("Nivel maxim", -18, 0, Karaoke.limiterDb, { "$it dB" }) { Karaoke.limiterDb = it }) { Karaoke.limiterOn = it }

        // ---- egalizator
        section(root, "Egalizator voce")
        toggle(root, "Egalizator pornit", Karaoke.eqOn,
            box().apply {
                addView(slider("Bas (150 Hz)", -12, 12, Karaoke.eqLow, { db(it) }) { Karaoke.eqLow = it })
                addView(slider("Mediu (1,2 kHz)", -12, 12, Karaoke.eqMid, { db(it) }) { Karaoke.eqMid = it })
                addView(slider("Înalte / claritate (5 kHz)", -12, 12, Karaoke.eqHigh, { db(it) }) { Karaoke.eqHigh = it })
            }) { Karaoke.eqOn = it }

        // ---- avansat
        section(root, "Avansat")
        toggle(root, "Motor rapid (AAudio)", Karaoke.fastEngine,
            hint("Întârziere mai mică pe căști cu fir / USB-C. Dacă telefonul nu-l suportă, se folosește motorul normal.")) {
            Karaoke.fastEngine = it; restartIfRunning()
        }
        root.addView(slider("Buffer ieșire", 1, 8, Karaoke.bufferBursts, { "$it bloc" + if (it == 1) "" else "uri" }) {
            Karaoke.bufferBursts = it
        })
        root.addView(hint("Mai mic = întârziere mai mică. Dacă auzi pocnituri sau întreruperi, mărește-l. Pe Bluetooth întârzierea vine mai ales din Bluetooth."))
        toggle(root, "Anunță „se redă” (pentru mașină / boxă)", Karaoke.mediaSession,
            hint("Unele mașini trec pe Bluetooth doar când telefonul spune că redă ceva. Butonul play/pauză de pe volan pune microfonul pe mut.")) {
            Karaoke.mediaSession = it
            if (Karaoke.running) startService(Intent(this, MicService::class.java).setAction(MicService.ACTION_SESSION))
        }
        toggle(root, "Arată diagnosticul", Karaoke.showDiag, null) { Karaoke.showDiag = it; refresh() }

        root.addView(label(
            "Atenție: cu difuzorul telefonului aproape de microfon poate apărea fluierat (microfonie). " +
                "Ține telefonul departe de boxă sau scade volumul. Pe Bluetooth vocea se aude cu întârziere.",
            13f
        ).apply { setTextColor(0xFFFFB74D.toInt()); setPadding(0, dp(24), 0, 0) })

        return ScrollView(this).apply { addView(root); setBackgroundColor(0xFF121212.toInt()) }
    }

    private fun showEffect() {
        echoBox.visibility = if (Karaoke.effect == 1) View.VISIBLE else View.GONE
        reverbBox.visibility = if (Karaoke.effect == 2) View.VISIBLE else View.GONE
    }

    private fun fillDevices() {
        val ins = Karaoke.inputs(this)
        inputIds = listOf(0) + ins.map { it.id }
        inputSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Automat") + ins.map { Karaoke.inputLabel(it) })
        inputSpinner.setSelection(inputIds.indexOf(Karaoke.inputId).coerceAtLeast(0))
        inputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val newId = inputIds[pos]
                if (newId != Karaoke.inputId) { Karaoke.inputId = newId; restartIfRunning() }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val outs = Karaoke.outputs(this)
        outputIds = listOf(0) + outs.map { it.id }
        outputSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Automat (unde merge și muzica)") + outs.map { Karaoke.outputLabel(it) })
        outputSpinner.setSelection(outputIds.indexOf(Karaoke.outputId).coerceAtLeast(0))
        outputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val newId = outputIds[pos]
                if (newId != Karaoke.outputId) { Karaoke.outputId = newId; restartIfRunning() }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun restartIfRunning() {
        Karaoke.savePrefs(this)
        if (Karaoke.running) {
            stopService(Intent(this, MicService::class.java))
            micBtn.postDelayed({ startMic() }, 500)
        }
    }

    private fun toggleMic() {
        if (Karaoke.running) stopService(Intent(this, MicService::class.java)) else startMic()
    }

    private fun startMic() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), 1); return }
        Karaoke.savePrefs(this)
        Karaoke.status = "Pornesc…"
        refresh()
        startForegroundService(Intent(this, MicService::class.java))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startMic()
        else Toast.makeText(this, "Fără permisiunea de microfon nu pot porni", Toast.LENGTH_LONG).show()
    }

    private fun refresh() {
        val on = Karaoke.running
        micBtn.text = if (on) "🎤\nOprește" else "🎤\nPornește"
        micBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (!on) 0xFF6A1B9A.toInt() else if (Karaoke.muted) 0xFF616161.toInt() else 0xFFD32F2F.toInt())
        }
        status.text = if (on) "${Karaoke.status} · întârziere aplicație ~${Karaoke.latencyMs} ms" +
                (if (Karaoke.muted) " · MUT" else "") else Karaoke.status
        output.text = "Ieșire: ${if (on) Karaoke.outputName else "-"}"
        meter.progress = (Karaoke.level * 100).toInt()
        muteBtn.text = if (Karaoke.muted) "🔇 Activează" else "🔈 Mut"
        recBtn.text = if (Karaoke.recordWanted) "■ Oprește înregistrarea" else "● Înregistrează"
        recText.text = Karaoke.recordingName?.let {
            if (Karaoke.recordWanted) "Înregistrez în Muzică/KaraokeMic/$it" else "Ultima înregistrare: Muzică/KaraokeMic/$it"
        } ?: ""
        diag.visibility = if (Karaoke.showDiag && on && Karaoke.diag.isNotEmpty()) View.VISIBLE else View.GONE
        diag.text = Karaoke.diag
    }
}
