package com.simplylauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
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

                // 1) Icona custom (file PNG): applica la maschera di sistema
                var icon: Drawable? = null
                val customIconPath: String? = customIcons[pkg]
                if (customIconPath != null && customIconPath.isNotEmpty()) {
                    val file = File(customIconPath)
                    if (file.exists()) {
                        val originalBitmap = BitmapFactory.decodeFile(customIconPath)
                        if (originalBitmap != null) {
                            val maskedBitmap = applySystemMask(context, originalBitmap)
                            icon = BitmapDrawable(context.resources, maskedBitmap)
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

    /**
     * Applica la maschera di sistema (cerchio, squircle, ecc.) a una bitmap.
     * Usa la Path esposta da AdaptiveIconDrawable.getIconMask().
     */
    private fun applySystemMask(context: Context, original: Bitmap): Bitmap {
    return try {
        // 1. Crea un AdaptiveIconDrawable con layer trasparenti
        val adaptive = AdaptiveIconDrawable(null, null)
        adaptive.setBounds(0, 0, original.width, original.height)
        val maskPath = adaptive.iconMask ?: return original

        // 2. Aggiungi padding del 25% (le icone adattive richiedono margine)
        val padded = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        val paddedCanvas = Canvas(padded)
        val inset = (original.width * 0.25f).toInt()
        paddedCanvas.drawBitmap(
            original,
            null,
            android.graphics.Rect(inset, inset, original.width - inset, original.height - inset),
            null
        )

        // 3. Prepara la bitmap di output e scala la maschera
        val output = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val matrix = Matrix()
        val src = RectF()
        maskPath.computeBounds(src, true)
        matrix.setRectToRect(
            src,
            RectF(0f, 0f, original.width.toFloat(), original.height.toFloat()),
            Matrix.ScaleToFit.CENTER
        )
        maskPath.transform(matrix)

        // 4. Disegna la maschera e ritaglia con SRC_IN
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        canvas.drawPath(maskPath, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(padded, 0f, 0f, paint)

        output
    } catch (_: Exception) {
        original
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
