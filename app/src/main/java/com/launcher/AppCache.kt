package com.simplylauncher

import android.content.Context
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

    fun invalidateIcon(pkg: String) {
        iconBitmapCache.keys.removeAll { it.startsWith("$pkg@") }
    }

    fun getIconBitmap(pkg: String, sizePx: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "$pkg@$sizePx"
        iconBitmapCache[key]?.let { return it }

        val app = map[pkg] ?: return null
        return try {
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

    // ---------- Persistenza su disco ----------

    /**
     * NUOVO: scrive da uno snapshot immutabile.
     * Non dipende dalla mappa globale (che può essere svuotata da un load concorrente).
     * SOVRASCRIVE sempre i PNG esistenti.
     */
    fun persistIconsFromSnapshot(
        context: Context,
        apps: Map<String, AppInfo>,
        sizePx: Int
    ) {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) dir.mkdirs()

        // Pulisci file orfani
        val existing = dir.listFiles()?.mapNotNull { it.nameWithoutExtension }?.toSet() ?: emptySet()
        existing.forEach { pkg ->
            if (pkg !in apps.keys) File(dir, "$pkg.png").delete()
        }

        // Scrivi/sovrascrivi tutti i PNG dello snapshot
        for (app in apps.values) {
            val file = File(dir, "${app.packageName}.png")
            try {
                val bmp = bitmapFromAppInfo(app, sizePx) ?: continue
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                }
            } catch (_: Exception) {}
        }
    }

    private fun bitmapFromAppInfo(app: AppInfo, sizePx: Int): Bitmap? {
        return try {
            val drawable = app.icon
            when (drawable) {
                is BitmapDrawable -> {
                    val src = drawable.bitmap
                    if (src.width == sizePx && src.height == sizePx) src
                    else Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
                }
                else -> {
                    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(out)
                    drawable.setBounds(0, 0, sizePx, sizePx)
                    drawable.draw(canvas)
                    out
                }
            }
        } catch (_: Exception) { null }
    }

    /**
     * Mantenuto per compatibilità. Ora usa lo snapshot della mappa globale.
     */
    fun persistIconsToDisk(context: Context, sizePx: Int) {
        persistIconsFromSnapshot(context, map.toMap(), sizePx)
    }

    fun warmFromDisk(context: Context, labelsByPkg: Map<String, String>): Int {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) return 0

        var loaded = 0
        for ((pkg, label) in labelsByPkg) {
            if (map.containsKey(pkg)) continue

            val file = File(dir, "$pkg.png")
            if (!file.exists()) continue

            if (file.length() < 512) {
                file.delete()
                continue
            }

            try {
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, options) ?: continue

                if (bmp.width <= 0 || bmp.height <= 0) {
                    file.delete()
                    continue
                }

                val drawable = BitmapDrawable(context.resources, bmp)
                val info = AppInfo(label = label, packageName = pkg, icon = drawable)
                map = map + (pkg to info)
                loaded++
            } catch (e: Exception) {
                file.delete()
            }
        }

        try {
            val dir2 = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir2, "icon_debug.log").appendText(
                "${System.currentTimeMillis()}: warmFromDisk loaded=$loaded (su ${labelsByPkg.size} richieste)\n"
            )
        } catch (_: Exception) {}

        return loaded
    }

    fun clearBitmaps() {
        iconBitmapCache.clear()
    }

    /**
     * NUOVO: cancella la cartella delle icone su disco.
     */
    fun wipeDiskCache(context: Context) {
        try {
            File(context.filesDir, "icons_cache").deleteRecursively()
        } catch (_: Exception) {}
    }
}
