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

        // Rimuovi i bitmap dei pkg spariti dalla cache RAM
        iconBitmapCache.keys.removeAll { key ->
            val pkg = key.substringBefore('@')
            pkg in removed
        }
        map = newMap
    }

    fun put(app: AppInfo) {
        map = map + (app.packageName to app)
        // Invalida le bitmap cachate per questo pacchetto quando viene aggiornato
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

    /**
     * Salva le icone della cache RAM su disco come PNG.
     * SOVRASCRIVE sempre i file esistenti per garantire integrità dopo crash o aggiornamenti app.
     */
    fun persistIconsToDisk(context: Context, sizePx: Int) {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) dir.mkdirs()

        // Pulizia file orfani (app disinstallate)
        val existing = dir.listFiles()?.mapNotNull { it.nameWithoutExtension }?.toSet() ?: emptySet()
        val currentPkgs = map.keys
        existing.forEach { pkg ->
            if (pkg !in currentPkgs) {
                File(dir, "$pkg.png").delete()
            }
        }

        // Salvataggio/Raggiornamento icone
        for (app in map.values) {
            val file = File(dir, "${app.packageName}.png")
            try {
                val bmp = getIconBitmap(app.packageName, sizePx) ?: continue

                // Scrive il file atomicamente (sovrascrive se esiste)
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush() // Assicura scrittura fisica su disco
                }
            } catch (_: Exception) {
                // Se fallisce il salvataggio di una singola icona, continua con le altre
            }
        }
    }

    /**
     * Carica velocemente le icone dal disco all'avvio (Cold Start).
     * Include controlli di validità per evitare di caricare icone corrotte.
     */
    fun warmFromDisk(
        context: Context,
        labelsByPkg: Map<String, String>
    ): Int {
        val dir = File(context.filesDir, "icons_cache")
        if (!dir.exists()) return 0

        var loaded = 0
        for ((pkg, label) in labelsByPkg) {
            // Se già in cache RAM, salta
            if (map.containsKey(pkg)) continue

            val file = File(dir, "$pkg.png")
            if (!file.exists()) continue

            // Controllo euristico: se il file è troppo piccolo, probabilmente è corrotto/vuoto
            if (file.length() < 512) {
                file.delete() // Pulisce il file rotto
                continue
            }

            try {
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, options) ?: continue

                // Verifica validità bitmap
                if (bmp.width <= 0 || bmp.height <= 0) {
                    file.delete()
                    continue
                }

                val drawable = BitmapDrawable(context.resources, bmp)
                val info = AppInfo(label = label, packageName = pkg, icon = drawable)

                // Aggiunge alla cache globale
                map = map + (pkg to info)
                loaded++
            } catch (e: Exception) {
                // Se la decodifica fallisce, elimina il file corrotto
                file.delete()
            }
        }

        // >>> LOG DIAGNOSTICO (riassuntivo, non per-pkg)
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
     * Elimina fisicamente la cartella delle icone salvate su disco.
     */
    fun wipeDiskCache(context: Context) {
        try {
            File(context.filesDir, "icons_cache").deleteRecursively()
        } catch (_: Exception) {}
    }
}
