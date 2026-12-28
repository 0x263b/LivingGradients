package com.livinggradients.wallpaper

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.PI
import kotlin.random.Random

/**
 * One complete gradient: everything the controls can change.
 * [shape] and [surface] are positions in the lists in strings.xml and match SHAPE and SURFACE in gradient.frag.
 * Sliders run from 0 to 100, with 50 as the normal amount.
 */
internal data class Style(
    val family: Int,
    val shape: Int,
    val surface: Int,
    /** Size of the shape. */
    val size: Int,
    val speed: Int,
    /** Strength of the surface. */
    val texture: Int,
    /** Size of the surface's pattern: its ribs, dots, pixels, threads or folds. */
    val pattern: Int,
    /** Background, then colors 1 to 4. */
    val colors: List<Int>,
) {
    fun save(prefs: SharedPreferences) = prefs.edit().apply {
        putInt("family", family)
        putInt("shape", shape)
        putInt("surface", surface)
        putInt("size", size)
        putInt("speed", speed)
        putInt("texture", texture)
        putInt("pattern", pattern)
        colors.forEachIndexed { i, color -> putInt("$COLOR$i", color) }
    }.apply()

    /** A new gradient in a random color scheme. Speed is left as the user set it. */
    fun shuffled(random: Random = Random): Style {
        val newFamily = random.nextInt(families.size)
        val angle = random.nextFloat() * 2f * PI.toFloat()
        return copy(
            family = newFamily,
            // Always a different surface, so every tap visibly does something.
            surface = (surface + random.nextInt(1, SURFACES)) % SURFACES,
            shape = random.nextInt(SHAPES),
            size = random.nextInt(35, 71),
            texture = random.nextInt(35, 71),
            pattern = random.nextInt(35, 71),
            colors = if (newFamily < TURNABLE) families[newFamily].map { OkLab.turnHue(it, angle) } else families[newFamily],
        )
    }

    companion object {
        const val SHAPES = 8
        const val SURFACES = 10
        const val CLEAN = 9

        /** From this shape on, most of the screen is plain background. */
        const val PLUME = 4

        /** Shuffle turns the first this many color schemes to a random hue. */
        const val TURNABLE = 4
        const val COLOR = "color"

        /** The color schemes, in the order of their names in strings.xml. Each starts with its background. */
        val families: List<List<Int>> = listOf(
            palette(0x050817, 0x0B1F86, 0x1F4BFF, 0x8DB0FF, 0xEDF2FF),
            palette(0x22050A, 0x8A1220, 0xE8382C, 0xFF8F2B, 0xFFDDB0),
            palette(0x07080F, 0x1F4BFF, 0xFFF0DC, 0xFF8F2B, 0xE8382C),
            palette(0x07080F, 0x1B0809, 0x8E1C18, 0xFF4A30, 0x5A1211),
            // From here on, Shuffle keeps the colors exactly as they are.
            palette(0x003049, 0x780000, 0xC1121F, 0xFDF0D5, 0x669BBC),
            palette(0x8338EC, 0x3A86FF, 0xFF006E, 0xFB5607, 0xFFBE0B),
            palette(0x023047, 0x219EBC, 0x8ECAE6, 0xFFB703, 0xFB8500),
            palette(0x461220, 0x8C2F39, 0xB23A48, 0xFCB9B2, 0xFED0BB),
            palette(0x3A0CA3, 0xF72585, 0x7209B7, 0x4361EE, 0x4CC9F0),
            palette(0x004E98, 0x3A6EA5, 0xC0C0C0, 0xEBEBEB, 0xFF6700),
            palette(0x463F3A, 0x8A817C, 0xBCB8B1, 0xF4F3EE, 0xE0AFA0),
            // Light: colors on cream paper.
            palette(0xF3ECDF, 0x10208C, 0x2B86E6, 0xEE4F3A, 0xFFC94F),
            palette(0xF3ECDF, 0x5A7CF0, 0x3A1FA0, 0xF4452F, 0xF3A6C4),
            palette(0xF3ECDF, 0x0F1514, 0x14677A, 0x3AA3AD, 0xF5DC6A),
            palette(0xF3ECDF, 0xFF9D2A, 0xF0333C, 0x1E1218, 0x8A5A78),
            palette(0xF3ECDF, 0x5468E0, 0x9DB8F0, 0xDFE06A, 0x1F7F86),
            palette(0xF3ECDF, 0x23242A, 0x7A7A7E, 0xF6C25A, 0xF3D9AC),
        )

        val default = Style(family = 2, shape = 3, surface = 1, size = 50, speed = 50, texture = 50, pattern = 50, colors = families[2])

        fun open(context: Context): SharedPreferences =
            context.getSharedPreferences("style", Context.MODE_PRIVATE)

        fun load(prefs: SharedPreferences) = Style(
            family = prefs.getInt("family", default.family).coerceIn(families.indices),
            shape = prefs.getInt("shape", default.shape).coerceIn(0, SHAPES - 1),
            surface = prefs.getInt("surface", default.surface).coerceIn(0, SURFACES - 1),
            size = prefs.getInt("size", default.size),
            speed = prefs.getInt("speed", default.speed),
            texture = prefs.getInt("texture", default.texture),
            pattern = prefs.getInt("pattern", default.pattern),
            colors = default.colors.mapIndexed { i, color -> prefs.getInt("$COLOR$i", color) },
        )

        private fun palette(vararg rgb: Int) = rgb.map { it or 0xFF000000.toInt() }
    }
}
