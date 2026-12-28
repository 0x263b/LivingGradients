package com.livinggradients.wallpaper

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable

/** A picture with rounded corners. */
internal class RoundedPicture(resources: Resources, picture: Bitmap, private val radius: Float) :
    BitmapDrawable(resources, picture) {

    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        path.rewind()
        path.addRoundRect(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), radius, radius, Path.Direction.CW,
        )
        val saved = canvas.save()
        canvas.clipPath(path)
        super.draw(canvas)
        canvas.restoreToCount(saved)
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)
}
