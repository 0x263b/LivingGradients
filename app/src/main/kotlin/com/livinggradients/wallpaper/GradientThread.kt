package com.livinggradients.wallpaper

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Animates the gradient on its own thread. Used by both the wallpaper and the control screen.
 * Public functions are called from the main thread; everything else runs on the GL thread.
 */
internal class GradientThread(context: Context) : SharedPreferences.OnSharedPreferenceChangeListener {
    /** A small still picture of [style], delivered to [done] on the main thread. */
    class Preview(val style: Style, val width: Int, val height: Int, val done: (Bitmap) -> Unit)

    private val context = context.applicationContext
    private val prefs = Style.open(this.context)
    private val density = this.context.resources.displayMetrics.density
    private val renderer = GradientRenderer(this.context.assets)
    private val thread = HandlerThread("gradient-gl").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())

    private var visible = false
    private var holder: SurfaceHolder? = null
    private var width = 0
    private var height = 0

    private var frames = 0
    private var failures = 0
    private var lastFrame = 0L
    private var frameGap = 1000L / FPS
    private var smoothUntil = 0L

    /** Something is still gliding into place until this time, so keep drawing even at speed 0. */
    private var busyUntil = 0L

    /** What is on screen now. It eases toward [target], so changes glide instead of jumping. */
    private val look = Look()
    private val target = Look()
    private var speed = 0f
    private var speedTarget = 0f
    private var offsetTarget = 0f
    private var previews = ArrayDeque<Preview>()

    private val frame = object : Runnable {
        override fun run() {
            if (!visible || holder == null) return
            val start = SystemClock.uptimeMillis()
            draw(start)
            makePreview()
            gl.removeCallbacks(this)
            // A gradient that stands still needs no more frames until something changes.
            val moving = speedTarget > 0f || start < busyUntil || previews.isNotEmpty()
            if (!moving || failures >= MAX_FAILURES) return
            val gap = if (start < smoothUntil) 1000L / FPS_SMOOTH else frameGap
            gl.postAtTime(this, max(start + gap, SystemClock.uptimeMillis() + 1))
        }
    }

    private val reload = Runnable {
        readStyle()
        restart()
    }

    // Keep this below every property: the GL thread and the listener start using them from here on.
    init {
        gl.post {
            readStyle()
            ease(1f)
            look.fade = 1f
        }
        prefs.registerOnSharedPreferenceChangeListener(this)
    }

    // ---- main thread

    fun setSurface(newHolder: SurfaceHolder, newWidth: Int, newHeight: Int) {
        gl.post {
            renderer.releaseSurface()
            holder = newHolder.takeIf { newWidth > 0 && newHeight > 0 }
            width = newWidth
            height = newHeight
            failures = 0
            if (holder != null) draw(SystemClock.uptimeMillis())
            restart()
        }
    }

    /** Blocks until the GL thread has let go of the surface, which dies when the caller returns. */
    fun clearSurface() = runAndWait {
        holder = null
        gl.removeCallbacks(frame)
        renderer.releaseSurface()
    }

    fun setVisible(value: Boolean) {
        gl.post {
            visible = value
            lastFrame = 0
            checkBatterySaver()
            restart()
        }
    }

    /** Home-screen position, -1 (first page) to 1 (last page). */
    fun setOffset(value: Float) {
        gl.post {
            val wanted = value.coerceIn(-1f, 1f)
            if (wanted == offsetTarget) return@post
            offsetTarget = wanted
            smoothUntil = SystemClock.uptimeMillis() + 300
            restart() // respond now rather than at the next slow frame
        }
    }

    /** Draws these one per frame, dropping any earlier ones still waiting. */
    fun requestPreviews(wanted: List<Preview>) {
        gl.post {
            previews = ArrayDeque(wanted)
            restart()
        }
    }

    fun stop() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        runAndWait {
            visible = false
            holder = null
            previews.clear()
            gl.removeCallbacks(frame)
            renderer.release()
        }
        thread.quitSafely()
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
        // One save reports each changed key in turn; reading once at the end is enough.
        gl.removeCallbacks(reload)
        gl.post(reload)
    }

    // ---- GL thread

    private fun restart() {
        gl.removeCallbacks(frame)
        busyUntil = SystemClock.uptimeMillis() + SETTLE_MS
        if (visible && holder != null) gl.post(frame)
    }

    private fun readStyle() {
        val style = Style.load(prefs)
        target.set(style)
        speedTarget = 1.6f * (style.speed / 50f).pow(1.5f)
        if (look.shape != style.shape || look.surface != style.surface) {
            look.oldShape = look.shape
            look.oldSurface = look.surface
            look.shape = style.shape
            look.surface = style.surface
            look.fade = 0f
            smoothUntil = SystemClock.uptimeMillis() + 600
        }
    }

    /** Moves everything the fraction [k] of the way to its target. */
    private fun ease(k: Float) {
        fun toward(from: Float, to: Float) = from + (to - from) * k

        for (i in look.palette.indices) look.palette[i] = toward(look.palette[i], target.palette[i])
        look.size = toward(look.size, target.size)
        look.texture = toward(look.texture, target.texture)
        look.pattern = toward(look.pattern, target.pattern)
        speed = toward(speed, speedTarget)
    }

    private fun draw(now: Long) {
        val holder = holder ?: return
        val dt = if (lastFrame == 0L) 0f else min((now - lastFrame) / 1000f, 0.1f)
        lastFrame = now
        ease(min(1f, dt * 6f))
        look.phase = (look.phase + dt * speed) % PHASE_LOOP
        look.fade = min(1f, look.fade + dt / FADE_SECONDS)
        look.shift += (offsetTarget - look.shift) * (1f - exp(-dt * 12f))
        if (abs(offsetTarget - look.shift) > 0.001f) smoothUntil = now + 100

        if (++frames % 300 == 0) checkBatterySaver()
        if (failures >= MAX_FAILURES) return // GL is unusable on this surface; don't spin
        try {
            renderer.draw(holder, width, height, density, look)
            failures = 0
        } catch (e: Exception) {
            failures++
            Log.w("GradientWallpaper", "Frame failed, rebuilding GL", e)
            renderer.release()
        }
    }

    private fun makePreview() {
        if (failures > 0) return // no working GL context right now
        val preview = previews.removeFirstOrNull() ?: return
        val still = Look().apply {
            set(preview.style)
            shape = preview.style.shape
            surface = preview.style.surface
            phase = PREVIEW_PHASE
        }
        try {
            // Half-scale patterns, so a few cells or ribs fit in the small picture.
            val picture = renderer.preview(preview.width, preview.height, density * 0.5f, still)
            main.post { preview.done(picture) }
        } catch (e: Exception) {
            Log.w("GradientWallpaper", "Preview failed", e)
        }
    }

    private fun checkBatterySaver() {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        frameGap = 1000L / (if (power?.isPowerSaveMode == true) FPS_SAVER else FPS)
    }

    private fun runAndWait(work: () -> Unit) {
        val done = CountDownLatch(1)
        val posted = gl.post {
            try {
                work()
            } finally {
                done.countDown()
            }
        }
        if (!posted) return
        try {
            done.await(2, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val FPS = 30
        const val FPS_SAVER = 15
        const val FPS_SMOOTH = 60
        const val FADE_SECONDS = 0.45f
        const val SETTLE_MS = 1500L
        const val MAX_FAILURES = 5
        const val PREVIEW_PHASE = 8f

        /** Every motion in gradient.frag repeats after this long. */
        const val PHASE_LOOP = 40f * PI.toFloat()
    }
}
