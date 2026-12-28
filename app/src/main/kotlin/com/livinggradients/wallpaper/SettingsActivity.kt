package com.livinggradients.wallpaper

import android.app.Activity
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Full-screen live preview with the controls over it. Every change is saved and shown at once. */
class SettingsActivity : Activity(), SurfaceHolder.Callback {
    private class Tab(val button: Button, val page: View)

    /** A picture with a name under it. [sample] is the gradient the picture shows. */
    private class Tile(val view: View, val image: ImageView, val name: TextView, val tab: Int, val sample: (Style) -> Style, val chosen: (Style) -> Boolean) {
        var shown: Style? = null
    }

    private class Slider(val bar: SeekBar, val read: (Style) -> Int)

    private lateinit var gradient: GradientThread
    private lateinit var prefs: SharedPreferences
    private lateinit var style: Style
    private lateinit var undoButton: Button

    private val tabs = mutableListOf<Tab>()
    private val tiles = mutableListOf<Tile>()
    private val sliders = mutableListOf<Slider>()
    private val dots = mutableListOf<View>()
    private val past = ArrayDeque<Style>()
    private val main = Handler(Looper.getMainLooper())
    private val drawTiles = Runnable { requestTiles() }

    private var tab = 0
    private var dot = 1

    /** The color being edited. Kept as hue, saturation, brightness so that gray doesn't forget its hue. */
    private val hsv = FloatArray(3)

    // ---- life cycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Style.open(this)
        style = Style.load(prefs)
        dot = savedInstanceState?.getInt("dot", dot) ?: dot
        (lastNonConfigurationInstance as? List<*>)?.filterIsInstance<Style>()?.let(past::addAll)
        gradient = GradientThread(this)
        Color.colorToHSV(style.colors[dot], hsv)

        val preview = SurfaceView(this)
        preview.holder.addCallback(this)
        val root = FrameLayout(this)
        root.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(buildPanel(), panelParams())
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        setContentView(root)
        selectTab(savedInstanceState?.getInt("tab") ?: 0)
        refresh()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt("tab", tab)
        state.putInt("dot", dot)
    }

    /** Carries the undo steps over when the screen restarts, as when the phone is rotated. */
    override fun onRetainNonConfigurationInstance(): Any = past.toList()

    override fun onResume() {
        super.onResume()
        gradient.setVisible(true)
    }

    override fun onPause() {
        gradient.setVisible(false)
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(drawTiles)
        gradient.stop()
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        gradient.setSurface(holder, width, height)

    override fun surfaceDestroyed(holder: SurfaceHolder) = gradient.clearSurface()

    // ---- the panel

    private fun panelParams(): FrameLayout.LayoutParams {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val side = if (wide) Gravity.END else Gravity.CENTER_HORIZONTAL
        return FrameLayout.LayoutParams(if (wide) dp(380) else MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or side)
    }

    private fun buildPanel(): View {
        val panel = column()
        val r = dp(24).toFloat()
        panel.background = GradientDrawable().apply {
            setColor(PANEL)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        panel.isClickable = true
        panel.setPadding(dp(16), dp(4), dp(16), dp(12))
        panel.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(
                dp(16), dp(4), dp(16) + insets.systemWindowInsetRight, dp(12) + insets.systemWindowInsetBottom,
            )
            insets
        }

        val controls = buildControls()
        val toggle = textButton(R.string.hide).apply { setTextColor(GRAY) }
        toggle.setOnClickListener {
            val show = controls.visibility != View.VISIBLE
            controls.visibility = if (show) View.VISIBLE else View.GONE
            toggle.setText(if (show) R.string.hide else R.string.show)
        }
        panel.addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
        panel.addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        panel.addView(buildActions(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        return panel
    }

    private fun buildControls(): View {
        val tabRow = LinearLayout(this)
        // All pages share one frame as tall as the tallest, so the panel doesn't jump between tabs.
        val pages = FrameLayout(this)

        fun tab(name: Int, fill: LinearLayout.(Int) -> Unit) {
            val index = tabs.size
            val button = textButton(name).apply { setOnClickListener { selectTab(index) } }
            val page = column().apply { fill(index) }
            tabRow.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
            pages.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            tabs += Tab(button, page)
        }

        tab(R.string.tab_color) { index ->
            tileStrip(index, R.array.families,
                sample = { i -> { it.copy(family = i, colors = Style.families[i], surface = Style.CLEAN) } },
                chosen = { i -> { it.family == i } },
                pick = { i ->
                    change(style.copy(family = i, colors = Style.families[i]))
                    selectDot(dot)
                },
            )
            addView(dotRow())
            slider(R.string.hue, 360, { hsv[0].roundToInt() }) { editColor(0, it.toFloat()) }
            slider(R.string.saturation, 100, { (hsv[1] * 100).roundToInt() }) { editColor(1, it / 100f) }
            slider(R.string.brightness, 100, { (hsv[2] * 100).roundToInt() }) { editColor(2, it / 100f) }
        }
        tab(R.string.tab_shape) { index ->
            tileStrip(index, R.array.shapes,
                sample = { i -> { it.copy(shape = i, surface = Style.CLEAN) } },
                chosen = { i -> { it.shape == i } },
                pick = { i -> change(style.copy(shape = i)) },
            )
            slider(R.string.size, 100, { it.size }) { change(style.copy(size = it)) }
            slider(R.string.speed, 100, { it.speed }) { change(style.copy(speed = it)) }
        }
        tab(R.string.tab_surface) { index ->
            tileStrip(index, R.array.surfaces,
                sample = { i -> { it.copy(surface = i) } },
                chosen = { i -> { it.surface == i } },
                pick = { i -> change(style.copy(surface = i)) },
            )
            slider(R.string.size, 100, { it.pattern }) { change(style.copy(pattern = it)) }
            slider(R.string.texture, 100, { it.texture }) { change(style.copy(texture = it)) }
        }
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Keep part of the gradient in view, and always leave room for the rows above and below.
                val screen = resources.displayMetrics.heightPixels
                val tallest = max(dp(64), min((screen * 0.42f).roundToInt(), screen - dp(226)))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(tallest, MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(pages)
        return column().apply {
            addView(tabRow)
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun buildActions(): View {
        undoButton = textButton(R.string.undo)
        undoButton.setOnClickListener {
            style = past.removeLastOrNull() ?: return@setOnClickListener
            style.save(prefs)
            selectDot(dot)
        }
        val shuffle = textButton(R.string.shuffle).apply {
            background = pill(CHIP)
            setOnClickListener {
                past.addLast(style)
                if (past.size > MAX_UNDO) past.removeFirst()
                change(style.shuffled())
                selectDot(dot)
            }
        }
        val set = textButton(R.string.set_wallpaper).apply {
            background = pill(WHITE)
            setTextColor(INK)
            setOnClickListener { openPicker() }
        }
        return LinearLayout(this).apply {
            addView(undoButton, LinearLayout.LayoutParams(0, dp(48), 2f))
            addView(shuffle, LinearLayout.LayoutParams(0, dp(48), 3f).apply { marginEnd = dp(8) })
            addView(set, LinearLayout.LayoutParams(0, dp(48), 4f))
        }
    }

    private fun LinearLayout.tileStrip(
        tab: Int,
        names: Int,
        sample: (Int) -> (Style) -> Style,
        chosen: (Int) -> (Style) -> Boolean,
        pick: (Int) -> Unit,
    ) {
        val row = LinearLayout(context)
        resources.getStringArray(names).forEachIndexed { i, words ->
            val image = ImageView(context).apply {
                clipToOutline = true
                scaleType = ImageView.ScaleType.FIT_XY
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val name = TextView(context).apply {
                text = words
                textSize = 12f
                gravity = Gravity.CENTER
                setSingleLine()
            }
            val tile = column().apply {
                isFocusable = true
                setOnClickListener { pick(i) }
                addView(image, LinearLayout.LayoutParams(MATCH_PARENT, dp(TILE_HEIGHT + 8)))
                addView(name, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            }
            tiles += Tile(tile, image, name, tab, sample(i), chosen(i))
            row.addView(tile, LinearLayout.LayoutParams(dp(TILE_WIDTH + 8), WRAP_CONTENT).apply { marginEnd = dp(4) })
        }
        addView(
            HorizontalScrollView(context).apply {
                id = STRIP_ID + tab // with an id, Android keeps its scroll position across restarts
                isHorizontalScrollBarEnabled = false
                addView(row)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            },
        )
    }

    private fun dotRow(): View {
        val row = LinearLayout(this)
        resources.getStringArray(R.array.color_names).forEachIndexed { i, words ->
            val view = View(this).apply {
                contentDescription = words
                isFocusable = true
                setOnClickListener { selectDot(i) }
            }
            dots += view
            row.addView(view, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(8) })
        }
        return row
    }

    private fun LinearLayout.slider(name: Int, most: Int, read: (Style) -> Int, write: (Int) -> Unit) {
        val bar = SeekBar(context).apply {
            max = most
            contentDescription = getString(name)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) write(value)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        sliders += Slider(bar, read)
        val words = TextView(context).apply {
            setText(name)
            setTextColor(WHITE)
            textSize = 14f
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(dp(88), WRAP_CONTENT))
            addView(bar, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        addView(row)
    }

    // ---- behavior

    private fun change(new: Style) {
        style = new
        style.save(prefs)
        refresh()
    }

    private fun selectTab(index: Int) {
        tab = index
        tabs.forEachIndexed { i, tab ->
            val chosen = i == index
            tab.page.visibility = if (chosen) View.VISIBLE else View.INVISIBLE
            tab.button.background = if (chosen) pill(CHIP) else null
            tab.button.setTextColor(if (chosen) WHITE else GRAY)
            tab.button.isSelected = chosen
        }
        requestTiles()
    }

    private fun selectDot(index: Int) {
        dot = index
        Color.colorToHSV(style.colors[index], hsv)
        refresh()
    }

    private fun editColor(part: Int, value: Float) {
        hsv[part] = value
        change(style.copy(colors = style.colors.toMutableList().also { it[dot] = Color.HSVToColor(hsv) }))
    }

    /** Makes every control match the current style. */
    private fun refresh() {
        tiles.forEach { tile ->
            val chosen = tile.chosen(style)
            tile.image.background = GradientDrawable().apply {
                setCornerRadius(dp(14).toFloat())
                setColor(CHIP)
                if (chosen) setStroke(dp(2), WHITE)
            }
            tile.name.setTextColor(if (chosen) WHITE else GRAY)
            tile.view.isSelected = chosen
        }
        dots.forEachIndexed { i, view ->
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(style.colors[i])
                setStroke(dp(if (i == dot) 3 else 1), if (i == dot) WHITE else GRAY)
            }
            view.isSelected = i == dot
        }
        sliders.forEach { it.bar.progress = it.read(style) }
        undoButton.isEnabled = past.isNotEmpty()
        undoButton.alpha = if (past.isEmpty()) 0.4f else 1f
        // Wait for a pause, so that dragging a slider doesn't redraw every tile at every step.
        main.removeCallbacks(drawTiles)
        main.postDelayed(drawTiles, 200)
    }

    /** Redraws the tiles of the open tab that no longer match the current style. */
    private fun requestTiles() {
        val stale = tiles.filter { it.tab == tab }.mapNotNull { tile ->
            val sample = tile.sample(style).copy(speed = 0)
            if (tile.shown == sample) return@mapNotNull null
            GradientThread.Preview(sample, dp(TILE_WIDTH), dp(TILE_HEIGHT)) { picture: Bitmap ->
                tile.shown = sample
                tile.image.setImageDrawable(RoundedPicture(resources, picture, dp(10).toFloat()))
            }
        }
        gradient.requestPreviews(stale)
    }

    private fun openPicker() {
        val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, GradientWallpaper::class.java),
        )
        if (!open(direct) && !open(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))) {
            Toast.makeText(this, R.string.unsupported, Toast.LENGTH_LONG).show()
        }
    }

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    // ---- small view helpers

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun textButton(words: Int) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        setText(words)
        isAllCaps = false
        setTextColor(WHITE)
        textSize = 15f
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        setSingleLine()
    }

    private fun pill(color: Int) = GradientDrawable().apply {
        setColor(color)
        setCornerRadius(dp(24).toFloat())
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val TILE_WIDTH = 84
        const val TILE_HEIGHT = 56
        const val MAX_UNDO = 30
        const val STRIP_ID = 100

        const val WHITE = 0xFFF2F2F2.toInt()
        const val GRAY = 0xFF9A9A9A.toInt()
        const val CHIP = 0xFF2A2A2A.toInt()
        const val INK = 0xFF0D0D0D.toInt()
        const val PANEL = 0xE60D0D0D.toInt()
    }
}
