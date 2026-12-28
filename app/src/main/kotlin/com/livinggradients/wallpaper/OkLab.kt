package com.livinggradients.wallpaper

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** OKLab: a color space where mixing and turning hues looks even to the eye. Colors are 0xAARRGGBB. */
internal object OkLab {
    fun fromArgb(argb: Int): FloatArray {
        val r = linear(argb shr 16 and 255)
        val g = linear(argb shr 8 and 255)
        val b = linear(argb and 255)
        val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
        val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
        val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
        return floatArrayOf(
            0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s,
            1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s,
            0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s,
        )
    }

    /** Turns the hue by [angle] radians. Brightness stays; color strength drops only as far as the screen needs. */
    fun turnHue(argb: Int, angle: Float): Int {
        val (light, a, b) = fromArgb(argb)
        val x = a * cos(angle) - b * sin(angle)
        val y = a * sin(angle) + b * cos(angle)
        var low = 0f
        var high = 1f
        if (inRange(toLinear(light, x, y))) return toArgb(light, x, y)
        repeat(12) {
            val middle = (low + high) / 2f
            if (inRange(toLinear(light, x * middle, y * middle))) low = middle else high = middle
        }
        return toArgb(light, x * low, y * low)
    }

    private fun toArgb(light: Float, a: Float, b: Float): Int {
        val (red, green, blue) = toLinear(light, a, b).map { v ->
            val c = v.coerceIn(0f, 1f)
            ((if (c <= 0.0031308f) 12.92f * c else 1.055f * c.pow(1f / 2.4f) - 0.055f) * 255f).roundToInt()
        }
        return 0xFF000000.toInt() or (red shl 16) or (green shl 8) or blue
    }

    private fun toLinear(light: Float, a: Float, b: Float): FloatArray {
        val l = (light + 0.3963377774f * a + 0.2158037573f * b).pow3()
        val m = (light - 0.1055613458f * a - 0.0638541728f * b).pow3()
        val s = (light - 0.0894841775f * a - 1.2914855480f * b).pow3()
        return floatArrayOf(
            4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
            -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
            -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s,
        )
    }

    private fun inRange(rgb: FloatArray) = rgb.all { abs(it - 0.5f) <= 0.501f }

    private fun Float.pow3() = this * this * this

    private fun linear(channel: Int): Float {
        val v = channel / 255f
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }
}
