package fi.lounassaa.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val FI = Locale("fi", "FI")
private val BG: Int get() = Theme.p.bg
private val CARD: Int get() = Theme.p.card
private val FG: Int get() = Theme.p.fg
private val MUTED: Int get() = Theme.p.muted
private val BLUE = Color.parseColor("#4aa3ff")
private val ORANGE = Color.parseColor("#ff9a3c")
private val INDOOR = Color.parseColor("#c792ea")
/** Warning text colour (≥ 9:1 on every card colour). */
private val ALERT = Color.parseColor("#ffd400")
private const val TRACKING_OFF = "Seuranta pois päältä"
/** Two taps on Asetukset within this open the Dev page; one tap opens Settings after it. */
private const val DOUBLE_TAP_MS = 350L
private const val SENSOR_QUIET = "Anturi ei vastaa"
/** Tilt of the Santa hat on the clock, degrees (counter-clockwise at the start). */
private const val HAT_TILT = 12f
/** Height of the Christmas garland along the top edge (reference dp). */
private const val GARLAND_H = 24f


/**
 * Main view layout (step 2 of the plan) with sample data, so the layout can be checked on
 * any tablet before the sensors arrive. Live sensor values replace the samples when available.
 */
/** Top of the precipitation scale (mm/h); fixed so bar heights compare from day to day. */
private const val PRECIP_SCALE_MM = 2.0

/** How far ahead the lunch panel can be paged. */
private const val MAX_DAYS_AHEAD = 6

/** Where the header buttons lead. [Screen] = the page to open. */
enum class Screen { SETTINGS, DEV, DIARY }

/** Cards' corner radius and (Christmas) edge width, dp. */
const val CARD_RADIUS = 8f
const val CARD_EDGE = 4.5f

class DayScreen(private val ctx: Context, private val ui: Ui, private val open: (Screen) -> Unit) {
    private val compact = ui.mode == LayoutMode.COMPACT
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var outTemp: TextView
    private lateinit var updateButton: Button
    private var bells: BellsView? = null
    private var smokeOverlay: SmokeOverlayView? = null
    private var beamOverlay: BeamOverlayView? = null
    private var lastStarTap = 0L
    private var dogRun: DogRunOverlay? = null
    private var cabinVisit: CabinVisitOverlay? = null
    private var sleighView: SleighView? = null
    private var historyMode = false
    private var historyLoadedAt = 0L
    private var bubbleOverlay: android.widget.FrameLayout? = null
    private var hat: View? = null
    private var hatFrame: android.widget.FrameLayout? = null
    private var hatIndex = 0
    private var hatAnim: android.animation.ValueAnimator? = null
    // Declared before root is built (below), since building uses them
    private val snowOn = Theme.christmas && Theme.snow(ctx)
    private val snowViews = mutableListOf<View>()
    /** Cards and buttons with a snow cap that a tap knocks off. */
    private val snowCards = mutableListOf<Pair<View, SnowCapDrawable>>()
    private var warningCount = 0
    private val installedBuild = try { Updater.installedBuild(ctx) } catch (e: Exception) { 0L }
    private lateinit var outDetail: TextView
    private lateinit var indoorValue: TextView
    private lateinit var indoorDetail: TextView
    private lateinit var placeLine: TextView
    private lateinit var fcTemp: TextView
    private lateinit var fcPrecip: TextView
    private lateinit var precipLine: TextView
    private lateinit var lastNightValue: TextView
    private lateinit var lastNightDetail: TextView
    private var nightValue: TextView? = null
    private var nightDetail: TextView? = null
    private var lastNightLabel: TextView? = null
    private lateinit var chart: ChartView
    private var indoorChart: IndoorChartView? = null
    private var sunLine: TextView? = null
    private var lunchList: ReorderList? = null
    // Weather rating panel (declared before [root], which builds it)
    private var ratingPeriod: TextView? = null
    private var ratingSaved: TextView? = null
    private var ratingButtons: List<Pair<Int, View>> = emptyList()
    private var ratingKey = ""
    private var diaryBox: TextView? = null
    private var diaryKey = ""
    private lateinit var warnBox: LinearLayout
    private var warnSignature = ""
    private var loadedWarnVersion = -1
    private var lunchTitle: TextView? = null
    private var prevDay: TextView? = null
    private var nextDay: TextView? = null
    /** Days ahead of today shown in the lunch panel (0 = today). Starts at today when the view opens. */
    private var dayOffset = 0
    private var lunchSignature = ""
    private var loadedLunchVersion = -1
    private var loadedAt = 0L
    private var loadedVersion = -1

    private lateinit var overlay: android.widget.FrameLayout
    private lateinit var overlayList: LinearLayout
    val root: View = buildRoot()

    init {
        update()
    }

    private fun tv(size: Float, color: Int = FG, bold: Boolean = false, single: Boolean = true) =
        TextView(ctx).apply {
            ui.text(this, size)
            setTextColor(color)
            includeFontPadding = false
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (single) {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }

    private fun card(v: View, snowInside: Float = 8f) {
        v.background = GradientDrawable().apply {
            setColor(CARD)
            cornerRadius = ui.pxF(CARD_RADIUS)
            // Christmas: red edge
            if (Theme.christmas) setStroke(ui.px(CARD_EDGE), Theme.RED)
        }
        val ph = ui.px(16f)
        val pv = ui.px(6f)
        v.setPadding(ph, pv, ph, pv)
        if (snowOn) {
            // Inside the card at most [snowInside] dp: the titles start below that
            val cap = SnowCapDrawable(snowUnit(), ui.pxF(snowInside), ui.pxF(CARD_RADIUS))
            v.foreground = cap
            snowViews.add(v)
            snowCards.add(v to cap)
        }
    }

    private fun snowUnit() = maxOf(2f, kotlin.math.round(ui.pxF(2f)))

    /** Lets the snow caps (and the reindeer) draw past their views: no clipping on the way up to the root. */
    private fun unclipSnow(root: View) {
        for (v in snowViews) {
            var p = v.parent
            while (p is android.view.ViewGroup) {
                p.clipChildren = false
                p.clipToPadding = false
                if (p === root) break
                p = p.parent
            }
        }
    }

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    /** Main view with a full-screen overlay for warning details on top. */
    private fun buildRoot(): View {
        val frame = object : android.widget.FrameLayout(ctx) {
            private var knocked: SnowCapDrawable? = null
            private var rung: BellsView? = null

            // The bells (they hang over the cards' edges) take a tap first, then a card's snow cap: the
            // snow falls off that card; nothing under them reacts
            override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
                if (e.actionMasked != android.view.MotionEvent.ACTION_DOWN) return false
                rung = bellsAt(e.x, e.y, this)
                knocked = if (rung == null) capAt(e.x, e.y, this) else null
                return rung != null || knocked != null
            }

            @android.annotation.SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
                if (rung == null && knocked == null) return super.onTouchEvent(e)
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_UP -> {
                        rung?.let { b -> val p = toView(b, e.x, e.y, this); b.tap(p.first, p.second) }
                        knocked?.knock()
                        rung = null
                        knocked = null
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> { rung = null; knocked = null }
                }
                return true
            }
        }
        frame.addView(build())
        unclipSnow(frame)
        if (Theme.christmas) {
            frame.addView(GarlandView(ctx), android.widget.FrameLayout.LayoutParams(
                MATCH_PARENT, ui.px(GARLAND_H), Gravity.TOP
            ))
            frame.addView(CandyCaneView(ctx), android.widget.FrameLayout.LayoutParams(
                MATCH_PARENT, ui.px(8f), Gravity.BOTTOM
            ))
            // Chimney smoke on top of the cards (but under the pop-up windows)
            smokeOverlay = SmokeOverlayView(ctx, ui.pxF(1f))
            frame.addView(smokeOverlay, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            dogRun = DogRunOverlay(ctx).apply {
                onHome = { indoorChart?.dogBack() }
                onDoor = { v -> chart.door = v }
            }
            frame.addView(dogRun, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            beamOverlay = BeamOverlayView(ctx, ui.pxF(1f))
            frame.addView(beamOverlay, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            // Testing: run the Christmas timers out (Dev can hide this)
            if (Prefs.testButton(ctx)) frame.addView(TextView(ctx).apply {
                text = "⏱ 3 s"
                ui.text(this, 14f)
                setTextColor(FG)
                setPadding(ui.px(12f), ui.px(6f), ui.px(12f), ui.px(6f))
                background = GradientDrawable().apply {
                    setColor(Color.argb(170, 0, 0, 0))
                    cornerRadius = ui.pxF(8f)
                }
                alpha = 0.8f
                setOnClickListener { fastForward() }
            }, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, ui.px(10f), ui.px(12f))
            })
        }
        overlay = android.widget.FrameLayout(ctx).apply {
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { hideWarnings() }
        }
        overlayList = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setOnClickListener { hideWarnings() }
        }
        val card = ScrollView(ctx).apply {
            background = GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = ui.pxF(16f)
            }
            val p = ui.px(24f)
            setPadding(p, p, p, p)
            isVerticalScrollBarEnabled = false
            addView(overlayList)
        }
        overlay.addView(card, android.widget.FrameLayout.LayoutParams(
            ui.px(minOf(720f, ui.refWidth - 80f)), WRAP_CONTENT, Gravity.CENTER
        ).apply { topMargin = ui.px(40f); bottomMargin = ui.px(40f) })
        frame.addView(overlay, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (Theme.christmas) {
            bubbleOverlay = android.widget.FrameLayout(ctx).apply {
                visibility = View.GONE
                isClickable = true
                setOnClickListener { visibility = View.GONE }
            }
            frame.addView(bubbleOverlay, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            // Inside the cabin: on top of everything
            cabinVisit = CabinVisitOverlay(ctx).apply {
                onVisit = { on -> chart.cabinHidden = on; chart.invalidate() }
            }
            frame.addView(cabinVisit, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        return frame
    }

    /** Left edge of the clock's n-th digit (0–3) in the clock frame, minus the hat's offset. */
    private fun hatX(n: Int): Float {
        val digits = clock.text.indices.filter { clock.text[it].isDigit() }
        val idx = digits.getOrNull(n) ?: return -ui.pxF(if (compact) 10f else 12f)
        val l = clock.layout ?: return -ui.pxF(if (compact) 10f else 12f)
        // Tilted clockwise (2nd and 4th digit) the hat needs to sit further right to land on the digit
        val tiltShift = if (n % 2 == 1) ui.pxF(if (compact) 10f else 13f) else 0f
        return clock.left + clock.paddingLeft + l.getPrimaryHorizontal(idx) - ui.pxF(if (compact) 10f else 12f) + tiltShift
    }

    private fun hopHat() {
        val h = hat ?: return
        if (hatAnim?.isRunning == true) return
        val count = clock.text.count { it.isDigit() }
        val next = if (hatIndex + 1 >= count) 0 else hatIndex + 1
        val x0 = h.translationX
        val x1 = hatX(next)
        val y0 = -ui.pxF(if (compact) 6f else 8f)
        val r0 = h.rotation
        val r1 = if (next % 2 == 0) -HAT_TILT else HAT_TILT
        val hop = ui.pxF(if (next == 0) 26f else 16f)
        puff(h)
        hatAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(if (next == 0) 620L else 420L).apply {
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                h.translationX = x0 + (x1 - x0) * t
                h.translationY = y0 - kotlin.math.sin(Math.PI * t).toFloat() * hop
                h.rotation = r0 + (r1 - r0) * t
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    h.translationY = y0
                    puff(h)
                }
            })
            start()
        }
        hatIndex = next
    }

    /** Puff of snow under the hat's brim. */
    private fun puff(h: View) {
        val f = hatFrame ?: return
        val w = ui.px(70f)
        val hh = ui.px(44f)
        val p = SnowPuffView(ctx, ui.pxF(1f))
        f.addView(p, android.widget.FrameLayout.LayoutParams(w, hh, Gravity.TOP or Gravity.START))
        p.translationX = h.translationX + h.width / 2f - w / 2f
        p.translationY = h.translationY + h.height * 0.95f - hh * 0.7f
        p.play()
    }

    /** Easter egg: "Ho ho ho!" above Santa; any tap removes it, and nothing under it reacts meanwhile. */
    private fun showBubble(anchor: View, ax: Float, ay: Float, text: String = "Ho ho ho!") {
        val o = bubbleOverlay ?: return
        o.removeAllViews()
        // "Ho ho ho!" large; longer lines a bit smaller and wrapped to at most 300 dp
        val short = text.length <= 12
        val b = SpeechBubbleView(ctx, text, ui.pxF(if (short) 24f else 20f), ui.pxF(1f), ui.pxF(300f))
        o.addView(b, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
        val a = IntArray(2)
        val r = IntArray(2)
        // Measure against the parent frame: the overlay has never been laid out before it is first shown
        val frame = (o.parent as? View) ?: o
        anchor.getLocationInWindow(a)
        frame.getLocationInWindow(r)
        val tipX = a[0] - r[0] + ax
        val tipY = a[1] - r[1] + ay - ui.pxF(2f)
        b.measure(0, 0)
        val lo = ui.pxF(8f)
        val hi = maxOf(lo, frame.width - b.measuredWidth - ui.pxF(8f))
        b.translationX = (tipX - b.tailX - ui.pxF(2.5f)).coerceIn(lo, hi)
        b.translationY = tipY - b.measuredHeight
        o.visibility = View.VISIBLE
        // Goes away by itself after 7 seconds (unless a newer bubble replaced it)
        o.postDelayed({ if (b.parent === o) o.visibility = View.GONE }, 7000)
    }

    // ---------- history ----------

    private fun toggleHistory() {
        if (historyMode) {
            historyMode = false
            chart.history = null
            indoorChart?.history = null
            return
        }
        if (Prefs.historyRange(ctx) == null) chooseRange { loadHistory() } else loadHistory()
    }

    /** Loads the saved range off the main thread and shows it in both charts. */
    private fun loadHistory() {
        val range = Prefs.historyRange(ctx) ?: return
        historyMode = true
        historyLoadedAt = System.currentTimeMillis()
        val c = ctx.applicationContext
        Thread {
            val hd = try {
                History.load(c, range, System.currentTimeMillis())
            } catch (e: Exception) {
                Db.get(c).logError("historia", e.javaClass.simpleName + ": " + e.message)
                null
            }
            chart.post {
                if (!historyMode || hd == null) return@post
                chart.history = hd
                indoorChart?.history = hd
            }
        }.start()
    }

    /** Range choice: last 7 / 30 / 365 days or two dates; saved, then [done]. */
    private fun chooseRange(done: () -> Unit) {
        val items = arrayOf("Viimeiset 7 päivää", "Viimeiset 30 päivää", "Viimeiset 365 päivää", "Valitse aikaväli…")
        try {
            android.app.AlertDialog.Builder(ctx)
                .setTitle("Historian aikaväli")
                .setItems(items) { _, i ->
                    when (i) {
                        0 -> { Prefs.setHistoryRange(ctx, "7"); done() }
                        1 -> { Prefs.setHistoryRange(ctx, "30"); done() }
                        2 -> { Prefs.setHistoryRange(ctx, "365"); done() }
                        else -> pickDates(done)
                    }
                }
                .setNegativeButton("Peruuta", null)
                .show()
        } catch (e: Exception) {
            // No window for a dialog (screensaver): fall back to the last 7 days
            if (Prefs.historyRange(ctx) == null) Prefs.setHistoryRange(ctx, "7")
            done()
        }
    }

    private fun pickDates(done: () -> Unit) {
        val today = java.time.LocalDate.now()
        val first = today.minusDays(7)
        android.app.DatePickerDialog(ctx, { _, y, m, d ->
            val from = java.time.LocalDate.of(y, m + 1, d)
            android.app.DatePickerDialog(ctx, { _, y2, m2, d2 ->
                var to = java.time.LocalDate.of(y2, m2 + 1, d2)
                var a = from
                if (to.isBefore(a)) { val t = a; a = to; to = t }
                Prefs.setHistoryRange(ctx, "c:${a.toEpochDay()}:${to.toEpochDay()}")
                done()
            }, today.year, today.monthValue - 1, today.dayOfMonth).apply {
                setTitle("Loppupäivä")
                datePicker.maxDate = System.currentTimeMillis()
            }.show()
        }, first.year, first.monthValue - 1, first.dayOfMonth).apply {
            setTitle("Alkupäivä")
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    /** The star's beam: full power the first time, then only a fizzle until 10 minutes without taps. */
    private fun starBeam(from: View, x: Float, y: Float) {
        val o = beamOverlay ?: return
        val now = System.currentTimeMillis()
        val charged = now - lastStarTap > 10 * 60_000L
        lastStarTap = now
        val a = IntArray(2)
        val r = IntArray(2)
        from.getLocationInWindow(a)
        o.getLocationInWindow(r)
        val ox = a[0] - r[0] + x
        val oy = a[1] - r[1] + y
        if (charged) o.charge(ox, oy) else o.fizzle(ox, oy)
    }

    private fun smokeAt(from: View, x: Float, y: Float, level: Int) {
        val o = smokeOverlay ?: return
        val a = IntArray(2)
        val r = IntArray(2)
        from.getLocationInWindow(a)
        o.getLocationInWindow(r)
        o.puff(a[0] - r[0] + x, a[1] - r[1] + y, level)
    }

    /**
     * The dog (DogChoice): a 7 % chance of the cabin and of the reindeer even with presents left;
     * otherwise a bone from a present, then the reindeer if it is there, then the cabin. Away it comes
     * back after two minutes.
     */
    private fun dogTap() {
        val ind = indoorChart ?: return
        val run = dogRun ?: return
        if (ind.dogBusy() || run.busy) return
        val deer = sleighView
        val scene = chart.cabin()
        val go = DogChoice.pick(kotlin.random.Random.nextDouble(), ind.giftLeft(), deer?.deerHere == true, scene != null)
        if (go == DogChoice.Go.NONE) return
        if (go == DogChoice.Go.GIFT) {
            ind.fetchGift()
            return
        }
        val (homeLocal, px) = ind.dogHome() ?: return
        val home = toOverlay(ind, homeLocal, run)
        if (go == DogChoice.Go.DEER && deer != null) {
            ind.dogAway()
            // The reindeer's lane at the top, as in SleighView: its top 14 art pixels below the window's top
            val lane = (14f + PixelArt.height(PixelArt.REINDEER)) * deer.deerPx
            val r = IntArray(2)
            run.getLocationInWindow(r)
            run.chase(home, px, lane - r[1])
            run.postDelayed({ deer.flee() }, 300)
        } else if (scene != null) {
            ind.dogAway()
            run.toCabin(home, px, toOverlay(chart, scene.door, run), scene.px)
        }
    }

    /** A 1.5 s press on the cabin: in through its door (the overlay does the rest). */
    private fun visitCabin(s: CabinScene) {
        val o = cabinVisit ?: return
        if (o.busy) return
        val top = s.bottom - PixelArt.height(PixelArt.CABIN) * s.px
        val r = toOverlay(chart, android.graphics.RectF(s.left, top, s.left + 1f, s.bottom), o)
        o.enter(CabinScene(s.px, r.left, r.bottom), dogRun?.inCabin == true, cabinSky())
    }

    /**
     * The weather for the cabin's windows, now: daylight from the sun's elevation at the place, clouds and
     * fog from the forecast symbol, precipitation from radar or forecast, the moon's phase, the outdoor
     * sensor (or the forecast) on the thermometer. A fixed sky from the Dev page wins.
     */
    private fun cabinSky(): CabinSky {
        val now = System.currentTimeMillis()
        val preset = Prefs.cabinWeather(ctx)
        CabinSky.PRESETS.getOrNull(preset - 1)?.let { return it.second }
        val lat = Prefs.lat(ctx)
        val lon = Prefs.lon(ctx)
        val db = Db.get(ctx)
        val latest = db.latestForecastFetch(lat, lon)
        val fc = if (latest > 0) db.forecast(latest, now - 2 * 3600_000L, now + 3 * 3600_000L) else emptyList()
        val cur = fc.lastOrNull { it.ts <= now } ?: fc.firstOrNull()
        val sym = cur?.symbol ?: ""
        val nc = Weather.nowcast?.takeIf { kotlin.math.abs(it.lat - lat) < 0.001 && kotlin.math.abs(it.lon - lon) < 0.001 }
        val mm = Weather.precipNow(nc, fc, now) ?: cur?.precip ?: 0.0
        val fog = sym.startsWith("fog")
        val wet = mm >= 0.05 || listOf("rain", "snow", "sleet", "drizzle").any { sym.contains(it) }
        val cloud = when {
            fog || wet || sym.startsWith("cloudy") -> 1.0
            sym.startsWith("clearsky") -> 0.0
            sym.startsWith("fair") -> 0.25
            sym.startsWith("partlycloudy") -> 0.55
            else -> 0.4
        }
        val fall = if (!wet) null else when (Weather.kindFor(sym, cur?.temp ?: Double.NaN)) {
            PrecipKind.SNOW -> Fall.SNOW
            PrecipKind.SLEET -> Fall.SLEET
            PrecipKind.RAIN -> Fall.RAIN
        }
        val o = Prefs.outdoor(ctx)?.let { Live.latest[it] }
        val temp = if (o != null && now - o.ts < Health.SENSOR_STALE_MS) o.r.tempC else Weather.tempAt(fc, now) ?: Double.NaN
        return CabinSky(
            if (Prefs.hasPlace(ctx)) Sun.elevation(now, lat, lon) else -30.0, cloud, fog, fall,
            if (wet) kotlin.math.sqrt(maxOf(mm, 0.1) / 4).coerceIn(0.1, 1.0) else 0.0,
            CabinSky.moonPhase(now), temp, Aurora.levelNow(ctx),
        )
    }

    /** Test button: every pending Christmas timer runs out in three seconds. */
    /** ([x], [y]) in [root] as coordinates in [v]. */
    private fun toView(v: View, x: Float, y: Float, root: View): Pair<Float, Float> {
        val r = toOverlay(root, android.graphics.RectF(x, y, x, y), v)
        return r.left to r.top
    }

    /** The bells, if ([x], [y]) in [root] is on them (not on their see-through gaps); not while something is open on top. */
    private fun bellsAt(x: Float, y: Float, root: View): BellsView? {
        val b = bells ?: return null
        if (::overlay.isInitialized && overlay.visibility == View.VISIBLE) return null
        if (cabinVisit?.busy == true) return null
        val p = toView(b, x, y, root)
        return if (b.hits(p.first, p.second)) b else null
    }

    /** The intact snow cap of a shown card at ([x], [y]) in [root], if any (not while something is open on top). */
    private fun capAt(x: Float, y: Float, root: View): SnowCapDrawable? {
        if (::overlay.isInitialized && overlay.visibility == View.VISIBLE) return null
        if (cabinVisit?.busy == true) return null
        for ((v, cap) in snowCards) {
            if (!v.isShown || !cap.intact) continue
            if (toOverlay(v, cap.hitRect(), root).contains(x, y)) return cap
        }
        return null
    }

    private fun fastForward() {
        chart.fastForward()
        for ((_, cap) in snowCards) cap.fastForward()
        indoorChart?.fastForward()
        sleighView?.fastForward()
        dogRun?.fastForward()
        bells?.fastForward()
        if (lastStarTap != 0L) lastStarTap = System.currentTimeMillis() - 10 * 60_000L + 3000L
        android.widget.Toast.makeText(ctx, "Ajastimet: 3 s", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** A rectangle in [from]'s coordinates, in [to]'s coordinates. */
    private fun toOverlay(from: View, r: android.graphics.RectF, to: View): android.graphics.RectF {
        val a = IntArray(2)
        val b = IntArray(2)
        from.getLocationInWindow(a)
        to.getLocationInWindow(b)
        val dx = (a[0] - b[0]).toFloat()
        val dy = (a[1] - b[1]).toFloat()
        return android.graphics.RectF(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy)
    }

    private fun hideWarnings() {
        overlay.visibility = View.GONE
    }

    /** All warnings for the place with their times and details. Any tap closes it; nothing under it reacts. */
    private fun showWarnings() {
        val now = System.currentTimeMillis()
        val lat = Prefs.lat(ctx)
        val lon = Prefs.lon(ctx)
        val list = Warnings.forPlace(Warnings.current(now), lat, lon, now)
        val notices = Health.notices(ctx, now)
        if (list.isEmpty() && notices.isEmpty()) return
        val fmt = SimpleDateFormat("ccc d.M. 'klo' H.mm", FI)
        overlayList.removeAllViews()
        if (notices.isNotEmpty()) {
            overlayList.addView(tv(22f, bold = true).apply {
                text = "Laitteen tila"
                setPadding(0, 0, 0, ui.px(8f))
            })
            for (n in notices) {
                val head = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, ui.px(12f), 0, ui.px(4f))
                }
                head.addView(if (n.battery) BatteryIcon(ctx) else NoticeIcon(ctx), lp(ui.px(24f), ui.px(24f)))
                head.addView(tv(19f, if (n.battery) BATTERY_RED else FG, bold = true, single = false).apply {
                    text = n.text
                    setPadding(ui.px(10f), 0, 0, 0)
                }, lp(0, WRAP_CONTENT, 1f))
                overlayList.addView(head)
                overlayList.addView(tv(16f, FG, single = false).apply { text = n.detail })
            }
        }
        if (list.isEmpty()) {
            overlayList.addView(tv(13f, MUTED, single = false).apply {
                text = "Napauta sulkeaksesi"
                setPadding(0, ui.px(18f), 0, 0)
            })
            overlay.visibility = View.VISIBLE
            return
        }
        overlayList.addView(tv(22f, bold = true).apply {
            text = "Säävaroitukset · ${Prefs.placeName(ctx)}"
            setPadding(0, if (notices.isEmpty()) 0 else ui.px(24f), 0, ui.px(8f))
        })
        for (w in list) {
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.px(16f), 0, ui.px(4f))
            }
            head.addView(WarnIcon(ctx, w.level), lp(ui.px(26f), ui.px(24f)))
            head.addView(tv(19f, bold = true, single = false).apply {
                text = w.headline.ifBlank { w.event }
                setPadding(ui.px(10f), 0, 0, 0)
            }, lp(0, WRAP_CONTENT, 1f))
            overlayList.addView(head)
            val level = when (w.level) {
                WarnLevel.YELLOW -> "keltainen"
                WarnLevel.ORANGE -> "oranssi"
                WarnLevel.RED -> "punainen"
            }
            val meta = listOfNotNull(
                "Voimassa ${fmt.format(Date(w.onset))} – ${fmt.format(Date(w.expires))}",
                "taso $level",
                w.probability.takeIf { it.isNotBlank() }?.let { "todennäköisyys $it" },
            ).joinToString(" · ")
            overlayList.addView(tv(15f, MUTED, single = false).apply { text = meta })
            val areas = Warnings.areasAt(w, lat, lon)
            if (areas.isNotEmpty()) overlayList.addView(tv(15f, MUTED, single = false).apply { text = "Alue: " + areas.joinToString(", ") })
            for (t in listOf(w.description, w.impacts, w.instruction)) {
                if (t.isBlank()) continue
                overlayList.addView(tv(16f, FG, single = false).apply {
                    text = t
                    setPadding(0, ui.px(6f), 0, 0)
                })
            }
        }
        overlayList.addView(tv(13f, MUTED, single = false).apply {
            text = (if (Warnings.simulating(now)) "Simulaatio · " else "") + "Lähde: Ilmatieteen laitos · napauta sulkeaksesi"
            setPadding(0, ui.px(18f), 0, 0)
        })
        overlay.visibility = View.VISIBLE
    }

    private fun build(): View {
        val pad = ui.px(20f)
        val gap = ui.px(14f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(pad, if (Theme.christmas) ui.px(GARLAND_H + 6f) else pad, pad, pad)
            clipChildren = false
        }

        // Header
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        clock = tv(if (compact) 48f else 64f, if (Theme.christmas) Theme.GOLD else FG, bold = true)
        if (Theme.christmas) {
            // Santa hat tilted on the first digit of the clock
            header.clipChildren = false
            val clockFrame = android.widget.FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
            // WRAP_CONTENT: a MATCH_PARENT TextView keeps the width of its first text and ellipsizes later ones
            clockFrame.addView(clock, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            // Easter egg: a tap makes the hat hop one digit to the right (tilting the other way each
            // time), and from the last digit back to the first, with a puff of snow
            val hatView = SantaHatView(ctx).apply {
                translationX = -ui.pxF(if (compact) 10f else 12f)
                translationY = -ui.pxF(if (compact) 6f else 8f)
                rotation = -HAT_TILT
                setOnClickListener { hopHat() }
            }
            hat = hatView
            hatFrame = clockFrame
            clockFrame.addView(hatView, android.widget.FrameLayout.LayoutParams(
                ui.px(if (compact) 42f else 52f), ui.px(if (compact) 33f else 41f), Gravity.TOP or Gravity.START
            ))
            header.addView(clockFrame)
        } else {
            header.addView(clock)
        }
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.px(20f), 0, ui.px(12f), 0)
        }
        date = tv(22f)
        // Theme button: during the Christmas season (1.12.–6.1.) a tap on the date switches between
        // the Christmas and the default theme. The main view rebuilds itself within a second.
        date.setOnClickListener {
            val today = java.time.LocalDate.now()
            if (ThemeId.CHRISTMAS.inSeason(today)) {
                Theme.choose(ctx, if (Theme.christmas) ThemeId.DEFAULT else ThemeId.CHRISTMAS, today)
            }
        }
        val dateRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dateRow.addView(date)
        warnBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.px(18f), ui.px(6f), ui.px(8f), ui.px(6f))
            setOnClickListener { showWarnings() }
        }
        dateRow.addView(warnBox)
        info.addView(dateRow)
        placeLine = tv(17f, MUTED).apply { setPadding(0, ui.px(4f), 0, 0) }
        info.addView(placeLine)
        if (!compact) {
            sunLine = tv(17f, MUTED).apply { setPadding(0, ui.px(4f), 0, 0) }
            info.addView(sunLine)
        }
        header.addView(info, lp(0, WRAP_CONTENT, 1f))
        // Christmas: bells and spruce sprigs left of the buttons when at most one warning is shown
        bells = if (Theme.christmas && ui.mode != LayoutMode.COMPACT) BellsView(ctx).apply { visibility = View.GONE } else null
        bells?.let {
            header.addView(it, LinearLayout.LayoutParams(ui.px(280f), ui.px(80f)).apply { rightMargin = ui.px(24f) })
            // Drawn over the cards below where it reaches past the header
            header.outlineProvider = null
            header.translationZ = ui.pxF(2f)
            // Notes and needles fly past its edges
            snowViews.add(it)
        }
        // Shown only when GitHub has a newer build; opens the download in the browser
        updateButton = Button(ctx).apply {
            text = "Päivitys saatavilla"
            isAllCaps = false
            ui.text(this, 16f)
            minHeight = ui.px(56f)
            visibility = View.GONE
            setOnClickListener { Updater.update(ctx) }
            christmasButton(this)
        }
        header.addView(updateButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = ui.px(8f) })
        // One tap: Settings. Two quick taps: the hidden Dev page.
        header.addView(Button(ctx).apply {
            text = "Asetukset"
            isAllCaps = false
            ui.text(this, 18f)
            minHeight = ui.px(56f)
            minWidth = ui.px(120f)
            var firstTap = 0L
            val settings = Runnable { open(Screen.SETTINGS) }
            setOnClickListener { v ->
                val t = android.os.SystemClock.uptimeMillis()
                if (firstTap != 0L && t - firstTap < DOUBLE_TAP_MS) {
                    v.removeCallbacks(settings)
                    firstTap = 0L
                    open(Screen.DEV)
                } else {
                    firstTap = t
                    v.postDelayed(settings, DOUBLE_TAP_MS)
                }
            }
            christmasButton(this, snow = true)
        })
        col.addView(header)

        // Body
        val body = LinearLayout(ctx).apply {
            orientation = if (ui.mode == LayoutMode.WIDE) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        col.addView(body, lp(MATCH_PARENT, 0, 1f).apply { topMargin = gap })

        val main = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        main.addView(top, lp(MATCH_PARENT, ui.px(if (compact) 104f else 128f)))

        val outCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // The Ulkona card's text sits highest, so less snow reaches into it and the head row is a bit lower
        card(outCard, snowInside = 6f)
        // A tap on the Ulkona card switches both charts between the normal view and history
        outCard.isClickable = true
        outCard.setOnClickListener { toggleHistory() }
        val outHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            translationY = ui.pxF(2f)
        }
        outHead.addView(tv(16f, MUTED).apply { text = "Ulkona" }, lp(0, WRAP_CONTENT, 1f))
        outDetail = tv(16f, MUTED).apply { gravity = Gravity.END }
        outHead.addView(outDetail)
        outCard.addView(outHead)
        val outRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        outTemp = tv(if (compact) 44f else 56f, bold = true)
        outRow.addView(outTemp, lp(0, WRAP_CONTENT, 1f))
        val fcCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        fcCol.addView(tv(14f, MUTED).apply { text = "Ennuste nyt"; gravity = Gravity.END })
        fcTemp = tv(22f).apply { gravity = Gravity.END }
        fcCol.addView(fcTemp)
        fcPrecip = tv(15f, Color.parseColor("#5ec8e5")).apply { gravity = Gravity.END }
        fcCol.addView(fcPrecip)
        outRow.addView(fcCol)
        outCard.addView(outRow)
        precipLine = tv(17f, Color.parseColor("#5ec8e5"))
        outCard.addView(precipLine)
        top.addView(outCard, lp(0, MATCH_PARENT, 1.8f))

        fun tile(label: String, value: String, detail: String): Triple<TextView, TextView, TextView> {
            val t = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            card(t)
            val l = tv(16f, MUTED).apply { text = label }
            t.addView(l)
            val v = tv(if (compact) 34f else 42f, bold = true).apply { text = value }
            t.addView(v)
            val d = tv(16f, MUTED).apply { text = detail }
            t.addView(d)
            top.addView(t, lp(0, MATCH_PARENT, 1f).apply { leftMargin = gap })
            return Triple(l, v, d)
        }
        if (!compact) {
            val a = tile("Viime yö alin", "–", "")
            lastNightLabel = a.first
            lastNightValue = a.second
            lastNightDetail = a.third
            val b = tile("Ensi yö ennuste", "–", "")
            nightValue = b.second
            nightDetail = b.third
        } else {
            lastNightValue = TextView(ctx)
            lastNightDetail = TextView(ctx)
        }
        val ind = tile("Sisällä", "–", "")
        indoorValue = ind.second
        indoorDetail = ind.third

        chart = ChartView(ctx, ui, indoorLegend = !compact).apply {
            onChangeRange = { chooseRange { loadHistory() } }
            onSmoke = { x, y, level -> smokeAt(this, x, y, level) }
            onCabinHold = { s -> visitCabin(s) }
        }
        // Christmas: tinsel garlands fill the gaps between the cards (same height, so the layout stays)
        val tinsel = Theme.christmas && Theme.tinsel(ctx)
        if (tinsel) main.addView(TinselView(ctx, gold = true), lp(MATCH_PARENT, gap))
        main.addView(chart, lp(MATCH_PARENT, 0, 1f).apply { if (!tinsel) topMargin = gap })
        if (!compact) {
            indoorChart = IndoorChartView(ctx, ui).apply {
                onDogTap = { dogTap() }
                onTreeTap = { x, y -> starBeam(this, x, y) }
            }
            if (tinsel) main.addView(TinselView(ctx, gold = false), lp(MATCH_PARENT, gap))
            main.addView(indoorChart, lp(MATCH_PARENT, 0, 0.3f).apply { if (!tinsel) topMargin = gap })
        }

        when (ui.mode) {
            LayoutMode.WIDE -> {
                body.addView(main, lp(0, MATCH_PARENT, 1f))
                body.addView(sidePanel(), lp(ui.px(360f), MATCH_PARENT).apply { leftMargin = gap })
            }
            LayoutMode.STACKED -> {
                body.addView(main, lp(MATCH_PARENT, 0, 1.6f))
                body.addView(sidePanel(), lp(MATCH_PARENT, 0, 1f).apply { topMargin = gap })
            }
            LayoutMode.COMPACT -> body.addView(main, lp(MATCH_PARENT, 0, 1f))
        }
        return col
    }

    /** The panel beside the charts: the weather rating buttons, or the lunch list when it is switched on. */
    private fun sidePanel(): View = if (Lunch.ENABLED) lunchPanel() else ratingPanel()

    /**
     * Is the weather ikävä, ookoo or hyvä? One tap stores the rating for the current period (Rating);
     * another tap in the same period changes it. Below the three small buttons the diary box: today's
     * entry, a tap opens it for writing (DiaryActivity), and the earlier days are behind a button.
     */
    private fun ratingPanel(): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card(col)
        val head = tv(20f, FG, bold = true).apply { text = "Millainen sää on?" }
        if (Theme.christmas) {
            head.background = GradientDrawable().apply {
                setColor(Theme.BUTTON)
                cornerRadius = ui.pxF(10f)
            }
            head.setPadding(ui.px(12f), ui.px(8f), ui.px(12f), ui.px(8f))
        }
        col.addView(head, lp(MATCH_PARENT, WRAP_CONTENT))
        ratingPeriod = tv(14f, MUTED).also { col.addView(it, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.px(4f) }) }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        val options = listOf(
            Triple(Rating.GOOD, "👍", "Hyvä"),
            Triple(Rating.OK, "👍", "Ookoo"),
            Triple(Rating.BAD, "👎", "Ikävä"),
        )
        val made = ArrayList<Pair<Int, View>>()
        for ((i, o) in options.withIndex()) {
            val (value, emoji, word) = o
            val b = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(ui.px(4f), ui.px(6f), ui.px(4f), ui.px(6f))
                addView(tv(26f, FG).apply {
                    text = emoji
                    gravity = Gravity.CENTER
                    // Thumb up turned a quarter: the neutral thumb
                    if (value == Rating.OK) rotation = 90f
                }, lp(WRAP_CONTENT, WRAP_CONTENT))
                addView(tv(14f, FG, bold = true).apply {
                    text = word
                    gravity = Gravity.CENTER
                }, lp(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.px(2f) })
                setOnClickListener { rate(value) }
            }
            row.addView(b, lp(0, ui.px(72f), 1f).apply { if (i > 0) leftMargin = ui.px(8f) })
            made.add(value to b)
        }
        ratingButtons = made
        col.addView(row, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.px(8f) })
        ratingSaved = tv(13f, MUTED).also { col.addView(it, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.px(4f) }) }

        // Diary: title with its buttons, then today's entry
        val diaryHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        diaryHead.addView(tv(18f, FG, bold = true).apply { text = "Päiväkirja" }, lp(0, WRAP_CONTENT, 1f))
        fun chip(t: String, mode: Diary.Mode) = tv(15f, FG, bold = true).apply {
            text = t
            gravity = Gravity.CENTER
            minHeight = ui.px(40f)
            setPadding(ui.px(12f), 0, ui.px(12f), 0)
            background = GradientDrawable().apply {
                setColor(if (Theme.christmas) Theme.RED else Theme.p.chip)
                cornerRadius = ui.pxF(10f)
            }
            setOnClickListener {
                Diary.pendingMode = mode
                open(Screen.DIARY)
            }
        }
        diaryHead.addView(chip("🎤", Diary.Mode.SPEAK))
        diaryHead.addView(chip("Aiemmat", Diary.Mode.HISTORY), lp(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.px(8f) })
        col.addView(diaryHead, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.px(12f) })
        diaryBox = tv(16f, FG, single = false).apply {
            gravity = Gravity.TOP or Gravity.START
            ellipsize = TextUtils.TruncateAt.END
            setPadding(ui.px(12f), ui.px(10f), ui.px(12f), ui.px(10f))
            background = GradientDrawable().apply {
                setColor(Theme.p.chip)
                cornerRadius = ui.pxF(10f)
            }
            setOnClickListener {
                Diary.pendingMode = Diary.Mode.EDIT
                open(Screen.DIARY)
            }
        }
        col.addView(diaryBox, lp(MATCH_PARENT, 0, 1f).apply { topMargin = ui.px(8f); bottomMargin = ui.px(6f) })
        if (Theme.christmas) col.addView(SleighView(ctx).apply {
            sleighView = this
            onSantaTap = { x, y, deerHere -> showBubble(this, x, y, if (deerHere) "Ho ho ho!" else SantaLines.next()) }
            onDeerRun = { x, y -> showBubble(this, x, y, "Perhana!") }
            snowViews.add(this)
        }, lp(MATCH_PARENT, ui.px(72f)).apply { topMargin = ui.px(4f) })
        ratingKey = ""
        diaryKey = ""
        refreshRating()
        return col
    }

    /** Today's diary entry in the box; empty again after midnight. Reads only when the day or the diary changes. */
    private fun refreshDiary() {
        val box = diaryBox ?: return
        val today = java.time.LocalDate.now()
        val key = "$today/${Diary.version}"
        if (key == diaryKey) return
        diaryKey = key
        val text = Db.get(ctx).diary(today)?.trim().orEmpty()
        if (text.isEmpty()) {
            box.text = "Kirjoita tähän päivän merkintä…"
            box.setTextColor(MUTED)
        } else {
            box.text = text
            box.setTextColor(FG)
        }
    }

    private fun rate(value: Int) {
        val (period, day) = Rating.periodAt(java.time.LocalDateTime.now())
        val db = Db.get(ctx)
        if (db.rating(day, period) != value) {
            db.addRating(System.currentTimeMillis(), day, period, value)
            db.logEvent("sääarvio", "$day ${period.hours}: ${Rating.word(value)}")
        }
        val t = java.time.LocalTime.now()
        ratingSaved?.text = "Tallennettu klo ${t.hour}.${"%02d".format(t.minute)}: ${Rating.word(value)}"
        ratingKey = ""
        refreshRating()
    }

    /** The current period and its rating; reads the database only when the period changes or after a tap. */
    private fun refreshRating() {
        if (ratingButtons.isEmpty()) return
        val (period, day) = Rating.periodAt(java.time.LocalDateTime.now())
        val key = "$day/${period.code}"
        if (key == ratingKey) return
        ratingKey = key
        val chosen = Db.get(ctx).rating(day, period)
        ratingPeriod?.text = "${period.label} ${period.hours} · ${Lunch.dayLabel(day.dayOfWeek)} ${day.dayOfMonth}.${day.monthValue}."
        for ((value, v) in ratingButtons) {
            val fill = if (value != chosen) Theme.p.chip else when (value) {
                Rating.GOOD -> Color.parseColor("#2f8f4e")
                Rating.BAD -> Color.parseColor("#b23b42")
                else -> Color.parseColor("#b0862a")
            }
            v.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = ui.pxF(14f)
                if (value == chosen) setStroke(ui.px(2f), FG)
            }
        }
    }

    private fun lunchPanel(): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card(col)
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun arrow(t: String, step: Int) = tv(24f, FG, bold = true).apply {
            text = t
            gravity = Gravity.CENTER
            minWidth = ui.px(44f)
            minHeight = ui.px(40f)
            background = GradientDrawable().apply {
                setColor(if (Theme.christmas) Theme.RED else Theme.p.chip)
                cornerRadius = ui.pxF(10f)
            }
            setOnClickListener { stepDay(step) }
        }
        lunchTitle = tv(20f, FG, bold = true)
        if (Theme.christmas) {
            // Red band behind the lunch title (cream text 6.7:1); the day arrows sit on it
            head.background = GradientDrawable().apply {
                setColor(Theme.BUTTON)
                cornerRadius = ui.pxF(10f)
            }
            head.setPadding(ui.px(12f), ui.px(4f), ui.px(4f), ui.px(4f))
        }
        head.addView(lunchTitle, lp(0, WRAP_CONTENT, 1f))
        prevDay = arrow("‹", -1)
        nextDay = arrow("›", 1)
        head.addView(prevDay)
        head.addView(nextDay, lp(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.px(6f) })
        col.addView(head)
        val list = ReorderList(ctx) { visibleIds -> saveOrder(visibleIds) }
        lunchList = list
        col.addView(ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }, lp(MATCH_PARENT, 0, 1f))
        if (Theme.christmas) col.addView(SleighView(ctx).apply {
            sleighView = this
            onSantaTap = { x, y, deerHere -> showBubble(this, x, y, if (deerHere) "Ho ho ho!" else SantaLines.next()) }
            onDeerRun = { x, y -> showBubble(this, x, y, "Perhana!") }
            // The reindeer runs off and walks back in from outside this view
            snowViews.add(this)
        }, lp(MATCH_PARENT, ui.px(72f)).apply { topMargin = ui.px(4f) })
        return col
    }

    /** The shown restaurants were reordered; keep the others in their slots. */
    private fun saveOrder(visibleIds: List<String>) {
        val db = Db.get(ctx)
        val all = db.restaurantOrder().map { it.id }
        val shown = visibleIds.toSet()
        val it = visibleIds.iterator()
        db.setRestaurantOrder(all.map { id -> if (id in shown && it.hasNext()) it.next() else id })
        lunchSignature = ""
    }

    /** Official warnings for the place on the date row: level-coloured triangle and the warning name. */
    /**
     * Warning row: device notices (sensors, tracking, stale data) first. While there are any, weather
     * warnings are not listed but a short note says that they exist; a tap shows everything.
     */
    private fun fillWarnings(now: Long) {
        val list = Warnings.forPlace(Warnings.current(now), Prefs.lat(ctx), Prefs.lon(ctx), now)
        val notices = Health.notices(ctx, now)
        val sig = notices.joinToString("|") { it.text } + "#" +
            list.joinToString("|") { "${it.event}${it.level}${it.onset > now}" }
        if (sig == warnSignature) return
        warnSignature = sig
        warningCount = list.size + notices.size
        warnBox.removeAllViews()
        if (notices.isNotEmpty()) {
            for (n in notices.take(2)) {
                warnBox.addView(if (n.battery) BatteryIcon(ctx) else NoticeIcon(ctx), lp(ui.px(22f), ui.px(22f)))
                warnBox.addView(tv(18f, if (n.battery) BATTERY_RED else FG, bold = true).apply {
                    text = n.text
                    setPadding(ui.px(6f), 0, ui.px(16f), 0)
                })
            }
            if (notices.size > 2) warnBox.addView(tv(18f, FG, bold = true).apply {
                text = "+${notices.size - 2}"
                setPadding(0, 0, ui.px(16f), 0)
            })
            if (list.isNotEmpty()) warnBox.addView(tv(13f, MUTED).apply {
                text = "+ säävaroituksia (${list.size})"
            })
            return
        }
        val day = SimpleDateFormat("ccc H.mm", FI)
        for (w in list.take(3)) {
            warnBox.addView(WarnIcon(ctx, w.level), lp(ui.px(24f), ui.px(22f)))
            val txt = w.event + if (w.onset > now) " " + day.format(Date(w.onset)) + " alkaen" else ""
            warnBox.addView(tv(18f, FG, bold = true).apply {
                text = txt
                setPadding(ui.px(6f), 0, ui.px(16f), 0)
            })
        }
        if (list.size > 3) warnBox.addView(tv(18f, FG, bold = true).apply {
            text = "+${list.size - 3}"
            setPadding(0, 0, ui.px(16f), 0)
        })
        if (list.isNotEmpty()) warnBox.addView(tv(13f, MUTED).apply {
            text = if (Warnings.simulating(now)) "simulaatio" else "Ilmatieteen laitos"
        })
    }

    private fun stepDay(step: Int) {
        dayOffset = (dayOffset + step).coerceIn(0, MAX_DAYS_AHEAD)
        refreshLunch()
    }

    private fun refreshLunch() {
        if (lunchList == null) return
        val date = java.time.LocalDate.now().plusDays(dayOffset.toLong())
        lunchTitle?.text = if (dayOffset == 0) "Lounas tänään"
        else "Lounas ${Lunch.dayLabel(date.dayOfWeek)} ${date.dayOfMonth}.${date.monthValue}."
        prevDay?.alpha = if (dayOffset == 0) 0.3f else 1f
        nextDay?.alpha = if (dayOffset == MAX_DAYS_AHEAD) 0.3f else 1f
        fillLunch(Lunch.forDate(ctx, date), date)
    }

    private fun fillLunch(items: List<LunchToday>, date: java.time.LocalDate) {
        val list = lunchList ?: return
        if (list.dragging) return
        val sig = date.toString() + "#" + items.joinToString("|") { "${it.r.id}:${it.hours}:${it.dish}:${it.failed}" }
        if (sig == lunchSignature) return
        lunchSignature = sig
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(tv(15f, MUTED, single = false).apply {
                text = if (dayOffset == 0) "Ei lounaita tänään valituissa ravintoloissa."
                else "Ei lounaita tänä päivänä valituissa ravintoloissa."
                setPadding(0, ui.px(14f), 0, 0)
            })
            return
        }
        for (l in items) {
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                tag = l.r.id
                setPadding(0, ui.px(12f), 0, ui.px(4f))
            }
            item.addView(tv(17f, bold = true).apply { text = l.r.name })
            val meta = listOf(l.hours, l.r.price).filter { it.isNotBlank() }.joinToString(" · ")
            val body = when {
                l.dish != null -> l.dish
                l.failed -> "${l.r.text} · päivän listaa ei saatu"
                else -> l.r.text
            }
            item.addView(tv(15f, if (l.dish != null) FG else MUTED, single = false).apply { text = body })
            if (meta.isNotEmpty()) item.addView(tv(14f, MUTED).apply { text = meta })
            list.addItem(item)
        }
    }
    /** Christmas: red button with cream text (6.7:1); [snow] adds a snow cap when switched on. */
    private fun christmasButton(b: Button, snow: Boolean = false) {
        if (!Theme.christmas) return
        b.backgroundTintList = android.content.res.ColorStateList.valueOf(Theme.BUTTON)
        b.setTextColor(Theme.p.fg)
        if (snow && snowOn) {
            // The button's visible shape is inset in its background (6 dp top, 4 dp sides)
            val cap = SnowCapDrawable(snowUnit(), ui.pxF(6f), ui.pxF(4f), ui.pxF(6f), ui.pxF(4f))
            b.foreground = cap
            snowViews.add(b)
            snowCards.add(b to cap)
        }
    }

    private var trackingTriedAt = 0L

    /**
     * The sensor service should run but does not (e.g. stopped by the system): restart it while a view
     * is in front, where Android allows it, at most once a minute, and log it for debugging.
     */
    private fun checkTracking(now: Long) {
        if (ScanService.running || !Prefs.autostart(ctx) || now - trackingTriedAt < 60_000L) return
        if (!ScanService.hasPermissions(ctx)) return
        trackingTriedAt = now
        try {
            ScanService.start(ctx)
            Db.get(ctx).logError("seuranta_pysähtynyt", "käynnistetty uudelleen päänäkymästä")
        } catch (e: Exception) {
            Db.get(ctx).logError("seuranta_uudelleenkäynnistys", e.javaClass.simpleName)
        }
    }

    private fun deg(v: Double) = String.format(FI, "%.1f°", v).replace('-', '−')

    fun update() {
        val now = Date()
        val ct = SimpleDateFormat("HH.mm", FI).format(now)
        if (clock.text.toString() != ct) {
            clock.text = ct
            // Keep the hat on its digit when the digits' widths change
            if (hatIndex > 0 && hatAnim?.isRunning != true) clock.post { hat?.translationX = hatX(hatIndex) }
        }
        date.text = SimpleDateFormat("cccc d.M.yyyy", FI).format(now).replaceFirstChar { it.uppercase() }

        checkTracking(now.time)
        updateButton.visibility = if (Updater.available > installedBuild) View.VISIBLE else View.GONE
        bells?.visibility = if (warningCount <= 1 && updateButton.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        val tracking = ScanService.running
        outDetail.setTextColor(if (tracking) MUTED else ALERT)
        indoorDetail.setTextColor(if (tracking) MUTED else ALERT)
        val o = Prefs.outdoor(ctx)?.let { Live.latest[it] }
        val oStale = o != null && now.time - o.ts > Health.SENSOR_STALE_MS
        if (oStale) outDetail.setTextColor(ALERT)
        if (!tracking) {
            outTemp.text = "–"
            outDetail.text = TRACKING_OFF
        } else if (o != null && oStale) {
            outTemp.text = "–"
            outDetail.text = SENSOR_QUIET
        } else if (o != null) {
            outTemp.text = deg(o.r.tempC)
            outDetail.text = "${Fmt.hum(o.r.humidity)} · ${Fmt.pres(o.r.pressureHpa)}"
        } else {
            outTemp.text = "–"
            outDetail.text = "ei mittausta"
        }
        val i = Prefs.indoor(ctx)?.let { Live.latest[it] }
        val iStale = i != null && now.time - i.ts > Health.SENSOR_STALE_MS
        if (iStale) indoorDetail.setTextColor(ALERT)
        if (!tracking) {
            indoorValue.text = "–"
            indoorDetail.text = TRACKING_OFF
        } else if (i != null && iStale) {
            indoorValue.text = "–"
            indoorDetail.text = SENSOR_QUIET
        } else if (i != null) {
            indoorValue.text = deg(i.r.tempC)
            indoorDetail.text = "${Fmt.hum(i.r.humidity)} · ${Fmt.pres(i.r.pressureHpa)}"
        } else {
            indoorValue.text = "–"
            indoorDetail.text = "ei mittausta"
        }
        val nowMs = now.time
        if (nowMs - loadedAt >= 60_000L || Weather.version != loadedVersion) loadData(nowMs)
        if (historyMode && nowMs - historyLoadedAt > 10 * 60_000L) loadHistory()
        if (Warnings.version != loadedWarnVersion || nowMs - loadedAt < 1500L) {
            loadedWarnVersion = Warnings.version
            fillWarnings(nowMs)
        }
        if (Lunch.version != loadedLunchVersion || nowMs - loadedAt < 1500L) {
            loadedLunchVersion = Lunch.version
            refreshLunch()
        }
        refreshRating()
        refreshDiary()
    }

    private fun at(now: Long, dayOffset: Int, hour: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, dayOffset)
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Reads the database: chart data, night values, day max, precipitation line. Once a minute. */
    private fun loadData(now: Long) {
        loadedAt = now
        loadedVersion = Weather.version
        val db = Db.get(ctx)
        val hhmm = SimpleDateFormat("HH.mm", FI)
        val start = now - CHART_HOURS * 3600_000L
        val end = now + CHART_HOURS * 3600_000L
        // By role: whichever sensor measured outdoors or indoors at the time
        val measured = db.roleTemps(Db.ROLE_OUT, start, now)
        val lat = Prefs.lat(ctx)
        val lon = Prefs.lon(ctx)
        val latest = db.latestForecastFetch(lat, lon)
        val fc = if (latest > 0) db.forecast(latest, now - 2 * 3600_000L, now + 48 * 3600_000L) else emptyList()
        val indoor = db.roleTemps(Db.ROLE_IN, start, now)
        val zone = java.time.ZoneId.systemDefault()
        val place = Prefs.hasPlace(ctx)
        sunLine?.text = if (place) Sun.headerText(java.time.LocalDate.now(zone), lat, lon, zone) else "Valitse paikka Asetuksista"
        val past = db.pastForecast(start, now, lat, lon)
        val au = Aurora.hours(ctx, start, end, now)
        val cd = ChartData(
            start, end, now, measured, fc, indoor,
            if (place) Sun.darkIntervals(start, end, lat, lon, zone) else emptyList(),
            if (place) Sun.events(start, end, lat, lon, zone) else emptyList(),
            past, au.first, au.second, Aurora.levelNow(ctx),
            db.rainHours(start, now),
        )
        chart.data = cd
        indoorChart?.data = cd

        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val (nFrom, nTo) = if (hour < 9) at(now, -1, 18) to now else at(now, -1, 18) to at(now, 0, 9)
        lastNightLabel?.text = if (hour < 9) "Tämä yö alin" else "Viime yö alin"
        val low = db.roleTemps(Db.ROLE_OUT, nFrom, nTo).minByOrNull { it.second }
        if (low != null) {
            lastNightValue.text = deg(low.second)
            lastNightDetail.text = "klo ${hhmm.format(Date(low.first))}"
        } else {
            lastNightValue.text = "–"
            lastNightDetail.text = "ei mittauksia"
        }

        val nm = Weather.nightMin(fc, now)
        nightValue?.text = nm?.let { deg(it.temp) } ?: "–"
        nightDetail?.text = nm?.let { "klo ${SimpleDateFormat("HH", FI).format(Date(it.ts))}" } ?: "ei ennustetta"

        val dayMax = db.roleTemps(Db.ROLE_OUT, at(now, 0, 0), now).maxByOrNull { it.second }
        val line = android.text.SpannableStringBuilder()
        Namedays.todayText(ctx, db.namedays(Namedays.todayKey()), FG)?.let { line.append(it).append(" · ") }
        line.append(Prefs.placeName(ctx))
        dayMax?.let { line.append(" · päivän ylin ${deg(it.second)} klo ${hhmm.format(Date(it.first))}") }
        placeLine.text = line

        val nc = Weather.nowcast?.takeIf { kotlin.math.abs(it.lat - lat) < 0.001 && kotlin.math.abs(it.lon - lon) < 0.001 }
        fcTemp.text = Weather.tempAt(fc, now)?.let { deg(it) } ?: "–"
        val pn = Weather.precipNow(nc, fc, now)
        val cur = fc.lastOrNull { it.ts <= now }
        fcPrecip.text = when {
            pn == null -> ""
            pn < 0.05 -> "ei sadetta"
            else -> String.format(FI, "%.1f mm/h ", pn) + Weather.kindWord(Weather.kindFor(cur?.symbol ?: "", cur?.temp ?: Double.NaN))
        }
        fcPrecip.setTextColor(if (pn != null && pn >= 0.05) Color.parseColor("#5ec8e5") else MUTED)
        val p = Weather.precipText(nc, fc, now)
        precipLine.text = p ?: ""
        precipLine.visibility = if (p == null) View.GONE else View.VISIBLE
    }
}

class ChartData(
    val start: Long,
    val end: Long,
    val now: Long,
    val measured: List<Pair<Long, Double>>,
    val forecast: List<FcPoint>,
    val indoor: List<Pair<Long, Double>> = emptyList(),
    /** Sun below the horizon. */
    val dark: List<Pair<Long, Long>> = emptyList(),
    /** Sunrise (true) / sunset (false). */
    val sunEvents: List<Pair<Long, Boolean>> = emptyList(),
    /** Past hours: the forecast as it stood before each hour. */
    val pastForecast: List<FcPoint> = emptyList(),
    /** Northern lights per hour start, 1 possible / 2 likely: observed (up to now) and forecast (from now on). */
    val aurora: Map<Long, Int> = emptyMap(),
    val auroraForecast: Map<Long, Int> = emptyMap(),
    /** Observed level now (0: none seen, or no observation). */
    val auroraNow: Int = 0,
    /** Observed rain (Rain): end of hour, mm. */
    val rain: List<Pair<Long, Double>> = emptyList(),
)

/** History: daily highest (reddish) and lowest (bluish) when shown as lines. */
private val DAY_MAX = Color.parseColor("#ff7a7a")
private val DAY_MIN = Color.parseColor("#8fd0ff")

private fun historyExtremeLine(color: Int, ui: Ui) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.STROKE
    strokeWidth = ui.pxF(2f)
    strokeJoin = Paint.Join.ROUND
    strokeCap = Paint.Cap.ROUND
}

/** Hours shown on each side of "now": as much history as forecast. */
const val CHART_HOURS = 24L

/** Chart: 24 h measured + forecast as one curve (past hours as forecast then, future from the latest fetch), precipitation as bars. */
class ChartView(ctx: Context, private val ui: Ui, private val indoorLegend: Boolean = false) : View(ctx) {
    var data: ChartData? = null
        set(v) {
            field = v
            invalidate()
        }

    /** History instead of the 24 + 24 h view, when set. */
    var history: HistoryData? = null
        set(v) {
            field = v
            invalidate()
        }

    /** The "Vaihda pvm" button in the history view. */
    var onChangeRange: (() -> Unit)? = null
    private val chip = android.graphics.RectF()
    /** "Piilota arviot" / "Näytä arviot" in the history view. */
    private val ratingChip = android.graphics.RectF()
    private val ratingSq = Paint()

    // Christmas easter eggs: smoke from the cabin's chimney and light in its window, the snowman's rake,
    // the hanging ornaments
    private var cabinScene: CabinScene? = null
    private val ornaments by lazy { OrnamentRow(context) }

    /** Cabin door 0 closed … 1 open (the dog going in). */
    var door = 0f
    /** The cabin is on its way in or out of a visit (drawn by the overlay): not drawn here. */
    var cabinHidden = false
        set(v) { field = v; invalidate() }

    fun cabin(): CabinScene? = cabinScene

    /** Test button: the big smoke is back in three seconds, popped ornaments are mended in three seconds. */
    fun fastForward() {
        if (lastSmokeTap != 0L) lastSmokeTap = System.currentTimeMillis() - 10 * 60_000L + 3000L
        ornaments.fastForward()
        removeCallbacks(redraw)
        postDelayed(redraw, 3100L)
    }
    private val redraw = Runnable { invalidate() }
    /** Chimney smoke is drawn by the main view's topmost layer: (x, y in this view, level 3/2/1). */
    var onSmoke: ((Float, Float, Int) -> Unit)? = null
    /** Press of 1.5 s on the cabin (then no smoke). */
    var onCabinHold: ((CabinScene) -> Unit)? = null
    private var held = false
    private val holdRun = Runnable {
        held = true
        cabinScene?.let { onCabinHold?.invoke(it) }
    }
    private var smokeTaps = 0
    private var lastSmokeTap = 0L
    private var windowFrame = -1
    private var rakeT = 0f
    private var rakeUp = false
    private var windowAnim: android.animation.ValueAnimator? = null
    private var rakeAnim: android.animation.ValueAnimator? = null

    /**
     * First tap a big plume, second a medium one, then small breaths; after ten minutes without taps
     * it starts again from the big one. The window light dances meanwhile.
     */
    private fun smoke() {
        val scene = cabinScene ?: return
        val now = System.currentTimeMillis()
        if (now - lastSmokeTap > 10 * 60_000L) smokeTaps = 0
        lastSmokeTap = now
        smokeTaps++
        val level = when (smokeTaps) {
            1 -> 3
            2 -> 2
            else -> 1
        }
        onSmoke?.invoke(scene.chimneyX, scene.chimneyY, level)
        windowAnim?.cancel()
        val frames = if (level == 1) 14 else 36
        windowAnim = android.animation.ValueAnimator.ofInt(0, frames).setDuration(frames * 110L).apply {
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Int
                if (f != windowFrame) { windowFrame = f; invalidate() }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { windowFrame = -1; invalidate() }
            })
            start()
        }
    }

    /** Snowman: 0 standing, 1 sunk; between while moving. 10 % of taps it sinks; the next tap brings it back. */
    private var sinkT = 0f
    /** Arm growth after the snowman has risen with the rake up (otherwise it follows the rake). */
    private var armT = 1f
    private var sunk = false
    private var sinkAnim: android.animation.ValueAnimator? = null

    private fun snowmanTap() {
        if (sinkAnim?.isRunning == true) return
        if (!sunk && Math.random() >= 0.10) {
            toggleRake()
            return
        }
        sunk = !sunk
        if (!sunk) armT = 0f
        sinkAnim = android.animation.ValueAnimator.ofFloat(sinkT, if (sunk) 1f else 0f).setDuration(if (sunk) 1600 else 1200).apply {
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { sinkT = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (sunk) return
                    // Back up: the arm grows out towards the rake
                    android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(350).apply {
                        addUpdateListener { armT = it.animatedValue as Float; invalidate() }
                        start()
                    }
                }
            })
            start()
        }
    }

    private fun toggleRake() {
        rakeAnim?.cancel()
        rakeUp = !rakeUp
        rakeAnim = android.animation.ValueAnimator.ofFloat(rakeT, if (rakeUp) 1f else 0f).setDuration(600).apply {
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { rakeT = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.p.grid
        strokeWidth = ui.pxF(1f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MUTED
        textSize = ui.pxF(14f)
    }
    private val measured = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLUE
        style = Paint.Style.STROKE
        strokeWidth = ui.pxF(3.5f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val forecast = Paint(measured).apply {
        color = ORANGE
        pathEffect = DashPathEffect(floatArrayOf(ui.pxF(10f), ui.pxF(7f)), 0f)
    }
    /** Bar colours by precipitation type: water cyan, sleet periwinkle, snow near white. */
    private val precipPaint = mapOf(
        PrecipKind.RAIN to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 94, 200, 229) },
        PrecipKind.SLEET to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 127, 156, 245) },
        PrecipKind.SNOW to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 230, 237, 243) },
    )
    private val nowLine = Paint(grid).apply { color = if (Theme.christmas) Theme.NOW_RED else Theme.p.nowLine }
    private val hourLine = Paint(grid).apply { color = Theme.p.hourLine }
    private val darkPaint = Paint().apply { color = Color.argb(60, 0, 0, 0) }
    private val auroraPaint = Paint()
    private var auroraShaders: Pair<Float, Array<android.graphics.Shader>>? = null

    /**
     * Northern lights in the night shading: a veil hanging from the top, green below and violet to
     * magenta higher up; low and faint when possible, taller and brighter when likely. Its lower edge
     * waves gently. Hour to hour, and at dusk and dawn, it blends quickly into its neighbour (another
     * level, or nothing) instead of starting and stopping on the hour.
     */
    private fun drawAurora(c: Canvas, d: ChartData, left: Float, right: Float, top: Float, bottom: Float) {
        if (d.aurora.isEmpty() && d.auroraForecast.isEmpty()) return
        val plotH = bottom - top
        val key = top * 100_000f + plotH
        val clamp = android.graphics.Shader.TileMode.CLAMP
        val sh = auroraShaders?.takeIf { it.first == key }?.second ?: arrayOf<android.graphics.Shader>(
            android.graphics.LinearGradient(0f, top, 0f, top + plotH * 0.11f,
                intArrayOf(Color.argb(45, 170, 110, 255), Color.argb(55, 90, 210, 220), Color.argb(65, 80, 255, 160), Color.argb(0, 80, 255, 160)),
                floatArrayOf(0f, 0.3f, 0.6f, 1f), clamp),
            android.graphics.LinearGradient(0f, top, 0f, top + plotH * 0.2f,
                intArrayOf(Color.argb(80, 230, 80, 200), Color.argb(90, 170, 90, 255), Color.argb(90, 110, 130, 255),
                    Color.argb(100, 80, 230, 200), Color.argb(105, 90, 255, 160), Color.argb(0, 90, 255, 160)),
                floatArrayOf(0f, 0.2f, 0.42f, 0.6f, 0.75f, 1f), clamp),
        ).also { auroraShaders = key to it }
        val span = (d.end - d.start).toFloat()
        val step = ui.pxF(3f)
        val hour = 3600_000L
        val blend = 12 * 60_000L
        fun ease(f: Float) = f.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        // Level as a smooth value: each hour's level, easing into the next over a few minutes either side
        fun smooth(m: Map<Long, Int>, t: Long): Float {
            fun lvl(h: Long) = (m[h] ?: 0).toFloat()
            val h = t - Math.floorMod(t, hour)
            val into = t - h
            val (a, b, f) = when {
                into < blend -> Triple(lvl(h - hour), lvl(h), 0.5f + into / (2f * blend))
                into > hour - blend -> Triple(lvl(h), lvl(h + hour), (into - (hour - blend)) / (2f * blend))
                else -> return lvl(h)
            }
            return a + (b - a) * ease(f)
        }
        // Up to now what was observed, after it the forecast; the two meet softly at now
        fun level(t: Long): Float {
            val o = smooth(d.aurora, t)
            var f = smooth(d.auroraForecast, t)
            // Nothing seen now: the forecast fades in over the next hour instead of starting at full strength
            if (d.auroraNow == 0 && t > d.now) f *= ease((t - d.now).toFloat() / hour)
            return o + (f - o) * ease(0.5f + (t - d.now) / (2f * blend))
        }
        // Darkness the same way: fading in after sunset and out before sunrise
        fun darkness(t: Long): Float {
            val iv = d.dark.firstOrNull { t >= it.first && t <= it.second } ?: return 0f
            val edge = minOf(t - iv.first, iv.second - t).toFloat() / (20 * 60_000L)
            return edge.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        }
        var px = left
        while (px < right) {
            val t = d.start + ((px + step / 2 - left) / (right - left) * span).toLong()
            val l = level(t) * darkness(t)
            if (l > 0.01f) {
                val wave = 1f + 0.12f * kotlin.math.sin(px / ui.pxF(23f)) + 0.06f * kotlin.math.sin(px / ui.pxF(7f) + 1f)
                val x1 = minOf(px + step, right)
                // Possible: the low veil; likely: the tall one over it
                // Each column's gradient is stretched to its own length, so it fades out softly at the wavy edge
                val a1 = l.coerceIn(0f, 1f)
                auroraPaint.shader = sh[0]
                auroraPaint.alpha = (255 * a1).toInt()
                c.save()
                c.scale(1f, wave * (0.6f + 0.4f * a1), 0f, top)
                c.drawRect(px, top, x1, top + plotH * 0.11f, auroraPaint)
                c.restore()
                val a2 = (l - 1f).coerceIn(0f, 1f)
                if (a2 > 0.01f) {
                    auroraPaint.shader = sh[1]
                    auroraPaint.alpha = (255 * a2).toInt()
                    c.save()
                    c.scale(1f, wave, 0f, top)
                    c.drawRect(px, top, x1, top + plotH * 0.2f, auroraPaint)
                    c.restore()
                }
            }
            px += step
        }
        auroraPaint.shader = null
    }

    /** Sunrise yellow, sunset deep orange-red (≥ 5:1 on every card colour). */
    private val risePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ffd166")
        textSize = ui.pxF(14f)
        strokeWidth = ui.pxF(1.8f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val setPaint = Paint(risePaint).apply { color = Color.parseColor("#ff7043") }
    private val indoorSample = Paint(measured).apply {
        color = INDOOR
        strokeWidth = ui.pxF(3f)
    }

    /**
     * Sunrise / sunset icon centred on (cx, cy): half sun on a horizon line with three short rays and
     * an arrow above it, up for sunrise and down for sunset.
     */
    private fun drawSunIcon(c: Canvas, cx: Float, cy: Float, rising: Boolean, p: Paint) {
        val u = ui.pxF(1f)
        val horizon = cy + 4f * u
        val sr = 4.5f * u
        p.style = Paint.Style.FILL
        c.drawArc(cx - sr, horizon - sr, cx + sr, horizon + sr, 180f, 180f, true, p)
        p.style = Paint.Style.STROKE
        c.drawLine(cx - 9f * u, horizon, cx + 9f * u, horizon, p)
        for (a in listOf(200.0, 270.0, 340.0)) {
            val rad = Math.toRadians(a)
            val cos = Math.cos(rad).toFloat()
            val sin = Math.sin(rad).toFloat()
            c.drawLine(cx + cos * 6.5f * u, horizon + sin * 6.5f * u, cx + cos * 8.5f * u, horizon + sin * 8.5f * u, p)
        }
        // Arrow beside the sun's top, pointing the way the sun moves
        val ax = cx + 7.5f * u
        val aTop = cy - 9f * u
        val aBot = cy - 3f * u
        c.drawLine(ax, aTop, ax, aBot, p)
        val tipY = if (rising) aTop else aBot
        val dir = if (rising) 1f else -1f
        c.drawLine(ax, tipY, ax - 2.2f * u, tipY + dir * 2.4f * u, p)
        c.drawLine(ax, tipY, ax + 2.2f * u, tipY + dir * 2.4f * u, p)
        p.style = Paint.Style.FILL
    }

    private val bandOut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, Color.red(BLUE), Color.green(BLUE), Color.blue(BLUE)) }
    private val chipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (Theme.christmas) Theme.BUTTON else Theme.p.chip }
    private val maxLine = historyExtremeLine(DAY_MAX, ui)
    private val minLine = historyExtremeLine(DAY_MIN, ui)
    private val chipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = FG
        textSize = ui.pxF(15f)
        typeface = Typeface.DEFAULT_BOLD
    }

    /** History view: outdoor mean with its low–high band, range label and "Vaihda pvm" top right. */
    private fun drawHistory(c: Canvas, w: Float, h: Float, hd: HistoryData) {
        val left = ui.pxF(52f)
        val right = w - ui.pxF(64f)
        val ly = ui.pxF(22f)
        var lx = left
        val legend = mutableListOf(measured to "Ulkona")
        if (indoorLegend) legend.add(indoorSample to "Sisällä")
        for ((p, name) in legend) {
            c.drawLine(lx, ly, lx + ui.pxF(24f), ly, p)
            c.drawText(name, lx + ui.pxF(31f), ly + label.textSize / 3, label)
            lx += ui.pxF(31f) + label.measureText(name) + ui.pxF(18f)
        }
        val lines = Prefs.historyLines(context)
        if (hd.daily && lines) {
            for ((p, name) in listOf(maxLine to "Vrk ylin", minLine to "Vrk alin")) {
                c.drawLine(lx, ly, lx + ui.pxF(24f), ly, p)
                c.drawText(name, lx + ui.pxF(31f), ly + label.textSize / 3, label)
                lx += ui.pxF(31f) + label.measureText(name) + ui.pxF(18f)
            }
        } else if (hd.daily) {
            val sq = ui.pxF(12f)
            c.drawRect(lx, ly - sq / 2, lx + sq, ly + sq / 2, bandOut)
            c.drawText("Vuorokauden alin–ylin", lx + sq + ui.pxF(6f), ly + label.textSize / 3, label)
            lx += sq + ui.pxF(6f) + label.measureText("Vuorokauden alin–ylin") + ui.pxF(18f)
        }
        // Range text at the right end of the legend row, "Vaihda pvm" just left of it
        val title = "Historia ${hd.label}"
        val tx = w - ui.pxF(18f) - label.measureText(title)
        c.drawText(title, tx, ly + label.textSize / 3, label)
        val txt = "Vaihda pvm"
        val cw = chipText.measureText(txt) + ui.pxF(24f)
        chip.set(tx - ui.pxF(14f) - cw, ly - ui.pxF(15f), tx - ui.pxF(14f), ly + ui.pxF(15f))
        c.drawRoundRect(chip, ui.pxF(8f), ui.pxF(8f), chipBg)
        val fm = chipText.fontMetrics
        c.drawText(txt, chip.left + ui.pxF(12f), chip.centerY() - (fm.ascent + fm.descent) / 2, chipText)
        // Weather ratings: legend and the button that hides or shows them
        val showRatings = Prefs.historyRatings(context)
        run {
            val rtxt = if (showRatings) "Piilota arviot" else "Näytä arviot"
            val rw = chipText.measureText(rtxt) + ui.pxF(24f)
            ratingChip.set(chip.left - ui.pxF(10f) - rw, chip.top, chip.left - ui.pxF(10f), chip.bottom)
            c.drawRoundRect(ratingChip, ui.pxF(8f), ui.pxF(8f), chipBg)
            c.drawText(rtxt, ratingChip.left + ui.pxF(12f), ratingChip.centerY() - (fm.ascent + fm.descent) / 2, chipText)
            val sq = ui.pxF(12f)
            // Rain legend first, when the range has rain
            val rainNeed = sq + ui.pxF(6f) + label.measureText("Sade") + ui.pxF(18f)
            if (hd.rain.isNotEmpty() && lx + rainNeed < ratingChip.left - ui.pxF(12f)) {
                ratingSq.color = History.RAIN
                c.drawRect(lx, ly - sq / 2, lx + sq, ly + sq / 2, ratingSq)
                c.drawText("Sade", lx + sq + ui.pxF(6f), ly + label.textSize / 3, label)
                lx += rainNeed
            }
            val need = label.measureText("Arvio") + ui.pxF(6f) + 3 * (sq + ui.pxF(3f))
            if (showRatings && lx + need < ratingChip.left - ui.pxF(12f)) {
                var sx = lx
                for (v in listOf(Rating.GOOD, Rating.OK, Rating.BAD)) {
                    ratingSq.color = History.ratingColor(v)
                    c.drawRect(sx, ly - sq / 2, sx + sq, ly + sq / 2, ratingSq)
                    sx += sq + ui.pxF(3f)
                }
                c.drawText("Arvio", sx + ui.pxF(3f), ly + label.textSize / 3, label)
            }
        }
        val top = ui.pxF(44f)
        val bottom = h - ui.pxF(32f)
        if (bottom - top < ui.pxF(40f)) return
        History.drawPlot(c, ui, hd, hd.outdoor, left, right, top, bottom, -15.0, 15.0, true,
            measured, bandOut, grid, hourLine, label, darkPaint, lines, maxLine, minLine,
            if (showRatings) hd.ratings else null, hd.rain)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (history == null && Theme.christmas && e.actionMasked == android.view.MotionEvent.ACTION_DOWN &&
            ornaments.tap(e.x, e.y)
        ) {
            invalidate()
            return true
        }
        val scene = cabinScene
        if (history == null && Theme.christmas && scene != null) {
            val onCabin = scene.cabin.contains(e.x, e.y)
            val onSnowman = scene.snowman.contains(e.x, e.y)
            return when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    removeCallbacks(holdRun)
                    held = false
                    if (onCabin && onCabinHold != null) postDelayed(holdRun, 1500L)
                    onCabin || onSnowman
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!onCabin) removeCallbacks(holdRun)
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    removeCallbacks(holdRun)
                    if (held) held = false
                    else if (onCabin) smoke() else if (onSnowman) snowmanTap()
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(holdRun)
                    held = false
                    true
                }
                else -> true
            }
        }
        if (history == null || chip.isEmpty) return false
        val slop = ui.pxF(8f)
        fun hits(r: android.graphics.RectF) = !r.isEmpty &&
            e.x >= r.left - slop && e.x <= r.right + slop && e.y >= r.top - slop && e.y <= r.bottom + slop
        val hit = hits(chip)
        val ratingHit = hits(ratingChip)
        return when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> hit || ratingHit
            android.view.MotionEvent.ACTION_UP -> {
                if (hit) onChangeRange?.invoke()
                else if (ratingHit) {
                    Prefs.setHistoryRatings(context, !Prefs.historyRatings(context))
                    invalidate()
                }
                true
            }
            else -> true
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = ui.pxF(CARD_RADIUS)
        c.drawRoundRect(0f, 0f, w, h, r, r, bg)
        history?.let {
            drawHistory(c, w, h, it)
            return
        }
        chip.setEmpty()
        val d = data ?: return

        val left = ui.pxF(52f)
        val right = w - ui.pxF(64f)
        val top = ui.pxF(44f)
        val axisBottom = h - ui.pxF(32f)
        if (axisBottom - top < ui.pxF(40f)) return
        val bottom = axisBottom
        val span = (d.end - d.start).toFloat()
        fun x(ts: Long) = left + (ts - d.start) / span * (right - left)

        val bars = d.forecast.filter { it.ts + 3600_000L > d.now && it.ts < d.end && !it.precip.isNaN() && it.precip > 0.0 }
        // Observed rain of the past hours (the hour ending at ts)
        val rained = d.rain.filter { it.second > 0.0 && it.first > d.start && it.first - 3600_000L < d.now }

        // Legend and source credit. A precipitation type appears only when that type is forecast on the chart.
        var lx = left
        val ly = ui.pxF(22f)
        val legend = mutableListOf(measured to "Ulkona", forecast to "Ennuste")
        if (indoorLegend) legend.add(indoorSample to "Sisällä")
        for ((p, name) in legend) {
            c.drawLine(lx, ly, lx + ui.pxF(24f), ly, p)
            c.drawText(name, lx + ui.pxF(31f), ly + label.textSize / 3, label)
            lx += ui.pxF(31f) + label.measureText(name) + ui.pxF(18f)
        }
        if (bars.isNotEmpty()) {
            val sq = ui.pxF(12f)
            val present = bars.map { Weather.kindFor(it) }.toSet()
            for ((k, name) in listOf(PrecipKind.RAIN to "Vesi", PrecipKind.SLEET to "Räntä", PrecipKind.SNOW to "Lumi")) {
                if (k !in present) continue
                c.drawRect(lx, ly - sq / 2, lx + sq, ly + sq / 2, precipPaint.getValue(k))
                c.drawText(name, lx + sq + ui.pxF(6f), ly + label.textSize / 3, label)
                lx += sq + ui.pxF(6f) + label.measureText(name) + ui.pxF(14f)
            }
        }
        if (rained.isNotEmpty()) {
            val sq = ui.pxF(12f)
            ratingSq.color = History.RAIN
            c.drawRect(lx, ly - sq / 2, lx + sq, ly + sq / 2, ratingSq)
            c.drawText("Satanut", lx + sq + ui.pxF(6f), ly + label.textSize / 3, label)
            lx += sq + ui.pxF(6f) + label.measureText("Satanut") + ui.pxF(14f)
        }
        // Northern lights in the legend when the chart shows them
        if ((d.aurora.keys + d.auroraForecast.keys).any { hr -> hr < d.end && hr + 3600_000L > d.start && d.dark.any { hr + 3600_000L > it.first && hr < it.second } }) {
            val sq = ui.pxF(12f)
            auroraPaint.shader = null
            // Swatch: green rising into violet, as in the veil
            auroraPaint.shader = android.graphics.LinearGradient(0f, ly + sq / 2, 0f, ly - sq / 2,
                Color.argb(230, 90, 255, 160), Color.argb(230, 190, 90, 255), android.graphics.Shader.TileMode.CLAMP)
            auroraPaint.alpha = 255
            c.drawRect(lx, ly - sq / 2, lx + sq, ly + sq / 2, auroraPaint)
            auroraPaint.shader = null
            c.drawText("Revontulet", lx + sq + ui.pxF(6f), ly + label.textSize / 3, label)
            lx += sq + ui.pxF(6f) + label.measureText("Revontulet") + ui.pxF(14f)
        }
        val credit = "Ennuste: MET Norway"
        c.drawText(credit, w - ui.pxF(18f) - label.measureText(credit), ly + label.textSize / 3, label)

        val temps = d.measured.map { it.second } + d.pastForecast.map { it.temp } +
            d.forecast.filter { it.ts in d.start..d.end }.map { it.temp }
        if (temps.isEmpty()) {
            val msg = "Ei vielä dataa. Ennuste haetaan, kun seuranta on käynnissä."
            c.drawText(msg, (w - label.measureText(msg)) / 2, h / 2, label)
            return
        }
        // Fixed range −15…+15 °C so days compare at a glance; widened in 5° steps when needed
        val tMin = minOf(-15f, (kotlin.math.floor(temps.min() / 5.0) * 5).toFloat())
        val tMax = maxOf(15f, (kotlin.math.ceil(temps.max() / 5.0) * 5).toFloat())
        fun y(t: Double) = bottom - ((t.toFloat() - tMin) / (tMax - tMin)) * (bottom - top)

        // Night shading (sun below the horizon)
        for ((a, b) in d.dark) c.drawRect(x(a), top, x(b), bottom, darkPaint)
        drawAurora(c, d, left, right, top, bottom)
        if (Theme.christmas) {
            Snow.draw(c, left, top, right, bottom, ui.pxF(1f))
        }

        // Temperature grid
        var t = tMin
        while (t <= tMax + 0.01f) {
            val yy = y(t.toDouble())
            c.drawLine(left, yy, right, yy, grid)
            val s = String.format(FI, "%.0f°", t).replace('-', '−')
            c.drawText(s, left - ui.pxF(8f) - label.measureText(s), yy + label.textSize / 3, label)
            t += 5f
        }

        // Time labels every 6 h
        val cal = Calendar.getInstance().apply {
            timeInMillis = d.start
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        while (cal.timeInMillis <= d.end) {
            val ts = cal.timeInMillis
            if (ts >= d.start && cal.get(Calendar.HOUR_OF_DAY) % 6 == 0) {
                val xx = x(ts)
                c.drawLine(xx, top, xx, axisBottom, hourLine)
                c.drawLine(xx, axisBottom, xx, axisBottom + ui.pxF(5f), grid)
                c.drawLine(xx, top - ui.pxF(5f), xx, top, grid)
                val s = String.format(FI, "%02d", cal.get(Calendar.HOUR_OF_DAY))
                c.drawText(s, xx - label.measureText(s) / 2, axisBottom + ui.pxF(22f), label)
            }
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }

        // Precipitation scale on the right (the two lowest 5° steps, fixed mm/h) and the observed rain of
        // the past hours, drawn before the cabin and snowman so they stay in front
        val precipBand = y(tMin.toDouble()) - y(tMin + 10.0)
        if (bars.isNotEmpty() || rained.isNotEmpty()) {
            val scale = PRECIP_SCALE_MM
            for (f in listOf(0.0, 0.5, 1.0)) {
                val yy = bottom - (f * precipBand).toFloat()
                val v = scale * f
                val s = (if (v % 1.0 == 0.0) String.format(FI, "%.0f", v) else String.format(FI, "%.1f", v)) +
                    if (f == 1.0) " mm/h" else ""
                c.drawLine(right, yy, right + ui.pxF(5f), yy, grid)
                c.drawText(s, right + ui.pxF(8f), yy + label.textSize / 3, label)
            }
            ratingSq.color = History.RAIN
            val gap = ui.pxF(2f)
            for ((ts, mm) in rained) {
                val x0 = maxOf(x(ts - 3600_000L), left) + gap
                val x1 = minOf(x(ts), x(d.now), right) - gap
                if (x1 <= x0) continue
                c.drawRect(x0, bottom - (mm / scale).toFloat().coerceAtMost(1f) * precipBand, x1, bottom, ratingSq)
                if (mm > scale) {
                    val v = String.format(FI, "%.1f", mm)
                    c.drawText(v, (x0 + x1 - label.measureText(v)) / 2, bottom - precipBand - ui.pxF(4f), label)
                }
            }
        }

        // Christmas pixel decorations over the grid but behind the curves: cabin and snowman at the bottom
        // of the past half, ornaments hanging at the top of the future half (below the sunrise/sunset row)
        if (Theme.christmas) {
            val nx = x(d.now)
            val plotH = bottom - top
            val scene = CabinScene.fit(left + ui.pxF(10f), bottom - ui.pxF(2f), (nx - left) * 0.5f, plotH * 0.3f)
            cabinScene = scene
            if (scene != null) {
                // Where a temperature line crosses the cabin or the snowman, it goes see-through
                val pts = (d.measured + d.pastForecast.map { it.ts to it.temp } +
                    d.forecast.filter { it.ts in d.start..d.end }.map { it.ts to it.temp })
                    .filter { it.first in d.start..d.end }
                    .map { x(it.first) to y(it.second) }
                fun crosses(r: android.graphics.RectF): Boolean {
                    val m = ui.pxF(3f)
                    return pts.any { (px, py) -> px >= r.left - m && px <= r.right + m && py >= r.top - m && py <= r.bottom + m }
                }
                drawCabinScene(
                    c, scene,
                    if (crosses(scene.cabin)) 90 else 255,
                    if (crosses(scene.snowman)) 90 else 255,
                    rakeT, if (cabinHidden) -1 else windowFrame, sinkT, armT, if (cabinHidden) 0f else door,
                    // On a visit only the snow round the cabin stays here
                    sprite = if (cabinHidden) PixelArt.CABIN_SNOW else PixelArt.CABIN,
                )
            }
            if (ornaments.draw(c, right - ui.pxF(10f), top + ui.pxF(26f), (right - nx) * 0.45f, plotH * 0.38f)) {
                postInvalidateOnAnimation()
            } else {
                val wake = ornaments.nextWake()
                if (wake >= 0) { removeCallbacks(redraw); postDelayed(redraw, wake + 50) }
            }
        }

        // Precipitation bars in the two lowest temperature steps, coloured by type
        if (bars.isNotEmpty()) {
            // Fixed scale so bar heights compare from day to day; heavier hours are capped and labelled
            val scale = PRECIP_SCALE_MM
            // Band = the two lowest 5° steps, so 0 / half / top of the mm scale sit on temperature grid lines
            val band = precipBand
            val gap = ui.pxF(2f)
            fun barH(b: FcPoint) = (b.precip / scale).toFloat().coerceAtMost(1f) * band
            for (b in bars) {
                val x0 = maxOf(x(maxOf(b.ts, d.now)), left) + gap
                val x1 = minOf(x(b.ts + 3600_000L), right) - gap
                if (x1 <= x0) continue
                c.drawRect(x0, bottom - barH(b), x1, bottom, precipPaint.getValue(Weather.kindFor(b)))
                if (b.precip > scale) {
                    val v = String.format(FI, "%.1f", b.precip)
                    c.drawText(v, (x0 + x1 - label.measureText(v)) / 2, bottom - band - ui.pxF(4f), label)
                }
            }
        }

        // Curves
        fun pathOf(points: List<Pair<Long, Double>>, maxGap: Long): Path {
            val p = Path()
            var prev = Long.MIN_VALUE
            for ((ts, v) in points) {
                if (ts < d.start || ts > d.end) continue
                if (prev == Long.MIN_VALUE || ts - prev > maxGap) p.moveTo(x(ts), y(v)) else p.lineTo(x(ts), y(v))
                prev = ts
            }
            return p
        }
        // Forecast curve: past hours as forecast before them, then the latest forecast from the last full hour on
        val lastPast = d.pastForecast.maxOfOrNull { it.ts } ?: Long.MIN_VALUE
        val fcCurve = d.pastForecast.map { it.ts to it.temp } +
            d.forecast.filter { it.ts > lastPast && it.ts >= d.now - 3600_000L }.map { it.ts to it.temp }
        c.drawPath(pathOf(fcCurve, 3 * 3600_000L), forecast)
        c.drawPath(pathOf(d.measured, 10 * 60_000L), measured)

        // Sunrise / sunset markers along the top of the plot: icon and time side by side, starting right at
        // the edge of the night shading (the moment), on one side of it. Winter (21.12. ± 91 days): sunrise
        // on the left of the moment, sunset on the right, so the labels point away from the short day.
        // Summer: the other way round. They extend past the plot into the card's margins as needed; one that
        // would leave the card is shifted back inside rather than turned to the other side (build 135: turning
        // it put yesterday's sunrise on top of its sunset when the day was short). A label that would still
        // overlap another goes on a second row.
        val fmt = java.text.SimpleDateFormat("H.mm", FI)
        val zone = java.time.ZoneId.systemDefault()
        val iconHalf = ui.pxF(10f)
        val pad = ui.pxF(3f)
        val gap = ui.pxF(4f)
        val edge = ui.pxF(4f)
        val rowH = ui.pxF(24f)
        val placed = ArrayList<Pair<android.graphics.RectF, Int>>()
        for ((ts, rising) in d.sunEvents) {
            val sx = x(ts)
            val paint = if (rising) risePaint else setPaint
            val txt = fmt.format(java.util.Date(ts))
            val tw = paint.measureText(txt)
            val groupW = pad + 2 * iconHalf + gap + tw
            val winter = Sun.isWinterHalf(java.time.Instant.ofEpochMilli(ts).atZone(zone).toLocalDate())
            val onLeft = if (winter) rising else !rising
            // The group's span, [l, l + groupW]: the time on the outer side, the icon next to the moment
            var l = if (onLeft) sx - groupW else sx
            l = l.coerceIn(edge, maxOf(edge, w - edge - groupW))
            val span = android.graphics.RectF(l, 0f, l + groupW, 1f)
            var row = 0
            while (placed.any { it.second == row && it.first.left < span.right + gap && span.left < it.first.right + gap }) row++
            placed += span to row
            val sy = top + ui.pxF(12f) + row * rowH
            if (onLeft) {
                // [time][icon]| moment
                val cx = l + groupW - pad - iconHalf
                drawSunIcon(c, cx, sy, rising, paint)
                c.drawText(txt, l, sy + paint.textSize / 3, paint)
            } else {
                // moment |[icon][time]
                val cx = l + pad + iconHalf
                drawSunIcon(c, cx, sy, rising, paint)
                c.drawText(txt, cx + iconHalf + gap, sy + paint.textSize / 3, paint)
            }
        }

        val nx = x(d.now)
        c.drawLine(nx, top, nx, axisBottom, nowLine)
        c.drawText("nyt", nx + ui.pxF(6f), top + ui.pxF(34f), label)
    }
}

/**
 * Indoor temperature in its own card under the main chart (legend entry in the main chart). Same time axis and margins as [ChartView],
 * so the hours line up; fixed range +15…+25 °C, widened in 5° steps when needed.
 */
class IndoorChartView(ctx: Context, private val ui: Ui) : View(ctx) {
    /** Easter eggs: a tap on the Christmas dog, or on the tree (gets the star's position in this view). */
    var onDogTap: (() -> Unit)? = null
    var onTreeTap: ((Float, Float) -> Unit)? = null
    private var dogRect: android.graphics.RectF? = null
    private var tree: TreeScene? = null
    private val gifts = GiftPile()

    // The dog fetching a bone from a present, lying with it, burying it; or away on a trip
    private enum class DogDo { HOME, TO_GIFT, OPEN, PICK, BACK, LYING, DIG, AWAY }
    private var dogDo = DogDo.HOME
    private var dogSince = 0L
    private var dogGift = -1
    private var giftOpened = false
    private val dogWake = Runnable { invalidate() }

    fun dogBusy() = dogDo != DogDo.HOME

    private fun setDog(d: DogDo) {
        dogDo = d
        dogSince = android.os.SystemClock.uptimeMillis()
        invalidate()
    }

    /** A present is left for the dog to open. */
    fun giftLeft(): Boolean = tree != null && gifts.intact().isNotEmpty()

    /** Goes for a present if one is left; false if none. */
    fun fetchGift(): Boolean {
        val left = gifts.intact()
        if (left.isEmpty() || tree == null) return false
        dogGift = left.random()
        giftOpened = false
        setDog(DogDo.TO_GIFT)
        return true
    }

    fun dogAway() = setDog(DogDo.AWAY)
    fun dogBack() = setDog(DogDo.HOME)

    /** The dog's place and art pixel size, in this view's coordinates. */
    fun dogHome(): Pair<android.graphics.RectF, Int>? = tree?.let { android.graphics.RectF(it.dog) to it.dogPx }

    private val dogPaint = Paint()

    private fun drawDogAction(c: Canvas, sc: TreeScene) {
        val t = android.os.SystemClock.uptimeMillis() - dogSince
        val p = sc.dogPx
        val f = p.toFloat()
        val dw = PixelArt.width(PixelArt.DOG) * f
        val dh = PixelArt.height(PixelArt.DOG) * f
        val homeX = sc.dog.left
        val baseY = sc.dog.bottom
        val gr = if (dogGift >= 0) gifts.rect(dogGift, sc) else null
        val atGift = if (gr != null) gr.centerX() - dw + 3 * f else homeX
        val bw = PixelArt.width(PixelArt.BONE) * f
        val bh = PixelArt.height(PixelArt.BONE) * f
        fun dog(spr: Array<String>, x: Float, y: Float, mirror: Boolean) {
            c.save()
            if (mirror) c.scale(-1f, 1f, x + dw / 2, y + dh / 2)
            PixelArt.draw(c, spr, x, y, p)
            c.restore()
        }
        val step = (t / 150) % 2 == 1L
        when (dogDo) {
            DogDo.TO_GIFT -> {
                val a = (t / 1600f).coerceAtMost(1f)
                // A small bob up on every other step
                dog(if (step) PixelArt.DOG_B else PixelArt.DOG, homeX + (atGift - homeX) * a, baseY - dh - if (step) f else 0f, false)
                if (a >= 1f) setDog(DogDo.OPEN)
            }
            DogDo.OPEN -> {
                if (!giftOpened && dogGift >= 0) { gifts.open(dogGift); giftOpened = true }
                val a = (t / 1500f).coerceAtMost(1f)
                if (gr != null) {
                    PixelArt.draw(c, PixelArt.BONE, gr.centerX() - bw / 2, gr.bottom - bh, p)
                    // Wrapping paper flying up and falling
                    for (k in 0 until 16) {
                        val ang = Math.toRadians(-160.0 + k * 9.5)
                        val sp = f * (10f + (k * 7 % 5) * 3f)
                        val x = gr.centerX() + kotlin.math.cos(ang).toFloat() * sp * a
                        val y = gr.centerY() + kotlin.math.sin(ang).toFloat() * sp * a + a * a * f * 26f
                        dogPaint.color = when (k % 3) { 0 -> gifts.paper(dogGift); 1 -> Color.parseColor("#e8c15a"); else -> Color.parseColor("#d2283c") }
                        dogPaint.alpha = (255 * (1f - a * a)).toInt()
                        if (k % 2 == 0) c.drawRect(x, y, x + 2 * f, y + f, dogPaint) else c.drawRect(x, y, x + f, y + 2 * f, dogPaint)
                    }
                }
                val bob = if ((t / 120) % 2 == 1L) f else 0f
                dog(PixelArt.DOG, atGift, baseY - dh + bob, false)
                if (a >= 1f) setDog(DogDo.PICK)
            }
            DogDo.PICK -> {
                // Head down to the bone, then up with it
                val a = (t / 900f).coerceAtMost(1f)
                if (a < 0.55f) {
                    if (gr != null) PixelArt.draw(c, PixelArt.BONE, gr.centerX() - bw / 2, gr.bottom - bh, p)
                    // Head turns down to the bone
                    val k = (a / 0.3f).coerceAtMost(1f)
                    PixelArt.drawDogHeadDown(c, atGift, baseY - dh, p, 40f * k, 5f * k)
                } else {
                    dog(PixelArt.DOG, atGift, baseY - dh, false)
                    PixelArt.draw(c, PixelArt.BONE, atGift + dw - 5 * f, baseY - dh + 9 * f, p)
                }
                if (a >= 1f) setDog(DogDo.BACK)
            }
            DogDo.BACK -> {
                val a = (t / 1600f).coerceAtMost(1f)
                val x = atGift + (homeX - atGift) * a
                val bob = if (step) f else 0f
                dog(if (step) PixelArt.DOG_B else PixelArt.DOG, x, baseY - dh - bob, true)
                // Bone in the mouth (the dog faces left)
                PixelArt.draw(c, PixelArt.BONE, x - 4 * f, baseY - dh + 9 * f - bob, p)
                if (a >= 1f) {
                    setDog(DogDo.LYING)
                    removeCallbacks(dogWake)
                    postDelayed(dogWake, 120_000L + 50)
                }
            }
            DogDo.LYING -> {
                PixelArt.draw(c, PixelArt.DOG_LYING, homeX, baseY - dh, p)
                PixelArt.draw(c, PixelArt.BONE, homeX + 27 * f, baseY - dh + 12 * f, p)
                if (t >= 120_000L) setDog(DogDo.DIG)
            }
            DogDo.DIG -> {
                val a = (t / 2400f).coerceAtMost(1f)
                // Bone in front of the paws, sinking into the snow while the dog digs
                val boneX = homeX + dw - 2 * f
                c.save()
                c.clipRect(boneX - f, baseY - bh * 3, boneX + bw + f, baseY)
                PixelArt.draw(c, PixelArt.BONE, boneX, baseY - bh + bh * a, p, (255 * (1f - a * 0.3f)).toInt())
                c.restore()
                // Snow and earth thrown up in every direction but down, in arcs
                for (k in 0 until 26) {
                    val ph = ((t / 260f + k * 0.13f) % 1f)
                    val ang = Math.toRadians(-172.0 + (k * 47 % 165))
                    val sp = f * (9f + (k * 5 % 7) * 2f)
                    val x = boneX + bw / 2 + kotlin.math.cos(ang).toFloat() * sp * ph
                    val y = baseY - f + kotlin.math.sin(ang).toFloat() * sp * ph + ph * ph * f * 10f
                    dogPaint.color = when (k % 4) {
                        0 -> Color.parseColor("#6b4420")
                        1 -> Color.parseColor("#c9d6e0")
                        2 -> Color.parseColor("#8a6a4a")
                        else -> Color.parseColor("#f7f3e6")
                    }
                    dogPaint.alpha = (255 * (1f - ph)).toInt()
                    c.drawRect(x, y, x + f, y + f, dogPaint)
                }
                // Head turned down while digging, paws going
                val bob = if ((t / 90) % 2 == 1L) f else 0f
                PixelArt.drawDogHeadDown(c, homeX + 4 * f, baseY - dh + bob, p, 40f, 5f)
                if (a >= 1f) setDog(DogDo.HOME)
            }
            else -> {}
        }
        if (dogDo != DogDo.HOME && dogDo != DogDo.LYING && dogDo != DogDo.AWAY) postInvalidateOnAnimation()
    }

    /** Test button: a lying dog gets up in three seconds, the presents come back in three seconds. */
    fun fastForward() {
        val now = android.os.SystemClock.uptimeMillis()
        if (dogDo == DogDo.LYING) {
            dogSince = now - 120_000L + 3000L
            removeCallbacks(dogWake)
            postDelayed(dogWake, 3100L)
        }
        gifts.fastForward()
        removeCallbacks(remake)
        postDelayed(remake, 3100L)
    }
    private val remake = Runnable { invalidate() }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val sc = tree ?: return false
        if (!Theme.christmas || history != null) return false
        val slop = ui.pxF(8f)
        fun inside(r: android.graphics.RectF) = e.x >= r.left - slop && e.x <= r.right + slop && e.y >= r.top - slop && e.y <= r.bottom + slop
        val onDog = dogDo == DogDo.HOME && inside(sc.dog)
        val onGifts = sc.gifts.contains(e.x, e.y)
        val onTree = !onGifts && inside(sc.tree)
        return when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> onDog || onTree || onGifts
            android.view.MotionEvent.ACTION_UP -> {
                if (onDog) onDogTap?.invoke()
                else if (onGifts) {
                    if (gifts.burn()) {
                        invalidate()
                        // Wake up to remake the presents five minutes after the last one burned
                        removeCallbacks(remake)
                        postDelayed(remake, 5 * 60_000L + 500)
                    }
                } else if (onTree) onTreeTap?.invoke(sc.starX, sc.starY)
                true
            }
            else -> true
        }
    }

    var data: ChartData? = null
        set(v) {
            field = v
            invalidate()
        }

    var history: HistoryData? = null
        set(v) {
            field = v
            invalidate()
        }
    private val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, Color.red(INDOOR), Color.green(INDOOR), Color.blue(INDOOR)) }
    private val noShade = Paint().apply { color = Color.TRANSPARENT }
    private val maxLine = historyExtremeLine(DAY_MAX, ui)
    private val minLine = historyExtremeLine(DAY_MIN, ui)

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.p.grid
        strokeWidth = ui.pxF(1f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MUTED
        textSize = ui.pxF(14f)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = INDOOR
        style = Paint.Style.STROKE
        strokeWidth = ui.pxF(3f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val nowLine = Paint(grid).apply { color = if (Theme.christmas) Theme.NOW_RED else Theme.p.nowLine }
    private val hourLine = Paint(grid).apply { color = Theme.p.hourLine }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = ui.pxF(CARD_RADIUS)
        c.drawRoundRect(0f, 0f, w, h, r, r, bg)
        history?.let { hd ->
            dogRect = null
            tree = null
            val bottom = h - ui.pxF(12f)
            if (bottom - ui.pxF(14f) >= ui.pxF(20f)) {
                History.drawPlot(c, ui, hd, hd.indoor, ui.pxF(52f), w - ui.pxF(64f), ui.pxF(14f), bottom, 15.0, 25.0, false,
                    line, band, grid, hourLine, label, noShade, Prefs.historyLines(context), maxLine, minLine)
            }
            return
        }
        val d = data ?: return

        val left = ui.pxF(52f)
        val right = w - ui.pxF(64f)
        val top = ui.pxF(14f)
        val bottom = h - ui.pxF(12f)
        if (bottom - top < ui.pxF(20f)) return
        fun x(ts: Long) = left + (ts - d.start).toFloat() / (d.end - d.start) * (right - left)

        val vals = d.indoor.map { it.second }
        val lo = if (vals.isEmpty()) 15.0 else minOf(15.0, kotlin.math.floor(vals.min() / 5.0) * 5)
        val hi = if (vals.isEmpty()) 25.0 else maxOf(25.0, kotlin.math.ceil(vals.max() / 5.0) * 5)
        fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top)
        var gv = lo
        while (gv <= hi + 0.01) {
            val yy = y(gv)
            c.drawLine(left, yy, right, yy, grid)
            val s = String.format(FI, "%.0f°", gv).replace('-', '−')
            c.drawText(s, left - ui.pxF(8f) - label.measureText(s), yy + label.textSize / 3, label)
            gv += 5.0
        }
        // Time ticks every 6 h above and below, at the same places as in the outdoor chart (labels only there)
        val cal = Calendar.getInstance().apply {
            timeInMillis = d.start
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        while (cal.timeInMillis <= d.end) {
            val ts = cal.timeInMillis
            if (ts >= d.start && cal.get(Calendar.HOUR_OF_DAY) % 6 == 0) {
                val xx = x(ts)
                c.drawLine(xx, top, xx, bottom, hourLine)
                c.drawLine(xx, bottom, xx, bottom + ui.pxF(5f), grid)
                c.drawLine(xx, top - ui.pxF(5f), xx, top, grid)
            }
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }
        val nx = x(d.now)
        c.drawLine(nx, top, nx, bottom, nowLine)
        // Christmas: tree and presents in the empty future half
        if (Theme.christmas) {
            val edge = w - ui.pxF(16f)
            tree = PixelArt.drawTreeScene(c, edge, bottom, (edge - nx) * 0.85f, (bottom - top) * 0.95f, gifts, drawDog = dogDo == DogDo.HOME)
            tree?.let { if (dogDo != DogDo.HOME && dogDo != DogDo.AWAY) drawDogAction(c, it) }
            if (gifts.active()) postInvalidateOnAnimation()
            dogRect = tree?.dog
        }

        if (vals.isEmpty()) {
            val msg = "Ei sisämittauksia"
            c.drawText(msg, (left + right - label.measureText(msg)) / 2, (top + bottom) / 2, label)
            return
        }
        val p = Path()
        var prev = Long.MIN_VALUE
        for ((ts, v) in d.indoor) {
            if (ts < d.start || ts > d.end) continue
            if (prev == Long.MIN_VALUE || ts - prev > 10 * 60_000L) p.moveTo(x(ts), y(v)) else p.lineTo(x(ts), y(v))
            prev = ts
        }
        c.drawPath(p, line)
    }
}

/** Warning triangle in the awareness level colour (drawn here, no third-party artwork). */
/** Device notice icon: a yellow circle with "!" (weather warnings use triangles). */
class NoticeIcon(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#ffd400") }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f
        c.drawCircle(width / 2f, height / 2f, r, fill)
        mark.textSize = r * 1.4f
        c.drawText("!", width / 2f, height / 2f + r * 0.5f, mark)
    }
}

/** Soft red for the tablet's low battery: noticeable, not alarming. */
val BATTERY_RED = Color.parseColor("#f28b82")

/** Tablet battery low: a soft red rounded triangle with a dark "!" (build 136). */
class BatteryIcon(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BATTERY_RED
        pathEffect = android.graphics.CornerPathEffect(4f)
    }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3a1a18")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = Path().apply {
            moveTo(w / 2, h * 0.04f)
            lineTo(w * 0.98f, h * 0.96f)
            lineTo(w * 0.02f, h * 0.96f)
            close()
        }
        c.drawPath(p, fill)
        mark.textSize = h * 0.62f
        c.drawText("!", w / 2, h * 0.88f, mark)
    }
}

class WarnIcon(ctx: Context, level: WarnLevel) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = when (level) {
            WarnLevel.YELLOW -> Color.parseColor("#ffd400")
            WarnLevel.ORANGE -> Color.parseColor("#ff8c00")
            WarnLevel.RED -> Color.parseColor("#e53935")
        }
    }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = Path().apply {
            moveTo(w / 2, 0f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        c.drawPath(p, fill)
        mark.textSize = h * 0.7f
        c.drawText("!", w / 2, h * 0.92f, mark)
    }
}
