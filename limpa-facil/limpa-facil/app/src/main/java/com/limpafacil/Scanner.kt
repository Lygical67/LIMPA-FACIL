package com.limpafacil

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.view.accessibility.AccessibilityManager
import java.io.File
import java.security.MessageDigest

object Scanner {

    class Junk(val file: File, val kind: String, val checked: Boolean)

    class AppInfo(
        val pkg: String,
        val label: String,
        val size: Long,
        val system: Boolean,
        val installedAt: Long,
        val score: Int,
        val reasons: List<String>
    )

    private val TRUSTED_INSTALLERS = setOf(
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.amazon.venezia",
        "com.huawei.appmarket",
        "com.xiaomi.mipicks"
    )

    private val RISKY_PERMISSIONS = mapOf(
        "android.permission.READ_SMS" to "lê seus SMS",
        "android.permission.RECEIVE_SMS" to "recebe SMS",
        "android.permission.SEND_SMS" to "envia SMS",
        "android.permission.READ_CALL_LOG" to "lê o histórico de chamadas",
        "android.permission.SYSTEM_ALERT_WINDOW" to "desenha sobre outros apps",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "pode instalar outros apps"
    )

    private fun walkFiles(root: File): Sequence<File> =
        root.walkTopDown()
            .onEnter { !(it.parentFile == root && it.name == "Android") }
            .onFail { _, _ -> }
            .filter { it.isFile }

    fun junkFiles(root: File): List<Junk> {
        val result = mutableListOf<Junk>()
        val tempExt = setOf("tmp", "temp", "log", "bak", "cache", "crdownload", "part")
        try {
            walkFiles(root).forEach { f ->
                val ext = f.extension.lowercase()
                when {
                    ext == "apk" -> result.add(Junk(f, "APK antigo", true))
                    ext in tempExt || f.name.startsWith(".thumbdata") -> result.add(Junk(f, "Temporário", true))
                    f.length() >= 100L * 1024 * 1024 -> result.add(Junk(f, "Arquivo grande", false))
                }
            }
        } catch (e: Exception) {
        }
        return result.sortedByDescending { it.file.length() }.take(200)
    }

    fun emptyFolders(root: File): List<File> {
        val skip = File(root, "Android").path
        val out = mutableListOf<File>()
        try {
            root.walkBottomUp().onFail { _, _ -> }.forEach { d ->
                if (d.isDirectory && d != root && d.parentFile != root &&
                    !d.path.startsWith(skip) && d.list()?.isEmpty() == true
                ) out.add(d)
            }
        } catch (e: Exception) {
        }
        return out.take(300)
    }

    private fun hashFile(f: File, limit: Long = Long.MAX_VALUE): String {
        val md = MessageDigest.getInstance("MD5")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (total < limit) {
                val want = minOf(buf.size.toLong(), limit - total).toInt()
                val n = ins.read(buf, 0, want)
                if (n <= 0) break
                md.update(buf, 0, n)
                total += n
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun findDuplicates(root: File): List<List<File>> {
        val bySize = HashMap<Long, MutableList<File>>()
        try {
            walkFiles(root).filter { it.length() >= 10 * 1024 }.forEach {
                bySize.getOrPut(it.length()) { mutableListOf() }.add(it)
            }
        } catch (e: Exception) {
        }
        val result = mutableListOf<List<File>>()
        for ((_, files) in bySize) {
            if (files.size < 2) continue
            val byPartial = files.groupBy {
                try { hashFile(it, 64 * 1024) } catch (e: Exception) { "err:" + it.path }
            }
            for ((_, group) in byPartial) {
                if (group.size < 2) continue
                val byFull = group.groupBy {
                    try { hashFile(it) } catch (e: Exception) { "err:" + it.path }
                }
                for ((_, same) in byFull) {
                    if (same.size >= 2) result.add(same.sortedBy { it.lastModified() })
                }
            }
        }
        return result.sortedByDescending { it[0].length() * (it.size - 1) }.take(300)
    }

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun labelOf(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    fun screenTime(ctx: Context): List<Pair<String, Long>> {
        if (!hasUsageAccess(ctx)) return emptyList()
        return try {
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 24L * 3600 * 1000, now)
                .filter { it.totalTimeInForeground > 0 }
                .groupBy { it.packageName }
                .map { (p, l) -> p to l.sumOf { it.totalTimeInForeground } }
                .sortedByDescending { it.second }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun enabledAccessibility(ctx: Context): Set<String> = try {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .map { it.resolveInfo.serviceInfo.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    private fun activeAdmins(ctx: Context): Set<String> = try {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        (dpm.activeAdmins ?: emptyList()).map { it.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    fun listApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val usage = hasUsageAccess(ctx)
        val a11y = enabledAccessibility(ctx)
        val admins = activeAdmins(ctx)
        val out = mutableListOf<AppInfo>()
        val pkgs = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        for (pi in pkgs) {
            val ai = pi.applicationInfo ?: continue
            if (pi.packageName == ctx.packageName) continue
            val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = pm.getApplicationLabel(ai).toString()
            var size = try { File(ai.sourceDir).length() } catch (e: Exception) { 0L }
            if (usage) {
                try {
                    val ss = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                    val st = ss.queryStatsForPackage(StorageManager.UUID_DEFAULT, pi.packageName, Process.myUserHandle())
                    size = st.appBytes + st.dataBytes
                } catch (e: Exception) {
                }
            }
            val reasons = mutableListOf<String>()
            var score = 0
            if (!system) {
                val installer: String? = try {
                    if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pi.packageName).installingPackageName
                    else pm.getInstallerPackageName(pi.packageName)
                } catch (e: Exception) {
                    null
                }
                if (installer == null || installer !in TRUSTED_INSTALLERS) {
                    score += 1
                    reasons.add("instalado fora de uma loja conhecida")
                }
                pi.requestedPermissions?.forEach { p ->
                    val why = RISKY_PERMISSIONS[p]
                    if (why != null) {
                        score += 1
                        reasons.add(why)
                    }
                }
                if (pi.packageName in a11y) {
                    score += 2
                    reasons.add("serviço de acessibilidade ativo")
                }
                if (pi.packageName in admins) {
                    score += 2
                    reasons.add("administrador do dispositivo")
                }
            }
            out.add(AppInfo(pi.packageName, label, size, system, pi.firstInstallTime, score, reasons))
        }
        return out
    }
}
