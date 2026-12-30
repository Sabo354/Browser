package de.spule.browser

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import de.spule.browser.databinding.PlayerBinding
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/** Zustand des Videos, wie ihn die Seite meldet. Zeiten in Sekunden. */
data class VideoState(
    val title: String, val paused: Boolean, val waiting: Boolean, val time: Double, val start: Double,
    val duration: Double, val live: Boolean, val buffered: Double, val rate: Double, val muted: Boolean,
    val width: Int, val height: Int, val fit: String, val tracks: List<String>, val track: Int,
) {
    val seekable get() = duration > start && start >= 0

    companion object {
        fun from(o: JSONObject) = VideoState(
            o.optString("title"), o.optBoolean("paused"), o.optBoolean("waiting"), o.optDouble("time", 0.0),
            o.optDouble("start", 0.0), o.optDouble("duration", -1.0), o.optBoolean("live"),
            o.optDouble("buffered", 0.0), o.optDouble("rate", 1.0), o.optBoolean("muted"),
            o.optInt("width"), o.optInt("height"), o.optString("fit", "contain"),
            o.optJSONArray("tracks")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
            o.optInt("track", -1),
        )
    }
}

/** Bedienoberfläche des Players. Liegt über dem Browser und steuert das Video per Nachricht. */
@SuppressLint("ClickableViewAccessibility")
class PlayerView(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    interface Host {
        fun send(command: JSONObject)
        fun close()
        fun popup()
        fun rotate()
        val playerWindow: Window
    }

    lateinit var host: Host
    var state: VideoState? = null
        private set
    private val ui = PlayerBinding.inflate(LayoutInflater.from(context), this)
    private val audio = context.getSystemService(AudioManager::class.java)
    private var locked = false
    private var dragging = false
    private var pendingSeek: Double? = null
    private var pendingSince = 0L
    private val hideControls = Runnable { showControls(false) }
    private val hideHud = Runnable { ui.hud.isVisible = false }
    private val hideUnlock = Runnable { ui.unlock.isVisible = false }

    // Wischgeste
    private enum class Drag { NONE, SEEK, VOLUME, BRIGHTNESS, IGNORE }
    private var drag = Drag.NONE
    private var dragBase = 0.0
    private var dragTarget = 0.0
    private var rateBeforeBoost: Double? = null
    private val edge = 32 * resources.displayMetrics.density

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (locked) showUnlock() else showControls(!ui.controls.isVisible)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (locked) return true
            when {
                e.x < width / 3f -> skip(-10)
                e.x > width * 2 / 3f -> skip(10)
                else -> togglePlay()
            }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val s = state ?: return
            if (locked || s.paused || drag != Drag.NONE) return
            rateBeforeBoost = s.rate
            command("rate") { put("rate", 2.0) }
            showControls(false)
            hud(R.drawable.ic_fast_forward, "2× Tempo", sticky = true)
        }

        override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            if (locked || first == null || e.pointerCount > 1 || rateBeforeBoost != null) return true
            if (drag == Drag.NONE) beginDrag(first, e)
            val moveX = (e.x - first.x) / width
            val moveY = (first.y - e.y) / height
            when (drag) {
                Drag.SEEK -> state?.let { s ->
                    dragTarget = (dragBase + scrubOffset(moveX.toDouble(), s.duration - s.start)).coerceIn(s.start, s.duration)
                    showScrub(s)
                }
                Drag.VOLUME -> {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val v = (dragBase + moveY * 1.2).coerceIn(0.0, 1.0)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).roundToInt(), 0)
                    if (state?.muted == true && v > 0) command("mute") { put("muted", false) }
                    hud(if (v == 0.0) R.drawable.ic_volume_off else R.drawable.ic_volume_up, "${(v * 100).roundToInt()} %", sticky = true)
                }
                Drag.BRIGHTNESS -> {
                    val v = (dragBase + moveY * 1.2).coerceIn(0.01, 1.0)
                    host.playerWindow.attributes = host.playerWindow.attributes.apply { screenBrightness = v.toFloat() }
                    hud(R.drawable.ic_brightness_6, "${(v * 100).roundToInt()} %", sticky = true)
                }
                else -> {}
            }
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleEnd(d: ScaleGestureDetector) = Unit
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (locked || abs(d.scaleFactor - 1) < 0.08f) return false
            if (drag == Drag.SEEK) endScrub()
            drag = Drag.IGNORE
            setFit(if (d.scaleFactor > 1) "cover" else "contain")
            return true
        }
    })

    init {
        isClickable = true
        ui.controls.setOnTouchListener { _, _ -> false }
        ui.close.setOnClickListener { host.close() }
        ui.original.setOnClickListener { command("original") }
        ui.popup.setOnClickListener { host.popup() }
        ui.rotate.setOnClickListener { host.rotate(); showControls(true) }
        ui.play.setOnClickListener { togglePlay(); showControls(true) }
        ui.rewind.setOnClickListener { skip(-10); showControls(true) }
        ui.skip.setOnClickListener { skip(10); showControls(true) }
        ui.lock.setOnClickListener { setLocked(true) }
        ui.unlock.setOnClickListener { setLocked(false) }
        ui.mute.setOnClickListener { command("mute") { put("muted", state?.muted != true) }; showControls(true) }
        ui.fit.setOnClickListener {
            setFit(when (state?.fit) { "contain" -> "cover"; "cover" -> "fill"; else -> "contain" })
            showControls(true)
        }
        ui.speed.setOnClickListener { chooseSpeed() }
        ui.captions.setOnClickListener { chooseCaptions() }
        ui.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                val s = state ?: return
                if (fromUser) {
                    ui.time.text = clock(at(s, value) - s.start)
                    if (!dragging) seekTo(at(s, value)) // Bedienung per Tastatur oder Screenreader
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true; removeCallbacks(hideControls) }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                state?.let { seekTo(at(it, bar.progress)) }
                showControls(true)
            }
        })
    }

    private fun at(s: VideoState, progress: Int) = s.start + (s.duration - s.start) * progress / 1000.0

    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        gestures.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (drag == Drag.SEEK && e.actionMasked == MotionEvent.ACTION_UP) seekTo(dragTarget)
            if (drag == Drag.SEEK) endScrub() else if (drag != Drag.NONE) hudOff()
            drag = Drag.NONE
            rateBeforeBoost?.let { r -> command("rate") { put("rate", r) }; hudOff() }
            rateBeforeBoost = null
        }
        return true
    }

    private fun beginDrag(first: MotionEvent, e: MotionEvent) {
        val horizontal = abs(e.x - first.x) > abs(e.y - first.y)
        // Am Rand gehören Wischgesten dem System (Zurück, Statusleiste)
        val atEdge = if (horizontal) first.x < edge || first.x > width - edge else first.y < edge || first.y > height - edge
        drag = when {
            atEdge -> Drag.IGNORE
            horizontal -> if (state?.seekable == true) Drag.SEEK else Drag.IGNORE
            first.x < width / 2f -> Drag.BRIGHTNESS
            else -> Drag.VOLUME
        }
        dragBase = when (drag) {
            Drag.SEEK -> state?.time ?: 0.0
            Drag.VOLUME -> audio.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            Drag.BRIGHTNESS -> brightness()
            else -> 0.0
        }
        dragTarget = dragBase
        if (drag == Drag.SEEK) beginScrub()
    }

    // ---- Spulen per Wischen ----
    /** Kurze Wege spulen genau, lange immer schneller. Ein Wisch über die ganze Breite reicht durch das Video, höchstens 45 Minuten. */
    private fun scrubOffset(move: Double, length: Double): Double {
        val way = abs(move)
        val fine = minOf(90.0, length)
        return sign(move) * (fine * way + (length.coerceAtMost(2700.0) - fine) * way.pow(2.2))
    }

    /** Beim Wischen bleibt nur die Zeitleiste stehen, die Zeit erscheint groß in der Mitte. */
    private fun beginScrub() {
        removeCallbacks(hideControls)
        dragging = true
        setScrubLook(true)
        ui.controls.isVisible = true
    }

    private fun showScrub(s: VideoState) {
        val delta = (dragTarget - dragBase).roundToInt()
        ui.scrubTime.text = clock(dragTarget - s.start)
        ui.scrubDelta.text = "(${if (delta < 0) "-" else "+"}${clock(abs(delta).toDouble())})"
        ui.scrub.isVisible = true
        ui.time.text = clock(dragTarget - s.start)
        ui.seek.progress = ((dragTarget - s.start) / (s.duration - s.start) * 1000).roundToInt()
    }

    private fun endScrub() {
        dragging = false
        ui.controls.isVisible = false
        setScrubLook(false)
        if (state?.paused == true) showControls(true)
    }

    private fun setScrubLook(on: Boolean) {
        listOf(ui.topRow, ui.centerRow, ui.buttonRow).forEach { it.isInvisible = on }
        ui.controls.background.alpha = if (on) 90 else 255
        if (!on) ui.scrub.isVisible = false
    }

    private fun brightness(): Double {
        val own = host.playerWindow.attributes.screenBrightness
        if (own >= 0) return own.toDouble()
        return android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255.0
    }

    // ---- Zustand ----
    fun open(s: VideoState) {
        isVisible = true
        pendingSeek = null
        setLocked(false)
        update(s)
        showControls(true)
        keepScreenOn = true
    }

    fun closeView() {
        isVisible = false
        state = null
        keepScreenOn = false
        drag = Drag.NONE
        rateBeforeBoost = null
        dragging = false
        setScrubLook(false)
        listOf(hideControls, hideHud, hideUnlock).forEach(::removeCallbacks)
        ui.hud.isVisible = false
        host.playerWindow.attributes = host.playerWindow.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    fun update(new: VideoState) {
        val wasPaused = state?.paused
        // Nach dem Spulen kurz die Zielposition zeigen, bis das Video dort ist
        val target = pendingSeek
        val s = if (target != null && abs(new.time - target) > 1.5 && System.currentTimeMillis() - pendingSince < 3000) new.copy(time = target)
        else new.also { pendingSeek = null }
        state = s
        keepScreenOn = !s.paused
        ui.title.text = s.title
        ui.play.setImageResource(if (s.paused) R.drawable.ic_player_play else R.drawable.ic_player_pause)
        ui.play.contentDescription = context.getString(if (s.paused) R.string.play else R.string.pause)
        ui.waiting.isVisible = s.waiting
        ui.mute.setImageResource(if (s.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up)
        ui.captions.isVisible = s.tracks.isNotEmpty()
        ui.captions.alpha = if (s.track >= 0) 1f else 0.6f
        ui.seek.isVisible = s.seekable
        ui.rewind.isVisible = s.seekable
        ui.skip.isVisible = s.seekable
        ui.duration.text = if (s.live) "LIVE" else clock(s.duration)
        if (!dragging) {
            ui.time.text = if (s.live && !s.seekable) "" else clock(s.time - s.start)
            if (s.seekable) {
                val span = s.duration - s.start
                ui.seek.progress = ((s.time - s.start) / span * 1000).roundToInt()
                ui.seek.secondaryProgress = ((s.buffered - s.start) / span * 1000).roundToInt()
            }
        }
        if (wasPaused != null && wasPaused != s.paused && ui.controls.isVisible && drag != Drag.SEEK) showControls(true)
    }

    // ---- Befehle ----
    private inline fun command(type: String, fill: JSONObject.() -> Unit = {}) =
        host.send(JSONObject().put("type", type).apply(fill))

    fun togglePlay() = command(if (state?.paused == true) "play" else "pause")
    fun pause() = command("pause")

    fun skip(seconds: Int) {
        val s = state ?: return
        if (!s.seekable) return
        seekTo((s.time + seconds).coerceIn(s.start, s.duration))
        hud(if (seconds < 0) R.drawable.ic_replay_10 else R.drawable.ic_forward_10, clock((state?.time ?: 0.0) - s.start))
    }

    private fun seekTo(time: Double) {
        pendingSeek = time
        pendingSince = System.currentTimeMillis()
        state = state?.copy(time = time)
        command("seek") { put("time", time) }
    }

    private fun setFit(fit: String) {
        if (state?.fit == fit) return
        state = state?.copy(fit = fit)
        command("fit") { put("fit", fit) }
        hud(R.drawable.ic_aspect_ratio, when (fit) { "cover" -> "Bildschirm füllen"; "fill" -> "Strecken"; else -> "Einpassen" })
    }

    private fun chooseSpeed() {
        removeCallbacks(hideControls)
        val rates = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0, 4.0)
        PopupMenu(context, ui.speed).apply {
            rates.forEachIndexed { i, r ->
                menu.add(0, i, i, if (r == 1.0) "Normal" else "${r.toString().removeSuffix(".0").replace('.', ',')}×")
                    .setCheckable(true).isChecked = state?.rate == r
            }
            setOnMenuItemClickListener { item -> command("rate") { put("rate", rates[item.itemId]) }; true }
            setOnDismissListener { showControls(true) }
        }.show()
    }

    private fun chooseCaptions() {
        val s = state ?: return
        removeCallbacks(hideControls)
        PopupMenu(context, ui.captions).apply {
            (listOf("Aus") + s.tracks).forEachIndexed { i, label -> menu.add(0, i, i, label).setCheckable(true).isChecked = s.track == i - 1 }
            setOnMenuItemClickListener { item -> command("track") { put("index", item.itemId - 1) }; true }
            setOnDismissListener { showControls(true) }
        }.show()
    }

    // ---- Anzeige ----
    fun showControls(show: Boolean) {
        removeCallbacks(hideControls)
        ui.controls.isVisible = show && !locked
        if (show && state?.paused != true) postDelayed(hideControls, 3500)
    }

    /** Im Pop-up-Fenster zeichnet Android die Knöpfe selbst. */
    fun setPopup(active: Boolean) {
        if (active) { showControls(false); ui.hud.isVisible = false; ui.unlock.isVisible = false }
        else if (state != null) showControls(true)
    }

    val isLocked get() = locked
    fun showUnlock() {
        ui.unlock.isVisible = true
        removeCallbacks(hideUnlock)
        postDelayed(hideUnlock, 2500)
    }

    private fun setLocked(value: Boolean) {
        locked = value
        ui.unlock.isVisible = false
        if (value) { showControls(false); showUnlock() } else showControls(true)
    }

    private fun hud(icon: Int?, text: String, sticky: Boolean = false) {
        removeCallbacks(hideHud)
        ui.hud.text = text
        ui.hud.setCompoundDrawablesRelativeWithIntrinsicBounds(icon ?: 0, 0, 0, 0)
        ui.hud.isVisible = true
        if (!sticky) postDelayed(hideHud, 900)
    }
    private fun hudOff() { removeCallbacks(hideHud); postDelayed(hideHud, 400) }

    private fun clock(seconds: Double): String {
        val t = if (seconds.isFinite()) seconds.coerceAtLeast(0.0).toLong() else 0
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }
}
