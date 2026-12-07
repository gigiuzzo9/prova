package com.simplylauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

enum class IconShape {
    SQUARED,
    SQUIRCLE;

    companion object {
        fun fromKey(key: String?): IconShape = when (key) {
            "SQUIRCLE" -> SQUIRCLE
            else -> SQUARED
        }
        fun toKey(shape: IconShape): String = when (shape) {
            SQUARED -> "SQUARED"
            SQUIRCLE -> "SQUIRCLE"
        }
    }
}

object IconShapeHelper {

    private const val PATH_DATA_SQUARED =
        "M 120 0 L 175.33 0.19 L 189.6 0.77 L 199.46 1.75 L 207.12 3.13 L 213.39 4.92 " +
        "L 218.65 7.16 L 223.11 9.87 L 226.91 13.09 L 230.13 16.89 L 232.84 21.35 " +
        "L 235.08 26.61 L 236.87 32.88 L 238.25 40.54 L 239.23 50.4 L 239.81 64.67 " +
        "L 240 120 L 239.81 175.33 L 239.23 189.6 L 238.25 199.46 L 236.87 207.12 " +
        "L 235.08 213.39 L 232.84 218.65 L 230.13 223.11 L 226.91 226.91 L 223.11 230.13 " +
        "L 218.65 232.84 L 213.39 235.08 L 207.12 236.87 L 199.46 238.25 L 189.6 239.23 " +
        "L 175.33 239.81 L 120 240 L 64.67 239.81 L 50.4 239.23 L 40.54 238.25 " +
        "L 32.88 236.87 L 26.61 235.08 L 21.35 232.84 L 16.89 230.13 L 13.09 226.91 " +
        "L 9.87 223.11 L 7.16 218.65 L 4.92 213.39 L 3.13 207.12 L 1.75 199.46 " +
        "L 0.77 189.6 L 0.19 175.33 L 0 120 L 0.19 64.67 L 0.77 50.4 L 1.75 40.54 " +
        "L 3.13 32.88 L 4.92 26.61 L 7.16 21.35 L 9.87 16.89 L 13.09 13.09 L 16.89 9.87 " +
        "L 21.35 7.16 L 26.61 4.92 L 32.88 3.13 L 40.54 1.75 L 50.4 0.77 L 64.67 0.19 Z"

    private const val PATH_DATA_SQUIRCLE =
        "M 120 0 L 148.1 0.36 L 163.21 1.45 L 175.39 3.26 L 185.83 5.79 L 195 9.06 " +
        "L 203.11 13.07 L 210.29 17.84 L 216.63 23.37 L 222.16 29.71 L 226.93 36.89 " +
        "L 230.94 45 L 234.21 54.17 L 236.74 64.61 L 238.55 76.79 L 239.64 91.9 " +
        "L 240 120 L 239.64 148.1 L 238.55 163.21 L 236.74 175.39 L 234.21 185.83 " +
        "L 230.94 195 L 226.93 203.11 L 222.16 210.29 L 216.63 216.63 L 210.29 222.16 " +
        "L 203.11 226.93 L 195 230.94 L 185.83 234.21 L 175.39 236.74 L 163.21 238.55 " +
        "L 148.1 239.64 L 120 240 L 91.9 239.64 L 76.79 238.55 L 64.61 236.74 " +
        "L 54.17 234.21 L 45 230.94 L 36.89 226.93 L 29.71 222.16 L 23.37 216.63 " +
        "L 17.84 210.29 L 13.07 203.11 L 9.06 195 L 5.79 185.83 L 3.26 175.39 " +
        "L 1.45 163.21 L 0.36 148.1 L 0 120 L 0.36 91.9 L 1.45 76.79 L 3.26 64.61 " +
        "L 5.79 54.17 L 9.06 45 L 13.07 36.89 L 17.84 29.71 L 23.37 23.37 L 29.71 17.84 " +
        "L 36.89 13.07 L 45 9.06 L 54.17 5.79 L 64.61 3.26 L 76.79 1.45 L 91.9 0.36 Z"

    private var cachedSquared: Path? = null
    private var cachedSquircle: Path? = null

    private fun getPath(shape: IconShape): Path {
        return when (shape) {
            IconShape.SQUARED -> {
                cachedSquared ?: PathParser.createPathFromPathData(PATH_DATA_SQUARED)!!.also { cachedSquared = it }
            }
            IconShape.SQUIRCLE -> {
                cachedSquircle ?: PathParser.createPathFromPathData(PATH_DATA_SQUIRCLE)!!.also { cachedSquircle = it }
            }
        }
    }

    private fun buildScaledPath(shape: IconShape, size: Float): Path {
        val original = getPath(shape)
        // Entrambe le forme ora usano viewBox 0..240
        val scale = size / 240f
        val matrix = Matrix()
        matrix.setScale(scale, scale)
        val out = Path()
        out.set(original)
        out.transform(matrix)
        return out
    }

    fun applyShape(bitmap: Bitmap, shape: IconShape): Bitmap {
        if (bitmap.isRecycled) return bitmap
        val size = minOf(bitmap.width, bitmap.height)
        if (size <= 0) return bitmap

        val src = if (bitmap.width != bitmap.height) {
            Bitmap.createBitmap(bitmap, 0, 0, size, size)
        } else bitmap

        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val path = buildScaledPath(shape, size.toFloat())
        canvas.drawPath(path, paint)
        return output
    }

    fun applyShape(drawable: Drawable, shape: IconShape): Drawable {
        val size = maxOf(drawable.intrinsicWidth, drawable.intrinsicHeight).coerceAtLeast(192)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        val shaped = applyShape(bmp, shape)
        return BitmapDrawable(null, shaped)
    }
}
