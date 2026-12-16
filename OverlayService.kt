package com.friends.chessassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

class OverlayService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var engine: StockfishEngine

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var latest: Image? = null
    private var screenW = 0
    private var screenH = 0

    private lateinit var bubble: TextView
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var menu: LinearLayout
    private lateinit var menuParams: WindowManager.LayoutParams
    private lateinit var arrowView: ArrowView
    private lateinit var resultText: TextView
    private lateinit var sideBtn: Button
    private lateinit var accLabel: TextView
    private var calibView: CalibrationView? = null
    private var menuOpen = false
    private var templates: Templates? = null
    private var started = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (started) return START_NOT_STICKY
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        engine = StockfishEngine(this)
        templates = Templates.load(File(filesDir, "templates.bin"))
        startForegroundCompat()
        setupProjection(code, data)
        setupOverlay()
        worker.execute { engine.ensureStarted() }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("assist", "Assistant", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "assist")
            .setContentTitle("Chess Assistant")
            .setContentText("Running")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun setupProjection(code: Int, data: Intent) {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)

        val m = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(m)
        screenW = m.widthPixels
        screenH = m.heightPixels

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 3)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) {
                latest?.close()
                latest = img
            }
        }, main)
        virtualDisplay = p.createVirtualDisplay(
            "chess-cap", screenW, screenH, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, null
        )
    }

    private fun grabBitmap(): Bitmap? {
        val img = latest ?: return null
        return try {
            val plane = img.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * img.width
            val bmp = Bitmap.createBitmap(
                img.width + rowPadding / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888
            )
            bmp.copyPixelsFromBuffer(plane.buffer)
            if (rowPadding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
        } catch (e: Exception) {
            null
        }
    }

    private fun setHidden(h: Boolean) {
        bubble.visibility = if (h) View.INVISIBLE else View.VISIBLE
        menu.visibility = if (h) View.INVISIBLE else if (menuOpen) View.VISIBLE else View.GONE
        arrowView.visibility = if (h) View.INVISIBLE else View.VISIBLE
    }

    /** Hides our overlays, waits for a fresh frame, then returns the screen bitmap. */
    private fun capture(cb: (Bitmap?) -> Unit) {
        setHidden(true)
        main.postDelayed({
            val bmp = grabBitmap()
            setHidden(false)
            cb(bmp)
        }, 300)
    }

    private fun params(w: Int, h: Int, touchable: Boolean = true): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun setupOverlay() {
        arrowView = ArrowView(this)
        wm.addView(arrowView, params(screenW, screenH, touchable = false))

        menu = buildMenu()
        menu.visibility = View.GONE
        menuParams = params(dp(290), WindowManager.LayoutParams.WRAP_CONTENT)
        menuParams.x = dp(12)
        menuParams.y = dp(140)
        wm.addView(menu, menuParams)

        bubble = TextView(this).apply {
            text = "♞"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC3F51B5.toInt())
            }
        }
        bubbleParams = params(dp(52), dp(52))
        bubbleParams.x = dp(8)
        bubbleParams.y = dp(80)
        wm.addView(bubble, bubbleParams)

        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = bubbleParams.x; sy = bubbleParams.y
                    tx = e.rawX; ty = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt()
                    val dy = (e.rawY - ty).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        bubbleParams.x = sx + dx
                        bubbleParams.y = sy + dy
                        wm.updateViewLayout(bubble, bubbleParams)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) toggleMenu()
            }
            true
        }
    }

    private fun toggleMenu() {
        menuOpen = !menuOpen
        if (menuOpen) {
            menuParams.x = bubbleParams.x.coerceIn(0, maxOf(0, screenW - dp(290)))
            menuParams.y = bubbleParams.y + dp(60)
            wm.updateViewLayout(menu, menuParams)
        }
        menu.visibility = if (menuOpen) View.VISIBLE else View.GONE
    }

    private fun iPlayWhite() = prefs.getBoolean("white", true)

    private fun buildMenu(): LinearLayout {
        val m = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                setColor(0xEE1E1E1E.toInt())
                cornerRadius = dp(16).toFloat()
            }
        }

        sideBtn = Button(this).apply {
            text = if (iPlayWhite()) "ألعب بـ: ⚪ الأبيض" else "ألعب بـ: ⚫ الأسود"
            setOnClickListener {
                val w = !iPlayWhite()
                prefs.edit().putBoolean("white", w).apply()
                text = if (w) "ألعب بـ: ⚪ الأبيض" else "ألعب بـ: ⚫ الأسود"
                resultText.text = "غيّرتي الجهة، اعملي معايرة تاني."
            }
        }
        m.addView(sideBtn)

        accLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, dp(6), 0, 0)
        }
        val acc = prefs.getInt("acc", 70)
        accLabel.text = "الدقة: $acc%"
        m.addView(accLabel)
        m.addView(SeekBar(this).apply {
            max = 100
            progress = acc
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    accLabel.text = "الدقة: $p%"
                    prefs.edit().putInt("acc", p).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = "📐 معايرة"
            setOnClickListener { startCalibration() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply {
            text = "🔍 حلّل"
            setOnClickListener { analyze() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        m.addView(row)

        resultText = TextView(this).apply {
            setTextColor(0xFFFFEB3B.toInt())
            textSize = 16f
            text = "اعملي معايرة مرة، وبعدها اضغطي حلّل في دورك."
            setPadding(0, dp(6), 0, dp(6))
        }
        m.addView(resultText)

        m.addView(Button(this).apply {
            text = "إغلاق"
            setOnClickListener { stopSelf() }
        })
        return m
    }

    // ---------- calibration ----------

    private fun loadRect(): RectF? {
        if (!prefs.contains("l")) return null
        return RectF(
            prefs.getFloat("l", 0f), prefs.getFloat("t", 0f),
            prefs.getFloat("r", 0f), prefs.getFloat("b", 0f)
        )
    }

    private fun defaultRect(): RectF {
        val w = screenW * 0.94f
        val left = screenW * 0.03f
        val top = (screenH - w) / 2f
        return RectF(left, top, left + w, top + w)
    }

    private fun startCalibration() {
        menuOpen = false
        menu.visibility = View.GONE
        val cv = CalibrationView(
            this, loadRect() ?: defaultRect(),
            onSave = { r -> finishCalibration(r) },
            onCancel = { removeCalib() }
        )
        calibView = cv
        wm.addView(cv, params(screenW, screenH, touchable = true))
    }

    private fun removeCalib() {
        calibView?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        calibView = null
    }

    private fun finishCalibration(r: RectF) {
        removeCalib()
        prefs.edit().putFloat("l", r.left).putFloat("t", r.top)
            .putFloat("r", r.right).putFloat("b", r.bottom).apply()
        val flipped = !iPlayWhite()
        capture { bmp ->
            if (bmp == null) {
                toast("ما قدرتش أصوّر الشاشة، جرّبي تاني")
                return@capture
            }
            worker.execute {
                val tpl = BoardRecognizer.learn(bmp, r, flipped)
                val board = BoardRecognizer.recognize(bmp, r, tpl)
                val bad = BoardRecognizer.mismatches(board, flipped)
                if (bad <= 2) {
                    tpl.save(File(filesDir, "templates.bin"))
                    templates = tpl
                    main.post {
                        resultText.text = "المعايرة تمت ✔ ($bad أخطاء)"
                        toast("المعايرة تمت ✔")
                    }
                } else {
                    main.post {
                        resultText.text = "المعايرة مش مظبوطة ($bad مربع غلط). تأكدي إن القطع في وضع البداية واختيار الأبيض/الأسود صح، وظبّطي الإطار."
                        toast("المعايرة فشلت، جرّبي تاني")
                    }
                }
            }
        }
    }

    // ---------- analysis ----------

    private fun analyze() {
        val rect = loadRect()
        val tpl = templates
        if (rect == null || tpl == null) {
            resultText.text = "اعملي معايرة الأول 📐"
            return
        }
        val white = iPlayWhite()
        val flipped = !white
        val acc = prefs.getInt("acc", 70)
        resultText.text = "بحلل..."
        arrowView.clear()
        capture { bmp ->
            if (bmp == null) {
                resultText.text = "ما قدرتش أصوّر الشاشة"
                return@capture
            }
            worker.execute {
                val board = BoardRecognizer.recognize(bmp, rect, tpl)
                val fen = BoardRecognizer.toFen(board, flipped, white)
                if (fen == null) {
                    main.post { resultText.text = "ما قدرتش أقرا الرقعة. نضّفي أي تحديد على القطع وجرّبي تاني." }
                    return@execute
                }
                val mv = engine.bestMove(fen, acc)
                if (mv == null || mv.length < 4) {
                    main.post { resultText.text = "المحرك ما ردّش (الرقعة ممكن اتقرت غلط)." }
                    return@execute
                }
                val f1 = mv[0] - 'a'
                val r1 = mv[1] - '1'
                val f2 = mv[2] - 'a'
                val r2 = mv[3] - '1'
                val cw = rect.width() / 8f
                val ch = rect.height() / 8f
                fun cx(f: Int) = rect.left + ((if (flipped) 7 - f else f) + 0.5f) * cw
                fun cy(r: Int) = rect.top + ((if (flipped) r else 7 - r) + 0.5f) * ch
                main.post {
                    resultText.text = "أحسن نقلة: ${mv.substring(0, 2)} → ${mv.substring(2, 4)}"
                    arrowView.setArrow(cx(f1), cy(r1), cx(f2), cy(r2), minOf(cw, ch))
                    main.postDelayed({ arrowView.clear() }, 8000)
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        removeCalib()
        try { wm.removeView(arrowView) } catch (e: Exception) { }
        try { wm.removeView(menu) } catch (e: Exception) { }
        try { wm.removeView(bubble) } catch (e: Exception) { }
        latest?.close()
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        if (started) engine.stop()
        worker.shutdownNow()
        super.onDestroy()
    }
}
