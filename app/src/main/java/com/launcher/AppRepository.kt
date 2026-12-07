package com.simplylauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
    private const val ICON_RASTER_SIZE = 432 // 144dp * 3, dimensione tipica per icone adattive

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

                // 2) Icona dell'activity SENZA maschera OEM (metodo Nova Launcher)
                if (icon == null) {
                    icon = try {
                        val rawIcon = pm.getActivityIcon(ComponentName(pkg, activityInfo.name))
                        extractUnmaskedIcon(context, rawIcon)
                    } catch (_: Exception) {
                        null
                    }
                }

                // 3) Fallback: icona dell'APK senza maschera
                if (icon == null) {
                    icon = try {
                        val rawIcon = appInfo.loadIcon(pm)
                        extractUnmaskedIcon(context, rawIcon)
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

    /**
     * Metodo Nova Launcher: se il Drawable è un AdaptiveIconDrawable,
     * estrae foreground e background separatamente e li ricompone su un
     * bitmap quadrato SENZA applicare la maschera del sistema (Huawei/Samsung/ecc.).
     *
     * Il risultato è un'icona "grezza" che può essere mascherata con la forma
     * scelta dall'utente in IconShapeHelper.applyShape().
     */
    private fun extractUnmaskedIcon(context: Context, drawable: Drawable): Drawable {
         android.widget.Toast.makeText(
        context,
        "extract: ${drawable.javaClass.simpleName}",
        android.widget.Toast.LENGTH_LONG
    ).show()
        
        // Se non è adattiva, la restituiamo così com'è (PNG legacy già "grezzo")
        if (drawable !is AdaptiveIconDrawable) {
            return drawable
        }

        return try {
            val foreground = drawable.foreground
            val background = drawable.background

            // Se mancano i layer, fallback al drawable originale
            if (foreground == null && background == null) {
                return drawable
            }

            val size = ICON_RASTER_SIZE
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // Disegna il background per primo (se esiste)
            background?.let {
                it.setBounds(0, 0, size, size)
                it.draw(canvas)
            }

            // Poi il foreground sopra
            foreground?.let {
                // Le icone adattive hanno il foreground più piccolo del background
                // (circa il 66% del canvas). Lo scaliamo per riempire il bitmap.
                // Il fattore 1.5 è quello usato da Nova e da altri launcher.
                val fgSize = (size * 1.5f).toInt()
                val offset = (size - fgSize) / 2
                it.setBounds(offset, offset, offset + fgSize, offset + fgSize)
                it.draw(canvas)
            }

            BitmapDrawable(context.resources, bitmap)
        } catch (e: Exception) {
            // Se qualcosa va storto, meglio l'icona mascherata che niente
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
