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
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var micBtn: Button
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var meter: ProgressBar
    private lateinit var inputSpinner: Spinner
    private var inputIds = listOf(0)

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
        fillInputs()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        Karaoke.listener = null
        Karaoke.savePrefs(this)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(Color.WHITE)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun slider(title: String, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, 0) }
        val t = label("$title: ${fmt(value)}")
        val s = SeekBar(this).apply {
            this.max = max
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    t.text = "$title: ${fmt(p)}"
                    onChange(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(t)
        box.addView(s)
        return box
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        root.addView(label("Karaoke Mic", 24f, true))
        status = label("Oprit", 15f).apply { setPadding(0, dp(6), 0, 0) }
        root.addView(status)
        output = label("Ieșire: -", 15f).apply { setTextColor(0xFFB0B0B0.toInt()) }
        root.addView(output)

        // butonul mare de microfon
        micBtn = Button(this).apply {
            textSize = 22f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setOnClickListener { toggle() }
        }
        root.addView(micBtn, LinearLayout.LayoutParams(dp(200), dp(200)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(24)
            bottomMargin = dp(12)
        })
        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(meter, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))

        root.addView(slider("Volum voce", 400, (Karaoke.gain * 100).toInt(), { "$it%" }) {
            Karaoke.gain = it / 100f
        })
        root.addView(slider("Ecou", 80, (Karaoke.echoMix * 100).toInt(), { if (it == 0) "oprit" else "$it%" }) {
            Karaoke.echoMix = it / 100f
        })
        root.addView(slider("Întârziere ecou", 450, Karaoke.echoDelayMs - 50, { "${it + 50} ms" }) {
            Karaoke.echoDelayMs = it + 50
        })

        // alegerea microfonului
        root.addView(label("Microfon", 15f, true).apply { setPadding(0, dp(18), 0, dp(4)) })
        inputSpinner = Spinner(this)
        root.addView(inputSpinner)
        root.addView(label("Direcție microfon", 15f, true).apply { setPadding(0, dp(12), 0, dp(4)) })
        val dirSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Automat", "Spre mine (față)", "În spate")
            )
            setSelection(Karaoke.direction)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos != Karaoke.direction) { Karaoke.direction = pos; restartIfRunning() }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        root.addView(dirSpinner)
        root.addView(label(Karaoke.physicalMics(this), 13f).apply {
            setTextColor(0xFF9E9E9E.toInt()); setPadding(0, dp(6), 0, 0)
        })

        root.addView(label(
            "Atenție: cu difuzorul telefonului aproape de microfon poate apărea fluierat (microfonie). " +
                "Ține telefonul departe de boxă sau scade volumul. Pe Bluetooth vocea se aude cu întârziere.",
            13f
        ).apply { setTextColor(0xFFFFB74D.toInt()); setPadding(0, dp(18), 0, 0) })

        return ScrollView(this).apply { addView(root); setBackgroundColor(0xFF121212.toInt()) }
    }

    private fun fillInputs() {
        val devs = Karaoke.inputs(this)
        inputIds = listOf(0) + devs.map { it.id }
        val names = listOf("Automat") + devs.map { Karaoke.inputLabel(it) }
        inputSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        inputSpinner.setSelection(inputIds.indexOf(Karaoke.inputId).coerceAtLeast(0))
        inputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val newId = inputIds[pos]
                if (newId != Karaoke.inputId) { Karaoke.inputId = newId; restartIfRunning() }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun restartIfRunning() {
        Karaoke.savePrefs(this)
        if (Karaoke.running) {
            stopService(Intent(this, MicService::class.java))
            micBtn.postDelayed({ startMic() }, 400)
        }
    }

    private fun toggle() {
        if (Karaoke.running) {
            stopService(Intent(this, MicService::class.java))
        } else {
            startMic()
        }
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
            setColor(if (on) 0xFFD32F2F.toInt() else 0xFF6A1B9A.toInt())
        }
        status.text = if (on) "Pornit · întârziere aplicație ~${Karaoke.latencyMs} ms" else Karaoke.status
        output.text = "Ieșire: ${if (on) Karaoke.outputName else "-"}"
        meter.progress = (Karaoke.level * 100).toInt()
    }
}
