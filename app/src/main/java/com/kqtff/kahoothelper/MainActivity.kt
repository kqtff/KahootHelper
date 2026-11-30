package com.kqtff.kahoothelper

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    private lateinit var statusChip: TextView
    private lateinit var startStop: MaterialButton
    private lateinit var startHint: TextView

    private lateinit var requestsText: TextView
    private lateinit var requestsProgress: LinearProgressIndicator
    private lateinit var requestsReset: TextView
    private lateinit var tokensText: TextView
    private lateinit var tokensProgress: LinearProgressIndicator
    private lateinit var tokensReset: TextView
    private lateinit var answeredToday: TextView
    private lateinit var answeredTotal: TextView
    private lateinit var lastAnswer: TextView
    private lateinit var usageUpdated: TextView

    private lateinit var apiKey: TextInputEditText
    private lateinit var model: TextInputEditText
    private lateinit var checkKey: MaterialButton
    private lateinit var keyResult: TextView

    private lateinit var ocrLanguage: MaterialAutoCompleteTextView
    private var ocrIndex = 0
    private lateinit var modeGroup: MaterialButtonToggleGroup
    private lateinit var modeHint: TextView
    private lateinit var autoDetect: MaterialSwitch
    private lateinit var autoDetectHint: TextView
    private lateinit var photos: MaterialSwitch
    private lateinit var photosHint: TextView

    private lateinit var permOverlay: TextView
    private lateinit var permOverlayButton: MaterialButton
    private lateinit var permTapRow: View
    private lateinit var permTap: TextView
    private lateinit var permTapButton: MaterialButton
    private lateinit var permTapHint: TextView

    private val ui = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refreshStatus()
            refreshUsage()
            ui.postDelayed(this, 1000)
        }
    }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        ui.post { refreshUsage() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        statusChip = findViewById(R.id.statusChip)
        startStop = findViewById(R.id.startStopButton)
        startHint = findViewById(R.id.startHint)
        requestsText = findViewById(R.id.requestsText)
        requestsProgress = findViewById(R.id.requestsProgress)
        requestsReset = findViewById(R.id.requestsReset)
        tokensText = findViewById(R.id.tokensText)
        tokensProgress = findViewById(R.id.tokensProgress)
        tokensReset = findViewById(R.id.tokensReset)
        answeredToday = findViewById(R.id.answeredToday)
        answeredTotal = findViewById(R.id.answeredTotal)
        lastAnswer = findViewById(R.id.lastAnswer)
        usageUpdated = findViewById(R.id.usageUpdated)
        apiKey = findViewById(R.id.apiKey)
        model = findViewById(R.id.model)
        checkKey = findViewById(R.id.checkKeyButton)
        keyResult = findViewById(R.id.keyResult)
        ocrLanguage = findViewById(R.id.ocrLanguage)
        modeGroup = findViewById(R.id.modeGroup)
        modeHint = findViewById(R.id.modeHint)
        autoDetect = findViewById(R.id.autoDetectSwitch)
        autoDetectHint = findViewById(R.id.autoDetectHint)
        photos = findViewById(R.id.photosSwitch)
        photosHint = findViewById(R.id.photosHint)
        permOverlay = findViewById(R.id.permOverlay)
        permOverlayButton = findViewById(R.id.permOverlayButton)
        permTapRow = findViewById(R.id.permTapRow)
        permTap = findViewById(R.id.permTap)
        permTapButton = findViewById(R.id.permTapButton)
        permTapHint = findViewById(R.id.permTapHint)

        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        if (version != null) findViewById<TextView>(R.id.versionText).text = "AI answers for Kahoot · v$version"

        apiKey.setText(prefs.apiKey)
        model.setText(prefs.model)

        // Quiz language dropdown.
        ocrLanguage.setSimpleItems(Prefs.OCR_LABELS.toTypedArray())
        ocrIndex = Prefs.OCR_CODES.indexOf(prefs.ocrLanguage).coerceAtLeast(0)
        ocrLanguage.setText(Prefs.OCR_LABELS[ocrIndex], false)
        ocrLanguage.setOnItemClickListener { _, _, position, _ ->
            ocrIndex = position
            save()
        }

        // Highlight / Auto-tap.
        modeGroup.check(if (prefs.autoTap) R.id.modeAutoTap else R.id.modeHighlight)
        modeGroup.addOnButtonCheckedListener { _, _, _ ->
            save()
            refreshStatus()
        }

        // Auto-detect. Also toggled by long-pressing the floating button, so refreshStatus keeps it in sync.
        autoDetect.isChecked = prefs.autoDetect
        autoDetect.setOnCheckedChangeListener { _, checked ->
            if (prefs.autoDetect != checked) prefs.autoDetect = checked
            refreshStatus()
        }

        photos.isChecked = prefs.usePhotos
        photos.setOnCheckedChangeListener { _, checked ->
            prefs.usePhotos = checked
            refreshStatus()
        }

        startStop.setOnClickListener { if (OverlayService.running) stopHelper() else start() }
        checkKey.setOnClickListener { testKey() }
        findViewById<MaterialButton>(R.id.refreshUsageButton).setOnClickListener { testKey() }
        findViewById<MaterialButton>(R.id.getKeyButton).setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }
        }
        permOverlayButton.setOnClickListener { openOverlaySettings() }
        permTapButton.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    override fun onResume() {
        super.onResume()
        // The service may have switched to a different model if the saved one was retired.
        model.setText(prefs.model)
        prefs.sp.registerOnSharedPreferenceChangeListener(prefsListener)
        ui.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        save()
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefsListener)
        ui.removeCallbacks(ticker)
    }

    private fun save() {
        prefs.apiKey = apiKey.text?.toString().orEmpty()
        prefs.model = model.text?.toString().orEmpty()
        prefs.autoTap = modeGroup.checkedButtonId == R.id.modeAutoTap
        prefs.ocrLanguage = Prefs.OCR_CODES[ocrIndex.coerceIn(0, Prefs.OCR_CODES.size - 1)]
    }

    // ---------- Start / stop ----------

    private fun start() {
        save()
        if (prefs.apiKey.isBlank()) {
            findViewById<View>(R.id.apiKeyLayout).requestFocus()
            toast("Paste your Groq API key first.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then come back and tap Start again.")
            openOverlaySettings()
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    private fun stopHelper() {
        OverlayService.stop(this)
        ui.postDelayed({ refreshStatus() }, 300)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            toast("Screen capture is needed to read the question.")
            return
        }
        val i = Intent(this, OverlayService::class.java)
            .putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(OverlayService.EXTRA_RESULT_DATA, data)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        toast("Started. Open Kahoot and tap the ⚡ button on a question.")
    }

    private fun openOverlaySettings() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    // ---------- Test key ----------

    private fun testKey() {
        save()
        val key = prefs.apiKey
        if (key.isBlank()) {
            showKeyResult("Paste your API key first.", ok = false)
            return
        }
        checkKey.isEnabled = false
        checkKey.text = "Testing…"
        val client = GroqClient(key, prefs.model)
        Thread {
            val result = runCatching { client.ping() }
            client.lastLimits?.let { prefs.saveLimits(it) }
            if (result.isSuccess && client.usedModel != prefs.model) prefs.model = client.usedModel
            ui.post {
                checkKey.isEnabled = true
                checkKey.text = "Test key"
                model.setText(prefs.model)
                result.fold(
                    onSuccess = { showKeyResult("✓ Key works with ${client.usedModel}", ok = true) },
                    onFailure = { showKeyResult("✗ ${it.message ?: "Couldn't reach Groq"}", ok = false) },
                )
                refreshUsage()
            }
        }.start()
    }

    private fun showKeyResult(text: String, ok: Boolean) {
        keyResult.visibility = View.VISIBLE
        keyResult.text = text
        keyResult.setTextColor(ContextCompat.getColor(this, if (ok) R.color.good else R.color.bad))
    }

    // ---------- Refresh UI ----------

    private fun refreshStatus() {
        val running = OverlayService.running
        statusChip.text = if (running) "● Running" else "● Stopped"
        statusChip.backgroundTintList = ColorStateList.valueOf(
            if (running) Color.parseColor("#2E7D32") else Color.argb(60, 255, 255, 255)
        )
        startStop.text = if (running) "Stop" else "Start floating button"
        startStop.setIconResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
        startHint.text = if (running) "Open Kahoot and tap the ⚡ button on a question"
        else "Then open Kahoot and tap the ⚡ button on a question"

        val autoTap = modeGroup.checkedButtonId == R.id.modeAutoTap
        modeHint.text = if (autoTap) "The app taps the answer for you. Needs the Accessibility permission below."
        else "A green frame shows the answer, and you tap it yourself."

        val auto = prefs.autoDetect
        if (autoDetect.isChecked != auto) autoDetect.isChecked = auto
        autoDetectHint.text = when {
            auto && autoTap -> "Hands-free: each new question is read and answered by itself. " +
                "Long-press the ⚡ button to turn this on or off."
            auto -> "Each new question is read by itself and the answer is highlighted. " +
                "Pick Auto-tap above to have it tapped too. Long-press ⚡ to turn this on or off."
            else -> "Off: tap the ⚡ button on each question. " +
                "Turn on to answer new questions automatically (uses 1 request per question)."
        }
        startHint.text = when {
            running && auto -> "Auto-detect is on. Open Kahoot and let it play"
            running -> "Open Kahoot and tap the ⚡ button on a question"
            else -> startHint.text
        }

        val vm = prefs.visionModel
        photosHint.text = if (photos.isChecked) {
            "Sends a small screenshot with each question, so the AI sees pictures and picture-only " +
                "answers. Uses about 1,000 more tokens per question and is a bit slower. " +
                "Model: ${vm.ifBlank { "picked automatically" }}"
        } else "Off: only the text on screen is sent (fastest, fewest tokens)."

        val overlayOk = Settings.canDrawOverlays(this)
        setPermRow(permOverlay, permOverlayButton, "Display over other apps", overlayOk)

        permTapRow.visibility = if (autoTap) View.VISIBLE else View.GONE
        val tapOk = isTapServiceEnabled()
        permTapHint.visibility = if (autoTap && !tapOk) View.VISIBLE else View.GONE
        setPermRow(permTap, permTapButton, "Auto-tap (Accessibility)", tapOk)
    }

    private fun setPermRow(label: TextView, button: MaterialButton, name: String, ok: Boolean) {
        label.text = if (ok) "✓  $name" else "✗  $name"
        label.setTextColor(ContextCompat.getColor(this, if (ok) R.color.good else R.color.bad))
        button.visibility = if (ok) View.INVISIBLE else View.VISIBLE
    }

    private fun refreshUsage() {
        val l = prefs.limits()
        val now = System.currentTimeMillis()

        fun bar(
            remaining: Long?, limit: Long?, resetAt: Long?, unit: String,
            text: TextView, progress: LinearProgressIndicator, reset: TextView,
        ) {
            // If the reset time has passed, the allowance has refilled.
            val left = if (resetAt != null && resetAt <= now && limit != null) limit else remaining
            if (left == null || limit == null || limit <= 0) {
                text.text = "–"
                progress.setProgressCompat(0, false)
                reset.text = if (l == null) "Tap Refresh or answer a question to see your limits" else ""
                return
            }
            val pct = ((left * 100) / limit).toInt().coerceIn(0, 100)
            text.text = "%,d / %,d".format(left, limit)
            progress.setProgressCompat(pct, true)
            progress.setIndicatorColor(
                ContextCompat.getColor(
                    this, when {
                        pct > 40 -> R.color.good
                        pct > 10 -> R.color.warn
                        else -> R.color.bad
                    }
                )
            )
            reset.text = when {
                resetAt == null -> ""
                resetAt <= now -> "Fully refilled"
                left >= limit -> "Full"
                else -> "Refills in ${RateLimits.formatDuration(resetAt - now)} · $unit"
            }
        }

        bar(l?.requestsRemaining, l?.requestsLimit, l?.requestsResetAt, "daily request limit",
            requestsText, requestsProgress, requestsReset)
        bar(l?.tokensRemaining, l?.tokensLimit, l?.tokensResetAt, "per-minute token limit",
            tokensText, tokensProgress, tokensReset)

        answeredToday.text = prefs.answeredToday.toString()
        answeredTotal.text = prefs.answeredTotal.toString()
        val last = prefs.lastAnswer
        lastAnswer.text = if (last != null && prefs.lastAnswerAt > 0)
            "Last answer: “$last” · ${RateLimits.formatAgo(prefs.lastAnswerAt)}" else "No answers yet"
        usageUpdated.text = if (l != null) "Limits from Groq, updated ${RateLimits.formatAgo(l.updatedAt)}" else ""
    }

    private fun isTapServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(this, TapService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_CAPTURE = 1
        private const val REQ_NOTIF = 2
    }
}
