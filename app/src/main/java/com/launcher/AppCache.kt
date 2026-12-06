package com.simplylauncher

import android.graphics.Bitmap
import android.graphics.drawable.Drawable

object AppCache {

    @Volatile
    private var map: Map<String, AppInfo> = emptyMap()

    fun putAll(apps: List<AppInfo>) {
        map = apps.associateBy { it.packageName }
    }

    fun put(app: AppInfo) {
        map = map + (app.packageName to app)
    }

    fun get(pkg: String): AppInfo? = map[pkg]

    fun remove(pkg: String) {
        map = map - pkg
    }

    fun clear() {
        map = emptyMap()
    }

    fun size(): Int = map.size

    fun snapshot(): List<AppInfo> = map.values.sortedBy { it.label.lowercase() }

    fun getIconBitmap(pkg: String, sizePx: Int): Bitmap? {
        if (sizePx <= 0) return null
        val app = map[pkg] ?: return null
        return try {
            val drawable = app.icon
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val cloned = drawable.constantState?.newDrawable() ?: drawable
            cloned.setBounds(0, 0, sizePx, sizePx)
            cloned.draw(canvas)
            bmp
        } catch (_: Exception) {
            null
        }
    }
}
