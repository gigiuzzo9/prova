package com.simplylauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.File
import java.io.FileOutputStream

object AppCache {

    @Volatile
    private var map: Map<String, AppInfo> = emptyMap()

    private val iconBitmapCache = mutableMapOf<String, Bitmap>()

    fun putAll(apps: List<AppInfo>) {
        val newMap = apps.associateBy { it.packageName }
        val removed = map.keys - newMap.keys
        // Rimuovi i bitmap dei pkg spariti
        iconBitmapCache.keys.removeAll { key ->
            val pkg = key.substringBefore('@')
            pkg in removed
        }
        map = newMap
    }

    fun put(app: AppInfo) {
        map = map + (app.packageName to app)
        iconBitmapCache.keys.removeAll { it.startsWith("${app.packageName}@") }
    }

    fun get(pkg: String): AppInfo? = map[pkg]

    fun remove(pkg: String) {
        map = map - pkg
        iconBitmapCache.keys.removeAll { it.startsWith("$pkg@") }
    }

    fun clear() {
        map = emptyMap()
        iconBitmapCache.clear()
    }

    fun size(): Int = map.size

    fun snapshot(): List<AppInfo> = map.values.sortedBy { it.label.lowercase() }

    /**
     * Invalida solo la bitmap cachata per un pkg (utile dopo cambio icona custom).
     */
    fun invalidateIcon(pkg: String) {
        iconBitmapCache.keys.removeAll { it.startsWith("$pkg@") }
    }

    fun getIconBitmap(pkg: String, sizePx: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "$pkg@$sizePx"
        iconBitmapCache[key]?.let { return it }

        val app = map[pkg] ?: return null
        return try {
            // Le icone in cache sono SEMPRE BitmapDrawable isolate (vedi AppRepository).
            // Quindi non c'è più rischio di constantState condivisi: basta ridimensionare.
            val drawable: Drawable = app.icon
            val bmp: Bitmap = when (drawable) {
                is BitmapDrawable -> {
                    val src = drawable.bitmap
                    if (src.width == sizePx && src.height == sizePx) {
                        src
                    } else {
                        Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
                    }
                }
                else -> {
                    // Fallback per sicurezza: renderizza in un bitmap nuovo
                    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(out)
                    drawable.setBounds(0, 0, sizePx, sizePx)
                    drawable.draw(canvas)
                    out
                }
            }
            iconBitmapCache[key] = bmp
            bmp
        } catch (e: Exception) {
            null
        }
    }

    // ---------- Persistenza su disco (per cold start veloce) ----------

   fun persistIconsToDisk(context: android.content.Context, sizePx: Int) {
    val dir = File(context.filesDir, "icons_cache")
    if (!dir.exists()) dir.mkdirs()

    val existing = dir.listFiles()?.mapNotNull { it.nameWithoutExtension }?.toSet() ?: emptySet()
    val currentPkgs = map.keys

    existing.forEach { pkg ->
        if (pkg !in currentPkgs) File(dir, "$pkg.png").delete()
    }

    for (app in map.values) {
        val file = File(dir, "${app.packageName}.png")
        try {
            // >>> FIX: niente più "if (file.exists()) continue"
            // Sovrascrivi sempre, così i PNG contaminati vengono rimpiazzati.
            val bmp = getIconBitmap(app.packageName, sizePx) ?: continue
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (_: Exception) {}
    }
}

    fun warmFromDisk(
        context: android.content.Context,
        labelsByPkg: Map<String, String>
    ): Int {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) return 0

        var loaded = 0
        for ((pkg, label) in labelsByPkg) {
            if (map.containsKey(pkg)) continue
            val file = File(dir, "$pkg.png")
            if (!file.exists()) continue
            try {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                val drawable = BitmapDrawable(context.resources, bmp)
                val info = AppInfo(label = label, packageName = pkg, icon = drawable)
                map = map + (pkg to info)
                loaded++
            } catch (_: Exception) {}
        }
        return loaded
    }

    fun clearBitmaps() {
        iconBitmapCache.clear()
    }

    /**
     * Elimina fisicamente la cartella delle icone salvate su disco.
     * Spostata DENTRO l'oggetto AppCache per essere visibile come AppCache.wipeDiskCache
     */
    fun wipeDiskCache(context: android.content.Context) {
        try {
            File(context.filesDir, "icons_cache").deleteRecursively()
        } catch (_: Exception) {}
    }
}
