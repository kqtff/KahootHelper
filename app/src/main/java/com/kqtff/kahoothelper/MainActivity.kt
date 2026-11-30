package com.kqtff.kahoothelper

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.ArrayAdapter
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var apiKey: EditText
    private lateinit var model: EditText
    private lateinit var mode: RadioGroup
    private lateinit var ocrLanguage: Spinner
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        apiKey = findViewById(R.id.apiKey)
        model = findViewById(R.id.model)
        mode = findViewById(R.id.mode)
        status = findViewById(R.id.status)
        ocrLanguage = findViewById(R.id.ocrLanguage)
        ocrLanguage.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Prefs.OCR_LABELS)
        ocrLanguage.setSelection(Prefs.OCR_CODES.indexOf(prefs.ocrLanguage).coerceAtLeast(0))

        apiKey.setText(prefs.apiKey)
        model.setText(prefs.model)
        findViewById<RadioButton>(if (prefs.autoTap) R.id.modeAutoTap else R.id.modeHighlight).isChecked = true
        mode.setOnCheckedChangeListener { _, _ ->
            save()
            refreshStatus()
        }

        findViewById<Button>(R.id.accessibilityButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.startButton).setOnClickListener { start() }
        findViewById<Button>(R.id.stopButton).setOnClickListener {
            OverlayService.stop(this)
            status.postDelayed({ refreshStatus() }, 300)
        }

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
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun save() {
        prefs.apiKey = apiKey.text.toString()
        prefs.model = model.text.toString()
        prefs.autoTap = mode.checkedRadioButtonId == R.id.modeAutoTap
        prefs.ocrLanguage = Prefs.OCR_CODES[ocrLanguage.selectedItemPosition.coerceIn(0, Prefs.OCR_CODES.size - 1)]
    }

    private fun start() {
        save()
        if (prefs.apiKey.isBlank()) {
            toast("Paste your Groq API key first (console.groq.com/keys).")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then come back and tap Start again.")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        if (OverlayService.running) {
            toast("Already running. Open Kahoot and tap the purple button.")
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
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
        toast("Started. Open Kahoot and tap the purple button on a question.")
        status.postDelayed({ refreshStatus() }, 500)
    }

    private fun isTapServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(this, TapService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun refreshStatus() {
        val lines = mutableListOf<String>()
        lines += if (OverlayService.running) "● Running" else "○ Not running"
        lines += if (Settings.canDrawOverlays(this)) "✓ Display over other apps: allowed"
        else "✗ Display over other apps: not allowed yet (Start will ask)"
        if (mode.checkedRadioButtonId == R.id.modeAutoTap) {
            lines += if (isTapServiceEnabled()) "✓ Auto-tap accessibility: on"
            else "✗ Auto-tap accessibility: off. Use the button above. If Android says the setting is " +
                "restricted: App info → ⋮ → Allow restricted settings, then try again."
        }
        status.text = lines.joinToString("\n")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_CAPTURE = 1
        private const val REQ_NOTIF = 2
    }
}
