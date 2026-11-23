package com.skripsi.orbiter.resolver

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.util.Log

data class InstalledApp(
    val label: String,
    val packageName: String,
    val activityName: String
)

class DynamicAppResolver(private val context: Context) {

    private val packageManager: PackageManager = context.packageManager
    private val tag = "DynamicAppResolver"

    // Common multilingual intent aliases
    private val appAliases = mapOf(
        "kalkulator" to listOf("kalkulator", "calculator", "calc"),
        "calculator" to listOf("kalkulator", "calculator", "calc"),
        "kalender" to listOf("kalender", "calendar"),
        "calendar" to listOf("kalender", "calendar"),
        "resonance" to listOf("resonance", "music", "musik"),
        "musik" to listOf("resonance", "music", "musik", "pemutar musik"),
        "music" to listOf("resonance", "music", "musik"),
        "lagu" to listOf("resonance", "music", "musik"),
        "pengaturan" to listOf("pengaturan", "setelan", "settings"),
        "setelan" to listOf("pengaturan", "setelan", "settings"),
        "settings" to listOf("pengaturan", "setelan", "settings"),
        "catatan" to listOf("keep", "catatan", "notes", "note"),
        "notes" to listOf("keep", "catatan", "notes", "note"),
        "keep" to listOf("keep", "catatan", "notes"),
        "kontak" to listOf("kontak", "contacts", "contact"),
        "contacts" to listOf("kontak", "contacts"),
        "jam" to listOf("jam", "clock", "alarm", "deskclock"),
        "clock" to listOf("jam", "clock", "alarm"),
        "browser" to listOf("chrome", "firefox", "opera", "browser", "peramban"),
        "pesan" to listOf("pesan", "messages", "messaging", "sms"),
        "messages" to listOf("pesan", "messages", "messaging", "sms"),
        "galeri" to listOf("galeri", "gallery", "foto", "photos"),
        "gallery" to listOf("galeri", "gallery", "foto", "photos")
    )

    fun getInstalledApps(): List<InstalledApp> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveList: List<ResolveInfo> = packageManager.queryIntentActivities(launcherIntent, 0)

        return resolveList.mapNotNull { info ->
            try {
                val label = info.loadLabel(packageManager).toString()
                val pkg = info.activityInfo.packageName
                val act = info.activityInfo.name
                InstalledApp(label = label, packageName = pkg, activityName = act)
            } catch (e: Exception) {
                null
            }
        }
    }

    fun resolvePackage(userQuery: String): String? {
        val queryClean = userQuery.lowercase().trim()
        val apps = getInstalledApps()

        // 0. If query is already an installed package name
        if (apps.any { it.packageName.equals(queryClean, ignoreCase = true) }) {
            return queryClean
        }

        // 1. Exact label match
        val exactMatch = apps.find { it.label.equals(queryClean, ignoreCase = true) }
        if (exactMatch != null) return exactMatch.packageName

        // 2. Alias / Synonym search (Prioritized: kalkulator, kalender, resonance, setelan, etc.)
        for ((keyword, targets) in appAliases) {
            if (queryClean.contains(keyword)) {
                for (target in targets) {
                    val aliasMatch = apps.find { app ->
                        app.label.lowercase().contains(target) || app.packageName.lowercase().contains(target)
                    }
                    if (aliasMatch != null) {
                        Log.i(tag, "Resolved alias match: '$keyword' -> ${aliasMatch.label} (${aliasMatch.packageName})")
                        return aliasMatch.packageName
                    }
                }
            }
        }

        // 3. Substring match (only for meaningful tokens >= 4 chars)
        val directMatch = apps.find { app ->
            val l = app.label.lowercase()
            (l.length >= 4 && queryClean.contains(l)) || (queryClean.length >= 4 && l.contains(queryClean))
        }
        if (directMatch != null) {
            Log.i(tag, "Resolved direct match: ${directMatch.label} -> ${directMatch.packageName}")
            return directMatch.packageName
        }

        // 4. Word-in-package match (excluding common action verbs)
        val stopWords = setOf("open", "launch", "buka", "start", "jalankan", "aplikasi", "apps", "name")
        val words = queryClean.split(Regex("[\\s_,.<>-]+")).filter { it.length >= 4 && !stopWords.contains(it) }
        for (word in words) {
            val pkgMatch = apps.find { it.packageName.lowercase().contains(word) }
            if (pkgMatch != null) {
                Log.i(tag, "Resolved word-in-package match: '$word' -> ${pkgMatch.packageName}")
                return pkgMatch.packageName
            }
        }

        Log.w(tag, "Unable to resolve package for query: '$userQuery'")
        return null
    }

    fun launchApp(packageName: String): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(launchIntent)
                Log.i(tag, "Successfully launched package: $packageName")
                true
            } else {
                Log.e(tag, "No launch intent found for package: $packageName")
                false
            }
        } catch (e: Exception) {
            Log.e(tag, "Error launching package: $packageName", e)
            false
        }
    }
}
