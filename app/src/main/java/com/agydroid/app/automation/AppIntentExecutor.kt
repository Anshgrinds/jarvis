package com.agydroid.app.automation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

class AppIntentExecutor(private val context: Context) {

    fun resolvePackageName(appNameOrPackage: String): Pair<String, String>? {
        val pm = context.packageManager
        val trimmed = appNameOrPackage.trim()
        val direct = runCatching { pm.getApplicationInfo(trimmed, 0) }.getOrNull()
        if (direct != null) {
            return direct.packageName to pm.getApplicationLabel(direct).toString()
        }

        val query = trimmed.lowercase()
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase()
            label == query || label.contains(query) || info.activityInfo.packageName.lowercase().contains(query)
        } ?: return null

        return match.activityInfo.packageName to match.loadLabel(pm).toString()
    }

    fun launchApp(appNameOrPackage: String): Result<String> = runCatching {
        val (pkg, label) = resolvePackageName(appNameOrPackage)
            ?: error("App not found: $appNameOrPackage")
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: error("No launch intent for $pkg")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        "Launched $label ($pkg)"
    }

    fun uninstallApp(appNameOrPackage: String): Result<String> = runCatching {
        val (pkg, label) = resolvePackageName(appNameOrPackage)
            ?: error("Installed app not found: $appNameOrPackage")
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Triggered system uninstall prompt for $label ($pkg)"
    }

    fun openAppInfo(appNameOrPackage: String): Result<String> = runCatching {
        val (pkg, label) = resolvePackageName(appNameOrPackage)
            ?: error("App not found: $appNameOrPackage")
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened App Info for $label ($pkg)"
    }

    fun listInstalledApps(filter: String = ""): Result<String> = runCatching {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val q = filter.trim().lowercase()
        val matched = if (q.isEmpty()) apps else apps.filter {
            it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
        }
        if (matched.isEmpty()) return@runCatching "No installed apps matching \"$filter\"."
        matched.take(35).joinToString("\n") { "${it.first} (${it.second})" }
    }

    fun readDeviceState(): Result<String> = runCatching {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val batteryPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val netType = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            else -> "Connected"
        }
        val fgPkg = AgyAccessibilityService.instance?.currentPackageName() ?: "Unknown"
        "Battery: $batteryPct% (charging=$charging), Network: $netType, ForegroundApp: $fgPkg"
    }

    fun listFiles(relativePath: String = ""): Result<String> = runCatching {
        val root = Environment.getExternalStorageDirectory()
        val target = if (relativePath.isBlank()) root else File(root, relativePath)
        if (!target.exists() || !target.isDirectory) error("Directory not found: ${target.absolutePath}")
        val entries = target.listFiles()?.sortedBy { it.name.lowercase() }
            ?: error("Cannot read directory (grant All Files Access in Setup)")
        if (entries.isEmpty()) return@runCatching "Directory is empty: ${target.absolutePath}"
        entries.take(40).joinToString("\n") { f ->
            if (f.isDirectory) "[DIR] ${f.name}/" else "[FILE] ${f.name} (${f.length()} B)"
        }
    }

    fun deleteFile(relativePath: String): Result<String> = runCatching {
        val root = Environment.getExternalStorageDirectory()
        val target = File(root, relativePath)
        if (!target.exists()) error("File not found: ${target.absolutePath}")
        val deleted = target.deleteRecursively()
        if (!deleted) error("Failed to delete ${target.absolutePath}")
        "Deleted ${target.absolutePath}"
    }

    fun openUrl(url: String, preferBrave: Boolean = true): Result<String> = runCatching {
        val normalized = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (preferBrave) {
                val bravePkg = "com.brave.browser"
                val hasBrave = runCatching {
                    context.packageManager.getPackageInfo(bravePkg, 0)
                    true
                }.getOrDefault(false)
                if (hasBrave) setPackage(bravePkg)
            }
        }
        context.startActivity(intent)
        "Opened $normalized"
    }

    fun shareText(text: String, subject: String = "Shared via AgyDroid"): Result<String> = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(send, "Share via AgyDroid").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        "Opened share sheet"
    }

    fun setTimer(seconds: Int, label: String): Result<String> = runCatching {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Set timer for ${seconds}s ($label)"
    }

    fun setAlarm(hour: Int, minute: Int, label: String): Result<String> = runCatching {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Set alarm for %02d:%02d ($label)".format(hour, minute)
    }

    fun openSettings(panel: String): Result<String> = runCatching {
        val action = when (panel.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "dnd", "do_not_disturb" -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "overlay" -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            "battery" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply {
            if (action == Settings.ACTION_MANAGE_OVERLAY_PERMISSION ||
                action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            ) {
                data = Uri.parse("package:${context.packageName}")
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened $panel settings"
    }

    fun runTermuxCommand(command: String): Result<String> = runCatching {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) error("Empty Termux command")
        val termuxPkg = "com.termux"
        val hasTermux = runCatching {
            context.packageManager.getPackageInfo(termuxPkg, 0)
            true
        }.getOrDefault(false)
        if (!hasTermux) error("Termux (com.termux) is not installed on this device")

        val parts = trimmed.split(Regex("\\s+"))
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName(termuxPkg, "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/${parts.first()}")
            if (parts.size > 1) {
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", parts.drop(1).toTypedArray())
            }
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
        }
        context.startService(intent)
        "Dispatched to Termux: $trimmed"
    }

    fun callContactOrNumber(target: String): Result<String> = runCatching {
        val trimmed = target.trim()
        if (trimmed.isEmpty()) error("Specify a contact name or phone number")

        val digitsOnly = trimmed.filter { it.isDigit() || it == '+' }
        var resolvedName = trimmed
        var phoneNumber: String? = if (digitsOnly.length >= 3 && digitsOnly.count { it.isDigit() } >= 3 && trimmed.all { it.isDigit() || it in "+-() " }) {
            digitsOnly
        } else {
            null
        }

        if (phoneNumber == null) {
            val hasContacts = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasContacts) {
                error("Contacts permission not granted. Enable Contacts in Setup tab or speak a phone number.")
            }
            val found = findContactPhone(trimmed)
                ?: error("No contact found matching \"$trimmed\"")
            resolvedName = found.first
            phoneNumber = found.second
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:$phoneNumber")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        if (hasCallPerm) "Calling $resolvedName ($phoneNumber)" else "Opened dialer for $resolvedName ($phoneNumber)"
    }

    private fun findContactPhone(query: String): Pair<String, String>? {
        val q = query.trim().lowercase()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        ) ?: return null

        cursor.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            var partialMatch: Pair<String, String>? = null
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val num = c.getString(numIdx) ?: continue
                val lowerName = name.lowercase()
                if (lowerName == q) return name to num
                if (partialMatch == null && lowerName.contains(q)) {
                    partialMatch = name to num
                }
            }
            return partialMatch
        }
    }
}
