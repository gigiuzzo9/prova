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
        "M120,0 L180.6,0.17 L194.2,0.68 L203.4,1.54 " +
        "L210.47,2.76 L216.19,4.35 L220.95,6.34 L224.97,8.75 " +
        "L228.37,11.63 L231.25,15.03 L233.66,19.05 L235.65,23.81 " +
        "L237.24,29.53 L238.46,36.6 L239.32,45.8 L239.83,59.4 " +
        "L240,120 L239.83,180.6 L239.32,194.2 L238.46,203.4 " +
        "L237.24,210.47 L235.65,216.19 L233.66,220.95 L231.25,224.97 " +
        "L228.37,228.37 L224.97,231.25 L220.95,233.66 L216.19,235.65 " +
        "L210.47,237.24 L203.4,238.46 L194.2,239.32 L180.6,239.83 " +
        "L120,240 L59.4,239.83 L45.8,239.32 L36.6,238.46 " +
        "L29.53,237.24 L23.81,235.65 L19.05,233.66 L15.03,231.25 " +
        "L11.63,228.37 L8.75,224.97 L6.34,220.95 L4.35,216.19 " +
        "L2.76,210.47 L1.54,203.4 L0.68,194.2 L0.17,180.6 " +
        "L0,120 L0.17,59.4 L0.68,45.8 L1.54,36.6 " +
        "L2.76,29.53 L4.35,23.81 L6.34,19.05 L8.75,15.03 " +
        "L11.63,11.63 L15.03,8.75 L19.05,6.34 L23.81,4.35 " +
        "L29.53,2.76 L36.6,1.54 L45.8,0.68 L59.4,0.17 Z"

    private const val PATH_DATA_SQUIRCLE =
        "M95.5,50 L95.5,45.1 L95.42,42.25 L95.34,39.86 L95.21,37.72 L95.05,35.77 " +
        "L94.89,33.98 L94.66,32.33 L94.42,30.8 L94.14,29.36 L93.83,28 L93.49,26.72 " +
        "L93.11,25.5 L92.72,24.34 L92.28,23.23 L91.82,22.17 L91.32,21.16 L90.79,20.19 " +
        "L90.23,19.27 L89.63,18.39 L89,17.55 L88.33,16.74 L87.63,15.97 L86.89,15.24 " +
        "L86.12,14.53 L85.31,13.86 L84.47,13.22 L83.59,12.6 L82.67,12.02 L81.71,11.47 " +
        "L80.72,10.94 L79.69,10.44 L78.62,9.97 L77.51,9.52 L76.37,9.1 L75.19,8.7 " +
        "L73.97,8.33 L72.72,7.98 L71.43,7.65 L70.11,7.35 L68.75,7.07 L67.36,6.81 " +
        "L65.94,6.57 L64.48,6.36 L63,6.16 L61.48,5.99 L59.94,5.83 L58.36,5.7 " +
        "L56.76,5.58 L55.13,5.48 L53.47,5.4 L51.79,5.33 L50,5.28 L48.21,5.33 " +
        "L46.53,5.4 L44.87,5.48 L43.24,5.58 L41.64,5.7 L40.06,5.83 L38.52,5.99 " +
        "L37,6.16 L35.52,6.36 L34.06,6.57 L32.64,6.81 L31.25,7.07 L29.89,7.35 " +
        "L28.57,7.65 L27.28,7.98 L26.03,8.33 L24.81,8.7 L23.63,9.1 L22.49,9.52 " +
        "L21.38,9.97 L20.31,10.44 L19.28,10.94 L18.29,11.47 L17.33,12.02 L16.41,12.6 " +
        "L15.53,13.22 L14.69,13.86 L13.88,14.53 L13.11,15.24 L12.37,15.97 L11.67,16.74 " +
        "L11,17.55 L10.37,18.39 L9.77,19.27 L9.21,20.19 L8.68,21.16 L8.18,22.17 " +
        "L7.72,23.23 L7.28,24.34 L6.89,25.5 L6.51,26.72 L6.17,28 L5.86,29.36 " +
        "L5.58,30.8 L5.34,32.33 L5.11,33.98 L4.95,35.77 L4.79,37.72 L4.66,39.86 " +
        "L4.58,42.25 L4.5,45.1 L4.5,50 L4.5,54.9 L4.58,57.75 L4.66,60.14 " +
        "L4.79,62.28 L4.95,64.23 L5.11,66.02 L5.34,67.67 L5.58,69.2 L5.86,70.64 " +
        "L6.17,72 L6.51,73.28 L6.89,74.5 L7.28,75.66 L7.72,76.77 L8.18,77.83 " +
        "L8.68,78.84 L9.21,79.81 L9.77,80.73 L10.37,81.61 L11,82.45 L11.67,83.26 " +
        "L12.37,84.03 L13.11,84.76 L13.88,85.47 L14.69,86.14 L15.53,86.78 L16.41,87.4 " +
        "L17.33,87.98 L18.29,88.53 L19.28,89.06 L20.31,89.56 L21.38,90.03 L22.49,90.48 " +
        "L23.63,90.9 L24.81,91.3 L26.03,91.67 L27.28,92.02 L28.57,92.35 L29.89,92.65 " +
        "L31.25,92.93 L32.64,93.19 L34.06,93.43 L35.52,93.64 L37,93.84 L38.52,94.01 " +
        "L40.06,94.17 L41.64,94.3 L43.24,94.42 L44.87,94.52 L46.53,94.6 L48.21,94.67 " +
        "L50,94.72 L51.79,94.67 L53.47,94.6 L55.13,94.52 L56.76,94.42 L58.36,94.3 " +
        "L59.94,94.17 L61.48,94.01 L63,93.84 L64.48,93.64 L65.94,93.43 L67.36,93.19 " +
        "L68.75,92.93 L70.11,92.65 L71.43,92.35 L72.72,92.02 L73.97,91.67 L75.19,91.3 " +
        "L76.37,90.9 L77.51,90.48 L78.62,90.03 L79.69,89.56 L80.72,89.06 L81.71,88.53 " +
        "L82.67,87.98 L83.59,87.4 L84.47,86.78 L85.31,86.14 L86.12,85.47 L86.89,84.76 " +
        "L87.63,84.03 L88.33,83.26 L89,82.45 L89.63,81.61 L90.23,80.73 L90.79,79.81 " +
        "L91.32,78.84 L91.82,77.83 L92.28,76.77 L92.72,75.66 L93.11,74.5 L93.49,73.28 " +
        "L93.83,72 L94.14,70.64 L94.42,69.2 L94.66,67.67 L94.89,66.02 L95.05,64.23 " +
        "L95.21,62.28 L95.34,60.14 L95.42,57.75 L95.5,54.9 Z"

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
        val viewBox = if (shape == IconShape.SQUARED) 240f else 100f
        val scale = size / viewBox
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
