package com.livinggradients.wallpaper

import android.annotation.TargetApi
import android.app.WallpaperColors
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder

class GradientWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = GradientEngine()

    private inner class GradientEngine : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val pages = PageTracker()
        private val prefs = Style.open(this@GradientWallpaper)
        private lateinit var gradient: GradientThread
        private var width = 0f
        private var colorsChanged = false

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            gradient = GradientThread(this@GradientWallpaper)
            setOffsetNotificationsEnabled(true)
            setTouchEventsEnabled(true) // only watched, never taken from the launcher
            prefs.registerOnSharedPreferenceChangeListener(this)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
            super.onSurfaceChanged(holder, format, w, h)
            width = w.toFloat()
            gradient.setSurface(holder, w, h)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            gradient.clearSurface()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            gradient.setVisible(visible)
            if (visible) reportColors()
        }

        override fun onOffsetsChanged(x: Float, y: Float, xStep: Float, yStep: Float, xPixels: Int, yPixels: Int) =
            gradient.setOffset(pages.onOffsets(x, xStep))

        override fun onTouchEvent(event: MotionEvent) {
            when (val action = event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pages.onDown(event.x, event.y, event.eventTime)
                MotionEvent.ACTION_MOVE -> gradient.setOffset(pages.onMove(event.x, event.y, width))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> gradient.setOffset(
                    pages.onUp(event.x, width, event.eventTime, cancelled = action == MotionEvent.ACTION_CANCEL),
                )
            }
        }

        override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
            if (key != "shape" && key?.startsWith(Style.COLOR) != true) return
            colorsChanged = true
            if (isVisible) reportColors()
        }

        /**
         * New wallpaper colors make Android re-theme the phone, which restarts open apps. Waiting until the
         * wallpaper is in view keeps the control screen from restarting while someone is choosing colors.
         */
        private fun reportColors() {
            if (!colorsChanged || Build.VERSION.SDK_INT < 27) return
            colorsChanged = false
            notifyColorsChanged()
        }

        /** Lets system theming follow the gradient: its most vivid color leads. Only Android 8.1 and later call this. */
        @TargetApi(27)
        override fun onComputeColors(): WallpaperColors {
            val style = Style.load(prefs)
            val colors = style.colors
            val hsv = FloatArray(3)
            val vivid = colors.drop(1).sortedByDescending {
                Color.colorToHSV(it, hsv)
                hsv[1] * hsv[2]
            }
            val first = Color.valueOf(vivid[0])
            val second = Color.valueOf(vivid[1])
            val background = Color.valueOf(colors[0])
            if (Build.VERSION.SDK_INT < 31) return WallpaperColors(first, second, background)
            // On a mostly light screen, ask the launcher for dark icon labels.
            val light = style.shape >= Style.PLUME && OkLab.fromArgb(colors[0])[0] > 0.85f
            return WallpaperColors(first, second, background, if (light) WallpaperColors.HINT_SUPPORTS_DARK_TEXT else 0)
        }

        override fun onDestroy() {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            gradient.stop()
            super.onDestroy()
        }
    }
}
