package com.kqtff.kahoothelper

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Foreground service that owns the screen capture and the floating button.
 * Tap the button -> grab the current screen -> OCR -> ask Groq -> highlight or tap the answer.
 */
class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private val recognizers = mutableMapOf<String, TextRecognizer>()

    /** One recognizer per script; the non-Latin ones also read Latin letters. */
    private fun recognizerFor(lang: String): TextRecognizer = recognizers.getOrPut(lang) {
        when (lang) {
            "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val imageLock = Any()
    private var latestImage: Image? = null
    private var screenW = 0
    private var screenH = 0

    private var bubble: ImageView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var highlight: View? = null
    private val hideHighlight = Runnable { removeHighlight() }
    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Must be in the foreground (type mediaProjection) before getMediaProjection on Android 10+.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(resultCode, data)
        if (mp == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)

        startCapture()
        showBubble()
        running = true
        val prefs = Prefs(this)
        prefs.sp.registerOnSharedPreferenceChangeListener(prefsListener)
        setAutoDetect(prefs.autoDetect, announce = false)
        return START_NOT_STICKY
    }

    // ---------- Screen capture ----------

    private fun realScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        // 3 buffers: one we keep as "latest" plus room for acquireLatestImage to work.
        return ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (e: IllegalStateException) { null }
                if (img != null) synchronized(imageLock) {
                    latestImage?.close()
                    latestImage = img
                }
            }, captureHandler)
        }
    }

    private fun startCapture() {
        val t = HandlerThread("capture").also { it.start() }
        captureThread = t
        captureHandler = Handler(t.looper)

        val (w, h) = realScreenSize()
        screenW = w
        screenH = h
        val r = newReader(w, h)
        reader = r
        virtualDisplay = projection?.createVirtualDisplay(
            "kahoot-helper", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, captureHandler
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Screen rotated: resize the capture so coordinates still match the screen.
        val vd = virtualDisplay ?: return
        val (w, h) = realScreenSize()
        if (w == screenW && h == screenH) return
        val old = reader
        val r = newReader(w, h)
        vd.resize(w, h, resources.displayMetrics.densityDpi)
        vd.surface = r.surface
        reader = r
        synchronized(imageLock) {
            latestImage?.close()
            latestImage = null
        }
        old?.close()
        screenW = w
        screenH = h
    }

    /** Copies the most recent frame into a Bitmap, or null if none arrived yet. */
    private fun grabScreen(): Bitmap? = synchronized(imageLock) {
        val img = latestImage ?: return null
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * img.width
        val buffer = plane.buffer.also { it.rewind() }
        val padded = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (rowPadding == 0) padded else Bitmap.createBitmap(padded, 0, 0, img.width, img.height).also { padded.recycle() }
    }

    // ---------- Floating button ----------

    private fun overlayType() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val size = (56 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = (screenH * 0.45).toInt()
        }
        val view = ImageView(this).apply {
            setImageResource(R.drawable.bubble)
            contentDescription = "Answer with AI"
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressed = false
        val longPress = Runnable {
            longPressed = true
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            val prefs = Prefs(this)
            prefs.autoDetect = !prefs.autoDetect // the prefs listener switches the mode
        }
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                    longPressed = false
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        main.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (!dragging && !longPressed) onBubbleTapped()
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longPress)
            }
            true
        }
        wm.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    private fun setBusy(b: Boolean) {
        busy = b
        bubble?.alpha = if (b) 0.4f else 1f
    }

    // ---------- Main flow ----------

    private fun onBubbleTapped() {
        if (busy) return
        val prefs = Prefs(this)
        if (prefs.apiKey.isBlank()) {
            showMessage("Add your Groq API key in the Kahoot Helper app first.", isError = true)
            return
        }
        setBusy(true)
        removeHighlight()
        // Give the screen a moment to redraw without our old highlight before grabbing it.
        main.postDelayed({ captureAndAnswer(prefs) }, 350)
    }

    private fun captureAndAnswer(prefs: Prefs) {
        val bmp = grabScreen()
        if (bmp == null) {
            setBusy(false)
            showMessage("No screen image yet. Wait a second and try again.", isError = true)
            return
        }
        val w = bmp.width
        val h = bmp.height
        val photo = if (prefs.usePhotos) shrink(bmp) else null
        readText(prefs, bmp,
            onSuccess = { blocks ->
                if (blocks.isEmpty() && photo == null) {
                    setBusy(false)
                    showMessage(
                        "No text found on screen. If the quiz isn't in English, pick its language in the app.",
                        isError = true
                    )
                } else {
                    // Don't ask again automatically about the screen we just answered by hand.
                    lastHandledSig = signature(blocks)
                    showThinking()
                    askAi(prefs, blocks, w, h, auto = false, photo = photo)
                }
            },
            onFailure = { e ->
                photo?.recycle()
                setBusy(false)
                showMessage("Text recognition failed: ${e.message}", isError = true)
            })
    }

    /** OCR the bitmap (recycled afterwards) into numbered text blocks. */
    private fun readText(
        prefs: Prefs, bmp: Bitmap, onSuccess: (List<TextBlock>) -> Unit, onFailure: (Exception) -> Unit,
    ) {
        recognizerFor(prefs.ocrLanguage).process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                bmp.recycle()
                val blocks = result.textBlocks.mapNotNull { b ->
                    val box = b.boundingBox ?: return@mapNotNull null
                    val text = b.text.trim()
                    if (text.isEmpty()) null else box to text
                }.mapIndexed { i, (box, text) -> TextBlock(i, text, box) }
                onSuccess(blocks)
            }
            .addOnFailureListener { e ->
                bmp.recycle()
                onFailure(e)
            }
    }

    private fun showThinking() =
        showPanel(null, "Thinking…", "Asking the AI about this question", null, HighlightView.Kind.INFO, 30_000)

    // ---------- Auto-detect ----------

    private var autoOn = false
    private var lastHandledSig: Set<String>? = null
    private var pendingSig: Set<String>? = null
    private val autoTick = Runnable { autoScan() }

    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == Prefs.KEY_AUTO_DETECT) main.post { setAutoDetect(sp.getBoolean(Prefs.KEY_AUTO_DETECT, false), announce = true) }
    }

    private fun setAutoDetect(on: Boolean, announce: Boolean) {
        if (on == autoOn && !announce) return
        autoOn = on
        bubble?.setImageResource(if (on) R.drawable.bubble_auto else R.drawable.bubble)
        main.removeCallbacks(autoTick)
        lastHandledSig = null
        pendingSig = null
        if (on) main.postDelayed(autoTick, 600)
        if (announce) {
            Toast.makeText(
                this,
                if (on) "Auto-detect ON: new questions are answered by themselves" else "Auto-detect OFF",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun scheduleScan(delayMs: Long = AUTO_INTERVAL_MS) {
        main.removeCallbacks(autoTick)
        if (autoOn) main.postDelayed(autoTick, delayMs)
    }

    /**
     * One auto-detect step: read the screen; if it shows a new question with its answers, and the
     * same screen is still there on the next step (so it has finished animating in), ask the AI.
     */
    private fun autoScan() {
        if (!autoOn) return
        val prefs = Prefs(this)
        // Pause while working, or while our own card is on screen (its text would confuse the reader).
        if (busy || highlight != null || prefs.apiKey.isBlank()) {
            scheduleScan()
            return
        }
        val bmp = grabScreen() ?: run { scheduleScan(); return }
        val w = bmp.width
        val h = bmp.height
        // Kept only if this scan ends up asking the AI.
        val photo = if (prefs.usePhotos) shrink(bmp) else null
        readText(prefs, bmp,
            onSuccess = { blocks ->
                if (!autoOn || busy || highlight != null) {
                    photo?.recycle()
                    scheduleScan()
                    return@readText
                }
                val sig = signature(blocks)
                val handled = lastHandledSig
                val pending = pendingSig
                when {
                    !looksLikeQuestion(blocks, h, photo != null) -> pendingSig = null
                    handled != null && similar(handled, sig) -> pendingSig = null
                    pending == null || !similar(pending, sig) -> pendingSig = sig
                    else -> {
                        lastHandledSig = sig
                        pendingSig = null
                        setBusy(true)
                        showThinking()
                        askAi(prefs, blocks, w, h, auto = true, photo = photo)
                        return@readText // askAi schedules the next scan when it's done
                    }
                }
                photo?.recycle()
                scheduleScan()
            },
            onFailure = {
                photo?.recycle()
                scheduleScan()
            })
    }

    /** Text that identifies a screen, ignoring things that tick (timer, score). */
    private fun signature(blocks: List<TextBlock>): Set<String> =
        blocks.map { it.text.lowercase().replace(Regex("\\s+"), " ").trim() }
            .filter { t -> t.length >= 2 && t.any { it.isLetter() } }
            .toSet()

    private fun similar(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() && b.isEmpty()) return true
        val inter = a.intersect(b).size.toDouble()
        val union = a.union(b).size.toDouble()
        return inter / union >= 0.6
    }

    /** A question screen has some text up top and at least two answer tiles in the lower part. */
    private fun looksLikeQuestion(blocks: List<TextBlock>, screenH: Int, withPhotos: Boolean): Boolean {
        val meaningful = blocks.filter { b -> b.text.trim().length >= 1 && b.text.any { it.isLetterOrDigit() } }
        if (withPhotos) {
            // Answer tiles may be pictures, so only ask for a question near the top and something below it.
            val upper = meaningful.count { it.box.centerY() < screenH * 0.75 }
            return meaningful.size >= 2 && upper >= 1
        }
        if (meaningful.size < 3) return false
        val lower = meaningful.count { it.box.centerY() > screenH * 0.45 }
        return lower >= 2
    }

    /** A smaller copy of the screenshot for photo reading (fewer tokens, faster upload). */
    private fun shrink(bmp: Bitmap): Bitmap {
        val targetW = 720
        if (bmp.width <= targetW) return bmp.copy(Bitmap.Config.ARGB_8888, false)
        val h = (bmp.height.toLong() * targetW / bmp.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, targetW, h, true)
    }

    private fun toJpegBase64(bmp: Bitmap): String {
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    private fun askAi(prefs: Prefs, blocks: List<TextBlock>, w: Int, h: Int, auto: Boolean, photo: Bitmap? = null) {
        val client = GroqClient(prefs.apiKey, prefs.model)
        val autoTap = prefs.autoTap
        network.execute {
            val image = photo?.let { p -> runCatching { toJpegBase64(p) }.getOrNull().also { p.recycle() } }
            val result = runCatching { client.answer(blocks, w, h, image, prefs.visionModel) }
            client.usedVisionModel?.let { if (it != prefs.visionModel) prefs.visionModel = it }
            // Remember a replacement model if the saved one was retired.
            if (result.isSuccess && client.usedModel != prefs.model) prefs.model = client.usedModel
            client.lastLimits?.let { prefs.saveLimits(it) }
            result.getOrNull()?.let { if (it.answerText.isNotBlank()) prefs.recordAnswer(it.answerText) }
            val footer = usageLine(client.lastLimits)
            main.post {
                setBusy(false)
                val ans = result.getOrNull()
                when {
                    // Auto-detect guessed wrong (not a question screen): stay quiet.
                    auto && ans != null && ans.answerId < 0 && ans.tapX == null -> removeHighlight()
                    ans != null -> handleAnswer(ans, blocks, autoTap, footer)
                    else -> showMessage(result.exceptionOrNull()?.message ?: "Request failed", isError = true)
                }
                if (auto) scheduleScan()
            }
        }
    }

    /** "1,234 of 1,000 requests left today", or null if Groq sent no limits. */
    private fun usageLine(l: RateLimits?): String? {
        val left = l?.requestsRemaining ?: return null
        val limit = l.requestsLimit
        return if (limit != null) "%,d of %,d requests left".format(left, limit) else "%,d requests left".format(left)
    }

    private fun handleAnswer(ans: AiAnswer, blocks: List<TextBlock>, autoTap: Boolean, footer: String?) {
        val block = blocks.firstOrNull { it.id == ans.answerId }
        // Photo reading: a picture tile has no text block, so use the position the AI gave.
        val box: Rect? = block?.box ?: run {
            val x = ans.tapX ?: return@run null
            val y = ans.tapY ?: return@run null
            val cx = (x / 100f * screenW).toInt()
            val cy = (y / 100f * screenH).toInt()
            val hw = screenW / 5
            val hh = screenH / 16
            Rect(cx - hw, cy - hh, cx + hw, cy + hh)
        }
        if (box == null) {
            val why = ans.explanation.ifBlank { "Couldn't find the answer options on screen." }
            if (ans.answerText.isNotBlank()) {
                showPanel(null, ans.answerText, "Couldn't find this option on screen. $why", footer, HighlightView.Kind.INFO)
            } else {
                showPanel(null, "No answer", why, footer, HighlightView.Kind.ERROR)
            }
            return
        }

        val title = ans.answerText.ifBlank { block?.text ?: "This one" }
        val body = ans.explanation.takeIf { it.isNotBlank() }

        if (!autoTap) {
            showPanel(box, title, body, footer, HighlightView.Kind.ANSWER)
            return
        }
        val tapper = TapService.instance
        if (tapper == null) {
            showPanel(
                box, title, "Auto-tap is off: turn on Kahoot Helper in Accessibility settings.",
                footer, HighlightView.Kind.ANSWER
            )
            return
        }
        tapper.tap(box.exactCenterX(), box.exactCenterY()) { ok ->
            main.post {
                if (ok) showPanel(box, title, listOfNotNull("Tapped for you.", body).joinToString(" "), footer, HighlightView.Kind.ANSWER)
                else showPanel(box, title, "Auto-tap failed, tap it yourself.", footer, HighlightView.Kind.ANSWER)
            }
        }
    }

    // ---------- Highlight / messages ----------

    private fun showMessage(text: String, isError: Boolean) =
        showPanel(null, if (isError) "Problem" else "Info", text, null,
            if (isError) HighlightView.Kind.ERROR else HighlightView.Kind.INFO)

    private fun showPanel(
        target: Rect?, title: String, body: String?, footer: String?, kind: HighlightView.Kind,
        durationMs: Long = when {
            kind == HighlightView.Kind.ERROR -> 5000
            autoOn -> 4000
            else -> 9000
        },
    ) {
        removeHighlight()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Android 12+ only lets touches pass through an overlay of another app if it is at most 80% opaque.
            alpha = 0.8f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val v = HighlightView(this, target, title, body, footer, kind)
        try {
            wm.addView(v, params)
            highlight = v
            main.postDelayed(hideHighlight, durationMs)
        } catch (e: Exception) {
            Toast.makeText(this, listOfNotNull(title, body).joinToString("\n"), Toast.LENGTH_LONG).show()
        }
    }

    private fun removeHighlight() {
        main.removeCallbacks(hideHighlight)
        highlight?.let { runCatching { wm.removeView(it) } }
        highlight = null
    }

    // ---------- Notification / cleanup ----------

    private fun buildNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Floating button", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setSmallIcon(R.drawable.bolt)
            .setContentTitle("Kahoot Helper is running")
            .setContentText("Tap ⚡ on a question. Long-press ⚡ for auto-detect.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(autoTick)
        autoOn = false
        Prefs(this).sp.unregisterOnSharedPreferenceChangeListener(prefsListener)
        removeHighlight()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        virtualDisplay?.release()
        virtualDisplay = null
        synchronized(imageLock) {
            latestImage?.close()
            latestImage = null
        }
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        captureThread?.quitSafely()
        network.shutdownNow()
        recognizers.values.forEach { it.close() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val ACTION_STOP = "com.kqtff.kahoothelper.STOP"
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 1
        private const val AUTO_INTERVAL_MS = 700L

        @Volatile
        var running = false

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
