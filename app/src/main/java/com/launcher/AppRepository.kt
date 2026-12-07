package com.simplylauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object AppRepository {

    @Volatile
    private var cacheTimestamp: Long = 0L

    @Volatile
    private var lastSignature: String = ""

    private const val CACHE_TTL_MS = 60 * 60_000L
    private const val ICON_RASTER_SIZE = 432

    fun invalidateCache() {
        AppCache.clear()
        cacheTimestamp = 0L
        lastSignature = ""
    }

    fun loadInstalledAppsWithCustomLabels(context: Context): List<AppInfo> {
        val signature = computeSignature(context)

        if (AppCache.size() > 0 &&
            signature == lastSignature &&
            System.currentTimeMillis() - cacheTimestamp < CACHE_TTL_MS
        ) {
            return AppCache.snapshot()
        }

        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val customLabels = PrefsSync.customLabels(context)
        val customIcons = PrefsSync.customIcons(context)

        val result = resolved
            .distinctBy { it.activityInfo.applicationInfo.packageName }
            .map { resolveInfo ->
                val appInfo = resolveInfo.activityInfo.applicationInfo
                val activityInfo = resolveInfo.activityInfo
                val pkg = appInfo.packageName
                val label = customLabels[pkg] ?: pm.getApplicationLabel(appInfo).toString()

                // 1) Icona custom (file PNG) ha priorità
                var icon: Drawable? = null
                val customIconPath: String? = customIcons[pkg]
                if (customIconPath != null && customIconPath.isNotEmpty()) {
                    val file = File(customIconPath)
                    if (file.exists()) {
                        icon = Drawable.createFromPath(customIconPath)
                    }
                }

                // 2) METODO NOVA: carica l'icona direttamente dall'APK, senza PackageManager
                if (icon == null) {
                    icon = loadIconFromApk(context, appInfo)
                }

                // 3) Fallback: PackageManager (icona mascherata dall'OEM)
                if (icon == null) {
                    icon = try {
                        pm.getActivityIcon(ComponentName(pkg, activityInfo.name))
                    } catch (_: Exception) {
                        null
                    }
                }

                // 4) Fallback estremo
                if (icon == null) {
                    icon = try {
                        appInfo.loadIcon(pm)
                    } catch (_: Exception) {
                        null
                    }
                }

                if (icon == null) {
                    icon = pm.defaultActivityIcon
                }

                AppInfo(label = label, packageName = pkg, icon = icon!!)
            }
            .sortedBy { it.label.lowercase() }

        AppCache.putAll(result)
        cacheTimestamp = System.currentTimeMillis()
        lastSignature = signature

        return result
    }

    /**
     * METODO NOVA LAUNCHER: carica l'icona direttamente dalle risorse dell'APK,
     * bypassando il PackageManager del sistema (che applica la maschera OEM).
     *
     * 1. Apre l'APK con un AssetManager isolato
     * 2. Crea un Resources per quell'APK
     * 3. Carica la risorsa appInfo.icon da quel Resources
     * 4. Se è AdaptiveIconDrawable, estrae i layer e ricompone senza maschera
     */
    private fun loadIconFromApk(context: Context, appInfo: android.content.pm.ApplicationInfo): Drawable? {
        return try {
            val apkPath = appInfo.sourceDir
            if (apkPath.isNullOrEmpty()) return null
            val apkFile = File(apkPath)
            if (!apkFile.exists()) return null

            // Crea un AssetManager isolato per l'APK
            val assetManager = AssetManager::class.java.newInstance()
            val addAssetPathMethod = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            val cookie = addAssetPathMethod.invoke(assetManager, apkPath) as Int
            if (cookie == 0) return null

            // Crea Resources per l'APK, basato sulla configurazione del sistema
            val sysRes = context.resources
            val res = Resources(
                assetManager,
                sysRes.displayMetrics,
                sysRes.configuration
            )

            // Carica il Drawable dall'ID risorsa appInfo.icon
            val drawable = try {
                res.getDrawable(appInfo.icon, null)
            } catch (e: Exception) {
                null
            }

            if (drawable == null) return null

            // Se è adattiva, estrai i layer e ricomponi senza maschera
            val unmasked = extractUnmaskedIcon(context, drawable)
            unmasked
        } catch (e: Exception) {
            null
        }
    }

    private fun extractUnmaskedIcon(context: Context, drawable: Drawable): Drawable {
        if (drawable !is AdaptiveIconDrawable) {
            return drawable
        }

        return try {
            val foreground = drawable.foreground
            val background = drawable.background
            if (foreground == null && background == null) return drawable

            val size = ICON_RASTER_SIZE
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            background?.let {
                it.setBounds(0, 0, size, size)
                it.draw(canvas)
            }

            foreground?.let {
                val fgSize = (size * 1.5f).toInt()
                val offset = (size - fgSize) / 2
                it.setBounds(offset, offset, offset + fgSize, offset + fgSize)
                it.draw(canvas)
            }

            BitmapDrawable(context.resources, bitmap)
        } catch (e: Exception) {
            drawable
        }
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
}
