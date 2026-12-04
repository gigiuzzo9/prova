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
    
    // Cache delle bitmap ridimensionate per la UI
    private val iconBitmapCache = mutableMapOf<String, Bitmap>()

    fun putAll(apps: List<AppInfo>) {
        val newMap = apps.associateBy { it.packageName }
        val removed = map.keys - newMap.keys
        
        // Rimuovi i bitmap dei pkg spariti dalla cache di ridimensionamento
        iconBitmapCache.keys.removeAll { key ->
            val pkg = key.substringBefore('@')
            pkg in removed
        }
        map = newMap
    }

    fun put(app: AppInfo) {
        map = map + (app.packageName to app)
        // Invalida le bitmap ridimensionate per questo package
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

    /**
     * Recupera l'icona ridimensionata. Se non presente in cache, la crea dall'AppInfo.
     */
    fun getIconBitmap(pkg: String, sizePx: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "$pkg@$sizePx"
        
        // Controllo se la bitmap in cache è ancora valida (non riciclata)
        iconBitmapCache[key]?.let { 
            if (!it.isRecycled) return it 
            else iconBitmapCache.remove(key) // Rimuovi se riciclata
        }
        
        val app = map[pkg] ?: return null
        
        return try {
            val drawable: Drawable = app.icon
            val bmp: Bitmap = when (drawable) {
                is BitmapDrawable -> {
                    val src = drawable.bitmap
                    // Sicurezza: se la sorgente è riciclata, non usarla
                    if (src.isRecycled) return null
                    
                    if (src.width == sizePx && src.height == sizePx) {
                        // Restituisci una copia per evitare che modifiche esterne influenzino la cache
                        src.copy(Bitmap.Config.ARGB_8888, false)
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
            
            // Salva in cache solo se valida
            if (!bmp.isRecycled) {
                iconBitmapCache[key] = bmp
            }
            bmp
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    // ---------- Persistenza su disco (per cold start veloce) ----------
    fun persistIconsToDisk(context: android.content.Context, sizePx: Int) {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) dir.mkdirs()
        
        val existing = dir.listFiles()?.mapNotNull { it.nameWithoutExtension }?.toSet() ?: emptySet()
        val currentPkgs = map.keys
        
        // Pulizia file obsoleti
        existing.forEach { pkg ->
            if (pkg !in currentPkgs) {
                File(dir, "$pkg.png").delete()
            }
        }
        
        // Salvataggio nuove icone
        for (app in map.values) {
            val file = File(dir, "${app.packageName}.png")
            if (file.exists()) continue
            try {
                val bmp = getIconBitmap(app.packageName, sizePx) ?: continue
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Carica le app dalla cache su disco. Usato solo se la mappa in memoria è vuota.
     */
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
}
