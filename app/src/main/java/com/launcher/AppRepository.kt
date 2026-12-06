package com.simplylauncher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

object AppRepository {

    @Volatile
    private var cacheTimestamp: Long = 0L

    @Volatile
    private var lastSignature: String = ""

    private const val CACHE_TTL_MS = 60 * 60_000L
    private const val DISK_CACHE_FILE = "apps_cache.json"
    private const val ICON_SIZE_PX = 96 * 3
    private const val ICON_RENDER_PX = 192

    private const val PREFS_VERSION = "launcher_cache_version"
    private const val CACHE_VERSION = 12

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

    fun wasLastExitDirty(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 1)
            if (exits.isEmpty()) return false
            val reason = exits[0].reason
            reason == android.app.ApplicationExitInfo.REASON_CRASH ||
                reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                reason == android.app.ApplicationExitInfo.REASON_ANR ||
                reason == android.app.ApplicationExitInfo.REASON_SIGNALED
        } catch (_: Exception) {
            false
        }
    }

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

    fun loadInstalledAppsWithCustomLabels(context: Context): List<AppInfo> {
        diagLog(context, "=== LOAD START cacheSize=${AppCache.size()} ts=$cacheTimestamp sig=${lastSignature.take(20)}")

        val signature = computeSignature(context)

        if (AppCache.size() > 0 &&
            signature == lastSignature &&
            System.currentTimeMillis() - cacheTimestamp < CACHE_TTL_MS
        ) {
            diagLog(context, "  -> cache valida, ritorno snapshot (${AppCache.size()} app)")
            return AppCache.snapshot()
        }

        val diskCache = readDiskCache(context)
        diagLog(context, "  diskCache entries=${diskCache.size}")
        if (diskCache.isNotEmpty()) {
            AppCache.warmFromDisk(context, diskCache)
            diagLog(context, "  dopo warmFromDisk cacheSize=${AppCache.size()}")
        }

        val pm = context.packageManager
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

                // 1) Icona custom (file PNG)
                var bitmap: Bitmap? = null
                val customIconPath: String? = customIcons[pkg]
                if (customIconPath != null && customIconPath.isNotEmpty()) {
                    val file = File(customIconPath)
                    if (file.exists()) {
                        bitmap = try {
                            val src = BitmapFactory.decodeFile(customIconPath)
                            if (src != null) {
                                Bitmap.createScaledBitmap(src, ICON_RENDER_PX, ICON_RENDER_PX, true)
                            } else null
                        } catch (_: Exception) { null }
                    }
                }

                // 2) Icona di sistema: leggi il PNG direttamente dall'APK
                if (bitmap == null) {
                    bitmap = loadIconPngFromApk(pm, appInfo, context)
                }

                // 3) Fallback: se non c'è PNG, usa il Drawable (solo per icone XML)
                if (bitmap == null) {
                    val srcDrawable: Drawable? = try {
                        pm.getApplicationIcon(appInfo)
                    } catch (_: Exception) { null }
                    if (srcDrawable != null) {
                        bitmap = renderDrawableToBitmap(srcDrawable, ICON_RENDER_PX)
                    }
                }

                // 4) Fallback estremo
                if (bitmap == null) {
                    bitmap = Bitmap.createBitmap(ICON_RENDER_PX, ICON_RENDER_PX, Bitmap.Config.ARGB_8888)
                }

                diagLog(context, "  ICON $pkg hash=${System.identityHashCode(bitmap)}")

                AppInfo(
                    label = label,
                    packageName = pkg,
                    icon = BitmapDrawable(context.resources, bitmap)
                )
            }
            .sortedBy { it.label.lowercase() }

        diagLog(context, "  scan PMS: ${resolved.size} activities, ${result.size} app distinte")
        diagLog(context, "  primi 5: " + result.take(5).joinToString { "${it.packageName}=${it.label}" })

        AppCache.putAll(result)
        cacheTimestamp = System.currentTimeMillis()
        lastSignature = signature
        diagLog(context, "  dopo putAll cacheSize=${AppCache.size()}")

        val snapshot: Map<String, AppInfo> = result.associateBy { it.packageName }

        Thread {
            try {
                AppCache.persistIconsFromSnapshot(context, snapshot, ICON_SIZE_PX)
                writeDiskCache(context, result)
                diagLog(context, "  persist ok: ${snapshot.size} png + json")
            } catch (e: Exception) {
                diagLog(context, "  persist ERROR: ${e.message}")
            }
        }.start()

        return result
    }

    /**
     * Legge il PNG dell'icona direttamente dall'APK, senza passare per Drawable.
     * Se l'icona è un PNG/WebP, lo decodifica con BitmapFactory.
     * Se è un XML (adaptive), restituisce null e il chiamante userà il fallback Drawable.
     */
    private fun loadIconPngFromApk(pm: PackageManager, appInfo: ApplicationInfo, context: Context): Bitmap? {
        return try {
            val res = pm.getResourcesForApplication(appInfo)
            val iconRes = appInfo.icon
            if (iconRes == 0) return null

            // Ottieni il path della risorsa nell'APK
            val value = android.util.TypedValue()
            res.getValue(iconRes, value, true)

            // Se è una stringa (path di un file), prova a leggerlo dallo zip
            if (value.type == android.util.TypedValue.TYPE_STRING) {
                val path = value.string?.toString() ?: return null
                if (path.endsWith(".png") || path.endsWith(".webp")) {
                    val apkPath = appInfo.sourceDir
                    val zip = ZipFile(apkPath)
                    try {
                        val entry = zip.getEntry(path)
                        if (entry != null) {
                            zip.getInputStream(entry).use { input ->
                                val opts = BitmapFactory.Options().apply {
                                    inPreferredConfig = Bitmap.Config.ARGB_8888
                                }
                                val bmp = BitmapFactory.decodeStream(input, null, opts)
                                if (bmp != null) {
                                    return Bitmap.createScaledBitmap(bmp, ICON_RENDER_PX, ICON_RENDER_PX, true)
                                }
                            }
                        }
                    } finally {
                        zip.close()
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun renderDrawableToBitmap(src: Drawable, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        try {
            val cloned = src.constantState?.newDrawable() ?: src
            cloned.setBounds(0, 0, size, size)
            cloned.draw(canvas)
        } catch (_: Exception) {
            try {
                src.setBounds(0, 0, size, size)
                src.draw(canvas)
            } catch (_: Exception) {}
        }
        return out
    }

    suspend fun reloadIfChanged(context: Context): List<AppInfo>? {
        val signature = computeSignature(context)
        if (AppCache.size() > 0 && signature == lastSignature) {
            return null
        }
        return withContext(Dispatchers.IO) {
            loadInstalledAppsWithCustomLabels(context)
        }
    }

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
