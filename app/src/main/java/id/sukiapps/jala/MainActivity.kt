package id.sukiapps.jala

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class MainActivity : Activity() {
    private lateinit var game: JalaView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = JalaView(this)
        savedInstanceState?.let { game.restoreScreen(it.getInt("screen", 0)) }
        setContentView(game)
    }

    override fun onResume() {
        super.onResume()
        game.setRunning(true)
    }

    override fun onPause() {
        game.setRunning(false)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("screen", game.screenIndex())
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!game.back()) super.onBackPressed()
    }
}

private enum class Screen { MENU, SEA, COLLECTION, HELP }

private enum class Quality(val label: String, val waves: Int, val sparkles: Int, val fish: Int, val stars: Int) {
    HIGH("Tinggi", 7, 90, 7, 90),
    MEDIUM("Sedang", 5, 45, 5, 55),
    LOW("Hemat", 3, 14, 3, 25)
}

private class Btn(val label: String, val action: () -> Unit) {
    val rect = RectF()
}

class JalaView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val prefs = context.getSharedPreferences("jala", Context.MODE_PRIVATE)

    private var screen = Screen.MENU
    private var quality = loadQuality()
    private var soundOn = runCatching { prefs.getBoolean("sound", true) }.getOrDefault(true)
    private var timeMode = 0
    private var running = false
    private var lastNanos = 0L
    private var clock = 0f
    private var dayT = 0f
    private var shaderStep = -1
    private var insetTop = 0f
    private var insetBottom = 0f
    private val motion = if (Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    ) 0.25f else 1f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val skyPaint = Paint()
    private val seaPaint = Paint()

    private val wavePath = Path()
    private val farHill = Path()
    private val nearHill = Path()
    private val dockPath = Path()
    private val cloudPath = Path().apply {
        addOval(-60f, -12f, 20f, 18f, Path.Direction.CW)
        addOval(-30f, -28f, 30f, 18f, Path.Direction.CW)
        addOval(-5f, -14f, 65f, 18f, Path.Direction.CW)
    }
    private val birdPath = Path().apply {
        moveTo(-10f, 0f); quadTo(-5f, -7f, 0f, 0f); quadTo(5f, -7f, 10f, 0f)
    }
    private val fishPath = Path().apply {
        addOval(-20f, -7f, 16f, 7f, Path.Direction.CW)
        moveTo(-17f, 0f); lineTo(-31f, -9f); lineTo(-31f, 9f); close()
    }
    private val boatPath = Path().apply {
        moveTo(-48f, -6f); lineTo(52f, -10f); quadTo(36f, 14f, 18f, 14f)
        lineTo(-30f, 14f); close()
    }

    private val random = Random(7)
    private val seedX = FloatArray(100) { random.nextFloat() }
    private val seedY = FloatArray(100) { random.nextFloat() }

    // Urutan: pagi, siang, senja, malam
    private val skyTop = intArrayOf(hex("#6F8FB8"), hex("#2F78C4"), hex("#3E2A5C"), hex("#060B1F"))
    private val skyLow = intArrayOf(hex("#F6CDAA"), hex("#BFE3F5"), hex("#F28A4B"), hex("#1F2A52"))
    private val seaTop = intArrayOf(hex("#6A9DB0"), hex("#2387A8"), hex("#8A5470"), hex("#17345A"))
    private val seaLow = intArrayOf(hex("#12344F"), hex("#0A3454"), hex("#1C1C40"), hex("#050B1C"))
    private val sunColor = intArrayOf(hex("#FFE3B0"), hex("#FFF7D6"), hex("#FFB45A"), hex("#DCE6FF"))
    private val sunX = floatArrayOf(0.22f, 0.52f, 0.76f, 0.68f)
    private val sunY = floatArrayOf(0.70f, 0.30f, 0.78f, 0.32f)

    private val buttons = ArrayList<Btn>()
    private var pressed: Btn? = null

    fun setRunning(value: Boolean) {
        running = value
        lastNanos = 0L
        if (value) invalidate()
    }

    fun screenIndex() = screen.ordinal

    fun restoreScreen(index: Int) {
        screen = Screen.values().getOrElse(index) { Screen.MENU }
    }

    fun back(): Boolean {
        if (screen == Screen.MENU) return false
        show(Screen.MENU)
        return true
    }

    private fun show(next: Screen) {
        screen = next
        pressed = null
        layoutButtons()
        invalidate()
    }

    private fun loadQuality(): Quality {
        val saved = runCatching { prefs.getInt("quality", -1) }.getOrDefault(-1)
        Quality.values().getOrNull(saved)?.let { return it }
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val gb = info.totalMem / 1_073_741_824.0
        return when {
            gb >= 5.5 -> Quality.HIGH
            gb >= 3.5 -> Quality.MEDIUM
            else -> Quality.LOW
        }
    }

    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        insetTop = insets.systemWindowInsetTop.toFloat()
        insetBottom = insets.systemWindowInsetBottom.toFloat()
        layoutButtons()
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        val horizon = hf * 0.40f
        shaderStep = -1

        farHill.reset()
        farHill.moveTo(0f, horizon)
        farHill.lineTo(0f, horizon - 45 * dp)
        farHill.cubicTo(wf * 0.2f, horizon - 95 * dp, wf * 0.35f, horizon - 10 * dp, wf * 0.55f, horizon - 35 * dp)
        farHill.cubicTo(wf * 0.75f, horizon - 70 * dp, wf * 0.9f, horizon - 55 * dp, wf, horizon - 30 * dp)
        farHill.lineTo(wf, horizon)
        farHill.close()

        nearHill.reset()
        nearHill.moveTo(wf * 0.45f, horizon)
        nearHill.cubicTo(wf * 0.65f, horizon - 10 * dp, wf * 0.82f, horizon - 58 * dp, wf, horizon - 46 * dp)
        nearHill.lineTo(wf, horizon)
        nearHill.close()

        dockPath.reset()
        dockPath.moveTo(0f, hf * 0.78f)
        dockPath.lineTo(wf * 0.50f, hf * 0.78f)
        dockPath.lineTo(wf * 0.70f, hf)
        dockPath.lineTo(0f, hf)
        dockPath.close()

        layoutButtons()
    }

    private fun layoutButtons() {
        buttons.clear()
        val wf = width.toFloat()
        val hf = height.toFloat()
        if (wf == 0f || hf == 0f) return
        when (screen) {
            Screen.MENU -> {
                val items = listOf(
                    Btn("Main") { show(Screen.SEA) },
                    Btn("Koleksi") { show(Screen.COLLECTION) },
                    Btn("Cara Main") { show(Screen.HELP) },
                    Btn(if (soundOn) "Suara: Nyala" else "Suara: Bisu") {
                        soundOn = !soundOn
                        prefs.edit().putBoolean("sound", soundOn).apply()
                        layoutButtons()
                    },
                    Btn("Grafis: ${quality.label}") {
                        quality = Quality.values()[(quality.ordinal + 1) % Quality.values().size]
                        prefs.edit().putInt("quality", quality.ordinal).apply()
                        layoutButtons()
                    }
                )
                items.forEachIndexed { i, b ->
                    val y = hf * 0.45f + i * 64 * dp
                    b.rect.set(wf / 2 - 120 * dp, y, wf / 2 + 120 * dp, y + 52 * dp)
                    buttons.add(b)
                }
            }
            Screen.SEA -> {
                val y = insetTop + 12 * dp
                val menu = Btn("‹ Menu") { show(Screen.MENU) }
                menu.rect.set(12 * dp, y, 112 * dp, y + 48 * dp)
                val names = arrayOf("Mengalir", "Pagi", "Siang", "Senja", "Malam")
                val time = Btn("Waktu: ${names[timeMode]}") {
                    timeMode = (timeMode + 1) % 5
                    layoutButtons()
                }
                time.rect.set(wf - 172 * dp, y, wf - 12 * dp, y + 48 * dp)
                buttons.add(menu)
                buttons.add(time)
            }
            else -> {
                val back = Btn("Kembali") { show(Screen.MENU) }
                val y = hf - insetBottom - 80 * dp
                back.rect.set(wf / 2 - 100 * dp, y, wf / 2 + 100 * dp, y + 52 * dp)
                buttons.add(back)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val hit = buttons.firstOrNull { it.rect.contains(event.x, event.y) }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> pressed = hit
            MotionEvent.ACTION_UP -> {
                val target = pressed
                pressed = null
                if (target != null && target === hit) {
                    performClick()
                    target.action()
                }
            }
            MotionEvent.ACTION_CANCEL -> pressed = null
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else min((now - lastNanos) / 1e9f, 0.05f)
        lastNanos = now
        clock += dt * motion
        dayT = if (timeMode == 0) (dayT + dt / 60f) % 4f else (timeMode - 1).toFloat()

        drawScene(canvas)
        drawUi(canvas)
        if (running) postInvalidateOnAnimation()
    }

    private fun drawScene(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val horizon = h * 0.40f
        val a = dayT.toInt() % 4
        val b = (a + 1) % 4
        val t = dayT - dayT.toInt()
        val night = when (a) { 2 -> t; 3 -> 1f - t; else -> 0f }
        val mist = when (a) { 0 -> 1f - t; 3 -> t; else -> 0f }

        val step = (dayT * 60).toInt()
        if (step != shaderStep) {
            shaderStep = step
            skyPaint.shader = LinearGradient(0f, 0f, 0f, horizon,
                mix(skyTop[a], skyTop[b], t), mix(skyLow[a], skyLow[b], t), Shader.TileMode.CLAMP)
            seaPaint.shader = LinearGradient(0f, horizon, 0f, h,
                mix(seaTop[a], seaTop[b], t), mix(seaLow[a], seaLow[b], t), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, horizon, skyPaint)

        // Bintang
        if (night > 0f) {
            for (i in 0 until quality.stars) {
                fill.color = Color.WHITE
                fill.alpha = (night * (140 + 90 * sin(clock * 1.2f + i))).toInt().coerceIn(0, 255)
                c.drawCircle(seedX[i] * w, seedY[i] * horizon * 0.85f, (0.6f + seedX[99 - i]) * dp, fill)
            }
        }

        // Matahari atau bulan
        val sx = w * lerp(sunX[a], sunX[b], t)
        val sy = horizon * lerp(sunY[a], sunY[b], t)
        val sun = mix(sunColor[a], sunColor[b], t)
        fill.color = sun
        fill.alpha = 35; c.drawCircle(sx, sy, 58 * dp, fill)
        fill.alpha = 70; c.drawCircle(sx, sy, 40 * dp, fill)
        fill.alpha = 255; c.drawCircle(sx, sy, 24 * dp, fill)

        // Awan
        fill.color = Color.WHITE
        fill.alpha = (110 - 80 * night).toInt()
        for (i in 0 until 4) {
            val x = (seedX[i] * w + clock * (4 + i * 2) * dp) % (w + 200 * dp) - 100 * dp
            c.save()
            c.translate(x, horizon * (0.22f + i * 0.13f))
            c.scale(dp * (0.7f + seedY[i] * 0.6f), dp * 0.8f)
            c.drawPath(cloudPath, fill)
            c.restore()
        }

        // Camar
        if (night < 0.5f) {
            line.color = hex("#24304A")
            line.strokeWidth = 1.6f
            for (i in 0 until 3) {
                val x = (clock * 22 * dp + i * 42 * dp) % (w + 160 * dp) - 80 * dp
                c.save()
                c.translate(x, horizon * 0.45f + i * 13 * dp + sin(clock + i) * 7 * dp)
                c.scale(dp, dp * (0.3f + abs(sin(clock * 4 + i))))
                c.drawPath(birdPath, line)
                c.restore()
            }
        }

        // Bukit teluk
        val low = mix(skyLow[a], skyLow[b], t)
        fill.color = mix(low, hex("#101D3C"), 0.45f); c.drawPath(farHill, fill)
        fill.color = mix(low, hex("#101D3C"), 0.72f); c.drawPath(nearHill, fill)

        c.drawRect(0f, horizon, w, h, seaPaint)

        // Bayangan ikan di bawah permukaan
        fill.color = hex("#020A18")
        for (i in 0 until quality.fish) {
            val phase = clock * (0.12f + seedY[i] * 0.15f) + i * 1.7f
            val x = w * (0.5f + 0.42f * sin(phase))
            val y = horizon + (h - horizon) * (0.18f + 0.5f * seedX[i + 10]) + sin(clock + i) * 6 * dp
            val dir = if (cos(phase) >= 0) 1f else -1f
            val size = dp * (0.6f + seedY[i + 20] * 0.8f)
            fill.alpha = 75
            c.save()
            c.translate(x, y)
            c.scale(size * dir, size)
            c.drawPath(fishPath, fill)
            c.restore()
        }

        // Gelombang berlapis
        val n = quality.waves
        val segment = if (quality == Quality.LOW) 24 * dp else 12 * dp
        for (i in 0 until n) {
            val f = (i + 1f) / (n + 1f)
            val base = horizon + (h - horizon) * f.pow(1.4f)
            val amp = (1.5f + i * 1.3f) * dp
            val band = (12 + i * 5) * dp
            val k = 0.045f / dp / (1f + i * 0.2f)
            val speed = clock * (1.1f + i * 0.18f)

            wavePath.reset()
            var x = 0f
            wavePath.moveTo(0f, base + sin(speed + i) * amp)
            while (x < w) {
                x += segment
                wavePath.lineTo(x, base + sin(x * k + speed + i) * amp)
            }
            line.color = Color.WHITE
            line.alpha = 40 + i * 6
            line.strokeWidth = 1.2f * dp
            c.drawPath(wavePath, line)

            wavePath.lineTo(x, base + band)
            wavePath.lineTo(0f, base + band)
            wavePath.close()
            fill.color = hex("#061A33")
            fill.alpha = 34
            c.drawPath(wavePath, fill)
        }

        // Pantulan cahaya
        line.color = sun
        line.strokeWidth = 2 * dp
        for (i in 0 until quality.sparkles) {
            val depth = seedY[i]
            val y = horizon + 4 * dp + depth * (h - horizon) * 0.75f
            val spread = 18 * dp + depth * w * 0.22f
            val x = sx + (seedX[i] - 0.5f) * 2 * spread
            val glow = sin(clock * 2.4f + i * 2.1f)
            if (glow > 0f) {
                line.alpha = (glow * 190 * (1f - depth * 0.6f)).toInt()
                val len = (3 + depth * 14) * dp
                c.drawLine(x - len / 2, y, x + len / 2, y, line)
            }
        }

        // Perahu
        c.save()
        c.translate(w * 0.74f, horizon + (h - horizon) * 0.20f + sin(clock * 1.3f) * 4 * dp)
        c.rotate(sin(clock * 0.9f) * 3f)
        c.scale(dp, dp)
        fill.color = hex("#5B2333"); c.drawPath(boatPath, fill)
        line.color = hex("#F2A93B"); line.strokeWidth = 3f
        c.drawLine(-46f, -4f, 50f, -8f, line)
        line.color = hex("#2A1C18"); c.drawLine(0f, -8f, 0f, -48f, line)
        c.restore()

        // Dermaga kayu
        fill.color = mix(hex("#8A5A3B"), hex("#2B1D24"), night * 0.7f)
        c.drawPath(dockPath, fill)
        c.save()
        c.clipPath(dockPath)
        line.color = hex("#3A2118")
        line.strokeWidth = 2 * dp
        var py = h * 0.78f
        var gap = 10 * dp
        while (py < h) {
            c.drawLine(0f, py, w, py, line)
            py += gap
            gap *= 1.22f
        }
        c.restore()
        line.strokeWidth = 9 * dp
        c.drawLine(w * 0.50f, h * 0.755f, w * 0.50f, h * 0.83f, line)
        c.drawLine(w * 0.62f, h * 0.875f, w * 0.62f, h * 0.97f, line)

        // Lampu dermaga
        val lx = w * 0.10f
        val ly = h * 0.68f
        line.strokeWidth = 5 * dp
        c.drawLine(lx, h * 0.80f, lx, ly, line)
        fill.color = hex("#FFC766")
        if (night > 0f) {
            fill.alpha = (45 * night).toInt(); c.drawCircle(lx, ly, 62 * dp, fill)
            fill.alpha = (80 * night).toInt(); c.drawCircle(lx, ly, 28 * dp, fill)
        }
        fill.alpha = 255; c.drawCircle(lx, ly, 7 * dp, fill)

        // Kabut pagi
        if (mist > 0f && quality != Quality.LOW) {
            fill.color = Color.WHITE
            fill.alpha = (38 * mist).toInt()
            for (i in 0 until 3) {
                val x = w * (0.2f + 0.3f * i) + sin(clock * 0.15f + i * 2) * 50 * dp
                c.drawOval(x - w * 0.4f, horizon - 18 * dp, x + w * 0.4f, horizon + 22 * dp, fill)
            }
        }
    }

    private fun drawUi(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        when (screen) {
            Screen.MENU -> {
                label(c, "JALA", w / 2, h * 0.19f, 76f, true)
                label(c, "Memancing di Sulawesi Tenggara", w / 2, h * 0.19f + 32 * dp, 16f, false)
            }
            Screen.SEA -> label(c, "Lempar kail hadir di Batch 2", w / 2, h - insetBottom - 28 * dp, 15f, false)
            Screen.COLLECTION -> {
                panel(c)
                label(c, "Koleksi", w / 2, h * 0.28f, 30f, true)
                label(c, "Belum ada ikan.", w / 2, h * 0.38f, 17f, false)
                label(c, "Koleksi hadir di Batch 4.", w / 2, h * 0.38f + 28 * dp, 15f, false)
            }
            Screen.HELP -> {
                panel(c)
                label(c, "Cara Main", w / 2, h * 0.28f, 30f, true)
                label(c, "1. Tahan, lalu lepas untuk melempar.", w / 2, h * 0.38f, 16f, false)
                label(c, "2. Tunggu gigitan yang asli.", w / 2, h * 0.38f + 32 * dp, 16f, false)
                label(c, "3. Ketuk untuk menyentak.", w / 2, h * 0.38f + 64 * dp, 16f, false)
                label(c, "4. Jaga tegangan senar.", w / 2, h * 0.38f + 96 * dp, 16f, false)
            }
        }

        for (i in buttons.indices) {
            val button = buttons[i]
            val r = button.rect
            val primary = screen == Screen.MENU && i == 0
            fill.color = if (primary) hex("#F2A93B") else hex("#4A2352")
            if (button === pressed) fill.color = hex("#7A1F3D")
            fill.alpha = 235
            c.drawRoundRect(r, 16 * dp, 16 * dp, fill)
            text.color = if (primary && button !== pressed) hex("#101D3C") else Color.WHITE
            text.textSize = 17 * dp
            text.typeface = Typeface.DEFAULT_BOLD
            c.drawText(button.label, r.centerX(), r.centerY() + 6 * dp, text)
        }
    }

    private fun panel(c: Canvas) {
        fill.color = hex("#101D3C")
        fill.alpha = 225
        c.drawRoundRect(20 * dp, height * 0.20f, width - 20 * dp, height * 0.70f, 24 * dp, 24 * dp, fill)
    }

    private fun label(c: Canvas, value: String, x: Float, y: Float, size: Float, bold: Boolean) {
        text.textSize = size * dp
        text.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.color = hex("#101D3C")
        c.drawText(value, x + 1.5f * dp, y + 1.5f * dp, text)
        text.color = Color.WHITE
        c.drawText(value, x, y, text)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        lerp(Color.red(a).toFloat(), Color.red(b).toFloat(), t).toInt(),
        lerp(Color.green(a).toFloat(), Color.green(b).toFloat(), t).toInt(),
        lerp(Color.blue(a).toFloat(), Color.blue(b).toFloat(), t).toInt()
    )

    private fun hex(value: String): Int = Color.parseColor(value)
}
