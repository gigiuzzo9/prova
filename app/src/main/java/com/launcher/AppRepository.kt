package com.simplylauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object AppRepository {

    @Volatile
    private var cacheTimestamp: Long = 0L

    @Volatile
    private var lastSignature: String = ""

    private const val CACHE_TTL_MS = 60 * 60_000L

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

                // 1) Icona custom: trasformala in AdaptiveIconDrawable per avere la maschera di sistema
                // 1) Icona custom: trasformala in AdaptiveIconDrawable per avere la maschera di sistema
var icon: Drawable? = null
val customIconPath: String? = customIcons[pkg]
if (customIconPath != null && customIconPath.isNotEmpty()) {
    val file = File(customIconPath)
    if (file.exists()) {
        val originalBitmap = BitmapFactory.decodeFile(customIconPath)
        if (originalBitmap != null && originalBitmap.width > 0 && originalBitmap.height > 0) {
            // Assicurati che la bitmap sia quadrata (le icone adattive devono esserlo)
            val squareBitmap = if (originalBitmap.width == originalBitmap.height) {
                originalBitmap
            } else {
                val size = minOf(originalBitmap.width, originalBitmap.height)
                Bitmap.createBitmap(originalBitmap, 0, 0, size, size)
            }
            
            // Aggiungi il padding del 25% (obbligatorio per le icone adattive)
            val padded = addPadding(squareBitmap)
            
            // Usa IconCompat (androidx) invece di Icon nativo: più affidabile
            val adaptiveIcon = androidx.core.graphics.drawable.IconCompat.createWithAdaptiveBitmap(padded)
            icon = adaptiveIcon.loadDrawable(context)
        }
    }
}

                // 2) Icona dell'activity (include personalizzazioni come activity-alias)
                if (icon == null) {
                    icon = try {
                        pm.getActivityIcon(ComponentName(pkg, activityInfo.name))
                    } catch (_: Exception) {
                        null
                    }
                }

                // 3) Fallback: icona dell'APK
                if (icon == null) {
                    icon = try {
                        appInfo.loadIcon(pm)
                    } catch (_: Exception) {
                        null
                    }
                }

                // 4) Fallback estremo
                if (icon == null) {
                    icon = try {
                        pm.defaultActivityIcon
                    } catch (_: Exception) {
                        null
                    }
                }

                AppInfo(label = label, packageName = pkg, icon = icon!!)
            }
            .sortedBy { it.label.lowercase() }

        AppCache.putAll(result)
        cacheTimestamp = System.currentTimeMillis()
        lastSignature = signature

        return result
    }

    private fun addPadding(original: Bitmap): Bitmap {
    // Assicurati che la dimensione sia almeno 108 (dimensione minima consigliata per le icone adattive)
    val size = maxOf(original.width, 108)
    val scaled = if (original.width != size) {
        Bitmap.createScaledBitmap(original, size, size, true)
    } else {
        original
    }
    
    val padded = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(padded)
    val inset = (size * 0.25f).toInt()
    canvas.drawBitmap(
        scaled,
        null,
        android.graphics.Rect(inset, inset, size - inset, size - inset),
        null
    )
    return padded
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
