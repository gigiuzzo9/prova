package com.simplylauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object AppCache {

    @Volatile
    private var map: Map<String, AppInfo> = emptyMap()

    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()

    fun putAll(apps: List<AppInfo>) {
        map = apps.associateBy { it.packageName }
        bitmapCache.clear()
    }

    fun put(app: AppInfo) {
        map = map + (app.packageName to app)
        // invalida solo le entry relative a questo package
        val prefix = "${app.packageName}@"
        bitmapCache.keys.removeAll { it.startsWith(prefix) }
    }

    fun get(pkg: String): AppInfo? = map[pkg]

    fun remove(pkg: String) {
        map = map - pkg
        val prefix = "$pkg@"
        bitmapCache.keys.removeAll { it.startsWith(prefix) }
    }

    fun clear() {
        map = emptyMap()
        bitmapCache.clear()
    }

    fun size(): Int = map.size

    fun snapshot(): List<AppInfo> = map.values.sortedBy { it.label.lowercase() }

    fun invalidateIcon(pkg: String) {
        val prefix = "$pkg@"
        bitmapCache.keys.removeAll { it.startsWith(prefix) }
    }

    fun getIconBitmap(pkg: String, sizePx: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "$pkg@$sizePx"
        bitmapCache[key]?.let { return it }
        val app = map[pkg] ?: return null
        val bmp = try {
            val drawable = app.icon
            val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(b)
            val cloned = drawable.constantState?.newDrawable() ?: drawable
            cloned.setBounds(0, 0, sizePx, sizePx)
            cloned.draw(canvas)
            b
        } catch (_: Exception) {
            null
        }
        if (bmp != null) bitmapCache[key] = bmp
        return bmp
    }

    fun wipeDiskCache(context: Context) {
        try {
            File(context.filesDir, "icons_cache").deleteRecursively()
        } catch (_: Exception) {}
    }

    fun clearBitmaps() {
        bitmapCache.clear()
    }
}
