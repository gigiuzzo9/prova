package com.simplylauncher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object AppRepository {

    @Volatile
    private var cacheTimestamp: Long = 0L

    // Firma dell'ultimo caricamento: se label/icone custom e versione app
    // non cambiano, NON riscansioniamo il PackageManager.
    @Volatile
    private var lastSignature: String = ""

    private const val CACHE_TTL_MS = 60 * 60_000L   // 1 ora, tanto reloadReceiver invalida
    private const val DISK_CACHE_FILE = "apps_cache.json"
    private const val ICON_SIZE_PX = 96 * 3
    private const val ICON_RENDER_PX = 192

    private const val PREFS_VERSION = "launcher_cache_version"
    private const val CACHE_VERSION = 2   // bump quando cambi la logica di cache

    fun ensureCacheVersion(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_VERSION, Context.MODE_PRIVATE)
        val current = prefs.getInt("v", 0)
        if (current < CACHE_VERSION) {
            AppCache.wipeDiskCache(context)
            AppCache.clear()
            cacheTimestamp = 0L
            lastSignature = ""
            prefs.edit().putInt("v", CACHE_VERSION).apply()
        }
    }

    // >>> LOG DIAGNOSTICO: scrive in Android/data/com.simplylauncher/files/icon_debug.log
    private fun diagLog(context: Context, msg: String) {
        try {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val f = File(dir, "icon_debug.log")
            if (f.exists() && f.length() > 1024 * 1024) f.delete()
            f.appendText("${System.currentTimeMillis()}: $msg\n")
        } catch (_: Exception) {}
    }

    fun invalidateCache() {
        AppCache.clear()
        cacheTimestamp = 0L
        lastSignature = ""
    }

    /**
     * Carica le app. Se la firma (label/icone custom + versionCode) è la stessa
     * dell'ultimo caricamento e la cache è valida, ritorna subito quella in memoria
     * SENZA toccare il PackageManager.
     */
    fun loadInstalledAppsWithCustomLabels(context: Context): List<AppInfo> {
        diagLog(context, "=== LOAD START cacheSize=${AppCache.size()} ts=$cacheTimestamp sig=${lastSignature.take(20)}")

        val signature = computeSignature(context)

        // Cache in memoria valida E nulla è cambiato → zero query PMS
        if (AppCache.size() > 0 &&
            signature == lastSignature &&
            System.currentTimeMillis() - cacheTimestamp < CACHE_TTL_MS
        ) {
            diagLog(context, "  -> cache valida, ritorno snapshot (${AppCache.size()} app)")
            return AppCache.snapshot()
        }

        // 1) Prova a scaldare AppCache da disco (cold start veloce)
        val diskCache = readDiskCache(context)
        diagLog(context, "  diskCache entries=${diskCache.size}")
        if (diskCache.isNotEmpty()) {
            AppCache.warmFromDisk(context, diskCache)
            diagLog(context, "  dopo warmFromDisk cacheSize=${AppCache.size()}")
        }

        // 2) Scansione reale del PackageManager
        val pm = context.packageManager
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        val userHandle = Process.myUserHandle()

        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val customLabels = PrefsSync.customLabels(context)
        val customIcons = PrefsSync.customIcons(context)

        val result = resolved
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .map { appInfo ->
                val pkg = appInfo.packageName
                val label = customLabels[pkg] ?: pm.getApplicationLabel(appInfo).toString()

                var icon: Drawable? = null
                val customIconPath: String? = customIcons[pkg]
                if (customIconPath != null && customIconPath.isNotEmpty()) {
                    val file = File(customIconPath)
                    if (file.exists()) {
                        icon = Drawable.createFromPath(customIconPath)
                    }
                }

                if (icon == null) {
                    val launcherIcon = try {
                        launcherApps?.getActivityList(pkg, userHandle)?.firstOrNull()?.getBadgedIcon(0)
                    } catch (_: Exception) {
                        null
                    }
                    icon = launcherIcon ?: pm.getApplicationIcon(appInfo)
                }

                val safeIcon = toIsolatedBitmapDrawable(context, icon!!)
                AppInfo(label = label, packageName = pkg, icon = safeIcon)
            }
            .sortedBy { it.label.lowercase() }

        diagLog(context, "  scan PMS: ${resolved.size} activities, ${result.size} app distinte")
        diagLog(context, "  primi 5: " + result.take(5).joinToString { "${it.packageName}=${it.label}" })

        AppCache.putAll(result)
        cacheTimestamp = System.currentTimeMillis()
        lastSignature = signature
        diagLog(context, "  dopo putAll cacheSize=${AppCache.size()}")

        Thread {
            try {
                AppCache.persistIconsToDisk(context, ICON_SIZE_PX)
                writeDiskCache(context, result)
                diagLog(context, "  persist ok: ${result.size} png + json")
            } catch (e: Exception) {
                diagLog(context, "  persist ERROR: ${e.message}")
            }
        }.start()

        return result
    }

    /**
     * Da chiamare in onResume: ricarica SOLO se la firma è cambiata.
     * Ritorna true se ha ricaricato, false se la cache era già valida.
     */
    suspend fun reloadIfChanged(context: Context): List<AppInfo>? {
        val signature = computeSignature(context)
        if (AppCache.size() > 0 && signature == lastSignature) {
            return null  // niente da fare, usa quella in memoria
        }
        return withContext(Dispatchers.IO) {
            loadInstalledAppsWithCustomLabels(context)
        }
    }

    /**
     * Firma leggera: non tocca il PackageManager per ogni app, solo:
     * - nomi/icone custom (da SharedPreferences)
     * - versionCode di tutte le app installate
     * Se cambia una label custom, un'icona custom, o una versione app → cambia.
     * Se installi/disinstalli un'app → cambia (perché cambia la lista dei package).
     */
    private fun computeSignature(context: Context): String {
        val customLabels = PrefsSync.customLabels(context)
        val customIcons = PrefsSync.customIcons(context)

        val sb = StringBuilder()
        customLabels.toSortedMap().forEach { (k, v) ->
            sb.append("L:").append(k).append('=').append(v).append(';')
        }
        customIcons.toSortedMap().forEach { (k, v) ->
            sb.append("I:").append(k).append('=').append(v).append(';')
        }

        try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0)
            val pkgs = resolved
                .map { it.activityInfo.applicationInfo.packageName }
                .distinct()
                .sorted()

            for (pkg in pkgs) {
                val version: Long = try {
                    val pi = pm.getPackageInfo(pkg, 0)
                    if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                    else pi.versionCode.toLong()
                } catch (_: Exception) {
                    0L
                }
                sb.append("V:").append(pkg).append('=').append(version).append(';')
            }
        } catch (_: Exception) {}

        return sb.toString()
    }

    private fun toIsolatedBitmapDrawable(context: Context, src: Drawable): Drawable {
        return try {
            val cloned = src.constantState?.newDrawable()?.mutate() ?: src.mutate()
            val bmp: Bitmap = if (cloned is android.graphics.drawable.AdaptiveIconDrawable) {
                val size = ICON_RENDER_PX
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                val inset = (size * 0.08f).toInt()
                cloned.setBounds(inset, inset, size - inset, size - inset)
                cloned.draw(canvas)
                out
            } else {
                val w = cloned.intrinsicWidth.coerceAtLeast(1)
                val h = cloned.intrinsicHeight.coerceAtLeast(1)
                val raw = cloned.toBitmap(w, h, Bitmap.Config.ARGB_8888)
                if (w == ICON_RENDER_PX && h == ICON_RENDER_PX) raw
                else Bitmap.createScaledBitmap(raw, ICON_RENDER_PX, ICON_RENDER_PX, true)
            }
            BitmapDrawable(context.resources, bmp)
        } catch (_: Exception) {
            try {
                val bmp = Bitmap.createBitmap(ICON_RENDER_PX, ICON_RENDER_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                src.setBounds(0, 0, ICON_RENDER_PX, ICON_RENDER_PX)
                src.draw(canvas)
                BitmapDrawable(context.resources, bmp)
            } catch (_: Exception) {
                src
            }
        }
    }

    fun launchApp(context: Context, packageName: String) {
        if (packageName == context.packageName) {
            val intent = Intent(context, SettingsActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        intent?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(it)
        }
    }

    fun isInstalled(context: Context, packageName: String): Boolean {
        return try {
            context.packageManager.getApplicationInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun readDiskCache(context: Context): Map<String, String> {
        val file = File(context.filesDir, DISK_CACHE_FILE)
        if (!file.exists()) return emptyMap()
        return try {
            val text = file.readText()
            val arr = JSONArray(text)
            val result = mutableMapOf<String, String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pkg = o.optString("pkg", "")
                val label = o.optString("label", "")
                if (pkg.isNotEmpty() && label.isNotEmpty()) result[pkg] = label
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun writeDiskCache(context: Context, apps: List<AppInfo>) {
        try {
            val arr = JSONArray()
            for (app in apps) {
                val o = JSONObject()
                o.put("pkg", app.packageName)
                o.put("label", app.label)
                arr.put(o)
            }
            File(context.filesDir, DISK_CACHE_FILE).writeText(arr.toString())
        } catch (_: Exception) {}
    }
}
