package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.net.toUri
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live-Kachel: Motorwerte der laufenden Fahrt als kleines, verschiebbares Fenster über anderen Apps. Gehört dem Dienst der
 * Fahrterkennung; Fenster fasst sie nur im Hauptthread an.
 */
class LiveTile(private val ctx: Context) {
    /** Was beim Motorstart geschieht. */
    enum class Start { MANUAL, ASK, AUTO }

    private val main = Handler(Looper.getMainLooper())
    private val windows = ctx.getSystemService(WindowManager::class.java)
    private val prefs = Prefs(ctx)
    private var vehicleId = ""
    private var tile: LiveTileView? = null
    private var question: View? = null
    private val cells = LiveCells(ctx)
    private var driving = false

    private class End(val vehicleId: String, val at: Long, var shown: Boolean)

    /** Kachel ist zu sehen: Die trägen Werte werden dann öfter gelesen. */
    val visible: Boolean get() = shown.value
    /** Gewählte Werte. */
    val values: Set<LiveValue> get() = LiveValue.chosen(ctx, vehicleId)
    var miles by cells::miles

    private fun use(vehicleId: String) {
        if (vehicleId != this.vehicleId) cells.clear()
        this.vehicleId = vehicleId
    }

    fun tripStarted(vehicleId: String) = onMain {
        use(vehicleId)
        driving = true
        main.removeCallbacks(hideLater)
        // Kurzer Halt mit Motor aus: Es bleibt, wie es war, ohne neue Frage
        val stop = lastEnd?.takeIf { it.vehicleId == vehicleId && SystemClock.elapsedRealtime() - it.at in 0 until prefs.tripMergeMin * 60_000L }
        if (stop == null) cells.engineStarted()
        when {
            stop != null -> if (stop.shown) show()
            prefs.liveStart == Start.AUTO -> show()
            prefs.liveStart == Start.ASK && tile == null -> ask()
        }
    }

    fun tripEnded() = onMain {
        if (driving) lastEnd = End(vehicleId, SystemClock.elapsedRealtime(), tile != null)
        driving = false
        closeQuestion()
        main.removeCallbacks(hideLater)
        main.postDelayed(hideLater, HIDE_MS)
    }

    /** Erst eine Weile nach dem Motorstopp: Mit der Start-Stopp-Automatik verschwände die Kachel sonst an jeder Ampel. */
    private val hideLater = Runnable { hide() }

    /** Von Hand ein- oder ausblenden. */
    fun toggle(vehicleId: String) = onMain {
        use(vehicleId)
        closeQuestion()
        main.removeCallbacks(hideLater)
        if (tile == null) show() else dismiss()
    }

    /** Vom Benutzer geschlossen: Auch nach einem kurzen Halt bleibt sie weg. */
    private fun dismiss() {
        lastEnd?.shown = false
        hide()
    }

    /** Neue Werte; [kmh] nur, wenn die Kachel sie zeigt. */
    fun update(read: Map<EngineValue, Int>, kmh: Int?) = onMain {
        for (v in LiveValue.entries) (if (v == LiveValue.SPEED) kmh else read[v.engine])?.let { cells.put(v, it) }
        refill()
    }

    /** Werte neu zeichnen; mit anderer Auswahl oder Anordnung in den Einstellungen ändert sich auch die Größe. */
    private fun refill() { tile?.let { if (fill(it)) move(it) } }

    /** Bildschirm gedreht: Die Kachel passt sich ihm an und behält ihre Lage im Verhältnis zum Rand. */
    fun screenTurned() = onMain { tile?.let { fill(it); move(it) } }

    /** Aktuelle Werte in die Kachel schreiben; true, wenn sich ihre Größe geändert hat. */
    private fun fill(v: LiveTileView): Boolean {
        val before = v.measuredWidth to v.measuredHeight
        v.fill(cells.cells(vehicleId), prefs.liveLayout, prefs.liveSize.scale)
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        return v.measuredWidth to v.measuredHeight != before
    }

    private fun move(v: LiveTileView) { runCatching { windows.updateViewLayout(v, place(v, v.layoutParams as WindowManager.LayoutParams)) } }

    /** Alles schließen, wenn der Dienst endet. */
    fun close() = onMain { main.removeCallbacks(hideLater); closeQuestion(); hide() }

    private fun onMain(block: () -> Unit) { if (Looper.myLooper() == main.looper) block() else main.post(block) }

    private fun params(gravity: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).also { it.gravity = gravity }

    private fun add(v: View, p: WindowManager.LayoutParams): Boolean =
        runCatching { windows.addView(v, p) }.onFailure { DebugLog.info("Live-Kachel: Fenster nicht erlaubt: ${it.javaClass.simpleName} ${it.message}") }.isSuccess

    @SuppressLint("ClickableViewAccessibility") // Drag erkennt das Antippen selbst; das Fenster nimmt keinen Fokus an
    private fun show() {
        if (tile != null) return
        if (!allowed(ctx)) { DebugLog.info("Live-Kachel: Freigabe „Über anderen Apps anzeigen“ fehlt"); return }
        val v = LiveTileView(ctx)
        fill(v)
        val p = place(v, params(Gravity.TOP or Gravity.START))
        v.setOnTouchListener(Drag(v, p))
        if (!add(v, p)) return
        tile = v
        shown.value = true
        DebugLog.info("Live-Kachel: eingeblendet")
        main.postDelayed(refresh, REFRESH_MS)
    }

    /** Schweigt der Adapter, verschwinden die alten Werte. */
    private val refresh = object : Runnable {
        override fun run() {
            refill()
            main.postDelayed(this, REFRESH_MS)
        }
    }

    /** Platz neben der Kachel in Pixeln. */
    private fun room(v: View) = ctx.resources.displayMetrics.let {
        (it.widthPixels - v.measuredWidth).coerceAtLeast(1) to (it.heightPixels - v.measuredHeight).coerceAtLeast(1)
    }

    private fun place(v: View, p: WindowManager.LayoutParams) = p.apply {
        val (roomX, roomY) = room(v)
        x = (prefs.liveX * roomX).toInt()
        y = (prefs.liveY * roomY).toInt()
    }

    private fun hide() {
        val v = tile ?: return
        runCatching { windows.removeView(v) }
        main.removeCallbacks(refresh)
        tile = null
        shown.value = false
    }

    /** Ziehen verschiebt, Antippen blendet kurz das Kreuz zum Schließen ein. */
    private inner class Drag(private val v: LiveTileView, private val p: WindowManager.LayoutParams) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val noCross = Runnable { v.closable = false }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            val (roomX, roomY) = room(v)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        p.x = (startX + dx.toInt()).coerceIn(0, roomX)
                        p.y = (startY + dy.toInt()).coerceIn(0, roomY)
                        runCatching { windows.updateViewLayout(v, p) }
                    }
                }
                MotionEvent.ACTION_UP -> when {
                    moved -> { prefs.liveX = p.x.toFloat() / roomX; prefs.liveY = p.y.toFloat() / roomY }
                    v.onCross(e.x, e.y) -> dismiss()
                    else -> {
                        v.closable = !v.closable
                        main.removeCallbacks(noCross)
                        main.postDelayed(noCross, CROSS_MS)
                    }
                }
            }
            return true
        }
    }

    /** „Live-Kachel anzeigen?“ – ohne Antwort verschwindet die Frage, und die Kachel bleibt aus. */
    private fun ask() {
        if (question != null || !allowed(ctx)) return
        val dp = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun shape(color: Int, border: Int = color) = GradientDrawable().apply { setColor(color); setStroke(px(1), border); cornerRadius = 14 * dp }
        fun button(label: Int, text: Int, background: Int, action: () -> Unit) = TextView(ctx).apply {
            setText(label)
            textSize = 20f
            setTextColor(text)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            this.background = shape(background, Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(px(130), px(60)).apply { setMargins(px(6), px(14), px(6), px(14)) }
            setOnClickListener { closeQuestion(); action() }
        }
        val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = (ASK_MS / TICK_MS).toInt()
            progress = max
            progressTintList = ColorStateList.valueOf(Color.WHITE)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(8))
            background = shape(QUESTION_COLOR)
            addView(TextView(ctx).apply { setText(R.string.live_question); textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER })
            addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                addView(button(R.string.live_yes, QUESTION_COLOR, Color.WHITE) { show() })
                addView(button(R.string.live_no, Color.WHITE, Color.TRANSPARENT) {})
            })
            addView(bar)
        }
        if (!add(box, params(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { y = px(48) })) return
        question = box
        val tick = object : Runnable {
            override fun run() {
                if (question !== box) return
                bar.progress -= 1
                if (bar.progress <= 0) closeQuestion() else main.postDelayed(this, TICK_MS)
            }
        }
        main.postDelayed(tick, TICK_MS)
    }

    private fun closeQuestion() {
        question?.let { runCatching { windows.removeView(it) } }
        question = null
    }

    companion object {
        private const val ASK_MS = 10_000L
        private const val TICK_MS = 100L
        private const val CROSS_MS = 4_000L
        private const val HIDE_MS = 60_000L
        private const val REFRESH_MS = 5_000L
        private const val QUESTION_COLOR = 0xF20E1626.toInt()

        /** Ende der letzten Fahrt; gilt über einen Neustart des Dienstes hinaus. */
        private var lastEnd: End? = null

        private val shown = MutableStateFlow(false)
        /** Für den Knopf in der App. */
        val isShown: StateFlow<Boolean> = shown.asStateFlow()

        /** Darf die App über anderen Apps erscheinen? */
        fun allowed(ctx: Context) = Settings.canDrawOverlays(ctx)
        /** Androids Seite für diese Freigabe. */
        fun permissionIntent(ctx: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${ctx.packageName}".toUri())

        /** Fahrzeuge, bei denen dieses Gerät jede Sekunde liest: im Festeinbau und beim Mitzählen. */
        fun possible(ctx: Context, vehicleId: String) =
            ObdPrefs.adapter(ctx, vehicleId).isNotEmpty() && (Prefs(ctx).fixedVehicle == vehicleId || ObdPrefs.counting(ctx, vehicleId))
    }
}

/** Anordnung der Felder; die Spalte ist schmal genug für den Rand des Bildschirms. */
enum class LiveLayout(val label: Int) { ONE_ROW(R.string.live_one_row), TWO_ROWS(R.string.live_two_rows), COLUMN(R.string.live_one_column) }

/** Größe der Live-Kachel. */
enum class LiveSize(val scale: Float, val label: Int) { SMALL(0.8f, R.string.live_small), MEDIUM(1f, R.string.live_medium), LARGE(1.4f, R.string.live_large) }
