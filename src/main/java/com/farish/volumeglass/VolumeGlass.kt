package com.farish.volumeglass

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.hypot

/* ============================== Layar awal ============================== */
class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            startForegroundService(Intent(this, OverlayService::class.java))
        }
        finish()
    }
}

/* ===================== Tampilan panel: liquid glass ===================== */
class PanelView(c: Context) : View(c) {
    private val d = resources.displayMetrics.density
    private val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val inkRgb = if (dark) 0xFFFFFF else 0x1C1C1E

    private fun white(a: Float) = Color.argb((a * 255).toInt(), 255, 255, 255)
    private fun ink(a: Float) = (((a.coerceIn(0f, 1f) * 255).toInt()) shl 24) or inkRgb
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val hair = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = d; color = Color.argb(if (dark) 0 else 40, 0, 0, 0)
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f * d; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val clip = Path()

    var vol = 0f
    var level = 0
    var leftSide = false
    var open = 0f
        set(v) { field = v; invalidate() }
    var bar = 0f
        set(v) { field = v; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val wf = w.toFloat(); val hf = h.toFloat()
        body.shader = LinearGradient(0f, 0f, 0f, hf,
            if (dark) Color.argb(128, 80, 80, 92) else white(.40f),
            if (dark) Color.argb(87, 24, 24, 30) else white(.18f), Shader.TileMode.CLAMP)
        glow.shader = RadialGradient(wf * .3f, 0f, hf * .55f,
            intArrayOf(white(if (dark) .26f else .60f), white(0f)), null, Shader.TileMode.CLAMP)
        sheen.shader = LinearGradient(0f, 0f, wf, hf * .9f,
            intArrayOf(white(if (dark) .12f else .30f), white(0f)), floatArrayOf(0f, .38f), Shader.TileMode.CLAMP)
        val k = if (dark) .6f else .95f
        rim.shader = LinearGradient(0f, 0f, wf, hf,
            intArrayOf(white(k), white(k * .12f), white(k * .1f), white(k * .7f)),
            floatArrayOf(0f, .38f, .62f, 1f), Shader.TileMode.CLAMP)
    }

    private fun icon(c: Canvas, cx: Float, cy: Float, plus: Boolean, s: Float, a: Float) {
        p.color = ink(a); p.strokeWidth = 3.2f * d
        c.drawLine(cx - s, cy, cx + s, cy, p)
        if (plus) c.drawLine(cx, cy - s, cx, cy + s, p)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2
        val r = 28 * d

        // kaca
        rect.set(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d)
        c.drawRoundRect(rect, r, r, body)
        c.drawRoundRect(rect, r, r, glow)
        c.drawRoundRect(rect, r, r, sheen)
        c.drawRoundRect(rect, r, r, rim)
        c.drawRoundRect(rect, r, r, hair)

        // plus & minus: muncul saat dibuka, menjauh + mengecil + meredup saat bar tampil
        val o = open.coerceIn(0f, 1f)
        val sc = lerp(.4f, 1f, o) * (1f - .14f * bar)
        val a = o * (1f - .4f * bar)
        val s = 9 * d * sc
        icon(c, cx, lerp(36 * d, 26 * d, bar), true, s, a)
        icon(c, cx, lerp(96 * d, 106 * d, bar), false, s, a)

        // garis: tepi -> pemisah tengah -> bar volume
        val x0 = if (leftSide) w - 9 * d else 5 * d
        val lx = lerp(x0, 16 * d, open)
        val lw = lerp(4 * d, 32 * d, open)
        val ly = lerp(48 * d, lerp(64.4f * d, 73 * d, bar), open)
        val lh = lerp(36 * d, lerp(3.2f * d, 10 * d, bar), open)
        val lr = minOf(lw, lh) / 2
        fillP.color = ink(lerp(.85f, lerp(.45f, .25f, bar), o))
        rect.set(lx, ly, lx + lw, ly + lh)
        c.drawRoundRect(rect, lr, lr, fillP)

        if (bar > 0f) {
            c.save()
            clip.rewind(); clip.addRoundRect(rect, lr, lr, Path.Direction.CW); c.clipPath(clip)
            fillP.color = ink(bar)
            c.drawRect(lx, ly, lx + lw * vol, ly + lh, fillP)
            c.restore()
            txt.color = ink(bar)
            c.drawText("$level", cx, ly - 8 * d, txt)
        }
    }
}

/* ====================== Layanan overlay di atas layar ===================== */
class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var view: PanelView
    private lateinit var lp: WindowManager.LayoutParams
    private val h = Handler(Looper.getMainLooper())
    private val ease = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)

    private var expanded = false
    private var right = true
    private var moved = false
    private var x0 = 0f; private var y0 = 0f; private var sx = 0; private var sy = 0
    private var downY = 0f
    private var repeated = false

    private val d get() = resources.displayMetrics.density
    private val W get() = (64 * d).toInt()
    private val H get() = (132 * d).toInt()
    private val T get() = (14 * d).toInt()
    private val M get() = (6 * d).toInt()
    private val sw get() = resources.displayMetrics.widthPixels
    private val sh get() = resources.displayMetrics.heightPixels
    private fun onX() = if (right) sw - W - M else M
    private fun offX() = if (right) sw - T else T - W
    private fun hiddenShift() = (offX() - onX()).toFloat()

    private val autoHide = Runnable { setExpanded(false) }
    private val barOff = Runnable {
        ObjectAnimator.ofFloat(view, "bar", view.bar, 0f).setDuration(400).start()
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vg", "Volume Glass", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "vg")
            .setContentTitle("Volume Glass aktif")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off).build())

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        view = PanelView(this)
        lp = WindowManager.LayoutParams(W, H,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = offX(); y = sh / 2 - H / 2          // awal: tengah-kanan, bersembunyi
        }
        view.setOnTouchListener { _, e -> touch(e) }
        wm.addView(view, lp)
    }

    private fun touch(e: MotionEvent): Boolean {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY; sx = lp.x; sy = lp.y; moved = false
                downY = e.y; repeated = false
                h.removeCallbacks(autoHide)
                if (expanded) h.postDelayed(holdStart, 350)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - x0; val dy = e.rawY - y0
                if (!moved && hypot(dx, dy) > slop) { moved = true; stopHold() }
                if (moved) {
                    lp.x = (sx + dx).toInt(); lp.y = (sy + dy).toInt().coerceIn(0, sh - H)
                    wm.updateViewLayout(view, lp)
                }
            }
            MotionEvent.ACTION_UP -> { stopHold(); if (moved) snap() else tap() }
            MotionEvent.ACTION_CANCEL -> stopHold()
        }
        return true
    }

    private fun snap() {
        right = lp.x + W / 2 > sw / 2
        view.leftSide = !right
        val target = if (expanded) onX() else offX()
        ValueAnimator.ofInt(lp.x, target).apply {
            duration = 320; interpolator = OvershootInterpolator(0.8f)
            addUpdateListener { lp.x = it.animatedValue as Int; wm.updateViewLayout(view, lp) }
        }.start()
        if (expanded) h.postDelayed(autoHide, 3000)
    }

    private fun stepVol(up: Boolean) {
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        view.level = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        view.vol = view.level.toFloat() / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        view.invalidate()
        h.removeCallbacks(barOff)
        if (view.bar < 1f) ObjectAnimator.ofFloat(view, "bar", view.bar, 1f).setDuration(220).start()
        h.postDelayed(barOff, 1500)
    }

    private val repeat = object : Runnable {
        override fun run() { stepVol(downY < view.height / 2); h.postDelayed(this, 110) }
    }
    private val holdStart = Runnable { repeated = true; repeat.run() }
    private fun stopHold() { h.removeCallbacks(holdStart); h.removeCallbacks(repeat) }

    private fun tap() {
        if (!expanded) { setExpanded(true); return }
        if (!repeated) stepVol(downY < view.height / 2)
        h.removeCallbacks(autoHide); h.postDelayed(autoHide, 3000)
    }

    /** Geser pakai translationX (GPU); window baru dipindah setelah animasi selesai. */
    private fun setExpanded(e: Boolean) {
        h.removeCallbacks(autoHide)
        expanded = e
        view.leftSide = !right
        ObjectAnimator.ofFloat(view, "open", view.open, if (e) 1f else 0f).apply {
            duration = if (e) 560 else 380
            interpolator = if (e) OvershootInterpolator(0.9f) else ease
        }.start()
        if (e) {
            lp.x = onX(); view.translationX = hiddenShift(); wm.updateViewLayout(view, lp)
            view.animate().translationX(0f).setDuration(480)
                .setInterpolator(OvershootInterpolator(0.8f)).start()
            h.postDelayed(autoHide, 3000)
        } else {
            view.animate().translationX(hiddenShift()).setDuration(380).setInterpolator(ease)
                .withEndAction { lp.x = offX(); view.translationX = 0f; wm.updateViewLayout(view, lp) }.start()
        }
    }

    override fun onDestroy() { runCatching { wm.removeView(view) }; super.onDestroy() }
}
